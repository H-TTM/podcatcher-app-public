package app.podcatcher.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.podcatcher.playback.DownloadItem
import app.podcatcher.ui.EpisodeActions
import app.podcatcher.ui.EpisodeRow
import app.podcatcher.ui.PlayerUiState

@Composable
fun DownloadsScreen(downloads: Map<String, DownloadItem>, player: PlayerUiState, actions: EpisodeActions) {
    val items = downloads.values.filter { it.episode != null }.sortedByDescending { it.episode!!.pubDate }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Downloads") })
        if (items.isEmpty()) {
            EmptyState("Downloaded episodes appear here and play without a connection.")
            return@Column
        }
        LazyColumn {
            items(items, key = { it.id }) { item ->
                EpisodeRow(item.episode!!, item, player, actions, showPodcast = true)
                HorizontalDivider()
            }
        }
    }
}
