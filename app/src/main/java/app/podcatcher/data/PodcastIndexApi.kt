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
import java.security.MessageDigest

@Serializable
data class SearchResponse(val feeds: List<FeedDto> = emptyList())

@Serializable
data class FeedDto(
    val id: Long = 0,
    val title: String = "",
    val url: String = "",
    val author: String = "",
    val image: String = "",
    val artwork: String = "",
    val description: String = "",
) {
    val imageUrl: String? get() = artwork.ifBlank { image }.ifBlank { null }
}

/** Minimal client for https://podcastindex-org.github.io/docs-api/ */
class PodcastIndexApi(
    private val client: OkHttpClient,
    private val credentials: ApiCredentials,
) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }

    val isConfigured: Boolean get() = credentials.key.isNotBlank() && credentials.secret.isNotBlank()

    suspend fun search(term: String): List<FeedDto> = withContext(Dispatchers.IO) {
        val apiKey = credentials.key
        val apiSecret = credentials.secret
        if (apiKey.isBlank() || apiSecret.isBlank()) throw IllegalStateException("Podcast Index API key is not set")
        val url = "https://api.podcastindex.org/api/1.0/search/byterm".toHttpUrl().newBuilder()
            .addQueryParameter("q", term)
            .addQueryParameter("max", "40")
            .build()
        val date = (System.currentTimeMillis() / 1000).toString()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("X-Auth-Key", apiKey)
            .header("X-Auth-Date", date)
            .header("Authorization", sha1Hex(apiKey + apiSecret + date))
            .build()
        client.newCall(request).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) throw IOException("Podcast Index rejected the API key. Check it in Settings.")
            if (!resp.isSuccessful) throw IOException("Search failed (HTTP ${resp.code})")
            json.decodeFromString<SearchResponse>(resp.body!!.string()).feeds.filter { it.url.isNotBlank() }
        }
    }

    private fun sha1Hex(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
