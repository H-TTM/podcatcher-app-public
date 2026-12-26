package app.podcatcher.data

import android.util.Xml
import app.podcatcher.data.db.SubscriptionEntity
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader

/** OPML: the standard file podcast apps use to move subscriptions between them. */
object Opml {
    /** Feed URLs in an OPML file, in order, without duplicates. */
    fun feedUrls(xml: String): List<String> {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(StringReader(xml))
        }
        val urls = LinkedHashSet<String>()
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG && parser.name.equals("outline", ignoreCase = true)) {
                val url = (0 until parser.attributeCount)
                    .firstOrNull { parser.getAttributeName(it).equals("xmlUrl", ignoreCase = true) }
                    ?.let { parser.getAttributeValue(it).trim() }
                if (!url.isNullOrEmpty() && (url.startsWith("http://") || url.startsWith("https://"))) urls += url
            }
        }
        return urls.toList()
    }

    fun write(subscriptions: List<SubscriptionEntity>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<opml version=\"2.0\">\n")
        append("  <head><title>Podcatcher subscriptions</title></head>\n  <body>\n")
        subscriptions.forEach { s ->
            val title = esc(s.title)
            append("    <outline type=\"rss\" text=\"").append(title).append("\" title=\"").append(title)
                .append("\" xmlUrl=\"").append(esc(s.feedUrl)).append("\" />\n")
        }
        append("  </body>\n</opml>\n")
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
