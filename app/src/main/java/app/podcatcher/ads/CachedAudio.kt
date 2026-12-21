package app.podcatcher.ads

import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink

/** Reading a downloaded episode's bytes straight out of the download cache (never re-downloads). */
@OptIn(UnstableApi::class)
object CachedAudio {
    fun length(cache: Cache, url: String): Long {
        val known = ContentMetadata.getContentLength(cache.getContentMetadata(url))
        if (known > 0) return known
        // The host never said how big the file is; count what's cached from the start.
        return cache.getCachedLength(url, 0, C.LENGTH_UNSET.toLong()).takeIf { it in 1 until Long.MAX_VALUE } ?: -1
    }

    fun mimeType(url: String): String {
        val path = url.substringBefore('?').lowercase()
        return when {
            path.endsWith(".m4a") || path.endsWith(".mp4") || path.endsWith(".aac") -> "audio/mp4"
            path.endsWith(".ogg") || path.endsWith(".opus") -> "audio/ogg"
            path.endsWith(".wav") -> "audio/wav"
            else -> "audio/mpeg"
        }
    }

    /** The file (or the [length] bytes from [position]) as an upload body. */
    fun requestBody(cache: Cache, url: String, length: Long, mime: String = mimeType(url), position: Long = 0) = object : RequestBody() {
        override fun contentType() = mime.toMediaType()
        override fun contentLength() = length
        override fun writeTo(sink: BufferedSink) {
            val source = CacheDataSource(cache, null)
            try {
                source.open(
                    DataSpec.Builder().setUri(url.toUri()).setPosition(position)
                        .setLength(if (length > 0) length else C.LENGTH_UNSET.toLong()).build()
                )
                // Never send more than the announced length (a piece of a larger file stops exactly there).
                var remaining = if (length > 0) length else Long.MAX_VALUE
                val buffer = ByteArray(64 * 1024)
                while (remaining > 0) {
                    val read = source.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (read < 0) break
                    sink.write(buffer, 0, read)
                    remaining -= read
                }
            } finally {
                source.close()
            }
        }
    }
}
