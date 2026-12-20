package app.podcatcher.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.podcatcher.data.db.EpisodeEntity
import app.podcatcher.data.db.EpisodeJson
import app.podcatcher.ui.EpisodeActions
import app.podcatcher.ui.EpisodeCard
import app.podcatcher.ui.EpisodeContext

/** Queue, Downloads and History. */
@Composable
fun ActivityScreen(
    queue: List<EpisodeEntity>,
    ctx: EpisodeContext,
    actions: EpisodeActions,
    onMoveInQueue: (String, Int) -> Unit,
    onClearHistory: () -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val titles = listOf("Queue", "Downloads", "History")

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Activity") },
            actions = {
                if (tab == 2) IconButton(onClick = onClearHistory) { Icon(Icons.Filled.DeleteSweep, "Clear history") }
            },
        )
        PrimaryTabRow(selectedTabIndex = tab) {
            titles.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }) }
        }
        when (tab) {
            0 -> if (queue.isEmpty()) {
                EmptyState("Your queue is empty.\nTap the add-to-queue button on any episode.")
            } else LazyColumn {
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

            1 -> {
                val items = ctx.downloads.values.filter { it.episode != null }.sortedByDescending { it.episode!!.pubDate }
                if (items.isEmpty()) EmptyState("Downloaded episodes appear here and play without a connection.")
                else LazyColumn {
                    items(items, key = { it.id }) { item ->
                        EpisodeCard(item.episode!!, ctx, actions, showPodcast = true)
                        HorizontalDivider()
                    }
                }
            }

            else -> {
                val history = remember(ctx.states) {
                    ctx.states.values.filter { it.updatedAt > 0 }
                        .sortedByDescending { it.updatedAt }
                        .mapNotNull { EpisodeJson.decode(it.episodeJson) }
                }
                if (history.isEmpty()) EmptyState("Episodes you listen to appear here.")
                else LazyColumn {
                    items(history, key = { it.id }) { ep ->
                        EpisodeCard(ep, ctx, actions, showPodcast = true)
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
