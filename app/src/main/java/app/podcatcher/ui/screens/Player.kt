package app.podcatcher.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import app.podcatcher.ads.AdSegment
import app.podcatcher.ui.formatAdLength

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import app.podcatcher.ui.Ruler
import app.podcatcher.ui.formatMinutes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.podcatcher.ui.Artwork
import app.podcatcher.ui.PlayerController
import app.podcatcher.ui.PlayerUiState
import app.podcatcher.ui.formatClock
import app.podcatcher.ui.rememberArtworkColor
import kotlin.math.roundToInt

private fun PlayerUiState.fraction() =
    if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

private fun Float.speedLabel() = "%.1fx".format(this)

@Composable
fun MiniPlayer(state: PlayerUiState, onToggle: () -> Unit, onUndoAd: () -> Unit, onClick: () -> Unit) {
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column {
            if (state.recentlySkippedAd) AdSkippedBar(state, onUndoAd, Modifier.padding(horizontal = 8.dp))
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(state.artworkUrl, 48.dp)
                Text(
                    state.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                )
                IconButton(onClick = onToggle) {
                    if (state.isBuffering) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    else Icon(if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (state.isPlaying) "Pause" else "Play")
                }
            }
            LinearProgressIndicator(
                progress = { state.fraction() },
                drawStopIndicator = {},
                modifier = Modifier.fillMaxWidth().height(2.dp),
            )
        }
    }
}

@Composable
fun NowPlayingSheet(
    state: PlayerUiState,
    player: PlayerController,
    ads: List<AdSegment>,
    onOpenQueue: (() -> Unit)?,
    onOpenEpisode: () -> Unit,
    onOpenPodcast: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var dragging by remember { mutableStateOf<Float?>(null) }
    var panel by remember { mutableStateOf(PlayerPanel.NONE) }
    // Opening the speed or sleep ruler folds the artwork away and dims the controls above it.
    val dim by animateFloatAsState(if (panel == PlayerPanel.NONE) 1f else 0.4f, label = "dim")
    val tint = rememberArtworkColor(state.artworkUrl)
    val surface = MaterialTheme.colorScheme.surface
    val top = tint?.copy(alpha = 0.45f)?.compositeOver(surface) ?: surface

    // The sheet's background is tinted with the artwork colour, so set the text/icon colour
    // explicitly; otherwise it falls back to a colour that can vanish against the tint.
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = top,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(top, surface)))
                .verticalScroll(rememberScrollState()) // small screens and large text
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnimatedVisibility(panel == PlayerPanel.NONE) {
                Artwork(state.artworkUrl, 300.dp, Modifier.padding(bottom = 24.dp), corner = 12.dp)
            }
            Column(Modifier.alpha(dim), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                state.title.orEmpty(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
            Text(
                state.podcast.orEmpty(), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))

            val shown = dragging ?: state.fraction()
            Slider(
                value = shown,
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { player.seekTo((it * state.durationMs).toLong()) }
                    dragging = null
                },
                enabled = state.durationMs > 0,
            )
            if (ads.isNotEmpty() && state.durationMs > 0) AdMarkers(ads, state.durationMs)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatClock((shown * state.durationMs).toLong()), style = MaterialTheme.typography.labelMedium)
                Text(
                    if (state.durationMs > 0) "-" + formatClock(((1 - shown) * state.durationMs).toLong()) else "--:--",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // Equal space either side keeps play in the middle, with the queue on the far left.
                Box(Modifier.weight(1f)) {
                    if (onOpenQueue != null) IconButton(onClick = onOpenQueue) { Icon(Icons.AutoMirrored.Filled.QueueMusic, "Queue") }
                }
                IconButton(onClick = player::seekBack, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Filled.Replay30, "Back 30 seconds", Modifier.size(36.dp))
                }
                FilledIconButton(onClick = player::togglePlayPause, modifier = Modifier.padding(horizontal = 20.dp).size(68.dp)) {
                    if (state.isBuffering) CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp)
                    else Icon(
                        if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        if (state.isPlaying) "Pause" else "Play", Modifier.size(40.dp),
                    )
                }
                IconButton(onClick = player::seekForward, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Filled.Forward30, "Forward 30 seconds", Modifier.size(36.dp))
                }
                Spacer(Modifier.weight(1f))
            }
            }
            if (state.recentlySkippedAd) AdSkippedBar(state, player::undoAdSkip, Modifier.padding(top = 8.dp))
            Spacer(Modifier.height(16.dp))
            when (panel) {
                PlayerPanel.NONE -> PlayerTools(
                    state,
                    onSpeed = { panel = PlayerPanel.SPEED },
                    onSleep = { panel = PlayerPanel.SLEEP },
                    onOpenEpisode = onOpenEpisode,
                    onOpenPodcast = onOpenPodcast,
                )
                PlayerPanel.SPEED -> SpeedPanel(state, player, onClose = { panel = PlayerPanel.NONE })
                PlayerPanel.SLEEP -> SleepPanel(state, player, onClose = { panel = PlayerPanel.NONE })
            }
        }
    }
}

private enum class PlayerPanel { NONE, SPEED, SLEEP }

