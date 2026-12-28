package app.podcatcher.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.podcatcher.data.db.EpisodeJson
import app.podcatcher.data.db.EpisodeEntity
import app.podcatcher.data.db.EpisodeStateEntity
import app.podcatcher.ui.EpisodeActions
import app.podcatcher.ui.EpisodeCard
import app.podcatcher.ui.EpisodeContext

/** The way in to your queue, downloads and listening history. */
@Composable
fun LibraryScreen(
    queue: List<EpisodeEntity>,
    ctx: EpisodeContext,
    onOpenQueue: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenHistory: () -> Unit,
) {
    val downloads = ctx.downloads.values.count { it.episode != null }
    val history = remember(ctx.states) { ctx.states.values.count(::inHistory) }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Library") })
        LibraryRow(Icons.AutoMirrored.Filled.QueueMusic, "Queue", if (ctx.queueEnabled) episodeCount(queue.size) else "Turned off", onOpenQueue)
        LibraryRow(Icons.Filled.DownloadForOffline, "Downloads", episodeCount(downloads), onOpenDownloads)
        LibraryRow(Icons.Filled.History, "History", episodeCount(history), onOpenHistory)
    }
}

private fun episodeCount(n: Int) = "$n episode${if (n == 1) "" else "s"}"

private fun inHistory(state: EpisodeStateEntity) = state.updatedAt > 0

@Composable
private fun LibraryRow(icon: ImageVector, title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(horizontal = 20.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider()
}

@Composable
fun QueueScreen(
    queue: List<EpisodeEntity>,
    ctx: EpisodeContext,
    actions: EpisodeActions,
    onMoveInQueue: (String, Int) -> Unit,
    onTurnOn: () -> Unit,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Queue") }, navigationIcon = { BackButton(onBack) })
        when {
            !ctx.queueEnabled -> Column(
                Modifier.fillMaxWidth().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "The queue is turned off.\nTurn it on to get an add-to-queue button on every episode.",
                    textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = onTurnOn, modifier = Modifier.padding(top = 16.dp)) { Text("Turn on queue") }
            }
            queue.isEmpty() -> EmptyState("Your queue is empty.\nTap the add-to-queue button on any episode.")
            else -> LazyColumn {
                items(queue, key = { it.id }) { ep ->
                    val index = queue.indexOf(ep)
                    val menu = buildList {
                        if (index > 0) add("Move up" to { onMoveInQueue(ep.id, -1) })
                        if (index < queue.lastIndex) add("Move down" to { onMoveInQueue(ep.id, 1) })
                    }
                    EpisodeCard(ep, ctx, actions, showPodcast = true, extraMenuItems = menu)
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
fun HistoryScreen(ctx: EpisodeContext, actions: EpisodeActions, onClear: () -> Unit, onBack: () -> Unit) {
    var confirmClear by remember { mutableStateOf(false) }
    val history = remember(ctx.states) {
        ctx.states.values.filter(::inHistory)
            .sortedByDescending { it.updatedAt }
            .mapNotNull { EpisodeJson.decode(it.episodeJson) }
    }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("History") },
            navigationIcon = { BackButton(onBack) },
            actions = {
                if (history.isNotEmpty()) IconButton(onClick = { confirmClear = true }) { Icon(Icons.Filled.DeleteSweep, "Clear history") }
            },
        )
        if (history.isEmpty()) EmptyState("Episodes you listen to appear here.")
        else LazyColumn {
            items(history, key = { it.id }) { ep ->
                EpisodeCard(ep, ctx, actions, showPodcast = true)
                HorizontalDivider()
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear history?") },
            text = { Text("This removes every episode from your listening history.") },
            confirmButton = { TextButton(onClick = { confirmClear = false; onClear() }) { Text("Clear") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
internal fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
}
