package app.podcatcher.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.podcatcher.data.FeedDto
import app.podcatcher.data.PodcastRepository
import app.podcatcher.ui.Artwork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class SearchViewModel(private val repo: PodcastRepository) : ViewModel() {
    var query by mutableStateOf("")
    var results by mutableStateOf<List<FeedDto>>(emptyList()); private set
    var loading by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var searched by mutableStateOf(false); private set
    private var job: Job? = null

    fun search() {
        val q = query.trim()
        if (q.isEmpty()) return
        job?.cancel()
        job = viewModelScope.launch {
            loading = true
            error = null
            try {
                results = repo.search(q)
                searched = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Search failed"
            } finally {
                loading = false
            }
        }
    }
}

@Composable
fun SearchScreen(repo: PodcastRepository, onOpen: (String) -> Unit, onOpenSettings: () -> Unit) {
    val vm = viewModel { SearchViewModel(repo) }
    val focus = LocalFocusManager.current
    var showAddFeed by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Search") },
            actions = {
                IconButton(onClick = { showAddFeed = true }) { Icon(Icons.Filled.AddLink, "Add by RSS link") }
                IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, "Settings") }
            },
        )
        OutlinedTextField(
            value = vm.query,
            onValueChange = { vm.query = it },
            placeholder = { Text("Podcast name or topic") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            singleLine = true,
            supportingText = {
                Text(if (repo.usesPodcastIndex) "Searching Podcast Index" else "Searching Apple Podcasts directory")
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { vm.search(); focus.clearFocus() }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
        when {
            vm.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            vm.error != null -> Text(vm.error!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            vm.searched && vm.results.isEmpty() -> EmptyState("No podcasts found.")
            else -> LazyColumn {
                items(vm.results, key = { it.id.toString() + it.url }) { feed ->
                    ListItem(
                        headlineContent = { Text(feed.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = if (feed.author.isNotBlank()) {
                            { Text(feed.author, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        } else null,
                        leadingContent = { Artwork(feed.imageUrl, 56.dp) },
                        modifier = Modifier.clickable { onOpen(feed.url) },
                    )
                }
            }
        }
    }

    if (showAddFeed) {
        AddFeedDialog(onDismiss = { showAddFeed = false }, onAdd = { url -> showAddFeed = false; onOpen(url) })
    }
}

@Composable
private fun AddFeedDialog(onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var url by rememberSaveable { mutableStateOf("") }
    val normalized = url.trim().let { if (it.isNotEmpty() && !it.contains("://")) "https://$it" else it }
    val valid = normalized.startsWith("http://") || normalized.startsWith("https://")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add by RSS link") },
        text = {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                placeholder = { Text("https://example.com/feed.xml") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { if (valid) onAdd(normalized) }),
            )
        },
        confirmButton = { TextButton(onClick = { onAdd(normalized) }, enabled = valid) { Text("Open") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
