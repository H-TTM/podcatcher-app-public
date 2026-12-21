package app.podcatcher.ads

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Shows costs in pounds. Providers bill in US dollars, so every cost is stored in dollars and
 * converted for display at the latest exchange rate (refreshed at most once a day).
 */
object Gbp {
    /** Pounds per dollar. Only a fallback until the first live rate arrives. */
    var perUsd by mutableDoubleStateOf(0.75)
        private set

    fun format(usd: Double): String {
        val gbp = usd * perUsd
        return if (gbp < 1) "%.1fp".format(gbp * 100) else "£%.2f".format(gbp)
    }

    /** Always pounds and pence, for headline totals. */
    fun formatPounds(usd: Double): String = "£%.2f".format(usd * perUsd)

    fun load(context: Context) {
        prefs(context).getString(RATE, null)?.toDoubleOrNull()?.let { perUsd = it }
    }

    suspend fun refresh(context: Context, http: OkHttpClient) {
        val prefs = prefs(context)
        if (System.currentTimeMillis() - prefs.getLong(FETCHED_AT, 0) < 24 * 60 * 60 * 1000L) return
        val rate = withContext(Dispatchers.IO) {
            SOURCES.firstNotNullOfOrNull { url ->
                runCatching {
                    http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                        if (!r.isSuccessful) null
                        else Regex("\"GBP\"\\s*:\\s*([0-9.]+)").find(r.body?.string().orEmpty())?.groupValues?.get(1)?.toDoubleOrNull()
                    }
                }.getOrNull()?.takeIf { it in 0.3..2.0 }
            }
        } ?: return
        perUsd = rate
        prefs.edit().putString(RATE, rate.toString()).putLong(FETCHED_AT, System.currentTimeMillis()).apply()
    }

    // Free, keyless exchange-rate services; the second is a fallback.
    private val SOURCES = listOf(
        "https://api.frankfurter.dev/v1/latest?base=USD&symbols=GBP",
        "https://open.er-api.com/v6/latest/USD",
    )
    private const val RATE = "gbp_per_usd"
    private const val FETCHED_AT = "fetched_at"
    private fun prefs(context: Context) = context.getSharedPreferences("exchange_rate", Context.MODE_PRIVATE)
}
