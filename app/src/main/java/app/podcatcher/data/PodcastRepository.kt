package app.podcatcher.data

import app.podcatcher.USER_AGENT
import app.podcatcher.data.db.EpisodeEntity
import app.podcatcher.data.db.EpisodeJson
import app.podcatcher.data.db.EpisodeStateEntity
import app.podcatcher.data.db.QueueEntity
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import app.podcatcher.data.db.PodcastDao
import app.podcatcher.data.db.SubscriptionEntity
import app.podcatcher.data.db.SubscriptionWithLatest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

data class PodcastHeader(
    val feedUrl: String,
    val title: String,
    val author: String?,
    val description: String?,
    val imageUrl: String?,
)

class PodcastRepository(
    private val api: PodcastIndexApi,
    private val dao: PodcastDao,
    private val http: OkHttpClient,
) {
    private val apple = AppleSearchApi(http)


    /** True when a Podcast Index key is set; otherwise search uses Apple's directory. */
    val usesPodcastIndex: Boolean get() = api.isConfigured

    suspend fun search(term: String): List<FeedDto> =
        if (api.isConfigured) api.search(term) else apple.search(term)

    suspend fun topPodcasts(category: PodcastCategory? = null): List<TopPodcast> = apple.topPodcasts(category)

    suspend fun lookupFeedUrl(appleId: Long): String? = apple.lookupFeedUrl(appleId)

    fun subscriptions(): Flow<List<SubscriptionEntity>> = dao.subscriptions()

    /** Subscriptions, most recently updated podcast first. */
    fun subscriptionsByLatest(): Flow<List<SubscriptionWithLatest>> = dao.subscriptionsByLatest()

    /** Newest episodes across all subscriptions, for the Home feed. */
    fun latestEpisodes(): Flow<List<EpisodeEntity>> = dao.latestEpisodes(200)

    /** Re-fetches every subscribed feed (a few at a time). */
    suspend fun refreshAll() = coroutineScope {
        val gate = Semaphore(4)
        dao.allSubscriptions().map { sub ->
            async { gate.withPermit { runCatching { refreshPodcast(sub.feedUrl) } } }
        }.awaitAll()
    }

    suspend fun findEpisode(id: String): EpisodeEntity? =
        dao.episode(id)
            ?: dao.episodeState(id)?.let { EpisodeJson.decode(it.episodeJson) }
            ?: dao.queueItem(id)?.let { EpisodeJson.decode(it.episodeJson) }

    // Queue
    fun queue(): Flow<List<EpisodeEntity>> =
        dao.queue().map { list -> list.mapNotNull { EpisodeJson.decode(it.episodeJson) } }

    suspend fun addToQueue(episode: EpisodeEntity) =
        dao.insertQueue(QueueEntity(episode.id, dao.maxQueueOrder() + 1, EpisodeJson.encode(episode)))

    suspend fun removeFromQueue(id: String) = dao.removeFromQueue(id)

    suspend fun moveInQueue(id: String, delta: Int) {
        val list = dao.queueList()
        val i = list.indexOfFirst { it.episodeId == id }
        val j = i + delta
        if (i < 0 || j !in list.indices) return
        val a = list[i]; val b = list[j]
        dao.updateQueue(listOf(a.copy(sortOrder = b.sortOrder), b.copy(sortOrder = a.sortOrder)))
    }

    suspend fun nextInQueue(): EpisodeEntity? =
        dao.queueList().firstNotNullOfOrNull { EpisodeJson.decode(it.episodeJson) }

    // Listening progress
    fun episodeStates(): Flow<Map<String, EpisodeStateEntity>> =
        dao.episodeStates().map { list -> list.associateBy { it.episodeId } }

    /** The episode most recently played, for restoring the mini player after the app was closed. */
    suspend fun lastPlayed(): EpisodeEntity? = dao.lastPlayed()?.let { EpisodeJson.decode(it.episodeJson) }

    suspend fun resumePosition(id: String): Long {
        val s = dao.episodeState(id) ?: return 0
        return if (s.completed) 0 else s.positionMs
    }

    suspend fun savePlayback(episode: EpisodeEntity, positionMs: Long, durationMs: Long, completed: Boolean) =
        dao.upsertState(
            EpisodeStateEntity(
                episode.id, EpisodeJson.encode(episode), positionMs, durationMs, completed, System.currentTimeMillis(),
            )
        )

    suspend fun setPlayed(episode: EpisodeEntity, played: Boolean) {
        val existing = dao.episodeState(episode.id)
        val duration = existing?.durationMs?.takeIf { it > 0 } ?: (episode.durationSec * 1000)
        dao.upsertState(
            EpisodeStateEntity(
                episode.id, EpisodeJson.encode(episode),
                positionMs = if (played) duration else 0,
                durationMs = duration,
                completed = played,
                updatedAt = existing?.updatedAt ?: 0,
            )
        )
    }

    suspend fun clearHistory() = dao.clearHistory()

    fun isSubscribed(feedUrl: String): Flow<Boolean> = dao.isSubscribed(feedUrl)

    /** Locally stored copy (subscribed podcasts only), for instant/offline display. */
    suspend fun cachedPodcast(feedUrl: String): Pair<PodcastHeader, List<EpisodeEntity>>? {
        val s = dao.subscription(feedUrl) ?: return null
        return PodcastHeader(s.feedUrl, s.title, s.author, s.description, s.imageUrl) to dao.episodes(feedUrl)
    }

    /** Fetches and parses the RSS feed; refreshes the local copy if subscribed. */
    suspend fun refreshPodcast(feedUrl: String): Pair<PodcastHeader, List<EpisodeEntity>> {
        val feed = fetchFeed(feedUrl)
        val header = PodcastHeader(feedUrl, feed.title.ifBlank { feedUrl }, feed.author, feed.description, feed.imageUrl)
        val episodes = feed.episodes.map { e ->
            EpisodeEntity(
                id = "$feedUrl#${e.guid}",
                feedUrl = feedUrl,
                podcastTitle = header.title,
                title = e.title,
                audioUrl = e.audioUrl,
                pubDate = e.pubDate,
                durationSec = e.durationSec,
                description = e.description,
                imageUrl = e.imageUrl ?: header.imageUrl,
                transcriptUrl = e.transcriptUrl,
                transcriptType = e.transcriptType,
            )
        }.sortedByDescending { it.pubDate }
        dao.subscription(feedUrl)?.let { existing ->
            dao.upsertSubscription(header.toEntity(existing.subscribedAt))
            dao.upsertEpisodes(episodes)
        }
        return header to episodes
    }

    suspend fun subscribe(header: PodcastHeader, episodes: List<EpisodeEntity>) {
        dao.upsertSubscription(header.toEntity(System.currentTimeMillis()))
        dao.upsertEpisodes(episodes)
    }

    /** Subscribes to every feed in an OPML file not already subscribed. Returns (added, failed). */
    suspend fun importOpml(xml: String, onProgress: (done: Int, total: Int) -> Unit): Pair<Int, Int> = coroutineScope {
        val have = dao.allSubscriptions().map { it.feedUrl }.toSet()
        val urls = Opml.feedUrls(xml).filter { it !in have }
        val gate = Semaphore(4)
        val done = java.util.concurrent.atomic.AtomicInteger()
        onProgress(0, urls.size)
        val results = urls.map { url ->
            async {
                gate.withPermit {
                    val ok = runCatching { val (h, eps) = refreshPodcast(url); subscribe(h, eps) }.isSuccess
                    onProgress(done.incrementAndGet(), urls.size)
                    ok
                }
            }
        }.awaitAll()
        results.count { it } to results.count { !it }
    }

    suspend fun exportOpml(): String = Opml.write(dao.allSubscriptions().sortedBy { it.title.lowercase() })

    suspend fun unsubscribe(feedUrl: String) {
        dao.deleteSubscription(feedUrl)
        dao.deleteEpisodes(feedUrl)
    }

    private suspend fun fetchFeed(url: String): ParsedFeed = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        http.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            resp.body!!.byteStream().use(RssParser::parse)
        }
    }

    private fun PodcastHeader.toEntity(subscribedAt: Long) =
        SubscriptionEntity(feedUrl, title, author, description, imageUrl, subscribedAt)
}
