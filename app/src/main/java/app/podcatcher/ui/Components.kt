package app.podcatcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.text.HtmlCompat
import app.podcatcher.data.db.EpisodeEntity
import app.podcatcher.playback.DownloadItem
import app.podcatcher.playback.DownloadStatus
import coil.compose.AsyncImage
import java.text.DateFormat
import java.util.Date

class EpisodeActions(
    val play: (EpisodeEntity) -> Unit,
    val togglePlayPause: () -> Unit,
    val download: (EpisodeEntity) -> Unit,
    val removeDownload: (String) -> Unit,
)

@Composable
fun Artwork(url: String?, size: Dp, modifier: Modifier = Modifier) {
    AsyncImage(
        model = url,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    )
}

@Composable
fun EpisodeRow(
    episode: EpisodeEntity,
    download: DownloadItem?,
    player: PlayerUiState,
    actions: EpisodeActions,
    showPodcast: Boolean = false,
) {
    val isCurrent = player.mediaId == episode.id
    ListItem(
        overlineContent = if (showPodcast) {
            { Text(episode.podcastTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        } else null,
        headlineContent = { Text(episode.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            val meta = listOfNotNull(formatDate(episode.pubDate), formatDuration(episode.durationSec)).joinToString(" · ")
            if (meta.isNotEmpty()) Text(meta)
        },
        leadingContent = {
            IconButton(onClick = { if (isCurrent) actions.togglePlayPause() else actions.play(episode) }) {
                Icon(
                    if (isCurrent && player.isPlaying) Icons.Filled.PauseCircle else Icons.Filled.PlayCircle,
                    contentDescription = if (isCurrent && player.isPlaying) "Pause" else "Play",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(40.dp),
                )
            }
        },
        trailingContent = {
            DownloadButton(download, onDownload = { actions.download(episode) }, onRemove = { actions.removeDownload(episode.id) })
        },
    )
}

@Composable
private fun DownloadButton(item: DownloadItem?, onDownload: () -> Unit, onRemove: () -> Unit) {
    var confirmDelete by remember { mutableStateOf(false) }
    when (item?.status) {
        null -> IconButton(onClick = onDownload) { Icon(Icons.Filled.Download, "Download") }
        DownloadStatus.FAILED -> IconButton(onClick = onDownload) {
            Icon(Icons.Filled.ErrorOutline, "Download failed, retry", tint = MaterialTheme.colorScheme.error)
        }
        DownloadStatus.COMPLETED -> IconButton(onClick = { confirmDelete = true }) {
            Icon(Icons.Filled.DownloadDone, "Downloaded", tint = MaterialTheme.colorScheme.primary)
        }
        DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> IconButton(onClick = onRemove) {
            Box(contentAlignment = Alignment.Center) {
                if (item.percent > 0f) {
                    CircularProgressIndicator(progress = { item.percent / 100f }, modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                } else {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                }
                Icon(Icons.Filled.Close, "Cancel download", modifier = Modifier.size(14.dp))
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete download?") },
            text = { Text("The episode will be removed from this device.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onRemove() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

fun formatDate(epochMs: Long): String? =
    if (epochMs <= 0) null else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(epochMs))

fun formatDuration(seconds: Long): String? {
    if (seconds <= 0) return null
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

fun formatClock(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun String.stripHtml(): String =
    HtmlCompat.fromHtml(this, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim()
