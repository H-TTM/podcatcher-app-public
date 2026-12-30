package app.podcatcher.ads

import android.content.Context
import app.podcatcher.data.db.EpisodeEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/**
 * An episode whose ad skips you confirmed were right. Together these make the test set for
 * comparing models: run a new model on [transcript] and compare its ads with [segments].
 */
@Serializable
data class EvalCase(
    val episodeId: String,
    val podcastTitle: String,
    val episodeTitle: String,
    val audioUrl: String,
    val description: String? = null,
    val durationSec: Long = 0,
    val approvedAt: Long,
    /** Which service produced the approved result, e.g. GROQ. */
    val source: String? = null,
    /** The approved ads: the reference answer. */
    val segments: List<AdSegment>,
    /** Every check of this episode: first the approved one, then any re-runs with the same or another AI. */
    val runs: List<EvalRun> = emptyList(),
    /** The transcript the ads were found in; empty until it's been fetched. */
    val transcript: List<TranscriptLine> = emptyList(),
)

/** What one AI found in an approved episode, how that compares with the approved ads, and what it cost. */
@Serializable
data class EvalRun(
    val at: Long,
    /** The check you approved, rather than a re-run. */
    val approved: Boolean,
    /** Null when it wasn't recorded at the time. */
    val ai: AdReader?,
    val model: String?,
    val ads: Int,
    val skippedSec: Double,
    /** Time also in the approved ads, approved time this run missed, and time it would skip that wasn't approved. */
    val sameSec: Double,
    val missedSec: Double,
    val extraSec: Double,
    /** Cost of finding the ads: the part that differs between AIs. Null if unknown. */
    val findAdsUsd: Double?,
    /** Cost of transcribing: 0 for a re-run, which uses the saved transcript. */
    val transcribeUsd: Double?,
    val findAdsMs: Long?,
    val inputTokens: Long?,
    val outputTokens: Long?,
    val segments: List<AdSegment>,
) {
    companion object {
        /** [usage] covers the whole check; the transcription part is worked out from the minutes of audio. */
        fun of(
            approvedAds: List<AdSegment>, found: List<AdSegment>, at: Long, approved: Boolean, ai: AdReader?,
            source: String?, usage: Usage?, findAdsMs: Long?,
        ): EvalRun {
            val same = found.sumOf { f -> approvedAds.sumOf { a -> (minOf(f.endMs, a.endMs) - maxOf(f.startMs, a.startMs)).coerceAtLeast(0) } }
            val foundMs = found.sumOf { it.endMs - it.startMs }
            val approvedMs = approvedAds.sumOf { it.endMs - it.startMs }
            val transcribe = usage?.let { it.audioMinutes * if (source == AdSource.DEEPGRAM.name) Prices.DEEPGRAM_PER_MINUTE else Prices.GROQ_PER_MINUTE }
            return EvalRun(
                at, approved, ai, ai?.model, found.size, foundMs / 1000.0, same / 1000.0, (approvedMs - same) / 1000.0, (foundMs - same) / 1000.0,
                if (usage == null || transcribe == null) null else (usage.costUsd - transcribe).coerceAtLeast(0.0), transcribe,
                findAdsMs?.takeIf { it > 0 }, usage?.inputTokens, usage?.outputTokens, found,
            )
        }
    }
}

/** A downloaded episode that's been checked for ads but isn't in the eval set yet. */
data class EvalCandidate(val episode: EpisodeEntity, val scan: AdScan)

/** One AI's results added up over the approved episodes it has checked (its latest run of each). */
data class EvalSummary(
    val ai: AdReader?, val approved: Boolean, val episodes: Int, val ads: Int, val skippedSec: Double,
    /** Share of the time skipped by either this AI or the approved result that both skip. */
    val samePercent: Int,
    val findAdsUsd: Double?,
)

fun summarise(cases: Collection<EvalCase>): List<EvalSummary> =
    cases.flatMap { c -> c.runs.groupBy { it.approved to it.ai }.values.map { runs -> runs.maxBy { it.at } } }
        .groupBy { it.approved to it.ai }
        .map { (key, runs) ->
            val same = runs.sumOf { it.sameSec }
            val either = same + runs.sumOf { it.missedSec + it.extraSec }
            EvalSummary(
                key.second, key.first, runs.size, runs.sumOf { it.ads }, runs.sumOf { it.skippedSec },
                if (either <= 0) 100 else (100 * same / either).toInt(),
                if (runs.any { it.findAdsUsd == null }) null else runs.sumOf { it.findAdsUsd ?: 0.0 },
            )
        }
        .sortedWith(compareBy({ !it.approved }, { it.ai?.ordinal ?: -1 }))

