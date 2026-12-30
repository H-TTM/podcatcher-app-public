package app.podcatcher.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import app.podcatcher.ads.AdScanStatus
import app.podcatcher.ads.AdSegment
import app.podcatcher.appContainer
import app.podcatcher.ui.MainActivity
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.launch

const val SEEK_BACK_MS = 30_000L
const val SEEK_FORWARD_MS = 30_000L

/**
 * Hosts the ExoPlayer in a foreground service. The MediaSession provides the media notification,
 * lock-screen and headset controls. Also owns the queue auto-advance, listening progress,
 * playback speed, trim silence and the sleep timer, so they keep working with the app closed.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer
    private val repo get() = appContainer.repository
    private val scope get() = appContainer.appScope
    private val prefs by lazy { getSharedPreferences("playback_settings", Context.MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())

    // Ad skipping: segments the user chose to hear (via Undo) are left alone.
    private val keptAds = mutableSetOf<Pair<String, Long>>()
    private var lastSkip: Pair<String, AdSegment>? = null
    private var lastSkipAt = 0L
    private val adTick = object : Runnable {
        override fun run() {
            skipAdIfInOne()
            handler.postDelayed(this, 500)
        }
    }

    private var sleepEndsAt = 0L
    private var sleepAtEndOfEpisode = false
    private val sleepRunnable = Runnable {
        player.pause()
        setSleepTimer(0)
    }
    private val saveTick = object : Runnable {
        override fun run() {
            saveProgress()
            handler.postDelayed(this, 5_000)
        }
    }

    override fun onCreate() {
        super.onCreate()

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(appContainer.media.playbackDataSourceFactory))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(SEEK_BACK_MS)
            .setSeekForwardIncrementMs(SEEK_FORWARD_MS)
            .build()
        player.playbackParameters = PlaybackParameters(prefs.getFloat("speed", 1f))
        player.skipSilenceEnabled = prefs.getBoolean("skip_silence", false)

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = saveProgress()

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // Whatever starts playing leaves the "Up next" queue.
                mediaItem?.mediaId?.let { id -> scope.launch { repo.removeFromQueue(id) } }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) onEpisodeEnded()
            }

            override fun onPlaybackParametersChanged(params: PlaybackParameters) {
                prefs.edit().putFloat("speed", params.speed).apply()
            }
        })

        val sessionActivity = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val skipBack = CommandButton.Builder(CommandButton.ICON_SKIP_BACK_30)
            .setDisplayName("Back 30 seconds")
            .setPlayerCommand(Player.COMMAND_SEEK_BACK)
            .setSlots(CommandButton.SLOT_BACK)
            .build()
        val skipForward = CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD_30)
            .setDisplayName("Forward 30 seconds")
            .setPlayerCommand(Player.COMMAND_SEEK_FORWARD)
            .setSlots(CommandButton.SLOT_FORWARD)
            .build()

        session = MediaSession.Builder(this, SkipButtonsPlayer(player))
            .setSessionActivity(sessionActivity)
            .setCallback(SessionCallback())
            .setMediaButtonPreferences(ImmutableList.of(skipBack, skipForward))
            .build()
        publishExtras()
        handler.post(saveTick)
        handler.post(adTick)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(saveTick)
        handler.removeCallbacks(adTick)
        handler.removeCallbacks(sleepRunnable)
        saveProgress()
        session?.release()
        session = null
        player.release()
        super.onDestroy()
    }

    private fun onEpisodeEnded() {
        val ended = player.currentMediaItem?.episode()
        val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
        val stopHere = sleepAtEndOfEpisode
        if (stopHere) setSleepTimer(0)
        scope.launch {
            if (ended != null) repo.savePlayback(ended, duration, duration, completed = true)
            if (stopHere) return@launch
            val next = repo.nextInQueue() ?: return@launch
            player.setMediaItem(next.toMediaItem(appContainer.media.sourceFor(next)), repo.resumePosition(next.id))
            player.prepare()
            player.play()
        }
    }

    private fun saveProgress() {
        val episode = player.currentMediaItem?.episode() ?: return
        if (player.playbackState == Player.STATE_ENDED) return
        val position = player.currentPosition
        if (position <= 0) return
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: (episode.durationSec * 1000)
        scope.launch { repo.savePlayback(episode, position, duration, completed = false) }
    }

    private fun skipAdIfInOne() {
        if (!player.isPlaying || !appContainer.settings.adSkipEnabled.value) return
        val id = player.currentMediaItem?.mediaId ?: return
        // Also while the rest is still being checked: ads found in the first minutes are skipped already.
        val scan = appContainer.adStore.get(id)?.takeIf { it.status != AdScanStatus.FAILED && it.segments.isNotEmpty() } ?: return
        val position = player.currentPosition
        val ad = scan.segments.firstOrNull {
            position >= it.startMs && position < it.endMs - 1_000 && (id to it.startMs) !in keptAds
        } ?: return
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        player.seekTo(if (duration != null) minOf(ad.endMs, duration) else ad.endMs)
        lastSkip = id to ad
        lastSkipAt = System.currentTimeMillis()
        publishExtras()
    }

    private fun undoAdSkip() {
        val (id, ad) = lastSkip ?: return
        keptAds += id to ad.startMs
        if (player.currentMediaItem?.mediaId == id) player.seekTo(ad.startMs)
        lastSkip = null
        lastSkipAt = 0
        publishExtras()
    }

    private fun setSleepTimer(minutes: Int) {
        handler.removeCallbacks(sleepRunnable)
        sleepAtEndOfEpisode = minutes == -1
        sleepEndsAt = 0
        if (minutes > 0) {
            val ms = minutes * 60_000L
            sleepEndsAt = System.currentTimeMillis() + ms
            handler.postDelayed(sleepRunnable, ms)
        }
        publishExtras()
    }

    private fun publishExtras() {
        session?.setSessionExtras(Bundle().apply {
            putLong(PlayerCommands.EXTRA_SLEEP_ENDS_AT, sleepEndsAt)
            putBoolean(PlayerCommands.EXTRA_SLEEP_END_OF_EPISODE, sleepAtEndOfEpisode)
            putBoolean(PlayerCommands.EXTRA_SKIP_SILENCE, player.skipSilenceEnabled)
            putLong(PlayerCommands.EXTRA_AD_SKIPPED_AT, lastSkipAt)
            lastSkip?.second?.let {
                putLong(PlayerCommands.EXTRA_AD_SKIPPED_MS, it.endMs - it.startMs)
                putString(PlayerCommands.EXTRA_AD_SKIPPED_LABEL, it.label)
            }
        })
    }

    private inner class SessionCallback : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(PlayerCommands.SLEEP_TIMER, Bundle.EMPTY))
                .add(SessionCommand(PlayerCommands.SKIP_SILENCE, Bundle.EMPTY))
                .add(SessionCommand(PlayerCommands.UNDO_AD_SKIP, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                PlayerCommands.SLEEP_TIMER -> setSleepTimer(args.getInt(PlayerCommands.ARG_MINUTES))
                PlayerCommands.UNDO_AD_SKIP -> undoAdSkip()
                PlayerCommands.SKIP_SILENCE -> {
                    val enabled = args.getBoolean(PlayerCommands.ARG_ENABLED)
                    player.skipSilenceEnabled = enabled
                    prefs.edit().putBoolean("skip_silence", enabled).apply()
                    publishExtras()
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        // Controllers don't always pass the playback URI across; restore it from requestMetadata.
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
            mediaItems.map { item ->
                item.requestMetadata.mediaUri?.let { item.buildUpon().setUri(it).build() } ?: item
            }.toMutableList()
        )
    }
}
