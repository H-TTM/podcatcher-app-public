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
)
