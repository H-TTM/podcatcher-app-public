package app.podcatcher.ui.screens

import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.foundation.clickable
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import app.podcatcher.ads.UsageTotals
import app.podcatcher.ads.AdProvider
import app.podcatcher.ads.AdReader
import app.podcatcher.ads.EvalCandidate
import app.podcatcher.ads.EvalCase
import app.podcatcher.data.db.EpisodeEntity
import app.podcatcher.ads.EvalSet
import app.podcatcher.ads.summarise
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MenuAnchorType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.remember
import androidx.compose.foundation.shape.RoundedCornerShape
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
import app.podcatcher.data.HomeView
import app.podcatcher.data.ThemeMode
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.ui.Alignment
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun SettingsScreen(
    credentials: ApiCredentials,
    settings: AppSettings,
    usageFlow: StateFlow<UsageTotals>,
    evalCases: Collection<EvalCase>,
    evalStatus: EvalSet.RunStatus?,
    evalCandidates: List<EvalCandidate>,
    onAddEval: (EpisodeEntity) -> Unit,
    onOpenEpisode: (EpisodeEntity) -> Unit,
    onRunEval: (AdReader) -> Unit,
    onExportEval: () -> Unit,
    opmlStatus: String?,
    onImportOpml: (android.net.Uri) -> Unit,
    onExportOpml: () -> Unit,
    onAdKeysSaved: () -> Unit,
    onCheckUpdates: suspend () -> Boolean?,
    onBack: () -> Unit,
) {
    val updateScope = androidx.compose.runtime.rememberCoroutineScope()
    var updateMessage by rememberSaveable { mutableStateOf<String?>(null) }
    val usage by usageFlow.collectAsStateWithLifecycle()
    val provider by settings.adProvider.collectAsStateWithLifecycle()
    var groqKey by rememberSaveable { mutableStateOf(credentials.groqKey) }
    var deepseekKey by rememberSaveable { mutableStateOf(credentials.deepseekKey) }
    val queueEnabled by settings.queueEnabled.collectAsStateWithLifecycle()
    val adSkip by settings.adSkipEnabled.collectAsStateWithLifecycle()
    val adWifiOnly by settings.adWifiOnly.collectAsStateWithLifecycle()
    var deepgramKey by rememberSaveable { mutableStateOf(credentials.deepgramKey) }
    var anthropicKey by rememberSaveable { mutableStateOf(credentials.anthropicKey) }
    var openaiKey by rememberSaveable { mutableStateOf(credentials.openaiKey) }
    var adKeysSaved by rememberSaveable { mutableStateOf(false) }
    var key by rememberSaveable { mutableStateOf(credentials.key) }
    var secret by rememberSaveable { mutableStateOf(credentials.secret) }
    var showSecret by rememberSaveable { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val pickOpml = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(onImportOpml) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Settings") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        )
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
            val themeMode by settings.themeMode.collectAsStateWithLifecycle()
            Text("Theme", style = MaterialTheme.typography.titleMedium)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 24.dp)) {
                ThemeMode.entries.forEachIndexed { i, mode ->
                    SegmentedButton(
                        selected = mode == themeMode,
                        onClick = { settings.setThemeMode(mode) },
                        shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                    ) { Text(mode.label) }
                }
            }
            val homeView by settings.homeView.collectAsStateWithLifecycle()
            Text("Home shows", style = MaterialTheme.typography.titleMedium)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 24.dp)) {
                HomeView.entries.forEachIndexed { i, view ->
                    SegmentedButton(
                        selected = view == homeView,
                        onClick = { settings.setHomeView(view) },
                        shape = SegmentedButtonDefaults.itemShape(i, HomeView.entries.size),
                    ) { Text(view.label) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 24.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Queue", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Adds an add-to-queue button to every episode. Your queue is in the Library tab.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = queueEnabled, onCheckedChange = settings::setQueueEnabled, modifier = Modifier.padding(start = 16.dp))
            }
            Text("Subscriptions", style = MaterialTheme.typography.titleMedium)
            Text(
                "Move your podcasts to or from another app with an OPML file. Most podcast apps can export and import one.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row {
                TextButton(onClick = { pickOpml.launch(arrayOf("*/*")) }) { Text("Import OPML") }
                TextButton(onClick = onExportOpml) { Text("Export OPML") }
            }
            opmlStatus?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(24.dp))
            SwitchRow(
                "Skip ads",
                "When you download an episode you can choose \"Download & skip ads\". AI then finds the ads in it and the " +
                    "player skips them. You pay the AI provider directly, only for the episodes you choose.",
                adSkip, settings::setAdSkipEnabled,
            )
            if (adSkip) {
                SwitchRow("Only on Wi-Fi", "Each check uploads the downloaded episode, typically 25–60 MB an hour. With this on, checks wait until you are on Wi-Fi.", adWifiOnly, settings::setAdWifiOnly)
                UsageCard(usage)
                ProviderDropdown(provider) { settings.setAdProvider(it); adKeysSaved = false }
                if (provider.usesGroq) {
                    KeyField("Groq API key", groqKey) { groqKey = it; adKeysSaved = false }
                    TextButton(onClick = { uriHandler.openUri("https://console.groq.com/keys") }) { Text("Get a key at console.groq.com") }
                } else {
                    KeyField("Deepgram API key", deepgramKey) { deepgramKey = it; adKeysSaved = false }
                    TextButton(onClick = { uriHandler.openUri("https://console.deepgram.com/signup") }) { Text("Get a key at deepgram.com") }
                }
                when (provider.reader) {
                    AdReader.DEEPSEEK -> {
                        KeyField("DeepSeek API key", deepseekKey) { deepseekKey = it; adKeysSaved = false }
                        KeyNote("DeepSeek is prepaid: you top up a balance, so you can't spend more than you've added.")
                        TextButton(onClick = { uriHandler.openUri("https://platform.deepseek.com/api_keys") }) { Text("Get a key at platform.deepseek.com") }
                    }
                    AdReader.CLAUDE -> {
                        KeyField("Anthropic API key", anthropicKey) { anthropicKey = it; adKeysSaved = false }
                        KeyNote("A Claude subscription doesn't cover this. Add credit to an Anthropic API account.")
                        TextButton(onClick = { uriHandler.openUri("https://platform.claude.com/settings/keys") }) { Text("Get a key at platform.claude.com") }
                    }
                    AdReader.OPENAI -> {
                        KeyField("OpenAI API key", openaiKey) { openaiKey = it; adKeysSaved = false }
                        KeyNote("A ChatGPT subscription doesn't cover this. Add credit to an OpenAI API account.")
                        TextButton(onClick = { uriHandler.openUri("https://platform.openai.com/api-keys") }) { Text("Get a key at platform.openai.com") }
                    }
                }
                val changed = groqKey.trim() != credentials.groqKey || deepseekKey.trim() != credentials.deepseekKey ||
                    deepgramKey.trim() != credentials.deepgramKey ||
                    anthropicKey.trim() != credentials.anthropicKey || openaiKey.trim() != credentials.openaiKey
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 24.dp)) {
                    Button(
                        onClick = {
                            credentials.saveAdKeys(deepgramKey, anthropicKey)
                            credentials.saveGroqDeepSeekKeys(groqKey, deepseekKey)
                            credentials.saveOpenAiKey(openaiKey)
                            adKeysSaved = true
                            onAdKeysSaved()
                        },
                        enabled = changed,
                    ) { Text("Save keys") }
                    if (adKeysSaved) Text("Saved", modifier = Modifier.padding(start = 12.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                val readerKey = when (provider.reader) {
                    AdReader.DEEPSEEK -> credentials.deepseekKey
                    AdReader.CLAUDE -> credentials.anthropicKey
                    AdReader.OPENAI -> credentials.openaiKey
                }
                EvalSection(evalCases, evalStatus, provider.reader, hasKey = readerKey.isNotBlank(), onRunEval, onExportEval)
                EvalCandidates(evalCandidates, onAddEval, onOpenEpisode)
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
            Text("App", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 32.dp))
            Text(
                "Version ${app.podcatcher.BuildConfig.VERSION_NAME}. Updates come from GitHub; when there's a new one you'll see " +
                    "Update available at the bottom of the screen, and the update button on Home turns blue.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 24.dp)) {
                TextButton(onClick = {
                    updateMessage = "Checking…"
                    updateScope.launch {
                        updateMessage = when (onCheckUpdates()) {
                            true -> "Update available: see the bottom of the screen"
                            false -> "You're on the latest version"
                            null -> "Couldn't reach GitHub. Try again later"
                        }
                    }
                }) { Text("Check for updates") }
                updateMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            }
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

@Composable
private fun KeyNote(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Which pair of services checks for ads: one listens, the other finds the ads. */
@Composable
private fun ProviderDropdown(selected: AdProvider, onSelect: (AdProvider) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(
            value = selected.label,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text("Checked by") },
            supportingText = { Text("${selected.body} Roughly ${selected.hourCost} an hour.") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            AdProvider.offered.forEach { p ->
                DropdownMenuItem(
                    text = {
                        Column(Modifier.padding(vertical = 8.dp)) {
                            Text(p.label, style = MaterialTheme.typography.bodyLarge)
                            Text("Roughly ${p.hourCost} an hour", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    trailingIcon = if (p == selected) ({ Icon(Icons.Filled.Check, "Selected") }) else null,
                    onClick = { onSelect(p); open = false },
                )
            }
        }
    }
    Spacer(Modifier.height(8.dp))
}

/** The approved episodes: compare AIs on them, and export the lot. */
@Composable
private fun EvalSection(
    cases: Collection<EvalCase>, status: EvalSet.RunStatus?, reader: AdReader, hasKey: Boolean,
    onRun: (AdReader) -> Unit, onExport: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodySmall
    val ready = cases.count { it.transcript.isNotEmpty() }
    val running = status?.running == true
    Text("Eval set", style = MaterialTheme.typography.titleSmall)
    Text(
        if (cases.isEmpty()) "Empty. On an episode whose skips were right, tap \"Skips were right\" to add it. " +
            "These are used to test a different model against results you've approved."
        else "${cases.size} episode${if (cases.size == 1) "" else "s"} whose skips you approved, kept on this phone even after you " +
            "delete the downloads. Run them with another AI to compare: it reads the saved transcripts, so it costs about a penny " +
            "an episode and doesn't change your skips.",
        style = small, color = muted,
    )
    summarise(cases).forEach { s ->
        Text(
            (s.ai?.label ?: "AI not recorded") + if (s.approved) " (approved)" else "",
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp),
        )
        val sec = s.skippedSec.toLong()
        Text(
            listOfNotNull(
                "${s.episodes} episode${if (s.episodes == 1) "" else "s"}",
                "${s.ads} ad${if (s.ads == 1) "" else "s"}",
                "${sec / 60}m ${sec % 60}s skipped",
                if (s.approved) null else "${s.samePercent}% the same times",
                s.findAdsUsd?.let { app.podcatcher.ads.Gbp.format(it) + " to find the ads" },
            ).joinToString(" · "),
            style = small, color = muted,
        )
    }
    if (status != null) Text(status.text, style = small, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
    Row(Modifier.padding(bottom = 16.dp)) {
        TextButton(onClick = { onRun(reader) }, enabled = ready > 0 && hasKey && !running) { Text("Run with ${reader.label}") }
        TextButton(onClick = onExport, enabled = cases.isNotEmpty() && !running) { Text("Export eval set") }
    }
}

/** Downloaded episodes that were checked for ads but not marked: a tick adds one, tapping its name opens it. */
@Composable
private fun EvalCandidates(list: List<EvalCandidate>, onAdd: (EpisodeEntity) -> Unit, onOpen: (EpisodeEntity) -> Unit) {
    if (list.isEmpty()) return
    var showAll by rememberSaveable { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Text("Checked but not marked (${list.size})", style = MaterialTheme.typography.titleSmall)
    Text(
        "Tap the tick if an episode's skips were right, to add it to the eval set. Tap its name to open it.",
        style = MaterialTheme.typography.bodySmall, color = muted,
    )
    (if (showAll) list else list.take(5)).forEach { (ep, scan) ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable { onOpen(ep) }.padding(vertical = 8.dp)) {
                Text(ep.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sec = scan.totalMs / 1000
                val found = if (scan.segments.isEmpty()) "No ads found"
                    else "${scan.segments.size} ad${if (scan.segments.size == 1) "" else "s"} · ${sec / 60}m ${sec % 60}s"
                Text("$found · ${ep.podcastTitle}", style = MaterialTheme.typography.bodySmall, color = muted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { onAdd(ep) }) {
                Icon(Icons.Outlined.CheckCircle, "Skips were right: ${ep.title}", tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
    if (list.size > 5) TextButton(onClick = { showAll = !showAll }) { Text(if (showAll) "Show fewer" else "Show all ${list.size}") }
    Spacer(Modifier.height(16.dp))
}

/** What ad checks have cost so far, estimated from token counts and list prices. */
@Composable
private fun UsageCard(totals: UsageTotals) {
    val u = totals.usage
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .padding(12.dp),
    ) {
        Text("Spent on ad checks (estimate)", style = MaterialTheme.typography.titleSmall)
        Text("The Costs tab has the full history, by day, week or month.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (totals.episodes == 0) {
            Text("Nothing yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(
                "%s over %d episode%s · about %s each".format(
                    app.podcatcher.ads.Gbp.formatPounds(u.costUsd), totals.episodes, if (totals.episodes == 1) "" else "s",
                    app.podcatcher.ads.Gbp.format(u.costUsd / totals.episodes),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "%,d tokens in · %,d out".format(u.inputTokens, u.outputTokens) +
                    if (u.audioMinutes > 0) " · %.0f min transcribed".format(u.audioMinutes) else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
