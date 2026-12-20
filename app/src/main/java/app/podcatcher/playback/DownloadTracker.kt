package app.podcatcher.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import app.podcatcher.data.db.EpisodeEntity
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

enum class DownloadStatus { QUEUED, DOWNLOADING, COMPLETED, FAILED }

data class DownloadItem(
    val id: String,
    val status: DownloadStatus,
    val percent: Float,
    val episode: EpisodeEntity?,
    val startedAt: Long = 0,
)

/** Exposes Media3 download state as a Compose-friendly StateFlow keyed by episode id. */
@OptIn(UnstableApi::class)
class DownloadTracker(
    private val context: Context,
    private val manager: DownloadManager,
    private val onCompleted: (String) -> Unit = {},
    private val onRemoved: (String) -> Unit = {},
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _items = MutableStateFlow<Map<String, DownloadItem>>(emptyMap())
    val items: StateFlow<Map<String, DownloadItem>> = _items.asStateFlow()

    init {
        manager.addListener(object : DownloadManager.Listener {
            override fun onInitialized(downloadManager: DownloadManager) = reloadAll()
            override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) {
                val wasComplete = _items.value[download.request.id]?.status == DownloadStatus.COMPLETED
                put(download)
                if (download.state == Download.STATE_COMPLETED && !wasComplete) onCompleted(download.request.id)
            }
            override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
                _items.update { it - download.request.id }
                onRemoved(download.request.id)
            }
        })
        if (manager.isInitialized) reloadAll()

        // Progress isn't pushed through the listener; poll active downloads.
        MainScope().launch {
            while (isActive) {
                delay(1_000)
                manager.currentDownloads.filter { it.state == Download.STATE_DOWNLOADING }.forEach(::put)
            }
        }
    }

    fun download(episode: EpisodeEntity) {
        val request = DownloadRequest.Builder(episode.id, episode.audioUrl.toUri())
            .setData(json.encodeToString(EpisodeEntity.serializer(), episode).toByteArray())
            .build()
        DownloadService.sendAddDownload(context, PodcastDownloadService::class.java, request, false)
    }

    fun remove(episodeId: String) {
        DownloadService.sendRemoveDownload(context, PodcastDownloadService::class.java, episodeId, false)
    }

    private fun reloadAll() {
        val map = mutableMapOf<String, DownloadItem>()
        manager.downloadIndex.getDownloads().use { cursor ->
            while (cursor.moveToNext()) cursor.download.toItem()?.let { map[it.id] = it }
        }
        _items.value = map
    }

    private fun put(download: Download) {
        val item = download.toItem()
        _items.update { if (item == null) it - download.request.id else it + (item.id to item) }
    }

    private fun Download.toItem(): DownloadItem? {
        val status = when (state) {
            Download.STATE_QUEUED, Download.STATE_RESTARTING, Download.STATE_STOPPED -> DownloadStatus.QUEUED
            Download.STATE_DOWNLOADING -> DownloadStatus.DOWNLOADING
            Download.STATE_COMPLETED -> DownloadStatus.COMPLETED
            Download.STATE_FAILED -> DownloadStatus.FAILED
            else -> return null // removing
        }
        val episode = runCatching {
            json.decodeFromString(EpisodeEntity.serializer(), String(request.data, Charsets.UTF_8))
        }.getOrNull()
        return DownloadItem(request.id, status, percentDownloaded.coerceAtLeast(0f), episode, startTimeMs)
    }
}
