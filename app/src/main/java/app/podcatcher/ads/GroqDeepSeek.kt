package app.podcatcher.ads

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import app.podcatcher.data.db.EpisodeEntity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.buffer
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicLong
import java.io.IOException

private const val GROQ_MODEL = "whisper-large-v3-turbo"

/** Largest file sent in one go: under Groq's free-tier limit of about 25 MB. */
private const val WHOLE_LIMIT = 24L * 1024 * 1024
/** Size of each piece of a larger MP3, and how many go up at once. */
private const val PIECE = 12L * 1024 * 1024
private const val PARALLEL = 4

/** Groq runs the open Whisper model: it transcribes the downloaded file with timestamps. */
@OptIn(UnstableApi::class)
class GroqTranscriber(private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }

    data class Transcription(val lines: List<TranscriptLine>, val minutes: Double, val shrinkMs: Long, val uploadBytes: Long)

    /**
     * Sends the downloaded file as it is: whole when it's small, otherwise (MP3) in pieces uploaded
     * side by side. Shrinking it on the phone first turned out much slower than uploading the
     * original, so a small copy is made only for a large non-MP3 file that can't be cut up.
     */
    suspend fun transcribe(
        context: Context, episode: EpisodeEntity, cache: Cache, key: String, audioSec: Double?, progress: OnProgress,
    ): Transcription {
        val length = CachedAudio.length(cache, episode.audioUrl)
        if (length <= 0) throw AdDetectionException("Episode isn't fully downloaded")
        val minutes = (audioSec ?: 0.0) / 60
        val mime = CachedAudio.mimeType(episode.audioUrl)
        val canCut = mime == "audio/mpeg" && audioSec != null
        if (length <= WHOLE_LIMIT) {
            try {
                return Transcription(send(episode, cache, key, 0, length, 0.0, Upload(length, progress)), minutes, 0, length)
            } catch (_: TooLarge) {
                // A plan with a smaller limit than expected: cut it up below, or shrink it.
            }
        }
        if (canCut) {
            return Transcription(inPieces(episode, cache, key, audioSec!!, length, cut(0, length, PIECE), progress), minutes, 0, length)
        }
        // Not MP3 and too big to send whole: make a small mono copy on the phone (slow, but it fits).
        val started = System.currentTimeMillis()
        progress(ScanProgress(1, 4, "Shrinking audio", 0f))
        val small = runCatching {
            SmallAudio.make(context, cache, episode.audioUrl) { f -> progress(ScanProgress(1, 4, "Shrinking audio", f)) }
        }.getOrNull() ?: throw AdDetectionException("Episode is too big for your Groq plan")
        val shrinkMs = System.currentTimeMillis() - started
        try {
            val body = Counting(small.asRequestBody("audio/mp4".toMediaType()), Upload(small.length(), progress))
            return Transcription(post(body, "episode.m4a", key, 0.0), minutes, shrinkMs, small.length())
        } catch (_: TooLarge) {
            throw AdDetectionException("Episode is too big for your Groq plan")
        } finally {
            small.delete()
        }
    }

    /**
     * MP3 can be cut at any byte (each frame stands alone), so the file goes up in pieces, several
     * at once, and each piece's timings are shifted by where it starts.
     */
    private suspend fun inPieces(
        episode: EpisodeEntity, cache: Cache, key: String, audioSec: Double, length: Long, ranges: List<Pair<Long, Long>>, progress: OnProgress,
    ): List<TranscriptLine> = coroutineScope {
        val upload = Upload(ranges.sumOf { it.second }, progress)
        val gate = Semaphore(PARALLEL)
        ranges.map { (position, size) ->
            async(Dispatchers.IO) {
                gate.withPermit {
                    val offsetSec = audioSec * position / length // exact for constant bitrate, close otherwise
                    send(episode, cache, key, position, size, offsetSec, upload)
                }
            }
        }.awaitAll().flatten().sortedBy { it.startSec }
    }

    /** One piece of an MP3 that may still be downloading; its lines are timed from the piece's own start. */
    fun transcribePart(episode: EpisodeEntity, cache: Cache, key: String, position: Long, size: Long): List<TranscriptLine> =
        send(episode, cache, key, position, size, 0.0, Upload(size) {})

    /** Just the [ranges] (position to size) of a downloaded MP3 that weren't transcribed while it downloaded. */
    suspend fun transcribeRanges(
        episode: EpisodeEntity, cache: Cache, key: String, audioSec: Double, length: Long, ranges: List<Pair<Long, Long>>, progress: OnProgress,
    ): List<TranscriptLine> = if (ranges.isEmpty()) emptyList() else inPieces(episode, cache, key, audioSec, length, ranges, progress)

    companion object {
        /** Pieces (position to size) covering [from] until [to]. */
        fun cut(from: Long, to: Long, piece: Long = PIECE): List<Pair<Long, Long>> =
            generateSequence(from) { it + piece }.takeWhile { it < to }.map { it to minOf(piece, to - it) }.toList()

        /** What's left of a file of [length] once [parts] are done, in pieces. */
        fun missing(parts: List<SentPart>, length: Long): List<Pair<Long, Long>> {
            val gaps = mutableListOf<Pair<Long, Long>>()
            var at = 0L
            parts.sortedBy { it.position }.forEach { p ->
                if (p.position > at) gaps += cut(at, p.position)
                at = maxOf(at, p.position + p.size)
            }
            return gaps + cut(at, length)
        }
    }

    private class TooLarge : Exception()

    /** Upload progress across every piece of one file; "Transcribing" once all of it has gone. */
    private class Upload(private val total: Long, private val progress: OnProgress) {
        private val sent = AtomicLong()
        @Volatile private var lastPct = -1

        fun add(bytes: Long) {
            val done = sent.addAndGet(bytes)
            val pct = (done * 100 / total.coerceAtLeast(1)).toInt().coerceAtMost(100)
            if (pct != lastPct) {
                lastPct = pct
                progress(if (done >= total) ScanProgress(3, 4, "Transcribing") else ScanProgress(2, 4, "Uploading", pct / 100f))
            }
        }
    }

    private class Counting(private val body: RequestBody, private val upload: Upload) : RequestBody() {
        override fun contentType() = body.contentType()
        override fun contentLength() = body.contentLength()
        override fun writeTo(sink: okio.BufferedSink) {
            val counting = object : okio.ForwardingSink(sink) {
                override fun write(source: okio.Buffer, byteCount: Long) {
                    super.write(source, byteCount)
                    upload.add(byteCount)
                }
            }
            val buffered = counting.buffer()
            body.writeTo(buffered)
            buffered.flush()
        }
    }

    private fun send(
        episode: EpisodeEntity, cache: Cache, key: String, position: Long, size: Long, offsetSec: Double, upload: Upload,
    ): List<TranscriptLine> {
        val mime = CachedAudio.mimeType(episode.audioUrl)
        val ext = when (mime) { "audio/mp4" -> "m4a"; "audio/ogg" -> "ogg"; "audio/wav" -> "wav"; else -> "mp3" }
        return post(Counting(CachedAudio.requestBody(cache, episode.audioUrl, size, mime, position), upload), "episode.$ext", key, offsetSec)
    }

    private fun post(file: RequestBody, fileName: String, key: String, offsetSec: Double): List<TranscriptLine> {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", GROQ_MODEL)
            .addFormDataPart("response_format", "verbose_json")
            .addFormDataPart("timestamp_granularities[]", "segment")
            .addFormDataPart("file", fileName, file)
            .build()
        val request = Request.Builder()
            .url("https://api.groq.com/openai/v1/audio/transcriptions")
            .header("Authorization", "Bearer $key")
            .post(body)
            .build()
        http.newCall(request).execute().use { r ->
            val text = r.body?.string().orEmpty()
            when {
                r.code == 413 || (r.code == 400 && text.contains("too large", ignoreCase = true)) -> throw TooLarge()
                r.code == 401 || r.code == 403 -> throw AdDetectionException("Groq key was rejected")
                r.code == 429 -> throw IOException("Groq rate limit reached")
                !r.isSuccessful -> throw IOException("Groq error ${r.code}")
            }
            val segments = json.parseToJsonElement(text).jsonObject["segments"]?.jsonArray.orEmpty()
            return segments.mapNotNull { s ->
                val o = s.jsonObject
                val t = o["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val start = o["start"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                val end = o["end"]?.jsonPrimitive?.doubleOrNull ?: start
                if (t.isEmpty()) null else TranscriptLine(start + offsetSec, end + offsetSec, t)
            }
        }
    }
}

