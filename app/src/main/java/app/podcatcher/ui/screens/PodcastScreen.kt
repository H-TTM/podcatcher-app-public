package app.podcatcher.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.podcatcher.data.PodcastHeader
import app.podcatcher.data.PodcastRepository
import app.podcatcher.data.db.EpisodeEntity
import app.podcatcher.playback.DownloadItem
import app.podcatcher.ui.Artwork
import app.podcatcher.ui.EpisodeActions
import app.podcatcher.ui.EpisodeRow
import app.podcatcher.ui.PlayerUiState
import app.podcatcher.ui.stripHtml
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class PodcastViewModel(private val feedUrl: String, private val repo: PodcastRepository) : ViewModel() {
    val isSubscribed: StateFlow<Boolean> =
        repo.isSubscribed(feedUrl).stateIn(viewModelScope, SharingStarted.Eagerly, false)
    var header by mutableStateOf<PodcastHeader?>(null); private set
    var episodes by mutableStateOf<List<EpisodeEntity>>(emptyList()); private set
    var loading by mutableStateOf(true); private set
    var error by mutableStateOf<String?>(null); private set

    init { load() }

    fun load() {
        viewModelScope.launch {
            loading = true
            error = null
            repo.cachedPodcast(feedUrl)?.let { (h, eps) -> header = h; episodes = eps }
            try {
                val (h, eps) = repo.refreshPodcast(feedUrl)
                header = h
                episodes = eps
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (episodes.isEmpty()) error = "Couldn't load this feed: ${e.message}"
            } finally {
                loading = false
            }
        }
    }

    fun toggleSubscription() {
        val h = header ?: return
        viewModelScope.launch {
            if (isSubscribed.value) repo.unsubscribe(feedUrl) else repo.subscribe(h, episodes)
        }
    }
}

@Composable
fun PodcastScreen(
    feedUrl: String,
    repo: PodcastRepository,
    downloads: Map<String, DownloadItem>,
    player: PlayerUiState,
    actions: EpisodeActions,
    onBack: () -> Unit,
) {
    val vm = viewModel(key = feedUrl) { PodcastViewModel(feedUrl, repo) }
    val subscribed by vm.isSubscribed.collectAsStateWithLifecycle()
    val header = vm.header

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(header?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            },
        )
        LazyColumn(Modifier.fillMaxSize()) {
            if (header != null) {
                item { Header(header, subscribed, vm::toggleSubscription) }
            }
            if (vm.loading && vm.episodes.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            }
            vm.error?.let { msg ->
                item {
                    Column(Modifier.padding(16.dp)) {
                        Text(msg, color = MaterialTheme.colorScheme.error)
                        OutlinedButton(onClick = vm::load, modifier = Modifier.padding(top = 8.dp)) { Text("Retry") }
                    }
                }
            }
            items(vm.episodes, key = { it.id }) { ep ->
                EpisodeRow(ep, downloads[ep.id], player, actions)
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun Header(header: PodcastHeader, subscribed: Boolean, onToggle: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val description = remember(header.description) { header.description?.stripHtml().orEmpty() }
    Column(Modifier.padding(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Artwork(header.imageUrl, 120.dp)
            Column(Modifier.weight(1f)) {
                Text(header.title, style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                header.author?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (subscribed) {
                    OutlinedButton(onClick = onToggle, modifier = Modifier.padding(top = 8.dp)) { Text("Subscribed") }
                } else {
                    Button(onClick = onToggle, modifier = Modifier.padding(top = 8.dp)) { Text("Subscribe") }
                }
            }
        }
        if (description.isNotEmpty()) {
            Text(
                description,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(top = 12.dp)
                    .animateContentSize()
                    .clickable { expanded = !expanded },
            )
        }
    }
}
