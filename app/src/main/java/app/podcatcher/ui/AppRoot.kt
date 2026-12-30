package app.podcatcher.ui

import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.podcatcher.AppContainer
import app.podcatcher.ads.AdScanStatus
import app.podcatcher.playback.DownloadStatus
import app.podcatcher.data.db.EpisodeEntity
import app.podcatcher.ui.screens.CostsScreen
import app.podcatcher.ui.screens.DownloadsScreen
import app.podcatcher.ui.screens.EpisodeScreen
import app.podcatcher.ui.screens.ExploreScreen
import app.podcatcher.ui.screens.HistoryScreen
import app.podcatcher.ui.screens.HomeScreen
import app.podcatcher.ui.screens.LibraryScreen
import app.podcatcher.ui.screens.MiniPlayer
import app.podcatcher.ui.screens.NowPlayingSheet
import app.podcatcher.ui.screens.PodcastScreen
import app.podcatcher.ui.screens.QueueScreen
import app.podcatcher.ui.screens.SettingsScreen
import kotlinx.coroutines.launch

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val baseTabs = listOf(
    Tab("home", "Home", Icons.Filled.Home),
    Tab("explore", "Explore", Icons.Filled.Search),
    Tab("library", "Library", Icons.Filled.VideoLibrary),
)
/** Pages inside Library, which keep its tab highlighted. */
private val libraryPages = setOf("queue", "downloads", "history")
private val costsTab = Tab("costs", "Costs", Icons.Filled.Savings)

/** "Update available" strip above the player; tap Update to download and install. */
@Composable
private fun UpdateBanner(updates: app.podcatcher.UpdateChecker, scope: kotlinx.coroutines.CoroutineScope) {
    val state by updates.state.collectAsStateWithLifecycle()
    val (text, action) = when (val s = state) {
        app.podcatcher.UpdateChecker.State.None -> return
        is app.podcatcher.UpdateChecker.State.Available -> if (s.later) return else
            "Update available: v${s.version}" to ("Update" to { scope.launch { updates.install(s.version, s.apkUrl) }; Unit })
        is app.podcatcher.UpdateChecker.State.Downloading -> "Downloading v${s.version}… ${s.percent}%" to null
        is app.podcatcher.UpdateChecker.State.Failed ->
            "Update failed: ${s.message}" to ("Retry" to { scope.launch { updates.install(s.version, s.apkUrl) }; Unit })
    }
    androidx.compose.material3.Surface(color = LightningBlue, contentColor = OnLightningBlue) {
        androidx.compose.foundation.layout.Row(
            androidx.compose.ui.Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            Text(text, androidx.compose.ui.Modifier.weight(1f), style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
            val buttonColors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = OnLightningBlue)
            action?.let { (label, onClick) ->
                TextButton(onClick = onClick, colors = buttonColors) {
                    Text(label, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                }
            }
            if (state is app.podcatcher.UpdateChecker.State.Available) TextButton(onClick = updates::dismiss, colors = buttonColors) { Text("Later") }
        }
    }
}

/** On Home's banner: ringed in white when there's an update (tap to get it), otherwise tap to check for one. */
@Composable
private fun UpdateButton(updates: app.podcatcher.UpdateChecker, scope: kotlinx.coroutines.CoroutineScope) {
    val state by updates.state.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    var checking by remember { mutableStateOf(false) }
    val white = androidx.compose.material3.IconButtonDefaults.outlinedIconButtonColors(contentColor = androidx.compose.ui.graphics.Color.White)
    @Composable
    fun Ringed(label: String, onClick: () -> Unit) = androidx.compose.material3.OutlinedIconButton(
        onClick, colors = white, border = androidx.compose.foundation.BorderStroke(2.5.dp, androidx.compose.ui.graphics.Color.White),
    ) {
        Icon(Icons.Filled.SystemUpdate, label)
    }
    when (val s = state) {
        is app.podcatcher.UpdateChecker.State.Available ->
            Ringed("Update to version ${s.version}") { scope.launch { updates.install(s.version, s.apkUrl) } }
        is app.podcatcher.UpdateChecker.State.Failed ->
            Ringed("Retry the update to version ${s.version}") { scope.launch { updates.install(s.version, s.apkUrl) } }
        is app.podcatcher.UpdateChecker.State.Downloading -> androidx.compose.material3.IconButton(onClick = {}, enabled = false) {
            androidx.compose.material3.CircularProgressIndicator(
                progress = { s.percent / 100f }, modifier = Modifier.size(24.dp), color = OnBanner,
                trackColor = OnBanner.copy(alpha = .2f), strokeWidth = 3.dp,
            )
        }
        app.podcatcher.UpdateChecker.State.None -> androidx.compose.material3.IconButton(enabled = !checking, onClick = {
            checking = true
            scope.launch {
                val message = when (updates.check()) {
                    true -> null // the button turns white and the strip appears
                    false -> "You're on the latest version"
                    null -> "Couldn't reach GitHub. Try again later"
                }
                checking = false
                message?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show() }
            }
        }) { Icon(Icons.Outlined.SystemUpdate, "Check for updates") }
    }
}

