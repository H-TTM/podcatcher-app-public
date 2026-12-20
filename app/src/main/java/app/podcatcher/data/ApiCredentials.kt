package app.podcatcher.data

import android.content.Context
import app.podcatcher.BuildConfig

/** Podcast Index credentials entered in the app (stored privately on the device), falling back to build-time values. */
class ApiCredentials(context: Context) {
    private val prefs = context.getSharedPreferences("api_credentials", Context.MODE_PRIVATE)

    val key: String get() = prefs.getString(KEY, null)?.ifBlank { null } ?: BuildConfig.PODCASTINDEX_API_KEY
    val secret: String get() = prefs.getString(SECRET, null)?.ifBlank { null } ?: BuildConfig.PODCASTINDEX_API_SECRET

    fun save(key: String, secret: String) =
        prefs.edit().putString(KEY, key.trim()).putString(SECRET, secret.trim()).apply()

    /** Keys for ad skipping: Deepgram transcribes, Claude finds the ads. */
    val deepgramKey: String get() = prefs.getString(DEEPGRAM, null).orEmpty()
    val anthropicKey: String get() = prefs.getString(ANTHROPIC, null).orEmpty()
    val geminiKey: String get() = prefs.getString(GEMINI, null).orEmpty()

    fun saveGeminiKey(key: String) = prefs.edit().putString(GEMINI, key.trim()).apply()

    fun saveAdKeys(deepgram: String, anthropic: String) =
        prefs.edit().putString(DEEPGRAM, deepgram.trim()).putString(ANTHROPIC, anthropic.trim()).apply()

    private companion object {
        const val KEY = "key"
        const val SECRET = "secret"
        const val DEEPGRAM = "deepgram_key"
        const val ANTHROPIC = "anthropic_key"
        const val GEMINI = "gemini_key"
    }
}