/** Bottom row: playback speed, sleep timer and ⋮. */
@Composable
private fun PlayerTools(
    state: PlayerUiState,
    onSpeed: () -> Unit,
    onSleep: () -> Unit,
    onOpenEpisode: () -> Unit,
    onOpenPodcast: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val sleeping = state.sleepEndOfEpisode || state.sleepEndsAt > 0
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onSpeed) {
            Text(state.speed.speedLabel() + if (state.skipSilence) " · Trim silence" else "")
        }
        if (sleeping) TextButton(onClick = onSleep) {
            Icon(Icons.Filled.Bedtime, "Sleep timer", Modifier.size(18.dp))
            Text(sleepLabel(state), modifier = Modifier.padding(start = 6.dp))
        } else IconButton(onClick = onSleep) { Icon(Icons.Outlined.Bedtime, "Sleep timer") }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreHoriz, "More options") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Episode details") }, onClick = { menu = false; onOpenEpisode() })
                DropdownMenuItem(text = { Text("Go to podcast") }, onClick = { menu = false; onOpenPodcast() })
            }
        }
    }
}

/** "Skipped ad (1m 20s) · Undo", shown for a few seconds after an ad is skipped. */
@Composable
private fun AdSkippedBar(state: PlayerUiState, onUndo: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            buildString {
                append("Skipped ")
                append(state.adSkippedLabel.takeIf { it.isNotBlank() && it != "Ad break" }?.let { "$it ad" } ?: "ad")
                append(" (").append(formatAdLength(state.adSkippedMs)).append(")")
            },
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.tertiary,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onUndo) { Text("Undo") }
    }
}

/** Marks where the ads are, lined up under the seek bar. */
@Composable
private fun AdMarkers(ads: List<AdSegment>, durationMs: Long) {
    val color = MaterialTheme.colorScheme.tertiary
    Canvas(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(4.dp)) {
        ads.forEach { ad ->
            val start = (ad.startMs.toFloat() / durationMs).coerceIn(0f, 1f) * size.width
            val end = (ad.endMs.toFloat() / durationMs).coerceIn(0f, 1f) * size.width
            drawRoundRect(color, Offset(start, 0f), Size((end - start).coerceAtLeast(3f), size.height), CornerRadius(2f, 2f))
        }
    }
}

private fun sleepLabel(state: PlayerUiState): String = when {
    state.sleepEndOfEpisode -> "End of episode"
    state.sleepEndsAt > 0 -> {
        val left = (state.sleepEndsAt - System.currentTimeMillis()).coerceAtLeast(0)
        formatClock(left)
    }
    else -> "Sleep timer"
}

@Composable
private fun PanelFrame(title: String, value: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(value, style = MaterialTheme.typography.headlineSmall)
        content()
        TextButton(onClick = onClose) {
            Icon(Icons.Filled.Close, null, Modifier.size(18.dp))
            Text("Close", modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun SpeedPanel(state: PlayerUiState, player: PlayerController, onClose: () -> Unit) {
    // In tenths, so 10 is normal speed.
    var speed by remember { mutableIntStateOf((state.speed * 10).roundToInt().coerceIn(5, 30)) }
    PanelFrame("Playback speed", (speed / 10f).speedLabel(), onClose) {
        Ruler(
            value = speed, range = 5..30, description = "Playback speed", valueText = (speed / 10f).speedLabel(),
            label = { if (it % 5 == 0) "%.1f".format(it / 10f) else null },
            onChange = { speed = it }, onDone = { player.setSpeed(it / 10f) },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(8, 10, 12, 15, 20).forEach { preset ->
                val chosen = preset == speed
                Surface(
                    onClick = { speed = preset; player.setSpeed(preset / 10f) },
                    shape = CircleShape,
                    color = if (chosen) MaterialTheme.colorScheme.primary else Color.Transparent,
                    contentColor = if (chosen) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(1.dp, if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
                    modifier = Modifier.size(50.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("%.1f".format(preset / 10f), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        FilterChip(
            selected = state.skipSilence,
            onClick = { player.setSkipSilence(!state.skipSilence) },
            label = { Text("Trim silence") },
            leadingIcon = { Icon(if (state.skipSilence) Icons.Filled.Check else Icons.Filled.FastForward, null, Modifier.size(18.dp)) },
        )
    }
}

@Composable
private fun SleepPanel(state: PlayerUiState, player: PlayerController, onClose: () -> Unit) {
    var steps by remember { mutableIntStateOf(6) } // of 5 minutes: 30 minutes to start with
    val length = formatMinutes(steps * 5 * 60_000L)
    val running = state.sleepEndOfEpisode || state.sleepEndsAt > 0
    PanelFrame("Sleep timer", length, onClose) {
        if (running) {
            Text(
                if (state.sleepEndOfEpisode) "Pausing at the end of this episode" else "Pausing in ${sleepLabel(state)}",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
            )
        }
        Ruler(
            value = steps, range = 1..24, description = "Sleep timer length", valueText = length,
            label = { if (it % 3 == 0) "${it * 5}" else null },
            onChange = { steps = it }, onDone = { steps = it },
        )
        OutlinedButton(onClick = { player.setSleepTimer(-1); onClose() }) { Text("End of episode") }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (running) OutlinedButton(onClick = { player.setSleepTimer(0); onClose() }) { Text("Turn off") }
            Button(onClick = { player.setSleepTimer(steps * 5); onClose() }) { Text(if (running) "Restart" else "Start") }
        }
    }
}
