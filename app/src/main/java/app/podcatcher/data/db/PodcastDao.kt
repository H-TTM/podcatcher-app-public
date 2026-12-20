package app.podcatcher.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface PodcastDao {
    @Query("SELECT * FROM subscriptions ORDER BY title COLLATE NOCASE")
    fun subscriptions(): Flow<List<SubscriptionEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM subscriptions WHERE feedUrl = :feedUrl)")
    fun isSubscribed(feedUrl: String): Flow<Boolean>

    @Query("SELECT * FROM subscriptions WHERE feedUrl = :feedUrl")
    suspend fun subscription(feedUrl: String): SubscriptionEntity?

    @Upsert
    suspend fun upsertSubscription(sub: SubscriptionEntity)

    @Query("DELETE FROM subscriptions WHERE feedUrl = :feedUrl")
    suspend fun deleteSubscription(feedUrl: String)

    @Query("SELECT * FROM episodes WHERE feedUrl = :feedUrl ORDER BY pubDate DESC")
    suspend fun episodes(feedUrl: String): List<EpisodeEntity>

    @Upsert
    suspend fun upsertEpisodes(episodes: List<EpisodeEntity>)

    @Query("DELETE FROM episodes WHERE feedUrl = :feedUrl")
    suspend fun deleteEpisodes(feedUrl: String)
}

@Database(entities = [SubscriptionEntity::class, EpisodeEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun podcastDao(): PodcastDao
}
