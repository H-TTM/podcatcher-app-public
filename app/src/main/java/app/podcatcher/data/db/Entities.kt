package app.podcatcher.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Entity(tableName = "subscriptions")
data class SubscriptionEntity(
    @PrimaryKey val feedUrl: String,
    val title: String,
    val author: String?,
    val description: String?,
    val imageUrl: String?,
    val subscribedAt: Long,
)

/** Also serialized into Media3 DownloadRequest.data so downloads are self-describing offline. */
@Serializable
@Entity(tableName = "episodes", indices = [Index("feedUrl")])
data class EpisodeEntity(
    @PrimaryKey val id: String,
    val feedUrl: String,
    val podcastTitle: String,
    val title: String,
    val audioUrl: String,
    val pubDate: Long,
    val durationSec: Long,
    val description: String?,
    val imageUrl: String?,
    /** A timed transcript (Podcasting 2.0 JSON, WebVTT or SRT) published in the feed, if any. */
    val transcriptUrl: String? = null,
    val transcriptType: String? = null,
)

/** "Up next" queue. The episode is stored as JSON so the queue works for any podcast, subscribed or not. */
@Entity(tableName = "queue")
data class QueueEntity(
    @PrimaryKey val episodeId: String,
    val sortOrder: Long,
    val episodeJson: String,
)

/** Listening progress per episode; rows with updatedAt > 0 form the History list. */
@Entity(tableName = "episode_state")
data class EpisodeStateEntity(
    @PrimaryKey val episodeId: String,
    val episodeJson: String,
    val positionMs: Long,
    val durationMs: Long,
    val completed: Boolean,
    val updatedAt: Long,
)

object EpisodeJson {
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    fun encode(e: EpisodeEntity): String = json.encodeToString(EpisodeEntity.serializer(), e)
    fun decode(s: String): EpisodeEntity? = runCatching { json.decodeFromString(EpisodeEntity.serializer(), s) }.getOrNull()
}
