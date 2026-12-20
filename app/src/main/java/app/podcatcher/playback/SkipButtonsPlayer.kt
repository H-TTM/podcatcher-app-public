package app.podcatcher.playback

import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.DeviceInfo
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi

/**
 * Turns "next" and "previous" into skip forward / back.
 *
 * Car stereos, steering-wheel buttons, Bluetooth headphones (including double / triple tap) and
 * smartwatches only send next/previous track. With a single episode loaded those commands would
 * be unavailable, so the buttons would do nothing. This wrapper always advertises them and maps
 * them to seekForward() / seekBack() (30 seconds each way).
 */
@OptIn(UnstableApi::class)
class SkipButtonsPlayer(player: Player) : ForwardingPlayer(player) {

    private val skipCommands = intArrayOf(
        Player.COMMAND_SEEK_TO_NEXT,
        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS,
        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
    )
    private val wrappedListeners = mutableMapOf<Player.Listener, Player.Listener>()

    private fun Player.Commands.withSkips(): Player.Commands =
        buildUpon().addAll(*skipCommands).build()

    override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().withSkips()

    override fun isCommandAvailable(command: Int): Boolean =
        command in skipCommands || super.isCommandAvailable(command)

    override fun seekToNext() = seekForward()
    override fun seekToNextMediaItem() = seekForward()
    override fun seekToPrevious() = seekBack()
    override fun seekToPreviousMediaItem() = seekBack()

    // Listeners (the media session among them) must see the skip commands in change events too.
    override fun addListener(listener: Player.Listener) {
        val wrapper = CommandsFixingListener(listener) { it.withSkips() }
        wrappedListeners[listener] = wrapper
        super.addListener(wrapper)
    }

    override fun removeListener(listener: Player.Listener) {
        wrappedListeners.remove(listener)?.let { super.removeListener(it) }
    }
}

/**
 * Forwards every Player.Listener callback unchanged except onAvailableCommandsChanged.
 * (Kotlin's `by` delegation skips Java default methods, so each one is forwarded by hand.)
 */
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
private class CommandsFixingListener(
    private val l: Player.Listener,
    private val fix: (Player.Commands) -> Player.Commands,
) : Player.Listener {
    override fun onAvailableCommandsChanged(availableCommands: Player.Commands) = l.onAvailableCommandsChanged(fix(availableCommands))
    override fun onEvents(player: Player, events: Player.Events) = l.onEvents(player, events)
    override fun onTimelineChanged(timeline: Timeline, reason: Int) = l.onTimelineChanged(timeline, reason)
    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = l.onMediaItemTransition(mediaItem, reason)
    override fun onTracksChanged(tracks: Tracks) = l.onTracksChanged(tracks)
    override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) = l.onMediaMetadataChanged(mediaMetadata)
    override fun onPlaylistMetadataChanged(mediaMetadata: MediaMetadata) = l.onPlaylistMetadataChanged(mediaMetadata)
    override fun onIsLoadingChanged(isLoading: Boolean) = l.onIsLoadingChanged(isLoading)
    override fun onLoadingChanged(isLoading: Boolean) = l.onLoadingChanged(isLoading)
    override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) = l.onTrackSelectionParametersChanged(parameters)
    override fun onPlayerStateChanged(playWhenReady: Boolean, playbackState: Int) = l.onPlayerStateChanged(playWhenReady, playbackState)
    override fun onPlaybackStateChanged(playbackState: Int) = l.onPlaybackStateChanged(playbackState)
    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = l.onPlayWhenReadyChanged(playWhenReady, reason)
    override fun onPlaybackSuppressionReasonChanged(reason: Int) = l.onPlaybackSuppressionReasonChanged(reason)
    override fun onIsPlayingChanged(isPlaying: Boolean) = l.onIsPlayingChanged(isPlaying)
    override fun onRepeatModeChanged(repeatMode: Int) = l.onRepeatModeChanged(repeatMode)
    override fun onShuffleModeEnabledChanged(enabled: Boolean) = l.onShuffleModeEnabledChanged(enabled)
    override fun onPlayerError(error: PlaybackException) = l.onPlayerError(error)
    override fun onPlayerErrorChanged(error: PlaybackException?) = l.onPlayerErrorChanged(error)
    override fun onPositionDiscontinuity(reason: Int) = l.onPositionDiscontinuity(reason)
    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) =
        l.onPositionDiscontinuity(oldPosition, newPosition, reason)
    override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) = l.onPlaybackParametersChanged(playbackParameters)
    override fun onSeekBackIncrementChanged(seekBackIncrementMs: Long) = l.onSeekBackIncrementChanged(seekBackIncrementMs)
    override fun onSeekForwardIncrementChanged(seekForwardIncrementMs: Long) = l.onSeekForwardIncrementChanged(seekForwardIncrementMs)
    override fun onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs: Long) = l.onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs)
    override fun onAudioSessionIdChanged(audioSessionId: Int) = l.onAudioSessionIdChanged(audioSessionId)
    override fun onAudioAttributesChanged(audioAttributes: AudioAttributes) = l.onAudioAttributesChanged(audioAttributes)
    override fun onVolumeChanged(volume: Float) = l.onVolumeChanged(volume)
    override fun onSkipSilenceEnabledChanged(skipSilenceEnabled: Boolean) = l.onSkipSilenceEnabledChanged(skipSilenceEnabled)
    override fun onDeviceInfoChanged(deviceInfo: DeviceInfo) = l.onDeviceInfoChanged(deviceInfo)
    override fun onDeviceVolumeChanged(volume: Int, muted: Boolean) = l.onDeviceVolumeChanged(volume, muted)
    override fun onVideoSizeChanged(videoSize: VideoSize) = l.onVideoSizeChanged(videoSize)
    override fun onSurfaceSizeChanged(width: Int, height: Int) = l.onSurfaceSizeChanged(width, height)
    override fun onRenderedFirstFrame() = l.onRenderedFirstFrame()
    override fun onCues(cues: List<Cue>) = l.onCues(cues)
    override fun onCues(cueGroup: CueGroup) = l.onCues(cueGroup)
    override fun onMetadata(metadata: Metadata) = l.onMetadata(metadata)
}
