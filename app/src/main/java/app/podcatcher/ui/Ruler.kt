package app.podcatcher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A ruler that slides under a fixed pointer: drag it sideways to choose one of the whole-number
 * steps in [range]. [label] names the steps that get a number under them. [onChange] fires on every
 * step while dragging, [onDone] once with the final step.
 */
@Composable
fun Ruler(
    value: Int,
    range: IntRange,
    description: String,
    valueText: String,
    label: (Int) -> String?,
    onChange: (Int) -> Unit,
    onDone: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val stepPx = with(LocalDensity.current) { 26.dp.toPx() }
    val haptics = LocalHapticFeedback.current
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    var position by remember { mutableFloatStateOf(value.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(value) { if (!dragging) position = value.toFloat() }

    val measurer = rememberTextMeasurer()
    val ink = MaterialTheme.colorScheme.onSurface
    val style = MaterialTheme.typography.labelMedium

    Canvas(
        modifier
            .fillMaxWidth()
            .height(72.dp)
            .semantics {
                contentDescription = description
                stateDescription = valueText
                progressBarRangeInfo = ProgressBarRangeInfo(
                    value.toFloat(), range.first.toFloat()..range.last.toFloat(), (range.last - range.first - 1).coerceAtLeast(0),
                )
                setProgress { target ->
                    val step = target.roundToInt().coerceIn(range)
                    change(step)
                    done(step)
                    true
                }
            }
            .draggable(
                orientation = Orientation.Horizontal,
                state = rememberDraggableState { delta ->
                    val before = position.roundToInt()
                    position = (position - delta / stepPx).coerceIn(range.first.toFloat(), range.last.toFloat())
                    val now = position.roundToInt()
                    if (now != before) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        change(now)
                    }
                },
                onDragStarted = { dragging = true },
                onDragStopped = {
                    dragging = false
                    val step = position.roundToInt()
                    position = step.toFloat()
                    done(step)
                },
            )
    ) {
        val centre = size.width / 2
        val pointer = 5.dp.toPx()
        drawPath(
            Path().apply { moveTo(centre - pointer, 0f); lineTo(centre + pointer, 0f); lineTo(centre, pointer); close() },
            ink,
        )
        val visible = (centre / stepPx).toInt() + 1
        val middle = position.roundToInt()
        for (step in (middle - visible).coerceAtLeast(range.first)..(middle + visible).coerceAtMost(range.last)) {
            val x = centre + (step - position) * stepPx
            // Fade towards the edges, so the chosen step stands out.
            val color = ink.copy(alpha = (1f - abs(x - centre) / centre * 0.85f).coerceIn(0.1f, 1f))
            drawLine(color, Offset(x, 12.dp.toPx()), Offset(x, 44.dp.toPx()), strokeWidth = 2.dp.toPx())
            label(step)?.let {
                val text = measurer.measure(it, style)
                drawText(text, color, Offset(x - text.size.width / 2, 50.dp.toPx()))
            }
        }
    }
}
