package app.podcatcher.playback

import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import app.podcatcher.data.db.EpisodeEntity
import app.podcatcher.data.db.EpisodeJson

private const val EXTRA_EPISODE = "app.podcatcher.episode"

/** Custom session commands between the UI and PlaybackService. */
object PlayerCommands {
    const val SLEEP_TIMER = "app.podcatcher.SLEEP_TIMER"
    const val SKIP_SILENCE = "app.podcatcher.SKIP_SILENCE"
    const val ARG_MINUTES = "minutes"          // >0 minutes, -1 end of episode, 0 off
    const val ARG_ENABLED = "enabled"
    const val EXTRA_SLEEP_ENDS_AT = "sleep_ends_at"
    const val EXTRA_SLEEP_END_OF_EPISODE = "sleep_end_of_episode"
    const val EXTRA_SKIP_SILENCE = "skip_silence"
}

fun EpisodeEntity.toMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    .setUri(audioUrl)
    .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(audioUrl.toUri()).build())
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(podcastTitle)
            .setArtworkUri(imageUrl?.toUri())
            .setExtras(Bundle().apply { putString(EXTRA_EPISODE, EpisodeJson.encode(this@toMediaItem)) })
            .build()
    )
    .build()

fun MediaItem.episode(): EpisodeEntity? =
    mediaMetadata.extras?.getString(EXTRA_EPISODE)?.let(EpisodeJson::decode)
