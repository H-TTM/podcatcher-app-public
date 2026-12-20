package app.podcatcher.ui.screens

import kotlinx.coroutines.flow.Flow
import app.podcatcher.data.db.TranscriptCount
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.remember
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.podcatcher.data.ApiCredentials
import app.podcatcher.data.AppSettings
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Switch
import androidx.compose.ui.Alignment
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun SettingsScreen(
    credentials: ApiCredentials,
    settings: AppSettings,
    transcriptCountsFlow: Flow<List<TranscriptCount>>,
    onAdKeysSaved: () -> Unit,
    onBack: () -> Unit,
) {
    val countsFlow = remember(transcriptCountsFlow) { transcriptCountsFlow }
    val transcriptCounts by countsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    var showTranscriptShows by rememberSaveable { mutableStateOf(false) }
    val queueEnabled by settings.queueEnabled.collectAsStateWithLifecycle()
    val adSkip by settings.adSkipEnabled.collectAsStateWithLifecycle()
    val adWifiOnly by settings.adWifiOnly.collectAsStateWithLifecycle()
    var deepgramKey by rememberSaveable { mutableStateOf(credentials.deepgramKey) }
    var anthropicKey by rememberSaveable { mutableStateOf(credentials.anthropicKey) }
    var adKeysSaved by rememberSaveable { mutableStateOf(false) }
    var key by rememberSaveable { mutableStateOf(credentials.key) }
    var secret by rememberSaveable { mutableStateOf(credentials.secret) }
    var showSecret by rememberSaveable { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Settings") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        )
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 24.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Queue & history", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Adds a queue button next to each download button, and an Activity tab with your queue and listening history.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = queueEnabled, onCheckedChange = settings::setQueueEnabled, modifier = Modifier.padding(start = 16.dp))
            }
            SwitchRow(
                "Skip ads",
                "After an episode downloads, Claude reads its transcript, finds the ads and the player skips them. " +
                    "If the podcast publishes a transcript in its feed, that's used for free and Claude costs under 1p. " +
                    "Otherwise the episode is sent to Deepgram to transcribe, about 25–45p per hour, paid to them directly.",
                adSkip, settings::setAdSkipEnabled,
            )
            if (adSkip) {
                SwitchRow("Only on Wi-Fi", "Uploading an episode uses about 50 MB of data.", adWifiOnly, settings::setAdWifiOnly)
                TranscriptSummary(transcriptCounts, showTranscriptShows) { showTranscriptShows = !showTranscriptShows }
                KeyField("Anthropic API key (required)", anthropicKey) { anthropicKey = it; adKeysSaved = false }
                TextButton(onClick = { uriHandler.openUri("https://platform.claude.com/settings/keys") }) { Text("Get a key at platform.claude.com") }
                KeyField("Deepgram API key (optional)", deepgramKey) { deepgramKey = it; adKeysSaved = false }
                Text(
                    "Only used for episodes without a usable transcript in the feed.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { uriHandler.openUri("https://console.deepgram.com/signup") }) { Text("Get a key at deepgram.com") }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 24.dp)) {
                    Button(
                        onClick = {
                            credentials.saveAdKeys(deepgramKey, anthropicKey)
                            adKeysSaved = true
                            onAdKeysSaved()
                        },
                        enabled = anthropicKey.isNotBlank() &&
                            (deepgramKey.trim() != credentials.deepgramKey || anthropicKey.trim() != credentials.anthropicKey),
                    ) { Text("Save keys") }
                    if (adKeysSaved) Text("Saved. Downloaded episodes will be checked.", modifier = Modifier.padding(start = 12.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            } else Spacer(Modifier.height(24.dp))
            Text("Podcast Index API", style = MaterialTheme.typography.titleMedium)
            Text(
                "Optional. Without a key, search uses the Apple Podcasts directory. With one, it uses Podcast Index. The key is stored only on this phone.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            TextButton(onClick = { uriHandler.openUri("https://api.podcastindex.org/signup") }) {
                Text("Get a key at api.podcastindex.org")
            }
            OutlinedTextField(
                value = key,
                onValueChange = { key = it },
                label = { Text("API key") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = secret,
                onValueChange = { secret = it },
                label = { Text("API secret") },
                singleLine = true,
                visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                trailingIcon = {
                    IconButton(onClick = { showSecret = !showSecret }) {
                        Icon(
                            if (showSecret) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            if (showSecret) "Hide secret" else "Show secret",
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            Button(
                onClick = { credentials.save(key, secret); onBack() },
                enabled = key.isNotBlank() && secret.isNotBlank(),
                modifier = Modifier.padding(top = 16.dp),
            ) { Text("Save") }
        }
    }
}

@Composable
private fun SwitchRow(title: String, body: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 16.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.padding(start = 16.dp))
    }
}

@Composable
private fun KeyField(label: String, value: String, onChange: (String) -> Unit) {
    var show by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = {
            IconButton(onClick = { show = !show }) {
                Icon(if (show) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, if (show) "Hide key" else "Show key")
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** How many episodes of your shows come with a transcript in the feed, with a per-show breakdown. */
@Composable
private fun TranscriptSummary(counts: List<TranscriptCount>, expanded: Boolean, onToggle: () -> Unit) {
    val total = counts.sumOf { it.total }
    val withTranscript = counts.sumOf { it.withTranscript }
    val shows = counts.count { it.withTranscript > 0 }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .clickable(enabled = counts.isNotEmpty(), onClick = onToggle)
            .padding(12.dp),
    ) {
        Text("Transcripts in your feeds", style = MaterialTheme.typography.titleSmall)
        Text(
            if (counts.isEmpty()) "Subscribe to some podcasts to see how many publish transcripts."
            else "$withTranscript of $total episodes have one, from $shows of ${counts.size} shows. " +
                if (expanded) "Tap to hide." else "Tap to see which.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (expanded) {
            counts.forEach { c ->
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Text(c.podcastTitle, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(
                        "${c.withTranscript} / ${c.total}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (c.withTranscript > 0) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
            }
            Text(
                "Counts update when your podcasts refresh (pull down on Home).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}