/** Shares the eval set as a JSON file (to Drive, email, etc.). */
private fun exportEvalSet(context: android.content.Context, json: String) =
    shareFile(context, "podcatcher-eval-set.json", json, "application/json", "Export eval set")

/** Offers a file through the share sheet: save to Drive, email, send to another app. */
private fun shareFile(context: android.content.Context, name: String, text: String, mime: String, title: String) {
    val dir = java.io.File(context.cacheDir, "exports").apply { mkdirs() }
    val file = java.io.File(dir, name).apply { writeText(text) }
    val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = android.content.Intent(android.content.Intent.ACTION_SEND)
        .setType(mime)
        .putExtra(android.content.Intent.EXTRA_STREAM, uri)
        .putExtra(android.content.Intent.EXTRA_SUBJECT, name)
        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(android.content.Intent.createChooser(send, title))
}

@Composable
fun AppRoot(container: AppContainer, player: PlayerController, onBlueBanner: (Boolean) -> Unit = {}) {
    val repo = container.repository
    val scope = container.appScope
    val nav = rememberNavController()
    val uiScope = androidx.compose.runtime.rememberCoroutineScope() // main thread, for navigation
    val androidContext = androidx.compose.ui.platform.LocalContext.current
    var opmlStatus by rememberSaveable { mutableStateOf<String?>(null) }
    val playerState by player.state.collectAsStateWithLifecycle()
    val downloads by container.downloads.items.collectAsStateWithLifecycle()
    val statesFlow = remember(repo) { repo.episodeStates() }
    val states by statesFlow.collectAsStateWithLifecycle(initialValue = emptyMap())
    val queueFlow = remember(repo) { repo.queue() }
    val queue by queueFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val adScans by container.adStore.scans.collectAsStateWithLifecycle()
    val evalCases by container.evalSet.cases.collectAsStateWithLifecycle()
    val evalStatus by container.evalSet.runStatus.collectAsStateWithLifecycle()
    val adSkipEnabled by container.settings.adSkipEnabled.collectAsStateWithLifecycle()
    val tabs = baseTabs + listOfNotNull(costsTab.takeIf { adSkipEnabled })
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    var selectingDownloads by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(route, selectingDownloads) {
        if (route != null) onBlueBanner(route == "home" || route == "downloads" && selectingDownloads)
    }
    var showNowPlaying by rememberSaveable { mutableStateOf(false) }
    // Episodes the user tapped, so the episode page opens instantly.
    val openedEpisodes = remember { mutableStateMapOf<String, EpisodeEntity>() }

    val ctx = EpisodeContext(playerState, downloads, states, remember(queue) { queue.map { it.id }.toSet() }, adScans, evalCases)

    val openPodcast: (String) -> Unit = { url -> nav.navigate("podcast/${Uri.encode(url)}") }
    var askDownload by remember { mutableStateOf<EpisodeEntity?>(null) }
    val actions = remember(player, container) {
        EpisodeActions(
            play = player::play,
            togglePlayPause = player::togglePlayPause,
            download = { ep ->
                // With ad skipping on, ask each time so only chosen episodes are checked (and paid for).
                if (container.settings.adSkipEnabled.value) askDownload = ep else container.downloads.download(ep)
            },
            removeDownload = container.downloads::remove,
            addToQueue = { ep -> scope.launch { repo.addToQueue(ep) } },
            removeFromQueue = { id -> scope.launch { repo.removeFromQueue(id) } },
            setPlayed = { ep, played -> scope.launch { repo.setPlayed(ep, played) } },
            openEpisode = { ep ->
                openedEpisodes[ep.id] = ep
                nav.navigate("episode/${Uri.encode(ep.id)}")
            },
            openPodcast = openPodcast,
            scanAds = container.adScanner::checkNow,
            approveAds = container.adScanner::approve,
            unapproveAds = container.evalSet::remove,
        )
    }

    // Android can keep the app running for days, so look for updates on coming back to it too.
    androidx.lifecycle.compose.LifecycleResumeEffect(container) {
        scope.launch { container.updates.checkIfDue() }
        onPauseOrDispose {}
    }

    Scaffold(
        // Each screen's top bar covers the status bar itself, so Home's can be blue behind it.
        contentWindowInsets = androidx.compose.material3.ScaffoldDefaults.contentWindowInsets
            .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
        bottomBar = {
            Column {
                UpdateBanner(container.updates, scope)
                if (playerState.mediaId != null) {
                    MiniPlayer(playerState, onToggle = player::togglePlayPause, onUndoAd = player::undoAdSkip, onClick = { showNowPlaying = true })
                }
                NavigationBar {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = backStack?.destination?.hierarchy?.any { it.route == tab.route } == true ||
                                (tab.route == "library" && backStack?.destination?.route in libraryPages),
                            onClick = {
                                // Close any podcast / episode / settings pages first, so a tab
                                // always lands on its own top-level screen.
                                val tabRoutes = tabs.map { it.route }
                                while (nav.currentDestination?.route !in tabRoutes && nav.previousBackStackEntry != null) {
                                    nav.popBackStack()
                                }
                                if (nav.currentDestination?.route != tab.route) {
                                    nav.navigate(tab.route) {
                                        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = null) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = "home",
            modifier = Modifier.padding(padding).consumeWindowInsets(padding),
        ) {
            composable("home") {
                val homeView by container.settings.homeView.collectAsStateWithLifecycle()
                HomeScreen(
                    repo, homeView, ctx, actions,
                    onOpenPodcast = openPodcast,
                    onExplore = { nav.navigate("explore") { launchSingleTop = true } },
                    onOpenSettings = { nav.navigate("settings") },
                    updateButton = { UpdateButton(container.updates, scope) },
                )
            }
            composable("explore") { ExploreScreen(repo, openPodcast) }
            composable("library") {
                LibraryScreen(
                    queue, ctx,
                    onOpenQueue = { nav.navigate("queue") { launchSingleTop = true } },
                    onOpenDownloads = { nav.navigate("downloads") { launchSingleTop = true } },
                    onOpenHistory = { nav.navigate("history") { launchSingleTop = true } },
                )
            }
            composable("queue") {
                QueueScreen(
                    queue, ctx, actions,
                    onMoveInQueue = { id, delta -> scope.launch { repo.moveInQueue(id, delta) } },
                    onBack = { nav.popBackStack() },
                )
            }
            composable("history") {
                HistoryScreen(ctx, actions, onClear = { scope.launch { repo.clearHistory() } }, onBack = { nav.popBackStack() })
            }
            composable("downloads") { DownloadsScreen(ctx, actions, onSelecting = { selectingDownloads = it }, onBack = { nav.popBackStack() }) }
            composable("costs") { CostsScreen(container.usage.entries) }
            composable("settings") { SettingsScreen(
                    container.credentials, container.settings,
                    container.usage.totals,
                    evalCases = evalCases.values,
                    evalStatus = evalStatus,
                    evalCandidates = downloads.values
                        .filter { it.status == app.podcatcher.playback.DownloadStatus.COMPLETED && it.id !in evalCases }
                        .mapNotNull { d ->
                            val scan = adScans[d.id]?.takeIf { it.status == app.podcatcher.ads.AdScanStatus.DONE }
                            if (d.episode == null || scan == null) null else app.podcatcher.ads.EvalCandidate(d.episode, scan)
                        }
                        .sortedByDescending { it.episode.pubDate },
                    onAddEval = actions.approveAds,
                    onOpenEpisode = actions.openEpisode,
                    onRunEval = container.adScanner::runEval,
                    onExportEval = { exportEvalSet(androidContext, container.evalSet.exportJson()) },
                    opmlStatus = opmlStatus,
                    onImportOpml = { uri ->
                        scope.launch {
                            opmlStatus = "Reading file…"
                            val xml = runCatching {
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    androidContext.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
                                }
                            }.getOrNull()
                            opmlStatus = if (xml == null) "Couldn't read that file" else runCatching {
                                val (added, failed) = repo.importOpml(xml) { done, total -> opmlStatus = "Importing $done of $total…" }
                                when {
                                    added == 0 && failed == 0 -> "Nothing new: you're already subscribed to everything in that file"
                                    failed == 0 -> "Added $added podcast${if (added == 1) "" else "s"}"
                                    else -> "Added $added; $failed couldn't be loaded (their feeds may have moved)"
                                }
                            }.getOrElse { "That doesn't look like an OPML file" }
                        }
                    },
                    onExportOpml = {
                        scope.launch {
                            shareFile(androidContext, "podcatcher-subscriptions.opml", repo.exportOpml(), "text/x-opml", "Export subscriptions")
                        }
                    },
                    onAdKeysSaved = {
                        container.adScanner.scanMissing(
                            downloads.values.filter { it.status == DownloadStatus.COMPLETED }.map { it.id }
                        )
                    },
                    onCheckUpdates = container.updates::check,
                    onBack = { nav.popBackStack() },
                ) }
            composable(
                "podcast/{feedUrl}",
                arguments = listOf(navArgument("feedUrl") { type = NavType.StringType }),
            ) { entry ->
                val feedUrl = entry.arguments?.getString("feedUrl").orEmpty()
                PodcastScreen(feedUrl, repo, ctx, actions, onBack = { nav.popBackStack() })
            }
            composable(
                "episode/{id}",
                arguments = listOf(navArgument("id") { type = NavType.StringType }),
            ) { entry ->
                val id = entry.arguments?.getString("id").orEmpty()
                EpisodeScreen(id, openedEpisodes[id], repo, ctx, actions, onBack = { nav.popBackStack() })
            }
        }
    }

    if (showNowPlaying && playerState.mediaId != null) {
        NowPlayingSheet(
            playerState, player,
            ads = adScans[playerState.mediaId]?.takeIf { it.status == AdScanStatus.DONE }?.segments.orEmpty(),
            onOpenQueue = {
                showNowPlaying = false
                nav.navigate("queue") { launchSingleTop = true }
            },
            onOpenEpisode = {
                val id = playerState.mediaId
                showNowPlaying = false
                uiScope.launch { id?.let { repo.findEpisode(it) }?.let(actions.openEpisode) }
            },
            onOpenPodcast = {
                val id = playerState.mediaId
                showNowPlaying = false
                uiScope.launch { id?.let { repo.findEpisode(it) }?.let { openPodcast(it.feedUrl) } }
            },
            onDismiss = { showNowPlaying = false },
        )
    }

    askDownload?.let { ep ->
        val provider by container.settings.adProvider.collectAsStateWithLifecycle()
        AlertDialog(
            onDismissRequest = { askDownload = null },
            title = { Text("Download episode") },
            text = {
                Text(
                    "Skip ads uses AI to find the ads in this episode after it downloads. " +
                        "With ${provider.label.replace(" + ", " and ")} that's roughly ${provider.hourCost} for an hour-long episode." +
                        if (!container.adScanner.isConfigured) "\n\nAdd your API key in Settings first, or the check will wait until you do." else ""
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    container.adScanner.request(ep.id)
                    container.downloads.download(ep)
                    askDownload = null
                }) { Text("Download & skip ads") }
            },
            dismissButton = {
                TextButton(onClick = { container.downloads.download(ep); askDownload = null }) { Text("Just download") }
            },
        )
    }
}