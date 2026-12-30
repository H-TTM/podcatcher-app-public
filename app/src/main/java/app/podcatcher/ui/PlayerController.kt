package app.podcatcher.ui

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import app.podcatcher.data.PodcastRepository
import app.podcatcher.data.db.EpisodeEntity
import app.podcatcher.playback.PlaybackService
import app.podcatcher.playback.PlayerCommands
import app.podcatcher.playback.episode
import app.podcatcher.playback.toMediaItem
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PlayerUiState(
    val mediaId: String? = null,
    val title: String? = null,
    val podcast: String? = null,
    val artworkUrl: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    val skipSilence: Boolean = false,
    val sleepEndsAt: Long = 0,
    val sleepEndOfEpisode: Boolean = false,
    val adSkippedAt: Long = 0,
    val adSkippedMs: Long = 0,
    val adSkippedLabel: String = "",
) {
    /** True for a few seconds after an ad is skipped, while Undo is offered. */
    val recentlySkippedAd: Boolean get() = adSkippedAt > 0 && System.currentTimeMillis() - adSkippedAt < 8_000
}

/** UI-side handle on PlaybackService via a MediaController. */
class PlayerController(
    context: Context,
    private val repo: PodcastRepository,
    /** The address to play an episode from: its downloaded copy if there is one. */
    private val sourceFor: suspend (EpisodeEntity) -> String,
) {
    private val appContext = context.applicationContext
    private val scope = MainScope()
    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private var controller: MediaController? = null
    private val future: ListenableFuture<MediaController> = MediaController.Builder(
        appContext, SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java)),
    ).setListener(object : MediaController.Listener {
        override fun onExtrasChanged(controller: MediaController, extras: Bundle) = refresh()
    }).buildAsync()

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh()
    }

    init {
        future.addListener({
            runCatching { future.get() }.getOrNull()?.let {
                controller = it
                it.addListener(listener)
                refresh()
                restoreLastPlayed(it)
            }
        }, ContextCompat.getMainExecutor(appContext))

        scope.launch {
            while (isActive) {
                delay(500)
                val c = controller
                if (c?.isPlaying == true || _state.value.sleepEndsAt > 0 || _state.value.adSkippedAt > 0) refresh()
            }
        }
    }

    private fun refresh() {
        val c = controller ?: return
        val md = c.mediaMetadata
        val extras = c.sessionExtras
        _state.value = PlayerUiState(
            mediaId = c.currentMediaItem?.mediaId,
            title = md.title?.toString(),
            podcast = md.artist?.toString(),
            artworkUrl = md.artworkUri?.toString(),
            isPlaying = c.isPlaying,
            isBuffering = c.playbackState == Player.STATE_BUFFERING,
            positionMs = c.currentPosition.coerceAtLeast(0),
            durationMs = c.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0,
            speed = c.playbackParameters.speed,
            skipSilence = extras.getBoolean(PlayerCommands.EXTRA_SKIP_SILENCE),
            sleepEndsAt = extras.getLong(PlayerCommands.EXTRA_SLEEP_ENDS_AT),
            sleepEndOfEpisode = extras.getBoolean(PlayerCommands.EXTRA_SLEEP_END_OF_EPISODE),
            adSkippedAt = extras.getLong(PlayerCommands.EXTRA_AD_SKIPPED_AT),
            adSkippedMs = extras.getLong(PlayerCommands.EXTRA_AD_SKIPPED_MS),
            adSkippedLabel = extras.getString(PlayerCommands.EXTRA_AD_SKIPPED_LABEL).orEmpty(),
        )
    }

    /**
     * After the app (and its player) were closed, load the last episode back in, paused at where you
     * left off, so the mini player is there to tap play.
     */
    private fun restoreLastPlayed(c: MediaController) {
        if (c.currentMediaItem != null) return // still playing or loaded from this run
        scope.launch {
            val episode = repo.lastPlayed() ?: return@launch
            val item = episode.toMediaItem(sourceFor(episode))
            if (c.currentMediaItem != null) return@launch
            c.playWhenReady = false
            c.setMediaItem(item, repo.resumePosition(episode.id))
            c.prepare()
        }
    }

    fun play(episode: EpisodeEntity) {
        val c = controller ?: return
        if (c.currentMediaItem?.mediaId == episode.id) {
            if (c.playbackState == Player.STATE_ENDED) c.seekTo(0)
            resume(c)
            return
        }
        scope.launch {
            c.setMediaItem(episode.toMediaItem(sourceFor(episode)), repo.resumePosition(episode.id))
            c.prepare()
            c.play()
        }
    }

    fun togglePlayPause() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else resume(c)
    }

    /** Carries on with the loaded episode, moving to its downloaded copy (or back to the feed) if that changed meanwhile. */
    private fun resume(c: MediaController) {
        scope.launch {
            val item = c.currentMediaItem
            val episode = item?.episode()
            if (episode != null) {
                val source = sourceFor(episode)
                if (c.currentMediaItem?.mediaId == episode.id && item.requestMetadata.mediaUri?.toString() != source) {
                    c.setMediaItem(episode.toMediaItem(source), c.currentPosition)
                }
            }
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            c.play()
        }
    }

    fun seekTo(ms: Long) { controller?.seekTo(ms); refresh() }
    fun seekBack() { controller?.seekBack(); refresh() }
    fun seekForward() { controller?.seekForward(); refresh() }
    fun setSpeed(speed: Float) { controller?.setPlaybackSpeed(speed) }

    fun setSkipSilence(enabled: Boolean) = send(PlayerCommands.SKIP_SILENCE) {
        putBoolean(PlayerCommands.ARG_ENABLED, enabled)
    }

    /** minutes > 0: timer; -1: end of episode; 0: off. */
    fun setSleepTimer(minutes: Int) = send(PlayerCommands.SLEEP_TIMER) {
        putInt(PlayerCommands.ARG_MINUTES, minutes)
    }

    fun undoAdSkip() = send(PlayerCommands.UNDO_AD_SKIP) {}

    private fun send(action: String, args: Bundle.() -> Unit) {
        controller?.sendCustomCommand(SessionCommand(action, Bundle.EMPTY), Bundle().apply(args))
    }

    fun release() {
        scope.cancel()
        MediaController.releaseFuture(future)
    }
}
