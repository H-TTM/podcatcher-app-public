package app.podcatcher.data

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.text.SimpleDateFormat
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ParsedFeed(
    val title: String,
    val author: String?,
    val description: String?,
    val imageUrl: String?,
    val episodes: List<ParsedEpisode>,
)

data class ParsedEpisode(
    val guid: String,
    val title: String,
    val audioUrl: String,
    val mimeType: String?,
    val pubDate: Long,
    val durationSec: Long,
    val description: String?,
    val imageUrl: String?,
    val transcriptUrl: String? = null,
    val transcriptType: String? = null,
)

/** Streaming RSS 2.0 + iTunes-namespace parser. */
object RssParser {

    fun parse(input: InputStream): ParsedFeed {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        // Tolerate HTML entities such as &nbsp; that many feeds contain.
        runCatching { p.setFeature("http://xmlpull.org/v1/doc/features.html#relaxed", true) }
        p.setInput(input, null)

        var title = ""
        var author: String? = null
        var description: String? = null
        var image: String? = null
        val episodes = mutableListOf<ParsedEpisode>()

        var inItem = false
        var inChannelImage = false
        var iTitle = ""; var iGuid: String? = null; var iUrl: String? = null; var iType: String? = null
        var iDate = 0L; var iDur = 0L; var iDesc: String? = null; var iImage: String? = null
        var iTranscript: Pair<String, String>? = null // url to type; the best timed format wins

        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (p.name.lowercase(Locale.US)) {
                    "item" -> {
                        inItem = true
                        iTitle = ""; iGuid = null; iUrl = null; iType = null
                        iDate = 0; iDur = 0; iDesc = null; iImage = null; iTranscript = null
                    }
                    "image" -> if (!inItem) inChannelImage = true
                    "url" -> if (inChannelImage && !inItem) {
                        val u = text(p); if (image == null) image = u
                    }
                    "itunes:image" -> {
                        val href = p.getAttributeValue(null, "href")
                        if (!href.isNullOrBlank()) { if (inItem) iImage = href else image = href }
                    }
                    "enclosure" -> if (inItem && iUrl == null) {
                        iUrl = p.getAttributeValue(null, "url")
                        iType = p.getAttributeValue(null, "type")
                    }
                    "title" -> {
                        val t = text(p)
                        if (inItem) iTitle = t
                        else if (!inChannelImage && title.isEmpty()) title = t
                    }
                    "podcast:transcript" -> if (inItem) {
                        val url = p.getAttributeValue(null, "url")
                        val type = p.getAttributeValue(null, "type")?.lowercase(Locale.US).orEmpty()
                        if (!url.isNullOrBlank() && transcriptRank(type, url) > (iTranscript?.let { transcriptRank(it.second, it.first) } ?: 0)) {
                            iTranscript = url to type
                        }
                    }
                    "guid" -> if (inItem) iGuid = text(p)
                    "pubdate" -> if (inItem) iDate = parseDate(text(p))
                    "itunes:duration" -> if (inItem) iDur = parseDuration(text(p))
                    "itunes:author" -> if (!inItem && author == null) author = text(p).ifBlank { null }
                    "description", "itunes:summary", "content:encoded" -> {
                        val t = text(p).ifBlank { null }
                        if (inItem) { if (iDesc == null) iDesc = t }
                        else if (description == null) description = t
                    }
                }
            } else if (event == XmlPullParser.END_TAG) {
                when (p.name.lowercase(Locale.US)) {
                    "item" -> {
                        inItem = false
                        val url = iUrl
                        if (!url.isNullOrBlank()) {
                            episodes += ParsedEpisode(
                                guid = iGuid?.ifBlank { null } ?: url,
                                title = iTitle.ifBlank { "Untitled episode" },
                                audioUrl = url,
                                mimeType = iType,
                                pubDate = iDate,
                                durationSec = iDur,
                                description = iDesc,
                                imageUrl = iImage,
                                transcriptUrl = iTranscript?.first,
                                transcriptType = iTranscript?.second,
                            )
                        }
                    }
                    "image" -> inChannelImage = false
                }
            }
            event = p.next()
        }
        return ParsedFeed(title.trim(), author?.trim(), description, image, episodes)
    }

    /** Only transcripts with timings are useful for skipping; 0 means unusable. */
    private fun transcriptRank(type: String, url: String): Int = when {
        type.contains("json") || url.endsWith(".json") -> 3
        type.contains("vtt") || url.endsWith(".vtt") -> 2
        type.contains("subrip") || type.contains("srt") || url.endsWith(".srt") -> 1
        else -> 0
    }

    private fun text(p: XmlPullParser): String = try {
        p.nextText().trim()
    } catch (_: Exception) {
        "" // element had child elements; skip it
    }

    private val fallbackDateFormats = listOf(
        "EEE, d MMM yyyy HH:mm:ss Z",
        "EEE, d MMM yyyy HH:mm:ss zzz",
        "d MMM yyyy HH:mm:ss Z",
        "EEE, d MMM yyyy HH:mm Z",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
    )

    fun parseDate(s: String): Long {
        if (s.isBlank()) return 0
        runCatching { return ZonedDateTime.parse(s, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }
        for (f in fallbackDateFormats) {
            runCatching { SimpleDateFormat(f, Locale.US).parse(s)?.let { return it.time } }
        }
        return 0
    }

    /** Accepts "HH:MM:SS", "MM:SS" or plain seconds. */
    fun parseDuration(s: String): Long {
        if (s.isBlank()) return 0
        val parts = s.split(":").map { it.trim().toDoubleOrNull() ?: return 0 }
        return parts.fold(0.0) { acc, v -> acc * 60 + v }.toLong()
    }
}
