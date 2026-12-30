package app.podcatcher.ui

import androidx.compose.material.icons.outlined.ArrowCircleDown
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Subtitles
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistAddCheck
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.text.HtmlCompat
import androidx.palette.graphics.Palette
import app.podcatcher.ads.AdScan
import app.podcatcher.ads.AdScanStatus
import app.podcatcher.ads.AdSource
import app.podcatcher.data.db.EpisodeEntity
import app.podcatcher.data.db.EpisodeStateEntity
import app.podcatcher.playback.DownloadItem
import app.podcatcher.playback.DownloadStatus
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Everything an episode row needs to know about the app's state. */
data class EpisodeContext(
    val player: PlayerUiState,
    val downloads: Map<String, DownloadItem>,
    val states: Map<String, EpisodeStateEntity>,
    val queuedIds: Set<String>,
    val queueEnabled: Boolean = false,
    val adScans: Map<String, AdScan> = emptyMap(),
    /** Episodes in the eval set (ad skips you confirmed were right). */
    val evalCases: Map<String, app.podcatcher.ads.EvalCase> = emptyMap(),
)

class EpisodeActions(
    val play: (EpisodeEntity) -> Unit,
    val togglePlayPause: () -> Unit,
    val download: (EpisodeEntity) -> Unit,
    val removeDownload: (String) -> Unit,
    val addToQueue: (EpisodeEntity) -> Unit,
    val removeFromQueue: (String) -> Unit,
    val setPlayed: (EpisodeEntity, Boolean) -> Unit,
    val openEpisode: (EpisodeEntity) -> Unit,
    val openPodcast: (String) -> Unit,
    /** Check an episode for ads now; true also allows mobile data. */
    val scanAds: (String, Boolean) -> Unit = { _, _ -> },
    val approveAds: (EpisodeEntity) -> Unit = {},
    val unapproveAds: (String) -> Unit = {},
)

private fun earlyAds(scan: AdScan) = when (val n = scan.segments.size) {
    0 -> " (no ads so far)"
    else -> " ($n ad${if (n == 1) "" else "s"} skipped so far)"
}

/** What a waiting ad check is waiting for. */
enum class AdWait { DOWNLOAD, INTERNET, WIFI, RETRY, TURN }

fun adWait(scan: AdScan, downloaded: Boolean, network: NetworkKind): AdWait = when {
    !downloaded -> AdWait.DOWNLOAD
    network == NetworkKind.NONE -> AdWait.INTERNET
    scan.needsWifi && network == NetworkKind.METERED -> AdWait.WIFI
    scan.retryAtMs != null -> AdWait.RETRY
    else -> AdWait.TURN
}

fun adWaitText(scan: AdScan, wait: AdWait, now: Long): String {
    val reason = when (wait) {
        AdWait.DOWNLOAD -> if (scan.partialUpToSec != null) "still checking the rest" else "Checks for ads after the download"
        AdWait.INTERNET -> "Waiting for an internet connection"
        AdWait.WIFI -> "Waiting for Wi-Fi"
        AdWait.RETRY -> {
            val minutes = ((scan.retryAtMs ?: now) - now + 59_999) / 60_000
            "${scan.error ?: "Something went wrong"}, trying again " + if (minutes > 0) "in about $minutes min" else "soon"
        }
        AdWait.TURN -> if (scan.partialUpToSec != null) "still checking the rest" else "Ad check starting soon"
    }
    val start = scan.partialUpToSec?.let { "First ${(it / 60).toInt()} min ready" + earlyAds(scan) + " · " }.orEmpty()
    return start + reason
}

/** The ad status line, which for a waiting check says what it's waiting for. */
@Composable
fun rememberAdStatus(scan: AdScan?, downloaded: Boolean): String? {
    if (scan?.status != AdScanStatus.WAITING) return adStatusText(scan)
    val network by rememberNetworkKind()
    val now by produceState(System.currentTimeMillis(), scan.retryAtMs) {
        while (scan.retryAtMs != null) { value = System.currentTimeMillis(); delay(5_000) }
    }
    return adWaitText(scan, adWait(scan, downloaded, network), now)
}

