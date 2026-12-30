package app.podcatcher.data

import app.podcatcher.ads.AdProvider
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Light or dark: follow the phone, or stay on one. */
enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }

/** What Home lists: your podcasts, or the newest episodes from all of them. */
enum class HomeView(val label: String) { PODCASTS("Podcasts"), EPISODES("Latest episodes") }

/** User preferences stored on the device. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)

    private val _themeMode = MutableStateFlow(
        runCatching { ThemeMode.valueOf(prefs.getString(KEY_THEME, null)!!) }.getOrDefault(ThemeMode.SYSTEM)
    )
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME, mode.name).apply()
        _themeMode.value = mode
    }

    private val _homeView = MutableStateFlow(
        runCatching { HomeView.valueOf(prefs.getString(KEY_HOME, null)!!) }.getOrDefault(HomeView.PODCASTS)
    )
    val homeView: StateFlow<HomeView> = _homeView.asStateFlow()

    fun setHomeView(view: HomeView) {
        prefs.edit().putString(KEY_HOME, view.name).apply()
        _homeView.value = view
    }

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
        // Anyone who had picked the pair that's no longer offered goes back to the default.
        AdProvider.offered.firstOrNull { it.name == prefs.getString(KEY_AD_PROVIDER, null) } ?: AdProvider.GROQ_DEEPSEEK
    )
    /** Which service checks episodes that have no usable transcript in their feed. */
    val adProvider: StateFlow<AdProvider> = _adProvider.asStateFlow()

    fun setAdProvider(provider: AdProvider) {
        prefs.edit().putString(KEY_AD_PROVIDER, provider.name).apply()
        _adProvider.value = provider
    }

    private companion object {
        const val KEY_HOME = "home_view"
        const val KEY_THEME = "theme_mode"
        const val KEY_QUEUE = "queue_enabled"
        const val KEY_AD_PROVIDER = "ad_provider"
        const val KEY_AD_SKIP = "ad_skip_enabled"
        const val KEY_AD_WIFI = "ad_wifi_only"
    }
}
