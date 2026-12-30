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
    const val UNDO_AD_SKIP = "app.podcatcher.UNDO_AD_SKIP"
    const val EXTRA_AD_SKIPPED_AT = "ad_skipped_at"      // wall-clock time of the last skip, 0 if none
    const val EXTRA_AD_SKIPPED_MS = "ad_skipped_ms"      // length of the skipped ad
    const val EXTRA_AD_SKIPPED_LABEL = "ad_skipped_label"
}

/** [source] is where the sound comes from: the downloaded copy's address, or the feed's. */
fun EpisodeEntity.toMediaItem(source: String = audioUrl): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    .setUri(source)
    .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(source.toUri()).build())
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
