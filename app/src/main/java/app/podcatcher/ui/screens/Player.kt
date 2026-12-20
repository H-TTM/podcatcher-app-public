package app.podcatcher.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import app.podcatcher.ads.AdSegment
import app.podcatcher.ui.formatAdLength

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
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.Role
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
            LinearProgressIndicator(
                progress = { state.fraction() },
                drawStopIndicator = {},
                modifier = Modifier.fillMaxWidth().height(2.dp),
            )
            if (state.recentlySkippedAd) AdSkippedBar(state, onUndoAd, Modifier.padding(horizontal = 8.dp))
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(state.artworkUrl, 48.dp)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(state.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        state.podcast.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onToggle) {
                    if (state.isBuffering) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    else Icon(if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (state.isPlaying) "Pause" else "Play")
                }
            }
        }
    }
}

@Composable
fun NowPlayingSheet(state: PlayerUiState, player: PlayerController, ads: List<AdSegment>, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var dragging by remember { mutableStateOf<Float?>(null) }
    var showSpeed by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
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
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Artwork(state.artworkUrl, 280.dp, corner = 16.dp)
            Spacer(Modifier.height(24.dp))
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
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                IconButton(onClick = player::seekBack, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Filled.Replay30, "Back 30 seconds", Modifier.size(36.dp))
                }
                FilledIconButton(onClick = player::togglePlayPause, modifier = Modifier.size(76.dp)) {
                    if (state.isBuffering) CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp)
                    else Icon(
                        if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        if (state.isPlaying) "Pause" else "Play", Modifier.size(44.dp),
                    )
                }
                IconButton(onClick = player::seekForward, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Filled.Forward30, "Forward 30 seconds", Modifier.size(36.dp))
                }
            }
            if (state.recentlySkippedAd) AdSkippedBar(state, player::undoAdSkip, Modifier.padding(top = 8.dp))
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { showSpeed = true }) {
                    Text(state.speed.speedLabel() + if (state.skipSilence) " · Trim silence" else "")
                }
                TextButton(onClick = { showSleep = true }) {
                    Icon(Icons.Filled.Bedtime, null, Modifier.size(18.dp))
                    Text(sleepLabel(state), modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
    }

    if (showSpeed) SpeedDialog(state, player, onDismiss = { showSpeed = false })
    if (showSleep) SleepDialog(state, player, onDismiss = { showSleep = false })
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
private fun SpeedDialog(state: PlayerUiState, player: PlayerController, onDismiss: () -> Unit) {
    var speed by remember { mutableFloatStateOf(state.speed) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Playback speed") },
        text = {
            Column {
                Text(speed.speedLabel(), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.align(Alignment.CenterHorizontally))
                Slider(
                    value = speed,
                    onValueChange = { speed = (it * 10).roundToInt() / 10f },
                    onValueChangeFinished = { player.setSpeed(speed) },
                    valueRange = 0.5f..3f,
                    steps = 24,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    listOf(0.8f, 1f, 1.2f, 1.5f, 2f).forEach { preset ->
                        TextButton(onClick = { speed = preset; player.setSpeed(preset) }) { Text(preset.speedLabel()) }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Trim silence", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Skips quiet gaps between words",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = state.skipSilence, onCheckedChange = player::setSkipSilence)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun SleepDialog(state: PlayerUiState, player: PlayerController, onDismiss: () -> Unit) {
    val options = listOf(0 to "Off", 5 to "5 minutes", 10 to "10 minutes", 15 to "15 minutes", 30 to "30 minutes",
        45 to "45 minutes", 60 to "1 hour", -1 to "End of episode")
    val current = when {
        state.sleepEndOfEpisode -> -1
        state.sleepEndsAt > 0 -> null // a running timer; no option highlighted
        else -> 0
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sleep timer") },
        text = {
            Column {
                if (state.sleepEndsAt > 0) {
                    Text("Pausing in ${sleepLabel(state)}", color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(bottom = 8.dp))
                }
                options.forEach { (minutes, label) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected = current == minutes, role = Role.RadioButton) {
                                player.setSleepTimer(minutes); onDismiss()
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = current == minutes, onClick = null)
                        Text(label, modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
