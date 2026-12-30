package app.podcatcher.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.podcatcher.ads.AdScan
import app.podcatcher.ads.AdScanStatus
import app.podcatcher.ads.EvalCase
import app.podcatcher.ads.ScanTimes
import app.podcatcher.ui.AdCheckProgress
import app.podcatcher.ui.AdWait
import app.podcatcher.ui.adWait
import app.podcatcher.ui.rememberAdStatus
import app.podcatcher.ui.rememberNetworkKind

/**
 * The "Ads" section of a downloaded episode: what was found (ⓘ shows how long it took), then
 * buttons to confirm the result was right or to check again.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdsCard(
    scan: AdScan?,
    case: EvalCase?,
    onCheck: (anyNetwork: Boolean) -> Unit,
    onConfirm: () -> Unit,
    onUnconfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showTimes by remember { mutableStateOf(false) }
    var askUnconfirm by remember { mutableStateOf(false) }
    val done = scan?.status == AdScanStatus.DONE
    val network by rememberNetworkKind()
    // Only downloaded episodes have this card, so a waiting check can be started by hand.
    val wait = scan?.takeIf { it.status == AdScanStatus.WAITING }?.let { adWait(it, downloaded = true, network) }
    val busy = scan?.status == AdScanStatus.ANALYSING || wait == AdWait.INTERNET
    val times = scan?.times?.takeIf { done && it.totalMs > 0 }

    OutlinedCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)) {
            Text("Ads", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    rememberAdStatus(scan, downloaded = true) ?: "Not checked for ads",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (scan?.status == AdScanStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (times != null) IconButton(onClick = { showTimes = true }) {
                    Icon(Icons.Outlined.Info, "How long the check took", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                }
            }
            AdCheckProgress(scan, Modifier.padding(end = 8.dp, bottom = 8.dp))
            if (!busy) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (scan != null && done) {
                    if (case != null) {
                        FilledTonalButton(onClick = { askUnconfirm = true }, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                            ButtonLabel(Icons.Filled.CheckCircle, "Confirmed right")
                        }
                    } else {
                        OutlinedButton(onClick = onConfirm, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                            ButtonLabel(Icons.Outlined.CheckCircle, if (scan.segments.isEmpty()) "That's right" else "Skips were right")
                        }
                    }
                }
                OutlinedButton(onClick = { onCheck(wait == AdWait.WIFI) }, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                    ButtonLabel(
                        Icons.Filled.Refresh,
                        when {
                            wait == AdWait.WIFI -> "Check now on mobile data"
                            wait != null -> "Check now"
                            done -> "Check again"
                            scan == null -> "Check for ads"
                            else -> "Try again"
                        },
                    )
                }
            }
        }
    }

    if (showTimes && times != null) {
        AlertDialog(
            onDismissRequest = { showTimes = false },
            title = { Text("How long it took") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    scanTimeRows(times).forEach { (label, value) ->
                        Row(Modifier.fillMaxWidth()) {
                            Text(label, Modifier.weight(1f).padding(end = 16.dp))
                            Text(value, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    if (times.checkedEarly) {
                        Text(
                            "The first 10 minutes were checked early, so you could start before the rest was done.",
                            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showTimes = false }) { Text("Close") } },
        )
    }

    if (askUnconfirm) {
        AlertDialog(
            onDismissRequest = { askUnconfirm = false },
            title = { Text("Undo confirmation?") },
            text = {
                Text(
                    "You confirmed this result was right, so it's saved in your eval set" +
                        (if (case?.transcript?.isEmpty() == true) " (still getting its transcript)" else "") +
                        ". Undoing takes it out."
                )
            },
            confirmButton = { TextButton(onClick = { askUnconfirm = false; onUnconfirm() }) { Text("Undo") } },
            dismissButton = { TextButton(onClick = { askUnconfirm = false }) { Text("Keep") } },
        )
    }
}

@Composable
private fun ButtonLabel(icon: ImageVector, text: String) {
    Icon(icon, null, Modifier.size(ButtonDefaults.IconSize))
    Spacer(Modifier.size(ButtonDefaults.IconSpacing))
    Text(text)
}

/** The start was checked while the episode downloaded, so listening could begin before the full check ended. */
private val ScanTimes.checkedEarly: Boolean get() = listenMs?.let { it < totalMs } == true

private fun secs(ms: Long): String {
    val s = (ms + 500) / 1000
    return if (s < 60) "${s}s" else "${s / 60}m ${s % 60}s"
}

/** Label and value for each line of the ⓘ pop-up. */
private fun scanTimeRows(t: ScanTimes): List<Pair<String, String>> = buildList {
    val listen = t.listenMs
    if (t.checkedEarly && listen != null) add("Ad-free listening after download" to if (listen < 1000) "Straight away" else secs(listen))
    if (t.aheadBytes > 0) add("Sent and transcribed while downloading" to "%.1f MB".format(t.aheadBytes / 1e6))
    if (t.waitMs >= 1000) add((if (t.aheadBytes > 0) "Finishing the last pieces" else "Waiting to start") to secs(t.waitMs))
    if (t.shrinkMs > 0) add("Shrinking the audio" to secs(t.shrinkMs))
    if (t.transcribeMs > 0) {
        add((if (t.uploadBytes > 0) "Sending %.1f MB and transcribing".format(t.uploadBytes / 1e6) else "Transcribing") to secs(t.transcribeMs))
    }
    if (t.readMs > 0) add("Finding the ads" to secs(t.readMs))
    add("Whole check" to secs(t.totalMs))
}
