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

    /** Keys for ad skipping: Groq or Deepgram transcribes; DeepSeek, Claude or OpenAI finds the ads. */
    val deepgramKey: String get() = prefs.getString(DEEPGRAM, null).orEmpty()
    val anthropicKey: String get() = prefs.getString(ANTHROPIC, null).orEmpty()
    val groqKey: String get() = prefs.getString(GROQ, null).orEmpty()
    val deepseekKey: String get() = prefs.getString(DEEPSEEK, null).orEmpty()
    val openaiKey: String get() = prefs.getString(OPENAI, null).orEmpty()

    fun saveGroqDeepSeekKeys(groq: String, deepseek: String) =
        prefs.edit().putString(GROQ, groq.trim()).putString(DEEPSEEK, deepseek.trim()).apply()

    fun saveOpenAiKey(openai: String) = prefs.edit().putString(OPENAI, openai.trim()).apply()

    fun saveAdKeys(deepgram: String, anthropic: String) =
        prefs.edit().putString(DEEPGRAM, deepgram.trim()).putString(ANTHROPIC, anthropic.trim()).apply()

    private companion object {
        const val KEY = "key"
        const val SECRET = "secret"
        const val DEEPGRAM = "deepgram_key"
        const val ANTHROPIC = "anthropic_key"
        const val GROQ = "groq_key"
        const val DEEPSEEK = "deepseek_key"
        const val OPENAI = "openai_key"
    }
}
