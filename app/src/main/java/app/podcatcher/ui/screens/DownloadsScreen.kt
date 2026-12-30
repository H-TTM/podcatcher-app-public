package app.podcatcher.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcatcher.playback.DownloadStatus
import app.podcatcher.ui.Artwork
import app.podcatcher.ui.DownloadButton
import app.podcatcher.ui.EpisodeArtwork
import app.podcatcher.ui.EpisodeActions
import app.podcatcher.ui.EpisodeContext
import app.podcatcher.ui.LightningBlue
import app.podcatcher.ui.OnBanner
import app.podcatcher.ui.formatMinutes
import app.podcatcher.ui.rememberAdStatus
import app.podcatcher.ui.formatDate
import app.podcatcher.ui.listenProgress
import app.podcatcher.ui.ListenProgressBar

/**
 * Everything downloaded, newest episode first, with air date, played status and a progress bar.
 * Hold one to select several and delete them together. [onSelecting] says when the blue banner is up.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DownloadsScreen(ctx: EpisodeContext, actions: EpisodeActions, onSelecting: (Boolean) -> Unit = {}, onBack: () -> Unit) {
    val items = ctx.downloads.values.filter { it.episode != null }.sortedByDescending { it.episode!!.pubDate }
    var picked by rememberSaveable { mutableStateOf(emptySet<String>()) }
    // Anything deleted some other way drops out of the selection.
    val selected = items.map { it.id }.filter { it in picked }
    val selecting = selected.isNotEmpty()
    val toggle = { id: String -> picked = if (id in picked) picked - id else picked + id }
    val haptics = LocalHapticFeedback.current
    BackHandler(enabled = selecting) { picked = emptySet() }
    LaunchedEffect(selecting) { onSelecting(selecting) }
    DisposableEffect(Unit) { onDispose { onSelecting(false) } }

    Column(Modifier.fillMaxSize()) {
        if (selecting) TopAppBar(
            title = { Text("${selected.size} selected", fontWeight = FontWeight.Medium) },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = LightningBlue, titleContentColor = OnBanner, actionIconContentColor = OnBanner,
            ),
            actions = {
                IconButton(onClick = {
                    selected.forEach(actions.removeDownload)
                    picked = emptySet()
                }) { Icon(Icons.Filled.Delete, "Delete selected downloads") }
                TextButton(onClick = { picked = emptySet() }, colors = ButtonDefaults.textButtonColors(contentColor = OnBanner)) {
                    Text("Cancel")
                }
            },
        ) else TopAppBar(title = { Text("Downloads") }, navigationIcon = { BackButton(onBack) })
        if (items.isEmpty()) {
            EmptyState("Nothing downloaded yet.\nTap the download button next to any episode.")
            return@Column
        }
        LazyColumn {
            items(items, key = { it.id }) { item ->
                val ep = item.episode!!
                val state = ctx.states[ep.id]
                val isCurrent = ctx.player.mediaId == ep.id
                val positionMs = if (isCurrent) ctx.player.positionMs else state?.positionMs ?: 0
                val durationMs = state?.durationMs?.takeIf { it > 0 } ?: (ep.durationSec * 1000)
                val played = state?.completed == true && !isCurrent

                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(if (ep.id in selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .combinedClickable(
                            onLongClickLabel = "Select",
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (ep.id !in picked) toggle(ep.id)
                            },
                            onClick = { if (selecting) toggle(ep.id) else actions.openEpisode(ep) },
                        )
                        .semantics { if (selecting) this.selected = ep.id in selected }
                        .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    EpisodeArtwork(ep.imageUrl, 56.dp, played)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(
                            ep.podcastTitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            ep.title,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (played) FontWeight.Normal else FontWeight.SemiBold,
                            color = if (played) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        listenProgress(ep, ctx)?.let { ListenProgressBar(it, Modifier.padding(top = 6.dp)) }
                        rememberAdStatus(ctx.adScans[ep.id], item.status == DownloadStatus.COMPLETED)?.let {
                            Text(
                                it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        app.podcatcher.ui.AdCheckProgress(ctx.adScans[ep.id], Modifier.padding(top = 4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                            formatDate(ep.pubDate)?.let {
                                StatusText(it)
                                StatusText("  ·  ")
                            }
                            when {
                                item.status == DownloadStatus.DOWNLOADING || item.status == DownloadStatus.QUEUED ->
                                    StatusText("Downloading ${item.percent.toInt()}%")
                                item.status == DownloadStatus.FAILED ->
                                    StatusText("Download failed", MaterialTheme.colorScheme.error)
                                played -> {
                                    Icon(Icons.Filled.CheckCircle, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(Modifier.width(4.dp))
                                    StatusText("Played")
                                }
                                positionMs > 0 && durationMs > 0 ->
                                    StatusText("${formatMinutes(durationMs - positionMs)} left", MaterialTheme.colorScheme.primary)
                                else -> {
                                    Spacer(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                                    Spacer(Modifier.width(6.dp))
                                    StatusText("Unplayed", MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                    if (selecting) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        if (ep.id in selected) Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                        else Icon(Icons.Outlined.Circle, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else DownloadButton(item, onDownload = { actions.download(ep) }, onRemove = { actions.removeDownload(ep.id) })
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun StatusText(text: String, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = color)
}
