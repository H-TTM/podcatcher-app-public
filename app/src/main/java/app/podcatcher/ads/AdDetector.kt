package app.podcatcher.ads

import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import app.podcatcher.USER_AGENT
import app.podcatcher.data.db.EpisodeEntity
import app.podcatcher.ui.stripHtml
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.models.messages.JsonOutputFormat
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.IOException
import java.time.Duration
import java.util.concurrent.TimeUnit

private const val MAX_TRANSCRIPT_GAP_SEC = 45.0

private typealias Line = TranscriptLine

class AdDetectionException(message: String) : Exception(message)

/**
 * Finds ads in a downloaded episode and returns their start and end times.
 */
@OptIn(UnstableApi::class)
class AdDetector(
    private val context: android.content.Context, private val http: OkHttpClient,
    /** Only tests change this, to answer in Claude's place. */
    private val claudeUrl: String? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val longHttp = http.newBuilder()
        .writeTimeout(15, TimeUnit.MINUTES)
        .readTimeout(15, TimeUnit.MINUTES)
        .callTimeout(20, TimeUnit.MINUTES)
        .build()

    data class Result(
        val segments: List<AdSegment>, val source: AdSource, val usage: Usage, val times: ScanTimes = ScanTimes(),
        /** The transcript the ads were found in, kept for re-checking with another model. */
        val transcript: List<TranscriptLine> = emptyList(),
        /** Which AI read the transcript; null when there was nothing to read. */
        val reader: AdReader? = null,
    )

    data class Keys(val groq: String, val deepseek: String, val deepgram: String, val anthropic: String, val openai: String) {
        fun has(reader: AdReader) = when (reader) {
            AdReader.DEEPSEEK -> deepseek
            AdReader.CLAUDE -> anthropic
            AdReader.OPENAI -> openai
        }.isNotBlank()

        fun canUse(provider: AdProvider) = (if (provider.usesGroq) groq else deepgram).isNotBlank() && has(provider.reader)

        /** Who can read a ready-made transcript: the chosen model, or else any other with a key. */
        fun readerFor(provider: AdProvider): AdReader? = (listOf(provider.reader) + AdReader.entries).firstOrNull(::has)
    }

    private val groq = GroqTranscriber(longHttp)
    private val deepseek = ChatReader.deepSeek(longHttp)
    private val openai = ChatReader.openAi(longHttp)

    /**
     * Uses the podcast's own transcript when the feed has one whose timings fit the downloaded file
     * (free). Otherwise the chosen provider's service transcribes the file, Groq (open Whisper model)
     * or Deepgram, and its model reads the transcript: DeepSeek, Claude or OpenAI.
     */
    suspend fun detect(
        episode: EpisodeEntity, cache: Cache, provider: AdProvider, keys: Keys, early: EarlyCheck? = null,
        /** Pieces already transcribed while the episode downloaded. */
        parts: List<SentPart> = emptyList(), progress: OnProgress = {},
    ): Result =
        withContext(Dispatchers.IO) {
            val audioSec = audioDurationSec(cache, episode.audioUrl)
            keys.readerFor(provider)?.let { reader ->
                feedTranscript(episode, audioSec)?.let { lines ->
                    progress(ScanProgress(1, 1, "Finding ads"))
                    val (segments, usage) = findAds(episode, lines, reader, keys)
                    return@withContext Result(segments, AdSource.FEED_TRANSCRIPT, usage, transcript = lines, reader = reader)
                }
            }
            if (!keys.canUse(provider)) {
                throw AdDetectionException("Add your ${if (provider.usesGroq) "Groq" else "Deepgram"} and ${provider.reader.service} keys in Settings")
            }
            when (provider.usesGroq) {
                true -> {
                    val t0 = System.currentTimeMillis()
                    val lines: List<TranscriptLine>
                    val transcription: Usage
                    val times: ScanTimes
                    val length = CachedAudio.length(cache, episode.audioUrl)
                    val sent = parts.filter { it.fileLength == length }
                        .ifEmpty { listOfNotNull(early?.let { SentPart(0, it.bytes, length, it.lines) }) }
                    if (sent.isNotEmpty() && audioSec != null) {
                        // Transcribed while downloading: only what's missing is sent now.
                        val missing = GroqTranscriber.missing(sent, length)
                        val rest = groq.transcribeRanges(episode, cache, keys.groq, audioSec, length, missing, progress)
                        lines = (sent.flatMap { p -> p.lines.shifted(audioSec * p.position / length) } + rest).sortedBy { it.startSec }
                        val minutes = ((audioSec - (early?.upToSec ?: 0.0)) / 60).coerceAtLeast(0.0)
                        transcription = (early?.usage ?: Usage()) + Usage(audioMinutes = minutes, costUsd = minutes * Prices.GROQ_PER_MINUTE)
                        val now = missing.sumOf { it.second }
                        times = ScanTimes(uploadBytes = now, aheadBytes = length - now,
                            transcribeMs = if (now > 0) System.currentTimeMillis() - t0 else 0)
                    } else {
                        val t = groq.transcribe(context, episode, cache, keys.groq, audioSec, progress)
                        lines = t.lines
                        transcription = Usage(audioMinutes = t.minutes, costUsd = t.minutes * Prices.GROQ_PER_MINUTE)
                        times = ScanTimes(shrinkMs = t.shrinkMs, uploadBytes = t.uploadBytes, transcribeMs = System.currentTimeMillis() - t0 - t.shrinkMs)
                    }
                    val t1 = System.currentTimeMillis()
                    if (lines.isEmpty()) return@withContext Result(emptyList(), AdSource.GROQ, transcription, times)
                    progress(ScanProgress(4, 4, "Finding ads"))
                    val (segments, usage) = findAds(episode, lines, provider.reader, keys)
                    Result(segments, AdSource.GROQ, transcription + usage, times.copy(readMs = System.currentTimeMillis() - t1), lines, provider.reader)
                }
                false -> {
                    progress(ScanProgress(1, 2, "Uploading and transcribing"))
                    val lines = transcribe(episode, cache, keys.deepgram)
                    val minutes = (audioSec ?: lines.lastOrNull()?.endSec ?: 0.0) / 60
                    val transcription = Usage(audioMinutes = minutes, costUsd = minutes * Prices.DEEPGRAM_PER_MINUTE)
                    if (lines.isEmpty()) return@withContext Result(emptyList(), AdSource.DEEPGRAM, transcription)
                    progress(ScanProgress(2, 2, "Finding ads"))
                    val (segments, usage) = findAds(episode, lines, provider.reader, keys)
                    Result(segments, AdSource.DEEPGRAM, transcription + usage, transcript = lines, reader = provider.reader)
                }
            }
        }

    /**
     * Only the transcript (no ad finding), for an approved eval episode checked before transcripts
     * were kept. Uses the feed's transcript when it fits (free), otherwise Groq, otherwise Deepgram.
     */
    suspend fun transcribeOnly(episode: EpisodeEntity, cache: Cache, keys: Keys): Pair<List<TranscriptLine>, Usage> =
        withContext(Dispatchers.IO) {
            val audioSec = audioDurationSec(cache, episode.audioUrl)
            feedTranscript(episode, audioSec)?.let { return@withContext it to Usage() }
            when {
                keys.groq.isNotBlank() -> {
                    val t = groq.transcribe(context, episode, cache, keys.groq, audioSec) {}
                    t.lines to Usage(audioMinutes = t.minutes, costUsd = t.minutes * Prices.GROQ_PER_MINUTE)
                }
                keys.deepgram.isNotBlank() -> {
                    val lines = transcribe(episode, cache, keys.deepgram)
                    val minutes = (audioSec ?: lines.lastOrNull()?.endSec ?: 0.0) / 60
                    lines to Usage(audioMinutes = minutes, costUsd = minutes * Prices.DEEPGRAM_PER_MINUTE)
                }
                else -> throw AdDetectionException("Add a Groq or Deepgram key in Settings")
            }
        }

    private fun List<Line>.shifted(sec: Double) = map { it.copy(startSec = it.startSec + sec, endSec = it.endSec + sec) }

    /** Transcribes one piece of an MP3 that's still downloading; the full check puts the pieces together. */
    suspend fun transcribePart(episode: EpisodeEntity, cache: Cache, keys: Keys, position: Long, size: Long, fileLength: Long): SentPart =
        withContext(Dispatchers.IO) {
            SentPart(position, size, fileLength, groq.transcribePart(episode, cache, keys.groq, position, size))
        }

    /**
     * Finds the ads in the [lines] of the first [bytes] of an episode that's still downloading, so
     * they can be skipped straight away. [upToSec] is how far into the episode those bytes go.
     */
    suspend fun earlyCheck(
        episode: EpisodeEntity, provider: AdProvider, keys: Keys, lines: List<TranscriptLine>, bytes: Long, upToSec: Double,
    ): EarlyCheck =
        withContext(Dispatchers.IO) {
            val minutes = upToSec / 60
            val transcription = Usage(audioMinutes = minutes, costUsd = minutes * Prices.GROQ_PER_MINUTE)
            if (lines.isEmpty()) return@withContext EarlyCheck(bytes, upToSec, lines, emptyList(), transcription, System.currentTimeMillis())
            val (segments, usage) = findAds(episode, lines, provider.reader, keys)
            EarlyCheck(bytes, upToSec, lines, segments, transcription + usage, System.currentTimeMillis())
        }

    /** Finds the ads in an approved episode's saved transcript again, to compare one AI with another. */
    suspend fun rerun(case: EvalCase, reader: AdReader, keys: Keys): Pair<List<AdSegment>, Usage> = withContext(Dispatchers.IO) {
        val episode = EpisodeEntity(
            case.episodeId, "", case.podcastTitle, case.episodeTitle, case.audioUrl, 0, case.durationSec, case.description, null,
        )
        findAds(episode, case.transcript, reader, keys)
    }

    private fun findAds(episode: EpisodeEntity, lines: List<Line>, reader: AdReader, keys: Keys): Pair<List<AdSegment>, Usage> {
        val prompt = userPrompt(episode, lines)
        val (text, usage) = when (reader) {
            AdReader.CLAUDE -> askClaude(prompt, keys.anthropic)
            AdReader.DEEPSEEK -> deepseek.findAds(SYSTEM_PROMPT, prompt, keys.deepseek)
            AdReader.OPENAI -> openai.findAds(SYSTEM_PROMPT, prompt, keys.openai)
        }
        return parseSegments(text, lines.last().endSec) to usage
    }

    private fun userPrompt(episode: EpisodeEntity, lines: List<Line>): String {
        val notes = episode.description.orEmpty().stripHtml().take(4000)
        return buildString {
            append("Podcast: ").append(episode.podcastTitle).append('\n')
            append("Episode: ").append(episode.title).append('\n')
            if (notes.isNotBlank()) append("Show notes (often name the sponsors):\n").append(notes).append('\n')
            append("\nTranscript, each line starting with its time in seconds:\n<transcript>\n")
            lines.forEach { append("[%.1f] %s\n".format(it.startSec, it.text)) }
            append("</transcript>")
        }
    }

    /** The feed's timed transcript, or null if there isn't one or its timings don't fit this download. */
    private fun feedTranscript(episode: EpisodeEntity, audioSec: Double?): List<Line>? {
        val url = episode.transcriptUrl ?: return null
        val lines = runCatching {
            http.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute().use { r ->
                if (!r.isSuccessful) return null
                FeedTranscript.parse(r.body?.string().orEmpty(), episode.transcriptType)
            }
        }.getOrNull()
        if (lines.isNullOrEmpty()) return null
        // Ads inserted at download time aren't in the publisher's transcript and shift every timing after
        // them. If the file is much longer than the transcript, the timings can't be trusted.
        if (audioSec == null) return null
        val gap = audioSec - lines.last().endSec
        return if (gap in -15.0..MAX_TRANSCRIPT_GAP_SEC) lines else null
    }

    private fun audioDurationSec(cache: Cache, url: String): Double? {
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(url))
        if (length <= 0) return null
        val source = object : MediaDataSource() {
            override fun getSize() = length
            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                if (position >= length || size == 0) return -1
                val ds = CacheDataSource(cache, null)
                try {
                    ds.open(DataSpec.Builder().setUri(url).setPosition(position).setLength(minOf(size.toLong(), length - position)).build())
                    var total = 0
                    while (total < size) {
                        val read = ds.read(buffer, offset + total, size - total)
                        if (read < 0) break
                        total += read
                    }
                    return if (total == 0) -1 else total
                } finally {
                    ds.close()
                }
            }
            override fun close() {}
        }
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(source)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { it / 1000.0 }
        } catch (_: Exception) {
            null
        } finally {
            retriever.release()
        }
    }

    /** Uploads the downloaded file itself (not the feed URL), so the ads analysed are the ones you'll hear. */
    private fun transcribe(episode: EpisodeEntity, cache: Cache, key: String): List<Line> {
        // -1 when the podcast host never said how big the file is; OkHttp then streams it chunked.
        val body = CachedAudio.requestBody(cache, episode.audioUrl, CachedAudio.length(cache, episode.audioUrl))
        val request = Request.Builder()
            .url("https://api.deepgram.com/v1/listen?model=nova-3&smart_format=true&utterances=true&detect_language=true")
            .header("Authorization", "Token $key")
            .post(body)
            .build()
        longHttp.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (response.code == 401 || response.code == 403) throw AdDetectionException("Deepgram key was rejected")
            if (response.code == 402) throw AdDetectionException("Deepgram account is out of credit")
            if (!response.isSuccessful) throw IOException("Deepgram error ${response.code}")
            val root = json.parseToJsonElement(text).jsonObject
            val utterances = (root["results"] as? JsonObject)?.get("utterances")?.jsonArray ?: return emptyList()
            return utterances.mapNotNull { u ->
                val o = u.jsonObject
                val t = o["transcript"]?.jsonPrimitive?.content?.trim().orEmpty()
                if (t.isEmpty()) null
                else Line(o["start"]!!.jsonPrimitive.double, o["end"]!!.jsonPrimitive.double, t)
            }
        }
    }

    private fun askClaude(prompt: String, key: String): Pair<String, Usage> {
        val client = AnthropicOkHttpClient.builder()
            .apiKey(key)
            .timeout(Duration.ofMinutes(5))
            .apply { claudeUrl?.let(::baseUrl) }
            .build()
        try {
            val params = MessageCreateParams.builder()
                .model(AdReader.CLAUDE.model)
                .maxTokens(16000L)
                .system(SYSTEM_PROMPT)
                .outputConfig(
                    OutputConfig.builder()
                        .effort(OutputConfig.Effort.MEDIUM)
                        .format(JsonOutputFormat.builder().schema(schema()).build())
                        .build()
                )
                .addUserMessage(prompt)
                .build()
            val message = client.messages().create(params)
            if (message.stopReason().orElse(null) == StopReason.REFUSAL) throw AdDetectionException("Claude declined this episode")
            val text = message.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("")
            val input = message.usage().inputTokens()
            val output = message.usage().outputTokens()
            val rate = if (input > Prices.HAIKU_LONG_PROMPT) 5 else 1
            return text to Usage(
                inputTokens = input, outputTokens = output,
                costUsd = rate * (input * Prices.HAIKU_INPUT_PER_M / 1e6 + output * Prices.HAIKU_OUTPUT_PER_M / 1e6),
            )
        } catch (e: AnthropicServiceException) {
            throw when {
                e.statusCode() == 401 -> AdDetectionException("Anthropic key was rejected")
                e.message.orEmpty().contains("credit balance", ignoreCase = true) ->
                    AdDetectionException("Anthropic credit has run out. Top up at platform.claude.com")
                e.statusCode() == 429 || e.statusCode() >= 500 -> IOException("Claude is busy")
                else -> IOException("Claude error ${e.statusCode()}")
            }
        } catch (e: AnthropicIoException) {
            throw e.cause as? IOException ?: IOException("Connection problem") // so a dropped connection is retried patiently
        } finally {
            client.close()
        }
    }

    private fun parseSegments(text: String, episodeEndSec: Double): List<AdSegment> {
        val root = json.parseToJsonElement(text).jsonObject
        val raw = root["ads"]?.jsonArray.orEmpty().mapNotNull { a ->
            val o = a.jsonObject
            val start = o["start_seconds"]?.jsonPrimitive?.double ?: return@mapNotNull null
            val end = o["end_seconds"]?.jsonPrimitive?.double ?: return@mapNotNull null
            val label = o["sponsor"]?.jsonPrimitive?.content.orEmpty()
            val s = start.coerceIn(0.0, episodeEndSec)
            val e = end.coerceIn(0.0, episodeEndSec + 5)
            if (e - s < 5) null else AdSegment((s * 1000).toLong(), (e * 1000).toLong(), label)
        }.sortedBy { it.startMs }
        // Merge back-to-back ads so they're skipped in one jump.
        val merged = mutableListOf<AdSegment>()
        for (seg in raw) {
            val last = merged.lastOrNull()
            if (last != null && seg.startMs <= last.endMs + 3_000) {
                merged[merged.lastIndex] = last.copy(
                    endMs = maxOf(last.endMs, seg.endMs),
                    label = listOf(last.label, seg.label).filter { it.isNotBlank() }.distinct().joinToString(", "),
                )
            } else merged += seg
        }
        return merged
    }

    private fun schema(): JsonOutputFormat.Schema {
        val ad = mapOf(
            "type" to "object",
            "properties" to mapOf(
                "start_seconds" to mapOf("type" to "number"),
                "end_seconds" to mapOf("type" to "number"),
                "sponsor" to mapOf("type" to "string"),
            ),
            "required" to listOf("start_seconds", "end_seconds", "sponsor"),
            "additionalProperties" to false,
        )
        return JsonOutputFormat.Schema.builder()
            .putAdditionalProperty("type", JsonValue.from("object"))
            .putAdditionalProperty("properties", JsonValue.from(mapOf("ads" to mapOf("type" to "array", "items" to ad))))
            .putAdditionalProperty("required", JsonValue.from(listOf("ads")))
            .putAdditionalProperty("additionalProperties", JsonValue.from(false))
            .build()
    }

    private companion object {
        val SYSTEM_PROMPT = """
            You find the advertising in podcast episodes so a player can skip it.

            Count as an ad: pre-roll, mid-roll and post-roll ad breaks; inserted ads read by someone other than the hosts; host-read sponsor segments ("this episode is brought to you by…", promo codes, "go to example.com slash…"); promos for other podcasts or shows; and pitches for the show's own paid membership, merch or tour.
            Not an ad: free shout-outs for listeners' small businesses, where the hosts read out messages listeners sent in about a business of their own or of someone they know. These are part of the show, even when they describe a product or give a website, so never include them. Paid sponsors read by the hosts are still ads.
            Also not an ad: the episode's actual content, including the hosts briefly thanking listeners or mentioning a sponsor in passing (under about 10 seconds), and the normal intro or outro of the show.

            For each ad, start_seconds is the time of the first line of the ad, and end_seconds is the time of the first line after it ends (where the show resumes). Use the timestamps given in the transcript. Join back-to-back ads into one. sponsor names the advertiser(s), or "Ad break" when unclear.
            If there are no ads, return an empty list.
        """.trimIndent()
    }
}
