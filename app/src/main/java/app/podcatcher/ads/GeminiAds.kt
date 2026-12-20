package app.podcatcher.ads

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import app.podcatcher.data.db.EpisodeEntity
import app.podcatcher.ui.stripHtml
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

private const val GEMINI_MODEL = "gemini-helium"
private const val API = "https://generativelanguage.googleapis.com"

/**
 * Gemini Helium listens to the downloaded file itself and returns the ad segments in one request,
 * so no separate transcription step is needed. The file is uploaded to the Gemini Files API, used
 * once and then deleted.
 */
@OptIn(UnstableApi::class)
class GeminiAds(private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonType = "application/json".toMediaType()

    data class Answer(val text: String, val usage: Usage)

    suspend fun findAds(episode: EpisodeEntity, cache: Cache, key: String, systemPrompt: String): Answer {
        val length = CachedAudio.length(cache, episode.audioUrl)
        if (length <= 0) throw AdDetectionException("Episode isn't fully downloaded")
        val mime = CachedAudio.mimeType(episode.audioUrl)
        val file = upload(episode, cache, key, length, mime)
        try {
            val uri = waitUntilActive(file, key)
            return generate(episode, uri, mime, key, systemPrompt)
        } finally {
            runCatching {
                http.newCall(Request.Builder().url("$API/v1beta/$file").header("x-goog-api-key", key).delete().build())
                    .execute().close()
            }
        }
    }

    /** Resumable upload in one go; returns the file's name, e.g. "files/abc123". */
    private fun upload(episode: EpisodeEntity, cache: Cache, key: String, length: Long, mime: String): String {
        val start = Request.Builder()
            .url("$API/upload/v1beta/files")
            .header("x-goog-api-key", key)
            .header("X-Goog-Upload-Protocol", "resumable")
            .header("X-Goog-Upload-Command", "start")
            .header("X-Goog-Upload-Header-Content-Length", length.toString())
            .header("X-Goog-Upload-Header-Content-Type", mime)
            .post("""{"file":{"display_name":"podcast episode"}}""".toRequestBody(jsonType))
            .build()
        val uploadUrl = http.newCall(start).execute().use { r ->
            check(r, "starting the upload")
            r.header("X-Goog-Upload-URL") ?: throw IOException("Gemini didn't return an upload address")
        }
        val send = Request.Builder()
            .url(uploadUrl)
            .header("X-Goog-Upload-Offset", "0")
            .header("X-Goog-Upload-Command", "upload, finalize")
            .post(CachedAudio.requestBody(cache, episode.audioUrl, length, mime))
            .build()
        http.newCall(send).execute().use { r ->
            val body = r.body?.string().orEmpty()
            check(r, "uploading the episode", body)
            return json.parseToJsonElement(body).jsonObject["file"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
                ?: throw IOException("Gemini upload gave no file name")
        }
    }

    private suspend fun waitUntilActive(file: String, key: String): String {
        repeat(90) {
            val info = http.newCall(Request.Builder().url("$API/v1beta/$file").header("x-goog-api-key", key).build())
                .execute().use { r ->
                    val body = r.body?.string().orEmpty()
                    check(r, "processing the upload", body)
                    json.parseToJsonElement(body).jsonObject
                }
            when (info["state"]?.jsonPrimitive?.contentOrNull) {
                "ACTIVE" -> return info["uri"]?.jsonPrimitive?.contentOrNull ?: throw IOException("Gemini file has no URI")
                "FAILED" -> throw AdDetectionException("Gemini couldn't read this audio file")
            }
            delay(2_000)
        }
        throw IOException("Gemini took too long to process the upload")
    }

    private fun generate(episode: EpisodeEntity, uri: String, mime: String, key: String, systemPrompt: String): Answer {
        val notes = episode.description.orEmpty().stripHtml().take(4000)
        val prompt = buildString {
            append("Podcast: ").append(episode.podcastTitle).append('\n')
            append("Episode: ").append(episode.title).append('\n')
            if (notes.isNotBlank()) append("Show notes (often name the sponsors):\n").append(notes).append('\n')
            append("\nListen to the attached episode and list its ads. Times are seconds from the start of the audio.")
        }
        fun body(withThinkingLevel: Boolean) = buildJsonObject {
            putJsonObject("systemInstruction") { putJsonArray("parts") { add(buildJsonObject { put("text", systemPrompt) }) } }
            putJsonArray("contents") {
                add(buildJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        add(buildJsonObject { putJsonObject("fileData") { put("mimeType", mime); put("fileUri", uri) } })
                        add(buildJsonObject { put("text", prompt) })
                    }
                })
            }
            putJsonObject("generationConfig") {
                put("responseMimeType", "application/json")
                put("responseSchema", responseSchema())
                // Low thinking keeps the cost down; ad-spotting doesn't need deep reasoning.
                if (withThinkingLevel) putJsonObject("thinkingConfig") { put("thinkingLevel", "low") }
            }
        }.toString()

        fun call(withThinkingLevel: Boolean): Pair<Int, String> = http.newCall(
            Request.Builder()
                .url("$API/v1beta/models/$GEMINI_MODEL:generateContent")
                .header("x-goog-api-key", key)
                .post(body(withThinkingLevel).toRequestBody(jsonType))
                .build()
        ).execute().use { it.code to it.body?.string().orEmpty() }

        var (code, text) = call(withThinkingLevel = true)
        if (code == 400 && text.contains("thinking", ignoreCase = true)) {
            val retry = call(withThinkingLevel = false) // in case the thinking setting isn't accepted
            code = retry.first; text = retry.second
        }
        if (code == 401 || code == 403 || (code == 400 && text.contains("API key", ignoreCase = true))) {
            throw AdDetectionException("Gemini key was rejected")
        }
        if (code == 429) throw IOException("Gemini rate limit or quota reached")
        if (code !in 200..299) throw IOException("Gemini error $code")

        val root = json.parseToJsonElement(text).jsonObject
        val candidate = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
        val answer = candidate?.get("content")?.jsonObject?.get("parts")?.jsonArray
            ?.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
            ?.joinToString("").orEmpty()
        if (answer.isBlank()) {
            val reason = candidate?.get("finishReason")?.jsonPrimitive?.contentOrNull ?: "no answer"
            throw AdDetectionException("Gemini gave no result ($reason)")
        }
        val meta = root["usageMetadata"]?.jsonObject
        fun n(name: String) = meta?.get(name)?.jsonPrimitive?.longOrNull ?: 0
        val input = n("promptTokenCount")
        val output = n("candidatesTokenCount") + n("thoughtsTokenCount")
        val cost = input * Prices.GEMINI_INPUT_PER_M / 1e6 + output * Prices.GEMINI_OUTPUT_PER_M / 1e6
        return Answer(answer, Usage(inputTokens = input, outputTokens = output, costUsd = cost))
    }

    private fun responseSchema() = buildJsonObject {
        put("type", "OBJECT")
        putJsonObject("properties") {
            putJsonObject("ads") {
                put("type", "ARRAY")
                putJsonObject("items") {
                    put("type", "OBJECT")
                    putJsonObject("properties") {
                        putJsonObject("start_seconds") { put("type", "NUMBER") }
                        putJsonObject("end_seconds") { put("type", "NUMBER") }
                        putJsonObject("sponsor") { put("type", "STRING") }
                    }
                    put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("start_seconds")); add(kotlinx.serialization.json.JsonPrimitive("end_seconds")); add(kotlinx.serialization.json.JsonPrimitive("sponsor")) })
                }
            }
        }
        put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("ads")) })
    }

    private fun check(r: okhttp3.Response, step: String, body: String? = null) {
        if (r.isSuccessful) return
        val text = body ?: runCatching { r.body?.string() }.getOrNull().orEmpty()
        if (r.code == 401 || r.code == 403 || text.contains("API key not valid")) throw AdDetectionException("Gemini key was rejected")
        throw IOException("Gemini error ${r.code} while $step")
    }
}
