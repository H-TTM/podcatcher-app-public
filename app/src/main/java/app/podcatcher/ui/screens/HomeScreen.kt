package app.podcatcher.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.podcatcher.data.PodcastRepository
import app.podcatcher.data.db.SubscriptionWithLatest
import app.podcatcher.ui.Artwork
import app.podcatcher.ui.formatAge
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HomeViewModel(private val repo: PodcastRepository) : ViewModel() {
    val podcasts: StateFlow<List<SubscriptionWithLatest>?> =
        repo.subscriptionsByLatest().stateIn(viewModelScope, SharingStarted.Eagerly, null)
    var refreshing by mutableStateOf(false); private set

    init { refresh() }

    fun refresh() {
        if (refreshing) return
        viewModelScope.launch {
            refreshing = true
            try { repo.refreshAll() } finally { refreshing = false }
        }
    }
}

/** Subscribed podcasts, newest episode first, with how long ago it came out. */
@Composable
fun HomeScreen(
    repo: PodcastRepository,
    onOpenPodcast: (String) -> Unit,
    onExplore: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val vm = viewModel { HomeViewModel(repo) }
    val podcasts by vm.podcasts.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Podcatcher") },
            actions = { IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, "Settings") } },
        )
        val list = podcasts ?: return@Column
        if (list.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "Podcasts you subscribe to appear here.",
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = onExplore, modifier = Modifier.padding(top = 16.dp)) { Text("Explore podcasts") }
            }
            return@Column
        }
        PullToRefreshBox(isRefreshing = vm.refreshing, onRefresh = vm::refresh, modifier = Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize()) {
                items(list, key = { it.sub.feedUrl }) { item ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onOpenPodcast(item.sub.feedUrl) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Artwork(item.sub.imageUrl, 64.dp, corner = 10.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                            Text(
                                item.sub.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            item.sub.author?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Text(
                            formatAge(item.lastEpisodeAt ?: 0),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}
