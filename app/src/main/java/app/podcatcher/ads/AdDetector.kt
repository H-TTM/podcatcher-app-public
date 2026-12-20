package app.podcatcher.ads

import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import app.podcatcher.data.db.EpisodeEntity
import app.podcatcher.ui.stripHtml
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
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

private const val CLAUDE_MODEL = "claude-haiku-5-5"

class AdDetectionException(message: String) : Exception(message)

/**
 * Finds ads in a downloaded episode: the audio is transcribed by Deepgram (with timestamps), then
 * Claude reads the transcript and returns the ad segments.
 */
@OptIn(UnstableApi::class)
class AdDetector(private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }
    private val longHttp = http.newBuilder()
        .writeTimeout(15, TimeUnit.MINUTES)
        .readTimeout(15, TimeUnit.MINUTES)
        .callTimeout(20, TimeUnit.MINUTES)
        .build()

    private data class Line(val startSec: Double, val endSec: Double, val text: String)

    suspend fun detect(episode: EpisodeEntity, cache: Cache, deepgramKey: String, anthropicKey: String): List<AdSegment> =
        withContext(Dispatchers.IO) {
            val lines = transcribe(episode, cache, deepgramKey)
            if (lines.isEmpty()) return@withContext emptyList()
            findAds(episode, lines, anthropicKey)
        }

    /** Uploads the downloaded file itself (not the feed URL), so the ads analysed are the ones you'll hear. */
    private fun transcribe(episode: EpisodeEntity, cache: Cache, key: String): List<Line> {
        // -1 when the podcast host never said how big the file is; OkHttp then streams it chunked.
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(episode.audioUrl)).coerceAtLeast(-1L)

        val body = object : RequestBody() {
            override fun contentType() = "audio/mpeg".toMediaType()
            override fun contentLength() = length
            override fun writeTo(sink: BufferedSink) {
                val source = CacheDataSource(cache, null) // cache only: never re-downloads
                try {
                    source.open(DataSpec(episode.audioUrl.toUri()))
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = source.read(buffer, 0, buffer.size)
                        if (read < 0) break
                        sink.write(buffer, 0, read)
                    }
                } finally {
                    source.close()
                }
            }
        }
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

    private fun findAds(episode: EpisodeEntity, lines: List<Line>, key: String): List<AdSegment> {
        val transcript = lines.joinToString("\n") { "[%.1f] %s".format(it.startSec, it.text) }
        val notes = episode.description.orEmpty().stripHtml().take(4000)

        val client = AnthropicOkHttpClient.builder()
            .apiKey(key)
            .timeout(Duration.ofMinutes(5))
            .build()
        try {
            val params = MessageCreateParams.builder()
                .model(CLAUDE_MODEL)
                .maxTokens(16000L)
                .system(SYSTEM_PROMPT)
                .outputConfig(
                    OutputConfig.builder()
                        .effort(OutputConfig.Effort.MEDIUM)
                        .format(JsonOutputFormat.builder().schema(schema()).build())
                        .build()
                )
                .addUserMessage(
                    buildString {
                        append("Podcast: ").append(episode.podcastTitle).append('\n')
                        append("Episode: ").append(episode.title).append('\n')
                        if (notes.isNotBlank()) append("Show notes (often name the sponsors):\n").append(notes).append('\n')
                        append("\nTranscript, each line starting with its time in seconds:\n<transcript>\n")
                        append(transcript)
                        append("\n</transcript>")
                    }
                )
                .build()
            val message = client.messages().create(params)
            if (message.stopReason().orElse(null) == StopReason.REFUSAL) throw AdDetectionException("Claude declined this episode")
            val text = message.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("")
            return parseSegments(text, lines.last().endSec)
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
            Not an ad: the episode's actual content, including the hosts briefly thanking listeners or mentioning a sponsor in passing (under about 10 seconds), and the normal intro or outro of the show.

            For each ad, start_seconds is the time of the first line of the ad, and end_seconds is the time of the first line after it ends (where the show resumes). Use the timestamps given in the transcript. Join back-to-back ads into one. sponsor names the advertiser(s), or "Ad break" when unclear.
            If there are no ads, return an empty list.
        """.trimIndent()
    }
}