/** One-line ad scan status, e.g. "3 ads · 4 min skipped". Null when there's nothing to say. */
private fun adStatusText(scan: AdScan?): String? = when (scan?.status) {
    null, AdScanStatus.WAITING -> null
    AdScanStatus.ANALYSING -> (scan.partialUpToSec?.let { upTo -> "First ${(upTo / 60).toInt()} min ready" + earlyAds(scan) + " · " } ?: "") +
        (scan.progress?.let { p ->
            "Checking for ads · step ${p.step} of ${p.steps}: ${p.label}" + (p.fraction?.let { " ${(it * 100).toInt()}%" } ?: "…")
        } ?: "Checking for ads…")
    AdScanStatus.FAILED -> "Ad check failed" + (scan.error?.let { ": $it" } ?: "")
    AdScanStatus.DONE -> (if (scan.segments.isEmpty()) "No ads found" else {
        val n = scan.segments.size
        "$n ad${if (n == 1) "" else "s"} skipped · " + formatAdLength(scan.totalMs)
    }) + (if (scan.source == AdSource.FEED_TRANSCRIPT) " · from show's transcript" else "") +
        (scan.usage?.takeIf { it.costUsd > 0 }?.let { " · ~" + app.podcatcher.ads.Gbp.format(it.costUsd) } ?: "")
}

/** A thin bar showing how far a running ad check has got. */
@Composable
fun AdCheckProgress(scan: AdScan?, modifier: Modifier = Modifier) {
    if (scan?.status != AdScanStatus.ANALYSING) return
    val p = scan.progress
    if (p == null) {
        androidx.compose.material3.LinearProgressIndicator(modifier.fillMaxWidth())
    } else {
        androidx.compose.material3.LinearProgressIndicator(progress = { p.overall }, modifier = modifier.fillMaxWidth())
    }
}

/** Small "Transcript" tag for episodes whose feed publishes a timed transcript. */
@Composable
fun TranscriptTag(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Subtitles, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.tertiary)
        Text(
            "Transcript", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

fun formatAdLength(ms: Long): String {
    val sec = (ms / 1000).coerceAtLeast(1)
    return if (sec < 60) "${sec}s" else "${sec / 60}m ${sec % 60}s"
}

@Composable
fun Artwork(url: String?, size: Dp, modifier: Modifier = Modifier, corner: Dp = 8.dp) {
    AsyncImage(
        model = url,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    )
}

private val PlayedGreen = Color(0xFF34A853)

/** Episode artwork with a small green tick in the corner once played. */
@Composable
fun EpisodeArtwork(url: String?, size: Dp, played: Boolean, corner: Dp = 8.dp) {
    Box {
        Artwork(url, size, corner = corner)
        if (played) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(3.dp)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(PlayedGreen),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Check, "Played", tint = Color.White, modifier = Modifier.size(14.dp))
            }
        }
    }
}

private val artworkColors = ConcurrentHashMap<String, Color>()

/** Vibrant colour picked from a podcast's artwork, used to tint headers and the player. */
@Composable
fun rememberArtworkColor(url: String?): Color? {
    val context = LocalContext.current
    var color by remember(url) { mutableStateOf(url?.let { artworkColors[it] }) }
    LaunchedEffect(url) {
        if (url == null || color != null) return@LaunchedEffect
        val result = context.imageLoader.execute(
            ImageRequest.Builder(context).data(url).allowHardware(false).size(128).build()
        )
        val bitmap = (result.drawable as? BitmapDrawable)?.bitmap ?: return@LaunchedEffect
        val palette = withContext(Dispatchers.Default) { Palette.from(bitmap).generate() }
        val swatch = palette.vibrantSwatch ?: palette.dominantSwatch ?: return@LaunchedEffect
        Color(swatch.rgb).also { artworkColors[url] = it; color = it }
    }
    return color
}

/**
 * Episode card: date, title, two lines of show notes, then a play pill showing time left,
 * plus queue, download and overflow actions.
 */
@Composable
fun EpisodeCard(
    episode: EpisodeEntity,
    ctx: EpisodeContext,
    actions: EpisodeActions,
    showPodcast: Boolean = false,
    showDownloadStatus: Boolean = false,
    extraMenuItems: List<Pair<String, () -> Unit>> = emptyList(),
) {
    val state = ctx.states[episode.id]
    val snippet = remember(episode.description) { episode.description?.stripHtml()?.take(300).orEmpty() }

    Column(
        Modifier
            .fillMaxWidth()
            .clickable { actions.openEpisode(episode) }
            .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 4.dp)
    ) {
        if (showPodcast) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 12.dp)) {
                Artwork(episode.imageUrl, 40.dp)
                Column(Modifier.padding(start = 12.dp)) {
                    Text(episode.podcastTitle, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    formatDate(episode.pubDate)?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        } else {
            formatDate(episode.pubDate)?.let {
                Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(
            episode.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp, end = 12.dp),
        )
        if (snippet.isNotEmpty()) {
            Text(
                snippet,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp, end = 12.dp),
            )
        }
        if (showDownloadStatus) ctx.downloads[episode.id]?.let { DownloadStatusLine(it, ctx.adScans[episode.id]) }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            PlayPill(episode, state, ctx.player, actions)
            Spacer(Modifier.width(4.dp))
            if (ctx.queueEnabled) QueueButton(episode, ctx, actions)
            DownloadButton(ctx.downloads[episode.id], onDownload = { actions.download(episode) }, onRemove = { actions.removeDownload(episode.id) })
            Spacer(Modifier.weight(1f))
            EpisodeMenu(episode, ctx, actions, showPodcast, extraMenuItems)
        }
    }
}

