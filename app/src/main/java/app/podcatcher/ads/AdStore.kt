package app.podcatcher.ads

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

@Serializable
data class AdSegment(val startMs: Long, val endMs: Long, val label: String = "")

enum class AdScanStatus { WAITING, ANALYSING, DONE, FAILED }

/** Where the transcript came from: the podcast's own feed (free) or Deepgram. */
enum class AdSource { FEED_TRANSCRIPT, DEEPGRAM, GROQ, GEMINI /* no longer offered; kept so old results still load */ }

/** Which service handles episodes without a usable feed transcript. */
enum class AdProvider(val label: String, val body: String, val usesGroq: Boolean, val reader: AdReader, val hourCost: String) {
    GROQ_DEEPSEEK("Groq + DeepSeek", "Groq transcribes with the open Whisper model, DeepSeek finds the ads.", true, AdReader.DEEPSEEK, "3–4p"),
    GROQ_CLAUDE("Groq + Claude Haiku", "Groq transcribes with the open Whisper model, Claude finds the ads.", true, AdReader.CLAUDE, "3–4p"),
    GROQ_OPENAI("Groq + OpenAI", "Groq transcribes with the open Whisper model, OpenAI's GPT-6 Luna finds the ads.", true, AdReader.OPENAI, "3–4p"),
    /** Dormant: never tried on real episodes, so it isn't offered. Its code is kept; see BACKLOG.md. */
    DEEPGRAM_CLAUDE("Deepgram + Claude Haiku", "Deepgram transcribes, Claude finds the ads.", false, AdReader.CLAUDE, "25–45p");

    companion object {
        /** The choices shown in Settings. */
        val offered = entries - DEEPGRAM_CLAUDE
    }
}

/** The model that finds the ads in the transcript. [service] is whose API key it needs. */
enum class AdReader(val service: String, val label: String, val model: String) {
    DEEPSEEK("DeepSeek", "DeepSeek", "deepseek-flash"),
    CLAUDE("Anthropic", "Claude Haiku", "claude-haiku-5-5"),
    OPENAI("OpenAI", "OpenAI", "gpt-6-luna"),
}

/** Where a running check is: step [step] of [steps], with a fraction when it can be measured. */
data class ScanProgress(val step: Int, val steps: Int, val label: String, val fraction: Float? = null) {
    /** Rough share of the whole check that's done, for a progress bar. */
    val overall: Float get() = ((step - 1) + (fraction ?: 0f)) / steps
}

typealias OnProgress = (ScanProgress) -> Unit

/** How long each step of a check took, to see where the wait goes. */
@Serializable
data class ScanTimes(
    val waitMs: Long = 0,        // from asking (or the download finishing) to the check starting
    val shrinkMs: Long = 0,      // making the small copy for upload
    val uploadBytes: Long = 0,
    val aheadBytes: Long = 0,    // already sent and transcribed while the episode downloaded
    val transcribeMs: Long = 0,  // upload + transcription
    val readMs: Long = 0,        // the AI reading the transcript
    /** From the download finishing to ad-free listening: the early check of the start can make this 0. */
    val listenMs: Long? = null,
    val totalMs: Long = 0,
)

@Serializable
data class AdScan(
    val status: AdScanStatus,
    val segments: List<AdSegment> = emptyList(),
    val error: String? = null,
    val source: AdSource? = null,
    val usage: Usage? = null,
    val times: ScanTimes? = null,
    /** Which AI found the ads (null for checks made before this was recorded). */
    val reader: AdReader? = null,
    /** Set while only the start has been checked (seconds covered); its ads are already skipped. */
    @kotlinx.serialization.Transient val partialUpToSec: Double? = null,
    /** Live progress while a check runs; never saved. */
    @kotlinx.serialization.Transient val progress: ScanProgress? = null,
    /** While waiting: the check only runs on Wi-Fi. */
    @kotlinx.serialization.Transient val needsWifi: Boolean = false,
    /** While waiting after a failed attempt: roughly when it tries again ([error] says what went wrong). */
    @kotlinx.serialization.Transient val retryAtMs: Long? = null,
) {
    val totalMs: Long get() = segments.sumOf { it.endMs - it.startMs }
}

@Serializable
private data class StoredScan(val id: String, val scan: AdScan)

/** Ad scan results per episode id, kept in small JSON files in app storage. */
class AdStore(context: Context) {
    private val dir = File(context.filesDir, "ads").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true }
    private val _scans = MutableStateFlow(load())
    val scans: StateFlow<Map<String, AdScan>> = _scans.asStateFlow()

    fun get(id: String): AdScan? = _scans.value[id]

    fun set(id: String, scan: AdScan) {
        _scans.update { it + (id to scan) }
        if (scan.status == AdScanStatus.DONE || scan.status == AdScanStatus.FAILED) {
            runCatching { file(id).writeText(json.encodeToString(StoredScan.serializer(), StoredScan(id, scan))) }
        }
    }

    fun remove(id: String) {
        _scans.update { it - id }
        file(id).delete()
    }

    private fun load(): Map<String, AdScan> = dir.listFiles().orEmpty().mapNotNull { f ->
        runCatching { json.decodeFromString(StoredScan.serializer(), f.readText()) }.getOrNull()
    }.associate { it.id to it.scan }

    private fun file(id: String): File {
        val hash = MessageDigest.getInstance("SHA-1").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, "$hash.json")
    }
}
