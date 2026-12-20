package app.podcatcher.data

import app.podcatcher.USER_AGENT
import app.podcatcher.data.db.EpisodeEntity
import app.podcatcher.data.db.PodcastDao
import app.podcatcher.data.db.SubscriptionEntity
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

    fun subscriptions(): Flow<List<SubscriptionEntity>> = dao.subscriptions()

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