/** How a download is getting on, then its ad check: "Downloading 45%", "Checking for ads…", "3 ads skipped". */
@Composable
private fun DownloadStatusLine(item: DownloadItem, scan: AdScan?) {
    val text = when (item.status) {
        DownloadStatus.QUEUED -> "Waiting to download"
        DownloadStatus.DOWNLOADING -> "Downloading ${item.percent.toInt()}%" +
            (scan?.partialUpToSec?.let { " · first ${(it / 60).toInt()} min ready" } ?: "")
        DownloadStatus.FAILED -> "Download failed"
        DownloadStatus.COMPLETED -> rememberAdStatus(scan, downloaded = true) ?: "Downloaded"
    }
    val failed = item.status == DownloadStatus.FAILED
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 6.dp, end = 12.dp),
    )
    if (item.status == DownloadStatus.COMPLETED) AdCheckProgress(scan, Modifier.padding(top = 4.dp, end = 12.dp))
}

/** Queue, download and overflow buttons for an episode. */
@Composable
fun EpisodeActionIcons(
    episode: EpisodeEntity,
    ctx: EpisodeContext,
    actions: EpisodeActions,
    showGoToPodcast: Boolean,
    extraMenuItems: List<Pair<String, () -> Unit>> = emptyList(),
) {
    if (ctx.queueEnabled) QueueButton(episode, ctx, actions)
    DownloadButton(ctx.downloads[episode.id], onDownload = { actions.download(episode) }, onRemove = { actions.removeDownload(episode.id) })
    EpisodeMenu(episode, ctx, actions, showGoToPodcast, extraMenuItems)
}

/** The ⋮ menu: mark as played, go to podcast, and any extras. */
@Composable
fun EpisodeMenu(
    episode: EpisodeEntity,
    ctx: EpisodeContext,
    actions: EpisodeActions,
    showGoToPodcast: Boolean = false,
    extraMenuItems: List<Pair<String, () -> Unit>> = emptyList(),
) {
    val completed = ctx.states[episode.id]?.completed == true
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More options", tint = MaterialTheme.colorScheme.primary) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            extraMenuItems.forEach { (label, action) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; action() })
            }
            DropdownMenuItem(
                text = { Text(if (completed) "Mark as unplayed" else "Mark as played") },
                onClick = { menu = false; actions.setPlayed(episode, !completed) },
            )
            if (showGoToPodcast) {
                DropdownMenuItem(text = { Text("Go to podcast") }, onClick = { menu = false; actions.openPodcast(episode.feedUrl) })
            }
        }
    }
}

@Composable
fun QueueButton(episode: EpisodeEntity, ctx: EpisodeContext, actions: EpisodeActions) {
    val queued = episode.id in ctx.queuedIds
    IconButton(onClick = { if (queued) actions.removeFromQueue(episode.id) else actions.addToQueue(episode) }) {
        if (queued) Icon(Icons.AutoMirrored.Filled.PlaylistAddCheck, "Remove from queue", tint = MaterialTheme.colorScheme.primary)
        else Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "Add to queue", tint = MaterialTheme.colorScheme.primary)
    }
}

