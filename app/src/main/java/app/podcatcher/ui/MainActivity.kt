package app.podcatcher.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.DownloadService
import app.podcatcher.appContainer
import app.podcatcher.playback.PodcastDownloadService

class MainActivity : ComponentActivity() {
    private lateinit var player: PlayerController
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        player = PlayerController(this, appContainer.repository)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        // Resume any unfinished downloads from a previous run.
        runCatching { DownloadService.start(this, PodcastDownloadService::class.java) }

        setContent {
            PodcatcherTheme {
                AppRoot(appContainer, player)
            }
        }
    }

    override fun onDestroy() {
        player.release()
        super.onDestroy()
    }
}
