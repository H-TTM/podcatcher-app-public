package app.podcatcher.data

import app.podcatcher.USER_AGENT
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class TopPodcast(val appleId: Long, val name: String, val artist: String, val artworkUrl: String?)

/** The podcast categories offered in Explore, with Apple's genre ids. */
enum class PodcastCategory(val label: String, val genreId: Int) {
    NEWS("News", 1489),
    COMEDY("Comedy", 1303),
    SOCIETY("Society & Culture", 1324),
    TRUE_CRIME("True Crime", 1488),
    SPORT("Sport", 1545),
    BUSINESS("Business", 1321),
    HISTORY("History", 1487),
    SCIENCE("Science", 1533),
    TECHNOLOGY("Technology", 1318),
    HEALTH("Health & Fitness", 1512),
    EDUCATION("Education", 1304),
    ARTS("Arts", 1301),
    TV_FILM("TV & Film", 1309),
    MUSIC("Music", 1310),
    FICTION("Fiction", 1483),
    KIDS("Kids & Family", 1305),
    LEISURE("Leisure", 1502),
    RELIGION("Religion & Spirituality", 1314),
    GOVERNMENT("Government", 1511),
}

@Serializable
private data class AppleResponse(val results: List<AppleResult> = emptyList())

@Serializable
private data class AppleResult(
    val collectionId: Long = 0,
    val collectionName: String = "",
    val artistName: String = "",
    val feedUrl: String = "",
    val artworkUrl600: String = "",
    val artworkUrl100: String = "",
)

/** Apple's public podcast directory search; free and keyless. Used when no Podcast Index key is set. */
class AppleSearchApi(private val client: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }

    suspend fun search(term: String): List<FeedDto> = withContext(Dispatchers.IO) {
        val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("media", "podcast")
            .addQueryParameter("entity", "podcast")
            .addQueryParameter("term", term)
            .addQueryParameter("limit", "40")
            .build()
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Search failed (HTTP ${resp.code})")
            json.decodeFromString<AppleResponse>(resp.body!!.string()).results
                .filter { it.feedUrl.isNotBlank() }
                .map {
                    FeedDto(
                        id = it.collectionId,
                        title = it.collectionName,
                        url = it.feedUrl,
                        author = it.artistName,
                        artwork = it.artworkUrl600.ifBlank { it.artworkUrl100 },
                    )
                }
        }
    }

    /**
     * Top podcasts chart for the phone's country, overall or for one [category]. The overall chart tries
     * Apple's current feed, then the older one; only the older one has charts by category.
     */
    suspend fun topPodcasts(category: PodcastCategory? = null): List<TopPodcast> = withContext(Dispatchers.IO) {
        val cc = Locale.getDefault().country.lowercase(Locale.US).ifBlank { "us" }
        if (category != null) return@withContext legacyChart(cc, category)
        runCatching { modernChart(cc) }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: legacyChart(cc)
    }

    /** Resolves an Apple podcast id to its RSS feed URL. */
    suspend fun lookupFeedUrl(appleId: Long): String? = withContext(Dispatchers.IO) {
        val root = getJson("https://itunes.apple.com/lookup?id=$appleId&entity=podcast")
        root.jsonObject["results"]?.jsonArray?.firstNotNullOfOrNull { it.str("feedUrl") }
    }

    private fun modernChart(cc: String): List<TopPodcast> {
        val root = getJson("https://rss.applemarketingtools.com/api/v2/$cc/podcasts/top/50/podcasts.json")
        val results = root.jsonObject["feed"]?.jsonObject?.get("results")?.jsonArray ?: return emptyList()
        return results.mapNotNull { r ->
            val id = r.str("id")?.toLongOrNull() ?: return@mapNotNull null
            TopPodcast(id, r.str("name").orEmpty(), r.str("artistName").orEmpty(), r.str("artworkUrl100")?.bigArtwork())
        }
    }

    private fun legacyChart(cc: String, category: PodcastCategory? = null): List<TopPodcast> {
        val genre = category?.let { "genre=${it.genreId}/" }.orEmpty()
        val root = getJson("https://itunes.apple.com/$cc/rss/toppodcasts/limit=50/${genre}json")
        val entries = root.jsonObject["feed"]?.jsonObject?.get("entry")?.jsonArray ?: return emptyList()
        return entries.mapNotNull { e ->
            val o = e.jsonObject
            val id = o["id"]?.jsonObject?.get("attributes")?.str("im:id")?.toLongOrNull() ?: return@mapNotNull null
            val images = o["im:image"] as? JsonArray
            TopPodcast(
                id,
                o["im:name"]?.str("label").orEmpty(),
                o["im:artist"]?.str("label").orEmpty(),
                images?.lastOrNull()?.str("label")?.bigArtwork(),
            )
        }
    }

    private fun getJson(url: String): JsonElement {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            return json.parseToJsonElement(resp.body!!.string())
        }
    }

    private fun JsonElement.str(key: String): String? =
        ((this as? JsonObject)?.get(key))?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }

    private fun String.bigArtwork() = replace(Regex("""/\d+x\d+(bb)?\."""), "/600x600bb.")
}
