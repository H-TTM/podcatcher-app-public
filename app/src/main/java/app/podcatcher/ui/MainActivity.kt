package app.podcatcher.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.DownloadService
import androidx.lifecycle.lifecycleScope
import app.podcatcher.appContainer
import app.podcatcher.playback.DownloadStatus
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import app.podcatcher.playback.PodcastDownloadService

class MainActivity : ComponentActivity() {
    private lateinit var player: PlayerController
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        player = PlayerController(this, appContainer.repository, appContainer.media::sourceFor)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        // Resume any unfinished downloads from a previous run.
        runCatching { DownloadService.start(this, PodcastDownloadService::class.java) }

        // Scan any downloaded episodes that haven't been checked for ads yet.
        val container = appContainer
        lifecycleScope.launch {
            combine(container.downloads.items, container.settings.adSkipEnabled, container.settings.adWifiOnly) { items, _, _ ->
                items.values.filter { it.status == DownloadStatus.COMPLETED }.map { it.id }
            }.collect { container.adScanner.scanMissing(it) }
        }

        setContent {
            val themeMode by appContainer.settings.themeMode.collectAsStateWithLifecycle()
            PodcatcherTheme(themeMode) {
                // Keep the clock and battery icons readable when the app's theme differs from the phone's.
                val dark = LocalDarkTheme.current
                var blueTop by remember { mutableStateOf(true) }
                LaunchedEffect(dark, blueTop) {
                    val clear = android.graphics.Color.TRANSPARENT
                    fun style(darkBehind: Boolean) = if (darkBehind) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
                    // The blue banner (Home, selecting downloads) runs behind the clock, so its icons are black there in both themes.
                    enableEdgeToEdge(statusBarStyle = style(dark && !blueTop), navigationBarStyle = style(dark))
                }
                AppRoot(appContainer, player, onBlueBanner = { blueTop = it })
            }
        }
    }

    override fun onDestroy() {
        player.release()
        super.onDestroy()
    }
}
