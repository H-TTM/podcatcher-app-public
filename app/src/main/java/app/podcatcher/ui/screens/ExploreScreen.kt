package app.podcatcher.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.podcatcher.data.FeedDto
import app.podcatcher.data.PodcastCategory
import app.podcatcher.data.PodcastRepository
import app.podcatcher.data.TopPodcast
import app.podcatcher.ui.Artwork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class ExploreViewModel(private val repo: PodcastRepository) : ViewModel() {
    var query by mutableStateOf("")
    var results by mutableStateOf<List<FeedDto>>(emptyList()); private set
    var loading by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var searched by mutableStateOf(false); private set

    /** The chart being shown: a category, or null for the overall top podcasts. */
    var category by mutableStateOf<PodcastCategory?>(null); private set
    var top by mutableStateOf<List<TopPodcast>>(emptyList()); private set
    var topLoading by mutableStateOf(true); private set
    private val charts = mutableMapOf<PodcastCategory?, List<TopPodcast>>()
    private var chartJob: Job? = null
    var opening by mutableStateOf<Long?>(null); private set

    private var job: Job? = null

    init { showChart(null) }

    /** Shows a chart, loading it the first time (a failed load is tried again next time). */
    fun showChart(category: PodcastCategory?) {
        this.category = category
        chartJob?.cancel()
        val saved = charts[category]
        top = saved.orEmpty()
        topLoading = saved == null
        if (saved != null) return
        chartJob = viewModelScope.launch {
            val chart = try {
                repo.topPodcasts(category)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            if (chart.isNotEmpty()) charts[category] = chart
            top = chart
            topLoading = false
        }
    }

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

    fun clear() {
        job?.cancel()
        query = ""; results = emptyList(); searched = false; error = null; loading = false
    }

    fun openTop(podcast: TopPodcast, onOpen: (String) -> Unit) {
        if (opening != null) return
        viewModelScope.launch {
            opening = podcast.appleId
            val url = runCatching { repo.lookupFeedUrl(podcast.appleId) }.getOrNull()
            opening = null
            if (url != null) onOpen(url) else error = "Couldn't open ${podcast.name}"
        }
    }
}

@Composable
fun ExploreScreen(repo: PodcastRepository, onOpen: (String) -> Unit) {
    val vm = viewModel { ExploreViewModel(repo) }
    val focus = LocalFocusManager.current
    var showAddFeed by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Explore") },
            actions = { IconButton(onClick = { showAddFeed = true }) { Icon(Icons.Filled.AddLink, "Add by RSS link") } },
        )
        OutlinedTextField(
            value = vm.query,
            onValueChange = { vm.query = it },
            placeholder = { Text("Search podcasts") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = if (vm.query.isNotEmpty() || vm.searched) {
                { IconButton(onClick = vm::clear) { Icon(Icons.Filled.Close, "Clear") } }
            } else null,
            singleLine = true,
            shape = MaterialTheme.shapes.extraLarge,
            supportingText = {
                Text(if (repo.usesPodcastIndex) "Searching Podcast Index" else "Searching Apple Podcasts directory")
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { vm.search(); focus.clearFocus() }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        )
        vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp)) }
        when {
            vm.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            vm.searched && vm.results.isEmpty() -> EmptyState("No podcasts found.")
            vm.searched -> LazyColumn {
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
            else -> Column {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(listOf(null) + PodcastCategory.entries, key = { it?.name ?: "TOP" }) { c ->
                    FilterChip(selected = vm.category == c, onClick = { vm.showChart(c) }, label = { Text(c?.label ?: "Top") })
                }
            }
            // A new list per category, so each one starts at its top.
            key(vm.category) { LazyColumn {
                item {
                    Text(
                        vm.category?.let { "Top in ${it.label}" } ?: "Top podcasts",
                        style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp),
                    )
                }
                if (vm.topLoading) {
                    item { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                } else if (vm.top.isEmpty()) {
                    item { EmptyState("This chart isn't available right now. Try searching instead.") }
                }
                itemsIndexed(vm.top, key = { _, p -> p.appleId }) { index, p ->
                    ListItem(
                        overlineContent = { Text("#${index + 1}") },
                        headlineContent = { Text(p.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(p.artist, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingContent = { Artwork(p.artworkUrl, 56.dp) },
                        trailingContent = if (vm.opening == p.appleId) {
                            { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
                        } else null,
                        modifier = Modifier.clickable { vm.openTop(p, onOpen) },
                    )
                }
            } }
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
