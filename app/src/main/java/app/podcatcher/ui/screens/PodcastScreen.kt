package app.podcatcher.ui.screens

import app.podcatcher.ui.TranscriptTag
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import app.podcatcher.ui.Artwork
import app.podcatcher.ui.EpisodeActions
import app.podcatcher.ui.DownloadButton
import androidx.compose.ui.unit.sp
import app.podcatcher.ui.EpisodeArtwork
import app.podcatcher.ui.EpisodeMenu
import app.podcatcher.ui.PlayPill
import app.podcatcher.ui.QueueButton
import app.podcatcher.ui.formatDate
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Row
import app.podcatcher.ui.EpisodeContext
import app.podcatcher.ui.rememberArtworkColor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
    ctx: EpisodeContext,
    actions: EpisodeActions,
    onBack: () -> Unit,
) {
    val vm = viewModel(key = feedUrl) { PodcastViewModel(feedUrl, repo) }
    val subscribed by vm.isSubscribed.collectAsStateWithLifecycle()
    val header = vm.header
    val tint = rememberArtworkColor(header?.imageUrl)
    var showDetails by rememberSaveable { mutableStateOf(false) }
    var confirmSubscription by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            title = {
                // Tap the name to open the full podcast details.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable(enabled = header != null) { showDetails = !showDetails },
                ) {
                    Text(
                        header?.title.orEmpty(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
            },
            actions = {
                if (header != null) {
                    IconButton(onClick = { confirmSubscription = true }) {
                        Icon(
                            if (subscribed) Icons.Filled.Star else Icons.Outlined.StarBorder,
                            contentDescription = if (subscribed) "Subscribed" else "Not subscribed",
                            tint = if (subscribed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
        )
        LazyColumn(Modifier.fillMaxSize()) {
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
                EpisodeTitleRow(ep, ctx, actions)
                HorizontalDivider()
            }
        }
    }

    if (showDetails && header != null) {
        ModalBottomSheet(
            onDismissRequest = { showDetails = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                Header(header, subscribed, tint, onToggle = { confirmSubscription = true }, fullDescription = true)
            }
        }
    }

    if (confirmSubscription && header != null) {
        AlertDialog(
            onDismissRequest = { confirmSubscription = false },
            title = { Text(if (subscribed) "Unsubscribe?" else "Subscribe?") },
            text = {
                Text(
                    if (subscribed) "Remove ${header.title} from your podcasts? Downloaded episodes stay in Downloads."
                    else "Add ${header.title} to your podcasts?"
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmSubscription = false; vm.toggleSubscription() }) {
                    Text(if (subscribed) "Unsubscribe" else "Subscribe")
                }
            },
            dismissButton = { TextButton(onClick = { confirmSubscription = false }) { Text("Cancel") } },
        )
    }
}

/**
 * Episode row: artwork (green tick once played) with the title beside it and the release date on the
 * far right, two lines of show notes, then play, queue and download, with ⋮ on the right.
 */
@Composable
private fun EpisodeTitleRow(ep: EpisodeEntity, ctx: EpisodeContext, actions: EpisodeActions) {
    val state = ctx.states[ep.id]
    val played = state?.completed == true
    val isCurrent = ctx.player.mediaId == ep.id
    val snippet = remember(ep.description) { ep.description?.stripHtml()?.take(300).orEmpty() }

    Column(
        Modifier
            .fillMaxWidth()
            .clickable { actions.openEpisode(ep) }
            .padding(start = 16.dp, end = 4.dp, top = 14.dp, bottom = 4.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(end = 12.dp)) {
            EpisodeArtwork(ep.imageUrl, 44.dp, played, corner = 6.dp)
            Text(
                ep.title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 21.sp),
                fontWeight = FontWeight.SemiBold,
                color = when {
                    isCurrent -> MaterialTheme.colorScheme.primary
                    played -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> MaterialTheme.colorScheme.onSurface
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).alignByBaseline().padding(horizontal = 12.dp),
            )
            formatDate(ep.pubDate)?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    textAlign = TextAlign.End,
                    // On the title's first line; the minimum width makes every title wrap at the same place.
                    modifier = Modifier.alignByBaseline().widthIn(min = 80.dp),
                )
            }
        }
        if (snippet.isNotEmpty()) {
            Text(
                snippet,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 10.dp, end = 12.dp),
            )
        }
        if (ep.transcriptUrl != null) TranscriptTag(Modifier.padding(top = 4.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
            PlayPill(ep, state, ctx.player, actions)
            Spacer(Modifier.width(4.dp))
            if (ctx.queueEnabled) QueueButton(ep, ctx, actions)
            DownloadButton(ctx.downloads[ep.id], onDownload = { actions.download(ep) }, onRemove = { actions.removeDownload(ep.id) })
            Spacer(Modifier.weight(1f))
            EpisodeMenu(ep, ctx, actions)
        }
    }
}

@Composable
private fun Header(
    header: PodcastHeader,
    subscribed: Boolean,
    tint: Color?,
    onToggle: () -> Unit,
    fullDescription: Boolean = false,
) {
    var expanded by remember { mutableStateOf(fullDescription) }
    val description = remember(header.description) { header.description?.stripHtml().orEmpty() }
    val surface = MaterialTheme.colorScheme.surface
    val top = tint?.copy(alpha = 0.35f)?.compositeOver(surface) ?: surface

    Column(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(top, surface)))
            .padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Artwork(header.imageUrl, 168.dp, corner = 16.dp)
        Text(
            header.title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 16.dp),
        )
        header.author?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        if (subscribed) {
            OutlinedButton(onClick = onToggle, modifier = Modifier.padding(top = 16.dp)) {
                Icon(Icons.Filled.Check, null, Modifier.size(18.dp))
                Text("Subscribed", modifier = Modifier.padding(start = 8.dp))
            }
        } else {
            Button(onClick = onToggle, modifier = Modifier.padding(top = 16.dp)) {
                Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                Text("Subscribe", modifier = Modifier.padding(start = 8.dp))
            }
        }
        if (description.isNotEmpty()) {
            Text(
                description,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(top = 16.dp)
                    .animateContentSize()
                    .clickable { expanded = !expanded },
            )
        }
    }
}
