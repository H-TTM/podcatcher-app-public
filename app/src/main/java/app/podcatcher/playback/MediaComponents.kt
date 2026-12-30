package app.podcatcher.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.Download
import app.podcatcher.USER_AGENT
import app.podcatcher.data.db.EpisodeEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/** Shared download cache + DownloadManager. Playback reads from the same cache, so downloaded episodes play offline. */
@OptIn(UnstableApi::class)
class MediaComponents(context: Context) {
    private val databaseProvider = StandaloneDatabaseProvider(context)

    val downloadCache = SimpleCache(
        File(context.getExternalFilesDir(null) ?: context.filesDir, "downloads"),
        NoOpCacheEvictor(),
        databaseProvider,
    )

    val httpDataSourceFactory: DefaultHttpDataSource.Factory = DefaultHttpDataSource.Factory()
        .setUserAgent(USER_AGENT)
        .setAllowCrossProtocolRedirects(true) // podcast trackers often redirect http <-> https
        .setConnectTimeoutMs(20_000)
        .setReadTimeoutMs(30_000)

    /** Reads downloaded bytes from cache, streams the rest. Streaming does not write into the download cache. */
    val playbackDataSourceFactory: CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(downloadCache)
        .setUpstreamDataSourceFactory(DefaultDataSource.Factory(context, httpDataSourceFactory))
        .setCacheWriteDataSinkFactory(null)

    val downloadManager = DownloadManager(
        context, databaseProvider, downloadCache, httpDataSourceFactory, Executors.newFixedThreadPool(2),
    ).apply { maxParallelDownloads = 2 }

    /**
     * What to play for [episode]: its downloaded copy whenever there is one, wherever play was tapped.
     * The copy is filed under the address it was downloaded from, which the feed may since have changed.
     */
    suspend fun sourceFor(episode: EpisodeEntity): String = withContext(Dispatchers.IO) {
        val download = runCatching { downloadManager.downloadIndex.getDownload(episode.id) }.getOrNull()
        if (download?.state == Download.STATE_COMPLETED || download?.state == Download.STATE_DOWNLOADING) download.request.uri.toString()
        else episode.audioUrl
    }
}