/**
 * Reads the transcript and returns the ads as JSON, with a model behind an OpenAI-style chat API:
 * DeepSeek (open-weight model, DeepSeek's own API) or OpenAI itself.
 */
class ChatReader private constructor(
    private val http: OkHttpClient,
    private val name: String,
    private val url: String,
    private val topUpAt: String,
    private val inputPerM: Double,
    private val outputPerM: Double,
    private val request: (system: String, user: String) -> JsonObject,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun findAds(systemPrompt: String, userPrompt: String, key: String): Pair<String, Usage> {
        val call = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $key")
            .post(request(systemPrompt, userPrompt).toString().toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(call).execute().use { r ->
            val text = r.body?.string().orEmpty()
            when {
                r.code == 401 -> throw AdDetectionException("$name key was rejected")
                // OpenAI reports an empty balance as 429 insufficient_quota, DeepSeek as 402.
                r.code == 402 || (r.code == 429 && "insufficient_quota" in text) ->
                    throw AdDetectionException("$name balance is empty. Top up at $topUpAt")
                r.code == 429 || r.code == 503 -> throw IOException("$name is busy")
                !r.isSuccessful -> throw IOException("$name error ${r.code}")
            }
            val root = json.parseToJsonElement(text).jsonObject
            val choice = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            val message = choice?.get("message")?.jsonObject
            if (!message?.get("refusal")?.jsonPrimitive?.contentOrNull.isNullOrBlank()) throw AdDetectionException("$name declined this episode")
            val content = message?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty()
            if (choice?.get("finish_reason")?.jsonPrimitive?.contentOrNull == "length") throw IOException("$name's answer was cut off")
            if (content.isBlank()) throw IOException("$name returned an empty answer") // retried by the worker
            val usage = root["usage"] as? JsonObject
            val input = usage?.get("prompt_tokens")?.jsonPrimitive?.longOrNull ?: 0
            val output = usage?.get("completion_tokens")?.jsonPrimitive?.longOrNull ?: 0
            return content to Usage(inputTokens = input, outputTokens = output, costUsd = input * inputPerM / 1e6 + output * outputPerM / 1e6)
        }
    }

    companion object {
        fun deepSeek(http: OkHttpClient) = ChatReader(
            http, "DeepSeek", "https://api.deepseek.com/chat/completions", "platform.deepseek.com",
            Prices.DEEPSEEK_INPUT_PER_M, Prices.DEEPSEEK_OUTPUT_PER_M,
        ) { system, user ->
            buildJsonObject {
                put("model", AdReader.DEEPSEEK.model)
                // JSON mode needs the word "json" and an example of the shape in the prompt.
                put("messages", messages(system + "\n\n" + JSON_INSTRUCTIONS, user))
                putJsonObject("response_format") { put("type", "json_object") }
                put("max_tokens", 16000) // includes the model's thinking
                put("stream", false)
            }
        }

        fun openAi(http: OkHttpClient) = ChatReader(
            http, "OpenAI", "https://api.openai.com/v1/chat/completions", "platform.openai.com",
            Prices.OPENAI_INPUT_PER_M, Prices.OPENAI_OUTPUT_PER_M,
        ) { system, user ->
            buildJsonObject {
                put("model", AdReader.OPENAI.model)
                put("messages", messages(system, user))
                putJsonObject("response_format") {
                    put("type", "json_schema")
                    putJsonObject("json_schema") {
                        put("name", "ads")
                        put("strict", true)
                        put("schema", Json.parseToJsonElement(ADS_SCHEMA))
                    }
                }
                put("max_completion_tokens", 16000) // includes the model's thinking
                put("store", false)
            }
        }

        private fun messages(system: String, user: String) = buildJsonArray {
            add(buildJsonObject { put("role", "system"); put("content", system) })
            add(buildJsonObject { put("role", "user"); put("content", user) })
        }

        private const val JSON_INSTRUCTIONS = """Reply with json only, in exactly this shape:
{"ads": [{"start_seconds": 312.4, "end_seconds": 401.0, "sponsor": "Example Brand"}]}
Use {"ads": []} when there are no ads."""

        private const val ADS_SCHEMA = """{"type": "object", "additionalProperties": false, "required": ["ads"], "properties": {"ads":
{"type": "array", "items": {"type": "object", "additionalProperties": false, "required": ["start_seconds", "end_seconds", "sponsor"],
"properties": {"start_seconds": {"type": "number"}, "end_seconds": {"type": "number"}, "sponsor": {"type": "string"}}}}}}"""
    }
}