/** The start of an episode checked while it was still downloading, reused by the full check. */
@Serializable
data class EarlyCheck(
    val bytes: Long,             // how much of the file it covered
    val upToSec: Double,         // and how far into the episode that is
    val lines: List<TranscriptLine>,
    val segments: List<AdSegment>,
    val usage: Usage,
    val readyAt: Long,
)

/** A piece of an MP3 transcribed while the rest was still downloading. Its lines are timed from the piece's own start. */
@Serializable
data class SentPart(val position: Long, val size: Long, val fileLength: Long, val lines: List<TranscriptLine>)

/**
 * Whether two transcripts are of the same audio file. Shows put different ads in each download, which
 * moves everything after them, so the same words then turn up at different times. True if it can't tell.
 */
fun sameRecording(a: List<TranscriptLine>, b: List<TranscriptLine>): Boolean {
    if (a.isEmpty() || b.isEmpty()) return true
    if (kotlin.math.abs(a.last().endSec - b.last().endSec) > 15) return false
    val x = phraseTimes(a)
    val y = phraseTimes(b)
    val shared = x.keys.filter { it in y }
    if (shared.size < 20) return true
    return shared.count { kotlin.math.abs(x.getValue(it) - y.getValue(it)) <= 5 } >= shared.size * 0.9
}

/** Roughly when each six-word phrase is said, leaving out any that are said more than once. */
private fun phraseTimes(lines: List<TranscriptLine>): Map<String, Double> {
    val gap = Regex("[^\\p{L}\\p{N}']+")
    val words = lines.flatMap { line ->
        val inLine = line.text.lowercase().split(gap).filter { it.isNotEmpty() }
        inLine.mapIndexed { i, word -> word to line.startSec + (line.endSec - line.startSec) * i / inLine.size }
    }
    val times = HashMap<String, Double>()
    val repeated = HashSet<String>()
    for (i in 0..words.size - 6) {
        val phrase = (i until i + 6).joinToString(" ") { words[it].first }
        if (times.put(phrase, words[i].second) != null) repeated += phrase
    }
    return times - repeated
}

/**
 * Saved transcripts (one per checked episode, deleted with the download) and the eval set
 * (kept for good, separately from downloads). All on the device, under the app's own files.
 */
