package app.podcatcher.ads

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Published list prices in US dollars, used to estimate what each check cost. Check your own
 * billing pages for the real figures; these don't change what you're charged.
 */
object Prices {
    const val GROQ_PER_MINUTE = 0.04 / 60  // whisper-large-v3-turbo, about $0.04 an hour of audio
    const val DEEPSEEK_INPUT_PER_M = 0.30  // deepseek-flash, peak-hour rate (off-peak is half)
    const val DEEPSEEK_OUTPUT_PER_M = 1.20
    const val HAIKU_INPUT_PER_M = 0.10     // claude-haiku-5-5 (prompts up to 100K tokens)
    const val HAIKU_OUTPUT_PER_M = 0.50
    const val HAIKU_LONG_PROMPT = 100_000L // above this many input tokens, both rates are five times higher
    const val OPENAI_INPUT_PER_M = 0.10    // gpt-6-luna
    const val OPENAI_OUTPUT_PER_M = 0.50
    const val DEEPGRAM_PER_MINUTE = 0.0043 // rough estimate; check deepgram.com/pricing
}

@Serializable
data class Usage(
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val audioMinutes: Double = 0.0,
    val costUsd: Double = 0.0,
) {
    operator fun plus(o: Usage) = Usage(
        inputTokens + o.inputTokens, outputTokens + o.outputTokens, audioMinutes + o.audioMinutes, costUsd + o.costUsd,
    )
}

data class UsageTotals(val episodes: Int, val usage: Usage)

/** One paid ad check, kept for good so the Costs tab can show spend over time. */
@Serializable
data class CostEntry(
    val at: Long,
    val episodeId: String,
    val episodeTitle: String,
    val podcastTitle: String,
    val source: String,
    val usage: Usage,
    /** How many checks this entry stands for: 1, except eval re-runs (0) and the carried-over total from older versions. */
    val checks: Int = 1,
    /** Length of the ads this check found. */
    val adMs: Long = 0,
    /** How long the check took, step by step (null for older entries and transcript-only fetches). */
    val times: ScanTimes? = null,
)

/**
 * A permanent log of what ad checks have cost, kept on the device as one JSON line per check.
 * Nothing in the app clears it: turning ad skipping off and on only hides the Costs tab.
 */
class UsageTracker(context: Context) {
    private val file = File(context.filesDir, "ad_costs.jsonl")
    private val json = Json { ignoreUnknownKeys = true }
    private val _entries = MutableStateFlow(load(context))
    val entries: StateFlow<List<CostEntry>> = _entries.asStateFlow()
    private val _totals = MutableStateFlow(totalsOf(_entries.value))
    val totals: StateFlow<UsageTotals> = _totals.asStateFlow()

    @Synchronized
    fun add(entry: CostEntry) {
        file.appendText(json.encodeToString(CostEntry.serializer(), entry) + "\n")
        _entries.value = _entries.value + entry
        _totals.value = totalsOf(_entries.value)
    }

    /**
     * Fills in ad lengths for entries saved before they were recorded, from the saved check results.
     * The carried-over total gets the ads of checked episodes that have no entry of their own.
     */
    @Synchronized
    fun fillAdLengths(scans: Map<String, AdScan>) {
        val list = _entries.value
        // The saved result is the latest check of each episode, so only that entry gets its timings.
        val latestAt = list.filter { it.episodeId.isNotEmpty() }.groupBy { it.episodeId }.mapValues { (_, l) -> l.maxOf { it.at } }
        if (list.none { it.adMs == 0L || (it.times == null && latestAt[it.episodeId] == it.at) }) return
        val logged = list.map { it.episodeId }.toSet()
        val unlogged = scans.filter { (id, s) -> id !in logged && s.status == AdScanStatus.DONE }.values.sumOf { it.totalMs }
        val filled = list.map { e ->
            val scan = scans[e.episodeId]?.takeIf { it.status == AdScanStatus.DONE }
            var f = when {
                e.adMs > 0 -> e
                e.episodeId.isEmpty() -> e.copy(adMs = unlogged)
                else -> scan?.let { e.copy(adMs = it.totalMs) } ?: e
            }
            if (f.times == null && !e.source.startsWith("EVAL") && latestAt[e.episodeId] == e.at) {
                scan?.times?.takeIf { it.totalMs > 0 }?.let { f = f.copy(times = it) }
            }
            f
        }
        if (filled == list) return
        file.writeText(filled.joinToString("") { json.encodeToString(CostEntry.serializer(), it) + "\n" })
        _entries.value = filled
    }

    private fun totalsOf(list: List<CostEntry>) =
        UsageTotals(list.sumOf { it.checks }, list.fold(Usage()) { acc, e -> acc + e.usage })

    private fun load(context: Context): List<CostEntry> {
        if (!file.exists()) migrateOldTotals(context)
        if (!file.exists()) return emptyList()
        return file.readLines().mapNotNull { line ->
            if (line.isBlank()) null else runCatching { json.decodeFromString(CostEntry.serializer(), line) }.getOrNull()
        }.map { e ->
            // v2.0.19-20 saved the carried-over total without its count; recover it from the label.
            val n = Regex("^(\\d+) earlier checks$").find(e.episodeTitle)?.groupValues?.get(1)?.toIntOrNull()
            if (e.episodeId.isEmpty() && n != null && e.checks == 1) e.copy(checks = n) else e
        }
    }

    /** Earlier versions kept only a running total; carry it over as one entry so nothing is lost. */
    private fun migrateOldTotals(context: Context) {
        val prefs = context.getSharedPreferences("ad_usage", Context.MODE_PRIVATE)
        val episodes = prefs.getInt("episodes", 0)
        if (episodes > 0) {
            val usage = Usage(
                prefs.getLong("input", 0), prefs.getLong("output", 0),
                prefs.getFloat("minutes", 0f).toDouble(), prefs.getString("cost", null)?.toDoubleOrNull() ?: 0.0,
            )
            val entry = CostEntry(
                System.currentTimeMillis(), "", if (episodes == 1) "Earlier check" else "$episodes earlier checks", "", "", usage, checks = episodes,
            )
            file.writeText(json.encodeToString(CostEntry.serializer(), entry) + "\n")
        }
        prefs.edit().clear().apply()
    }
}
