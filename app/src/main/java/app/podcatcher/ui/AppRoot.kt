package app.podcatcher.ui

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import app.podcatcher.ui.screens.DownloadsScreen
import app.podcatcher.ui.screens.LibraryScreen
import app.podcatcher.ui.screens.MiniPlayer
import app.podcatcher.ui.screens.NowPlayingSheet
import app.podcatcher.ui.screens.PodcastScreen
import app.podcatcher.ui.screens.SearchScreen
import app.podcatcher.ui.screens.SettingsScreen

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("library", "Library", Icons.Filled.LibraryMusic),
    Tab("search", "Search", Icons.Filled.Search),
    Tab("downloads", "Downloads", Icons.Filled.Download),
)

@Composable
fun AppRoot(container: AppContainer, player: PlayerController) {
    val nav = rememberNavController()
    val playerState by player.state.collectAsStateWithLifecycle()
    val downloads by container.downloads.items.collectAsStateWithLifecycle()
    val backStack by nav.currentBackStackEntryAsState()
    var showNowPlaying by rememberSaveable { mutableStateOf(false) }

    val actions = remember(player, container) {
        EpisodeActions(
            play = player::play,
            togglePlayPause = player::togglePlayPause,
            download = container.downloads::download,
            removeDownload = container.downloads::remove,
        )
    }
    val openPodcast: (String) -> Unit = { url -> nav.navigate("podcast/${Uri.encode(url)}") }

    Scaffold(
        bottomBar = {
            Column {
                if (playerState.mediaId != null) {
                    MiniPlayer(playerState, onToggle = player::togglePlayPause, onClick = { showNowPlaying = true })
                }
                NavigationBar {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = backStack?.destination?.hierarchy?.any { it.route == tab.route } == true,
                            onClick = {
                                nav.navigate(tab.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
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
            startDestination = "library",
            modifier = Modifier.padding(padding).consumeWindowInsets(padding),
        ) {
            composable("library") { LibraryScreen(container.repository, openPodcast) }
            composable("search") {
                SearchScreen(container.repository, openPodcast, onOpenSettings = { nav.navigate("settings") })
            }
            composable("settings") { SettingsScreen(container.credentials, onBack = { nav.popBackStack() }) }
            composable("downloads") { DownloadsScreen(downloads, playerState, actions) }
            composable(
                "podcast/{feedUrl}",
                arguments = listOf(navArgument("feedUrl") { type = NavType.StringType }),
            ) { entry ->
                val feedUrl = entry.arguments?.getString("feedUrl").orEmpty()
                PodcastScreen(feedUrl, container.repository, downloads, playerState, actions, onBack = { nav.popBackStack() })
            }
        }
    }

    if (showNowPlaying && playerState.mediaId != null) {
        NowPlayingSheet(playerState, player, onDismiss = { showNowPlaying = false })
    }
}
