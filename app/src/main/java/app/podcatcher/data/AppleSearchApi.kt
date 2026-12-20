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
}
