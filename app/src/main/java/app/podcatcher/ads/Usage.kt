package app.podcatcher.ads

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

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

/** Running total of what ad checks have cost, kept on the device. */
class UsageTracker(context: Context) {
    private val prefs = context.getSharedPreferences("ad_usage", Context.MODE_PRIVATE)
    private val _totals = MutableStateFlow(read())
    val totals: StateFlow<UsageTotals> = _totals.asStateFlow()

    @Synchronized
    fun add(usage: Usage) {
        val t = _totals.value
        val next = UsageTotals(t.episodes + 1, t.usage + usage)
        prefs.edit()
            .putInt("episodes", next.episodes)
            .putLong("input", next.usage.inputTokens)
            .putLong("output", next.usage.outputTokens)
            .putFloat("minutes", next.usage.audioMinutes.toFloat())
            .putString("cost", next.usage.costUsd.toString())
            .apply()
        _totals.value = next
    }

    fun reset() {
        prefs.edit().clear().apply()
        _totals.value = UsageTotals(0, Usage())
    }

    private fun read() = UsageTotals(
        prefs.getInt("episodes", 0),
        Usage(
            prefs.getLong("input", 0), prefs.getLong("output", 0),
            prefs.getFloat("minutes", 0f).toDouble(), prefs.getString("cost", null)?.toDoubleOrNull() ?: 0.0,
        ),
    )
}
