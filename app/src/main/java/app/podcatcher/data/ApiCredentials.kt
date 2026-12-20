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

    private companion object {
        const val KEY = "key"
        const val SECRET = "secret"
    }
}