class EvalSet(context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    private val transcripts = File(context.filesDir, "transcripts").apply { mkdirs() }
    private val evalDir = File(context.filesDir, "eval").apply { mkdirs() }
    private val earlyDir = File(context.filesDir, "early").apply { mkdirs() }

    fun saveEarly(id: String, early: EarlyCheck) {
        runCatching { name(earlyDir, id).writeText(json.encodeToString(EarlyCheck.serializer(), early)) }
    }

    fun early(id: String): EarlyCheck? =
        runCatching { json.decodeFromString(EarlyCheck.serializer(), name(earlyDir, id).readText()) }.getOrNull()

    fun removeEarly(id: String) {
        name(earlyDir, id).delete()
        synchronized(partsDir) { name(partsDir, id).delete() }
    }

    private val partsDir = File(context.filesDir, "early_parts").apply { mkdirs() }
    private val partList = kotlinx.serialization.builtins.ListSerializer(SentPart.serializer())

    fun parts(id: String): List<SentPart> =
        runCatching { json.decodeFromString(partList, name(partsDir, id).readText()) }.getOrDefault(emptyList())

    fun savePart(id: String, part: SentPart) = synchronized(partsDir) {
        val others = parts(id).filter { it.fileLength == part.fileLength && it.position != part.position }
        runCatching { name(partsDir, id).writeText(json.encodeToString(partList, others + part)) }
        Unit
    }
    private val _cases = MutableStateFlow(load())
    /** Approved episodes by id. */
    val cases: StateFlow<Map<String, EvalCase>> = _cases.asStateFlow()

    /** Progress or outcome of re-running the set with an AI. */
    data class RunStatus(val running: Boolean, val text: String)
    val runStatus = MutableStateFlow<RunStatus?>(null)

    /** [heard] is the transcript of a new check. If the show has swapped its ads since the approved download, it isn't compared. */
    @Synchronized
    fun addRun(
        id: String, found: List<AdSegment>, at: Long, ai: AdReader?, source: String?, usage: Usage?, findAdsMs: Long?,
        heard: List<TranscriptLine>? = null,
    ) {
        val case = _cases.value[id] ?: return
        if (heard != null && !sameRecording(case.transcript, heard)) return
        put(case.copy(runs = case.runs + EvalRun.of(case.segments, found, at, false, ai, source, usage, findAdsMs)))
    }

    /** Episodes approved before runs were recorded: get the approved check's cost and time from the cost log. */
    @Synchronized
    fun fillRuns(log: List<CostEntry>) {
        _cases.value.values.filter { it.runs.isEmpty() }.forEach { case ->
            val e = log.filter { it.episodeId == case.episodeId && !it.source.startsWith("EVAL") && it.at <= case.approvedAt }.maxByOrNull { it.at }
            // Until v2.1.45 only DeepSeek could follow Groq.
            val ai = AdReader.DEEPSEEK.takeIf { case.source == AdSource.GROQ.name && (e?.at ?: case.approvedAt) < OTHER_AIS_FROM }
            put(case.copy(runs = listOf(
                EvalRun.of(case.segments, case.segments, e?.at ?: case.approvedAt, true, ai, case.source, e?.usage, e?.times?.readMs))))
        }
    }

    @Synchronized
    fun saveTranscript(id: String, lines: List<TranscriptLine>) {
        if (lines.isEmpty()) return
        runCatching { name(transcripts, id).writeText(json.encodeToString(LINES, lines)) }
        // An approved episode waiting for its transcript gets it now.
        _cases.value[id]?.takeIf { it.transcript.isEmpty() }?.let { put(it.copy(transcript = lines)) }
    }

    fun transcript(id: String): List<TranscriptLine> =
        runCatching { json.decodeFromString(LINES, name(transcripts, id).readText()) }.getOrDefault(emptyList())

    fun removeTranscript(id: String) {
        name(transcripts, id).delete()
    }

    /** "Skips were right": saves the episode with its current ads as the reference answer. */
    @Synchronized
    fun approve(episode: EpisodeEntity, scan: AdScan): EvalCase {
        val now = System.currentTimeMillis()
        val case = EvalCase(
            episode.id, episode.podcastTitle, episode.title, episode.audioUrl, episode.description, episode.durationSec,
            now, scan.source?.name, scan.segments,
            if (scan.reader == null) emptyList() // an older check: filled in from the cost log
            else listOf(EvalRun.of(scan.segments, scan.segments, now, true, scan.reader, scan.source?.name, scan.usage, scan.times?.readMs)),
            transcript(episode.id),
        )
        put(case)
        return case
    }

    @Synchronized
    fun remove(id: String) {
        name(evalDir, id).delete()
        _cases.value = _cases.value - id
    }

    /** The whole set as one JSON file, for exporting. */
    fun exportJson(): String = Json { prettyPrint = true }.encodeToString(ListSerializer(EvalCase.serializer()),
        _cases.value.values.sortedBy { it.approvedAt })

    private fun put(case: EvalCase) {
        runCatching { name(evalDir, case.episodeId).writeText(json.encodeToString(EvalCase.serializer(), case)) }
        _cases.value = _cases.value + (case.episodeId to case)
    }

    private fun load(): Map<String, EvalCase> = evalDir.listFiles().orEmpty().mapNotNull { f ->
        runCatching { json.decodeFromString(EvalCase.serializer(), f.readText()) }.getOrNull()
    }.associateBy { it.episodeId }

    private fun name(dir: File, id: String): File {
        val hash = MessageDigest.getInstance("SHA-1").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, "$hash.json")
    }

    private companion object {
        /** When v2.1.45 came out (2026-12-30), adding a choice of AI after Groq. */
        const val OTHER_AIS_FROM = 1798637960000L
        val LINES = ListSerializer(TranscriptLine.serializer())
    }
}