/** Rounded play button that shows duration, time left, or "Played". */
@Composable
fun PlayPill(episode: EpisodeEntity, state: EpisodeStateEntity?, player: PlayerUiState, actions: EpisodeActions) {
    val isCurrent = player.mediaId == episode.id
    val playing = isCurrent && player.isPlaying
    val durationMs = when {
        isCurrent && player.durationMs > 0 -> player.durationMs
        state != null && state.durationMs > 0 -> state.durationMs
        else -> episode.durationSec * 1000
    }
    val positionMs = if (isCurrent) player.positionMs else state?.positionMs ?: 0
    val completed = state?.completed == true && !isCurrent
    val inProgress = !completed && positionMs > 0 && durationMs > 0
    val label = when {
        completed -> "Played"
        inProgress -> "${formatMinutes(durationMs - positionMs)} left"
        durationMs > 0 -> formatMinutes(durationMs)
        else -> "Play"
    }
    val accent = MaterialTheme.colorScheme.primary

    Surface(
        onClick = { if (isCurrent) actions.togglePlayPause() else actions.play(episode) },
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = androidx.compose.foundation.BorderStroke(1.dp, if (isCurrent) accent else MaterialTheme.colorScheme.outline),
    ) {
        Row(Modifier.padding(start = 8.dp, end = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                when {
                    playing -> Icons.Outlined.PauseCircle
                    completed -> Icons.Outlined.CheckCircle
                    else -> Icons.Outlined.PlayCircle
                },
                contentDescription = if (playing) "Pause" else "Play",
                tint = accent,
                modifier = Modifier.size(24.dp),
            )
            if (inProgress) {
                LinearProgressIndicator(
                    progress = { (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) },
                    color = accent,
                    trackColor = accent.copy(alpha = 0.3f),
                    drawStopIndicator = {},
                    modifier = Modifier.padding(start = 8.dp).width(28.dp).height(3.dp),
                )
            }
            Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
fun DownloadButton(item: DownloadItem?, onDownload: () -> Unit, onRemove: () -> Unit) {
    var confirmDelete by remember { mutableStateOf(false) }
    when (item?.status) {
        null -> IconButton(onClick = onDownload) { Icon(Icons.Outlined.ArrowCircleDown, "Download", tint = MaterialTheme.colorScheme.primary) }
        DownloadStatus.FAILED -> IconButton(onClick = onDownload) {
            Icon(Icons.Filled.ErrorOutline, "Download failed, retry", tint = MaterialTheme.colorScheme.error)
        }
        DownloadStatus.COMPLETED -> IconButton(onClick = { confirmDelete = true }) {
            Icon(Icons.Filled.DownloadDone, "Downloaded", tint = MaterialTheme.colorScheme.primary)
        }
        DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> IconButton(onClick = onRemove) {
            Box(contentAlignment = Alignment.Center) {
                if (item.percent > 0f) {
                    CircularProgressIndicator(progress = { item.percent / 100f }, modifier = Modifier.size(26.dp), strokeWidth = 3.dp)
                } else {
                    CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 3.dp)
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

fun formatDate(epochMs: Long): String? {
    if (epochMs <= 0) return null
    val ageDays = TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - epochMs)
    return when {
        ageDays < 1 -> "Today"
        ageDays < 2 -> "Yesterday"
        ageDays < 7 -> "$ageDays days ago"
        else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(epochMs))
    }
}

/** How far through an episode the listener is (0..1), or null if never started. */
fun listenProgress(episode: EpisodeEntity, ctx: EpisodeContext): Float? {
    val state = ctx.states[episode.id]
    val isCurrent = ctx.player.mediaId == episode.id
    if (state?.completed == true && !isCurrent) return 1f
    val position = if (isCurrent) ctx.player.positionMs else state?.positionMs ?: 0
    val duration = when {
        isCurrent && ctx.player.durationMs > 0 -> ctx.player.durationMs
        state != null && state.durationMs > 0 -> state.durationMs
        else -> episode.durationSec * 1000
    }
    if (position <= 0 || duration <= 0) return null
    return (position.toFloat() / duration).coerceIn(0f, 1f)
}

/** Episode length, e.g. 45m or 1h 5m. */
fun episodeLength(episode: EpisodeEntity, ctx: EpisodeContext): String? {
    val ms = ctx.states[episode.id]?.durationMs?.takeIf { it > 0 } ?: (episode.durationSec * 1000)
    if (ms <= 0) return null
    val totalMin = ((ms + 30_000) / 60_000).coerceAtLeast(1)
    val h = totalMin / 60
    val m = totalMin % 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

/** Thin bar showing how much of an episode has been listened to. */
@Composable
fun ListenProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    LinearProgressIndicator(
        progress = { fraction },
        drawStopIndicator = {},
        gapSize = 0.dp,
        trackColor = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
    )
}

/** Compact age such as 5m, 3h, 2d, 1w, 4mo, 2y. */
fun formatAge(epochMs: Long, now: Long = System.currentTimeMillis()): String {
    if (epochMs <= 0) return ""
    val minutes = ((now - epochMs) / 60_000).coerceAtLeast(0)
    val hours = minutes / 60
    val days = hours / 24
    return when {
        minutes < 60 -> "${minutes.coerceAtLeast(1)}m"
        hours < 24 -> "${hours}h"
        days < 7 -> "${days}d"
        days < 30 -> "${days / 7}w"
        days < 365 -> "${days / 30}mo"
        else -> "${days / 365}y"
    }
}

fun formatMinutes(ms: Long): String {
    val totalMin = ((ms + 59_999) / 60_000).coerceAtLeast(1)
    val h = totalMin / 60
    val m = totalMin % 60
    return when {
        h > 0 && m > 0 -> "$h hr $m min"
        h > 0 -> "$h hr"
        else -> "$m min"
    }
}

fun formatClock(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun String.stripHtml(): String =
    HtmlCompat.fromHtml(this, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().replace(Regex("\\s+"), " ").trim()
