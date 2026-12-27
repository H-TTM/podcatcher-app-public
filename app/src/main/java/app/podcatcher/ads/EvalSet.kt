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
    /** The transcript the ads were found in; empty until it's been fetched. */
    val transcript: List<TranscriptLine> = emptyList(),
)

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
    }
    private val _cases = MutableStateFlow(load())
    /** Approved episodes by id. */
    val cases: StateFlow<Map<String, EvalCase>> = _cases.asStateFlow()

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
    fun approve(episode: EpisodeEntity, scan: AdScan): EvalCase {
        val case = EvalCase(
            episode.id, episode.podcastTitle, episode.title, episode.audioUrl, episode.description, episode.durationSec,
            System.currentTimeMillis(), scan.source?.name, scan.segments, transcript(episode.id),
        )
        put(case)
        return case
    }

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
        val LINES = ListSerializer(TranscriptLine.serializer())
    }
}
