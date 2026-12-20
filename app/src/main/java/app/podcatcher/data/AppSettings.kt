package app.podcatcher.data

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

    private companion object {
        const val KEY_QUEUE = "queue_enabled"
    }
}
