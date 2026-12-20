package app.podcatcher.data

import app.podcatcher.ads.AdProvider
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** User preferences stored on the device. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)

    private val _queueEnabled = MutableStateFlow(prefs.getBoolean(KEY_QUEUE, false))
    /** Shows the Activity tab (queue and history) and queue buttons on episodes. */
    val queueEnabled: StateFlow<Boolean> = _queueEnabled.asStateFlow()

    fun setQueueEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_QUEUE, enabled).apply()
        _queueEnabled.value = enabled
    }

    private val _adSkipEnabled = MutableStateFlow(prefs.getBoolean(KEY_AD_SKIP, true))
    /** Finds ads in downloaded episodes and skips them during playback. */
    val adSkipEnabled: StateFlow<Boolean> = _adSkipEnabled.asStateFlow()

    fun setAdSkipEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AD_SKIP, enabled).apply()
        _adSkipEnabled.value = enabled
    }

    private val _adWifiOnly = MutableStateFlow(prefs.getBoolean(KEY_AD_WIFI, true))
    /** Only upload episodes for ad scanning on Wi-Fi. */
    val adWifiOnly: StateFlow<Boolean> = _adWifiOnly.asStateFlow()

    fun setAdWifiOnly(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AD_WIFI, enabled).apply()
        _adWifiOnly.value = enabled
    }

    private val _adProvider = MutableStateFlow(
        runCatching { AdProvider.valueOf(prefs.getString(KEY_AD_PROVIDER, null)!!) }.getOrDefault(AdProvider.GROQ_DEEPSEEK)
    )
    /** Which service checks episodes that have no usable transcript in their feed. */
    val adProvider: StateFlow<AdProvider> = _adProvider.asStateFlow()

    fun setAdProvider(provider: AdProvider) {
        prefs.edit().putString(KEY_AD_PROVIDER, provider.name).apply()
        _adProvider.value = provider
    }

    private companion object {
        const val KEY_QUEUE = "queue_enabled"
        const val KEY_AD_PROVIDER = "ad_provider"
        const val KEY_AD_SKIP = "ad_skip_enabled"
        const val KEY_AD_WIFI = "ad_wifi_only"
    }
}
