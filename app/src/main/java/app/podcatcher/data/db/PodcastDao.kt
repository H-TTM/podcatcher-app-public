package app.podcatcher.data.db

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface PodcastDao {
    // Subscriptions
    @Query("SELECT * FROM subscriptions ORDER BY title COLLATE NOCASE")
    fun subscriptions(): Flow<List<SubscriptionEntity>>

    @Query(
        "SELECT s.*, MAX(e.pubDate) AS lastEpisodeAt FROM subscriptions s " +
            "LEFT JOIN episodes e ON e.feedUrl = s.feedUrl " +
            "GROUP BY s.feedUrl ORDER BY lastEpisodeAt DESC, s.title COLLATE NOCASE"
    )
    fun subscriptionsByLatest(): Flow<List<SubscriptionWithLatest>>

    @Query("SELECT * FROM subscriptions")
    suspend fun allSubscriptions(): List<SubscriptionEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM subscriptions WHERE feedUrl = :feedUrl)")
    fun isSubscribed(feedUrl: String): Flow<Boolean>

    @Query("SELECT * FROM subscriptions WHERE feedUrl = :feedUrl")
    suspend fun subscription(feedUrl: String): SubscriptionEntity?

    @Upsert
    suspend fun upsertSubscription(sub: SubscriptionEntity)

    @Query("DELETE FROM subscriptions WHERE feedUrl = :feedUrl")
    suspend fun deleteSubscription(feedUrl: String)

    // Episodes
    @Query("SELECT * FROM episodes WHERE feedUrl = :feedUrl ORDER BY pubDate DESC")
    suspend fun episodes(feedUrl: String): List<EpisodeEntity>

    @Query(
        "SELECT e.* FROM episodes e INNER JOIN subscriptions s ON s.feedUrl = e.feedUrl " +
            "ORDER BY e.pubDate DESC LIMIT :limit"
    )
    fun latestEpisodes(limit: Int): Flow<List<EpisodeEntity>>

    @Query(
        "SELECT s.title AS podcastTitle, COUNT(e.id) AS total, " +
            "SUM(CASE WHEN e.transcriptUrl IS NOT NULL THEN 1 ELSE 0 END) AS withTranscript " +
            "FROM subscriptions s INNER JOIN episodes e ON e.feedUrl = s.feedUrl " +
            "GROUP BY s.feedUrl ORDER BY withTranscript DESC, s.title COLLATE NOCASE"
    )
    fun transcriptCounts(): Flow<List<TranscriptCount>>

    @Query("SELECT * FROM episodes WHERE id = :id")
    suspend fun episode(id: String): EpisodeEntity?

    @Upsert
    suspend fun upsertEpisodes(episodes: List<EpisodeEntity>)

    @Query("DELETE FROM episodes WHERE feedUrl = :feedUrl")
    suspend fun deleteEpisodes(feedUrl: String)

    // Queue
    @Query("SELECT * FROM queue ORDER BY sortOrder")
    fun queue(): Flow<List<QueueEntity>>

    @Query("SELECT * FROM queue ORDER BY sortOrder")
    suspend fun queueList(): List<QueueEntity>

    @Query("SELECT * FROM queue WHERE episodeId = :id")
    suspend fun queueItem(id: String): QueueEntity?

    @Query("SELECT COALESCE(MAX(sortOrder), 0) FROM queue")
    suspend fun maxQueueOrder(): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertQueue(item: QueueEntity)

    @Update
    suspend fun updateQueue(items: List<QueueEntity>)

    @Query("DELETE FROM queue WHERE episodeId = :id")
    suspend fun removeFromQueue(id: String)

    // Listening progress / history
    @Query("SELECT * FROM episode_state")
    fun episodeStates(): Flow<List<EpisodeStateEntity>>

    @Query("SELECT * FROM episode_state WHERE episodeId = :id")
    suspend fun episodeState(id: String): EpisodeStateEntity?

    @Upsert
    suspend fun upsertState(state: EpisodeStateEntity)

    @Query("UPDATE episode_state SET updatedAt = 0")
    suspend fun clearHistory()
}

data class SubscriptionWithLatest(
    @Embedded val sub: SubscriptionEntity,
    val lastEpisodeAt: Long?,
)

@Database(
    entities = [SubscriptionEntity::class, EpisodeEntity::class, QueueEntity::class, EpisodeStateEntity::class],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun podcastDao(): PodcastDao
}

data class TranscriptCount(val podcastTitle: String, val total: Int, val withTranscript: Int)

/** Adds the feed's transcript link to stored episodes (filled in on the next refresh). */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `episodes` ADD COLUMN `transcriptUrl` TEXT")
        db.execSQL("ALTER TABLE `episodes` ADD COLUMN `transcriptType` TEXT")
    }
}

/** Keeps existing subscriptions when upgrading from version 1.x of the app. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `queue` (`episodeId` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, " +
                "`episodeJson` TEXT NOT NULL, PRIMARY KEY(`episodeId`))"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `episode_state` (`episodeId` TEXT NOT NULL, `episodeJson` TEXT NOT NULL, " +
                "`positionMs` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, `completed` INTEGER NOT NULL, " +
                "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`episodeId`))"
        )
    }
}
