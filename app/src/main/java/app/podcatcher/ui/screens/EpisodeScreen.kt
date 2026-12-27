package app.podcatcher.ui.screens

import app.podcatcher.ui.TranscriptTag
import androidx.compose.material3.TextButton
import app.podcatcher.ads.AdScanStatus
import app.podcatcher.playback.DownloadStatus
import app.podcatcher.ui.adStatusText

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.podcatcher.data.PodcastRepository
import app.podcatcher.data.db.EpisodeEntity
import app.podcatcher.ui.Artwork
import app.podcatcher.ui.EpisodeActionIcons
import app.podcatcher.ui.EpisodeActions
import app.podcatcher.ui.EpisodeContext
import app.podcatcher.ui.PlayPill
import app.podcatcher.ui.formatDate

/** Full episode page with show notes (links are tappable). */
@Composable
fun EpisodeScreen(
    episodeId: String,
    known: EpisodeEntity?,
    repo: PodcastRepository,
    ctx: EpisodeContext,
    actions: EpisodeActions,
    onBack: () -> Unit,
) {
    var episode by remember(episodeId) { mutableStateOf(known ?: ctx.downloads[episodeId]?.episode) }
    var missing by remember(episodeId) { mutableStateOf(false) }
    LaunchedEffect(episodeId) {
        if (episode == null) {
            episode = repo.findEpisode(episodeId)
            missing = episode == null
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {},
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        )
        val ep = episode
        if (ep == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (missing) Text("Episode not found") else CircularProgressIndicator()
            }
            return@Column
        }
        val linkColor = MaterialTheme.colorScheme.primary
        val notes = remember(ep.description, linkColor) {
            ep.description?.let {
                AnnotatedString.fromHtml(
                    it,
                    linkStyles = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)),
                )
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { actions.openPodcast(ep.feedUrl) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(ep.imageUrl, 64.dp)
                Column(Modifier.padding(start = 16.dp)) {
                    Text(ep.podcastTitle, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    formatDate(ep.pubDate)?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Text(
                ep.title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                PlayPill(ep, ctx.states[ep.id], ctx.player, actions)
                Spacer(Modifier.weight(1f))
                EpisodeActionIcons(ep, ctx, actions, showGoToPodcast = true)
            }
            if (ctx.downloads[ep.id]?.status == DownloadStatus.COMPLETED) {
                val scan = ctx.adScans[ep.id]
                val busy = scan?.status == AdScanStatus.WAITING || scan?.status == AdScanStatus.ANALYSING
                Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        adStatusText(scan) ?: "Not checked for ads",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (scan?.status == AdScanStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.weight(1f),
                    )
                    if (!busy) TextButton(onClick = { actions.scanAds(ep.id) }) {
                        Text(if (scan?.status == AdScanStatus.DONE) "Check again" else "Check for ads")
                    }
                }
                app.podcatcher.ui.AdCheckProgress(scan, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                if (scan?.status == AdScanStatus.DONE) {
                    val case = ctx.evalCases[ep.id]
                    Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (case != null) {
                            Text(
                                "✓ In eval set" + if (case.transcript.isEmpty()) " · getting transcript" else "",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { actions.unapproveAds(ep.id) }) { Text("Remove") }
                        } else {
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { actions.approveAds(ep) }) { Text("Skips were right") }
                        }
                    }
                }
                scan?.times?.takeIf { scan.status == AdScanStatus.DONE && it.totalMs > 0 }?.let { t ->
                    Text(
                        scanTimesText(t),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
            if (ep.transcriptUrl != null) TranscriptTag(Modifier.padding(start = 16.dp, top = 8.dp))
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            if (notes != null) {
                Text(notes, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
    }
}

private fun secs(ms: Long): String {
    val s = (ms + 500) / 1000
    return if (s < 60) "${s}s" else "${s / 60}m ${s % 60}s"
}

/** E.g. "Ready in 1m 12s: waited 2s · shrank 9s · sent 7.1 MB and transcribed 40s · found ads 21s". */
private fun scanTimesText(t: app.podcatcher.ads.ScanTimes): String = buildString {
    val listen = t.listenMs
    if (listen != null && listen < t.totalMs) {
        append(if (listen < 1000) "Ad-free from the moment it downloaded" else "Ad-free listening ${secs(listen)} after download")
        append(" (first 10 min checked early) · all done in ").append(secs(t.totalMs)).append(": ")
    } else append("Ready in ").append(secs(t.totalMs)).append(": ")
    val parts = mutableListOf<String>()
    if (t.waitMs >= 1000) parts += "waited ${secs(t.waitMs)}"
    if (t.shrinkMs > 0) parts += "shrank ${secs(t.shrinkMs)}"
    if (t.transcribeMs > 0) parts += (if (t.uploadBytes > 0) "sent %.1f MB, transcribed ".format(t.uploadBytes / 1e6) else "transcribed ") + secs(t.transcribeMs)
    if (t.readMs > 0) parts += "found ads ${secs(t.readMs)}"
    append(parts.joinToString(" · "))
}
