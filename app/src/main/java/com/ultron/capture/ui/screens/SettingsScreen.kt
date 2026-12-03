package com.ultron.capture.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.navigation.NavHostController
import com.ultron.capture.core.ai.ProviderType
import com.ultron.capture.ui.UltronViewModel
import com.ultron.capture.ui.components.ConfirmDialog
import com.ultron.capture.ui.components.GlassCard
import com.ultron.capture.ui.components.SectionTitle
import com.ultron.capture.ui.components.formatDateTime
import com.ultron.capture.ui.theme.UltronColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun providerHelp(t: ProviderType) = when (t) {
    ProviderType.NONE -> "Everything works offline: on-device categorisation, tagging, task and date extraction, semantic search and a retrieval assistant. No data leaves your phone."
    ProviderType.GEMINI -> "Needs a Gemini API key from Google AI Studio (aistudio.google.com). A Gemini app / Google One subscription does not include API access; the API has its own free tier and billing."
    ProviderType.ANTHROPIC -> "Needs an API key from console.anthropic.com. A Claude.ai Pro/Max subscription does not include API credits; API usage is billed separately."
    ProviderType.OPENAI -> "Needs an API key from platform.openai.com. ChatGPT Plus does not include API access. Any OpenAI-compatible service can be used by changing the base URL."
    ProviderType.LOCAL -> "Free and private: run Ollama or LM Studio on a computer on your network (or over Tailscale) and enter its address. HTTP is only allowed for private/LAN addresses."
    ProviderType.RELAY -> "Your provider key stays on your own server running the included Ultron relay. The phone stores only a relay access token."
}

@Composable
fun SettingsScreen(vm: UltronViewModel, nav: NavHostController) {
    val settings by vm.settings.collectAsState()
    val testing by vm.testing.collectAsState()
    val testResult by vm.testResult.collectAsState()
    val models by vm.models.collectAsState()
    val busy by vm.busy.collectAsState()
    val usage by vm.usage.collectAsState()
    val context = LocalContext.current

    var type by rememberSaveable { mutableStateOf(settings.providerType) }
    val stored = remember(type, settings) { vm.storedFor(type) }
    var baseUrl by rememberSaveable(type) { mutableStateOf(stored.baseUrl) }
    var chatModel by rememberSaveable(type) { mutableStateOf(stored.chatModel) }
    var embedModel by rememberSaveable(type) { mutableStateOf(stored.embeddingModel) }
    var apiKey by remember(type) { mutableStateOf("") }
    var modelMenu by remember { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf<android.net.Uri?>(null) }
    LaunchedEffect(type) { vm.testResult.value = null; vm.models.value = emptyList() }

    val stamp = remember { SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) }
    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { it?.let { u -> vm.export(u, "zip") } }
    val jsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let { u -> vm.export(u, "json") } }
    val mdLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { it?.let { u -> vm.export(u, "markdown") } }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { confirmRestore = it }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) vm.importFiles(it) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.setDailyDigest(granted); if (!granted) vm.toast("Notifications permission denied — digest stays off")
    }

    Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent, topBar = { UltronTopBar("Settings", null) }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 48.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            busy?.let { b -> item { Column { Text(b, style = MaterialTheme.typography.bodySmall); LinearProgressIndicator(Modifier.fillMaxWidth(), color = UltronColors.Red) } } }
            item { SectionTitle("Where your text is processed") }
            item {
                GlassCard(padding = 12.dp, highlight = settings.providerType != ProviderType.NONE) {
                    if (settings.providerType == ProviderType.NONE) {
                        Text("On this device only", style = MaterialTheme.typography.titleMedium, color = UltronColors.Success)
                        Text("Organising, search and statistics all run locally. No text is sent anywhere.", style = MaterialTheme.typography.bodyMedium, color = UltronColors.TextMuted)
                    } else {
                        val host = runCatching { java.net.URI(settings.baseUrl).host }.getOrNull() ?: settings.baseUrl
                        Text("On-device first, then ${settings.providerType.displayName}", style = MaterialTheme.typography.titleMedium, color = UltronColors.Warning)
                        Text("Every capture is organised on your device immediately. The text of new captures is also sent to $host for refinement. If that fails, your on-device result stays.", style = MaterialTheme.typography.bodyMedium, color = UltronColors.TextMuted)
                    }
                }
            }
            item { SectionTitle("Appearance & motion") }
            item {
                GlassCard(padding = 12.dp) {
                    ChoiceRow("Theme", listOf("SYSTEM" to "System", "DARK" to "Dark", "LIGHT" to "Light"), settings.theme) { vm.setTheme(it) }
                    HorizontalDivider(color = UltronColors.Steel, modifier = Modifier.padding(vertical = 6.dp))
                    ChoiceRow("Accent", listOf("RED" to "Ultron red", "SILVER" to "Silver", "BLUE" to "Blue"), settings.accent) { vm.setAccent(it) }
                    HorizontalDivider(color = UltronColors.Steel, modifier = Modifier.padding(vertical = 6.dp))
                    ChoiceRow("Animations", listOf("SYSTEM" to "Follow system", "FULL" to "Full", "REDUCED" to "Reduced"), settings.motion) { vm.setMotion(it) }
                    Text("Reduced removes counters, shimmer and background movement. “Follow system” respects Android's remove-animations setting.", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
                }
            }
            item { SectionTitle("AI provider") }
            item {
                GlassCard(padding = 12.dp) {
                    ProviderType.entries.forEach { t ->
                        Row(
                            Modifier.fillMaxWidth().selectable(type == t, onClick = { type = t }).padding(vertical = 2.dp).testTag("provider_${t.name}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(type == t, { type = t })
                            Column(Modifier.weight(1f)) {
                                Text(t.displayName, style = MaterialTheme.typography.bodyLarge)
                                if (t == settings.providerType) Text("Active", style = MaterialTheme.typography.labelSmall, color = UltronColors.RedBright)
                            }
                        }
                    }
                    Text(providerHelp(type), style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted, modifier = Modifier.padding(top = 6.dp))
                }
            }
            if (type != ProviderType.NONE) item {
                GlassCard(padding = 12.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(baseUrl, { baseUrl = it.trim() }, label = { Text("Base URL") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(chatModel, { chatModel = it.trim() }, label = { Text("Model") }, singleLine = true, modifier = Modifier.weight(1f))
                            TextButton(onClick = { vm.fetchModels(type, baseUrl, chatModel, embedModel, apiKey); modelMenu = true }) { Text("List") }
                            DropdownMenu(modelMenu && models.isNotEmpty(), { modelMenu = false }) {
                                models.take(60).forEach { m -> DropdownMenuItem({ Text(m) }, { chatModel = m; modelMenu = false }) }
                            }
                        }
                        if (type != ProviderType.ANTHROPIC) {
                            OutlinedTextField(embedModel, { embedModel = it.trim() }, label = { Text("Embedding model (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        }
                        if (type.needsApiKey || type == ProviderType.LOCAL) {
                            OutlinedTextField(
                                apiKey, { apiKey = it.trim() },
                                label = { Text(if (type == ProviderType.RELAY) "Relay token" else if (type == ProviderType.LOCAL) "API key (optional)" else "API key") },
                                placeholder = { if (stored.hasApiKey) Text("•••••• stored — leave blank to keep") },
                                singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().testTag("api_key"),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                            )
                            Text(
                                "Keys are encrypted with the Android Keystore, never leave this device except to the provider you choose, are excluded from backups and exports, and are never logged.",
                                style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted,
                            )
                        }
                        testResult?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = if (it.startsWith("✓")) UltronColors.Success else MaterialTheme.colorScheme.error) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(onClick = { vm.testProvider(type, baseUrl, chatModel, embedModel, apiKey) }, enabled = !testing) {
                                if (testing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Text("Test")
                            }
                            if (stored.hasApiKey) TextButton(onClick = { vm.clearKey(type) }) { Text("Remove key") }
                            Spacer(Modifier.weight(1f))
                            Button(onClick = { vm.saveProvider(type, baseUrl, chatModel, embedModel, apiKey); apiKey = "" },
                                colors = ButtonDefaults.buttonColors(containerColor = UltronColors.Red), modifier = Modifier.testTag("save_provider")) { Text("Save & use") }
                        }
                    }
                }
            } else if (settings.providerType != ProviderType.NONE) item {
                Button(onClick = { vm.saveProvider(ProviderType.NONE, "", "", "", null) }, colors = ButtonDefaults.buttonColors(containerColor = UltronColors.Red)) { Text("Switch to offline mode") }
            }

            item { SectionTitle("Organisation") }
            item {
                GlassCard(padding = 12.dp) {
                    ToggleRow("Organise automatically", "File captures without inbox approval", settings.autoOrganize) { vm.setAutoOrganize(it) }
                    HorizontalDivider(color = UltronColors.Steel)
                    ToggleRow("AI embeddings", "Store provider embeddings for better semantic search", settings.useEmbeddings) { vm.setUseEmbeddings(it) }
                    HorizontalDivider(color = UltronColors.Steel)
                    ToggleRow("AI query understanding", "Embed search queries with the provider (sends the query text)", settings.aiSemanticSearch) { vm.setAiSemanticSearch(it) }
                    HorizontalDivider(color = UltronColors.Steel)
                    ToggleRow("Daily review notification", "A daily digest of due tasks and resurfaced knowledge", settings.dailyDigest) { on ->
                        if (on && Build.VERSION.SDK_INT >= 33 &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.setDailyDigest(on)
                    }
                    if (settings.providerType != ProviderType.NONE) {
                        HorizontalDivider(color = UltronColors.Steel)
                        TextButton(onClick = { vm.queueAllForAi() }) { Text("Re-organise all offline entries with AI") }
                    }
                }
            }

            item { SectionTitle("Your data") }
            item {
                GlassCard(padding = 12.dp) {
                    Text("Everything is stored locally in SQLite. Exports are open formats you can use anywhere.", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
                    DataAction("Full backup (.zip)", "Database, JSON and Markdown — restorable") { backupLauncher.launch("ultron-backup-$stamp.zip") }
                    DataAction("Export JSON", "Portable vault file") { jsonLauncher.launch("ultron-vault-$stamp.json") }
                    DataAction("Export Markdown", "One .md file per entry, Obsidian-friendly") { mdLauncher.launch("ultron-markdown-$stamp.zip") }
                    DataAction("Restore backup", "From a .zip backup or .json export") { restoreLauncher.launch(arrayOf("application/zip", "application/json", "application/octet-stream")) }
                    DataAction("Bulk import text files", ".txt / .md / .json — notes are split and captured") { importLauncher.launch(arrayOf("text/*", "application/json", "application/octet-stream")) }
                    DataAction("Recently deleted", "Restore or permanently delete entries") { nav.navigate("trash") }
                    DataAction("Statistics", "What your vault contains") { nav.navigate("stats") }
                }
            }

            item { SectionTitle("Organisation tools") }
            item {
                GlassCard(padding = 12.dp) {
                    DataAction("Manage categories", "Create, rename, reorder, merge and delete categories and subcategories") { nav.navigate("vault") }
                    DataAction("Needs review", "Entries Ultron was unsure about, and possible duplicates") { nav.navigate("inbox") }
                    DataAction("Export centre", "Markdown, JSON, TXT, CSV or ZIP — everything, a category or a selection") { nav.navigate("export/all") }
                }
            }
            item { SectionTitle("Storage") }
            item { StorageCard(vm) }
            item { SectionTitle("About") }
            item {
                GlassCard(padding = 12.dp) {
                    Text("ULTRON · Knowledge organiser", style = MaterialTheme.typography.titleMedium)
                    Text("Version ${com.ultron.capture.BuildConfig.VERSION_NAME}. Your data lives in a local database on this device. API keys are encrypted with the Android Keystore and are never logged, backed up or exported.", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
                }
            }

            item { SectionTitle("AI usage log") }
            if (usage.isEmpty()) item { Text("No AI requests yet.", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted) }
            else {
                item {
                    val ok = usage.count { it.success }
                    Text("${usage.size} recent requests · $ok succeeded · ${usage.sumOf { it.inputTokens + it.outputTokens }} tokens reported",
                        style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
                }
                items(usage.take(40), key = { it.id }) { u ->
                    Column {
                        Text("${if (u.success) "✓" else "✗"} ${u.operation.lowercase()} · ${u.provider}${u.model?.let { " · $it" } ?: ""}",
                            style = MaterialTheme.typography.bodyMedium, color = if (u.success) UltronColors.Text else MaterialTheme.colorScheme.error)
                        Text("${formatDateTime(u.createdAt)} · ${u.durationMs} ms" + (if (u.inputTokens + u.outputTokens > 0) " · ${u.inputTokens}+${u.outputTokens} tok" else "") +
                            (u.error?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted, maxLines = 2)
                    }
                }
            }
        }
    }
    confirmRestore?.let { uri ->
        ConfirmDialog("Restore this backup?", "Your current vault will be replaced. A safety backup of it is saved first, so nothing is lost.", "Restore",
            { vm.restore(uri) }, { confirmRestore = null }, destructive = true)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ChoiceRow(title: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Column {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (k, label) -> FilterChip(selected == k, { onSelect(k) }, label = { Text(label) }, colors = chipColors(), modifier = Modifier.testTag("choice_${title}_$k")) }
        }
    }
}

@Composable
private fun StorageCard(vm: UltronViewModel) {
    val snap by vm.snapshot.collectAsState()
    val trash by vm.trash.collectAsState()
    val ctx = LocalContext.current
    val sizes = remember(snap.entries.size, snap.archived.size, trash.size) {
        val db = ctx.getDatabasePath(com.ultron.capture.data.db.UltronDatabase.NAME)
        val exports = java.io.File(ctx.cacheDir, "exports").listFiles()?.sumOf { it.length() } ?: 0L
        (if (db.exists()) db.length() else 0L) to exports
    }
    fun human(b: Long) = when { b < 1024 -> "$b B"; b < 1048576 -> "%.1f KB".format(b / 1024.0); else -> "%.1f MB".format(b / 1048576.0) }
    GlassCard(padding = 12.dp) {
        Text("${snap.entries.size} entries · ${snap.archived.size} archived · ${trash.size} recently deleted", style = MaterialTheme.typography.bodyMedium)
        Text("Database: ${human(sizes.first)} · Temporary export files: ${human(sizes.second)}", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
        Text("Recently deleted entries are removed for good after 30 days.", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
    }
}

@Composable
private fun ToggleRow(title: String, desc: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
        }
        Switch(value, onChange)
    }
}

@Composable
private fun DataAction(title: String, desc: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickableRow(onClick).padding(vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = UltronColors.Text)
        Text(desc, style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
    }
}

@Composable
fun StatsScreen(vm: UltronViewModel, nav: NavHostController) {
    val snap by vm.snapshot.collectAsState()
    val s = remember(snap) { vm.stats() }
    Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent, topBar = { UltronTopBar("Statistics", nav) }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("Entries", "${s.total}", Modifier.weight(1f)) { nav.navigate("list/history") }
                    StatTile("This week", "${s.addedThisWeek}", Modifier.weight(1f)) { nav.navigate("list/history") }
                    StatTile("Links", "${s.connections}", Modifier.weight(1f)) { nav.navigate("connections") }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("Open tasks", "${s.tasksOpen}", Modifier.weight(1f), highlight = s.tasksOverdue > 0) { nav.navigate("list/tasks") }
                    StatTile("Done", "${s.tasksDone}", Modifier.weight(1f)) { nav.navigate("list/tasks") }
                    StatTile("Tags", "${s.tags}", Modifier.weight(1f)) { nav.navigate("search") }
                }
            }
            item {
                GlassCard(padding = 12.dp) {
                    Text("AI-organised ${s.aiProcessed} · pending ${s.aiPending} · failed ${s.aiFailed}", style = MaterialTheme.typography.bodyMedium)
                    Text("${s.topCategories} categories · ${s.subcategories} subcategories · ${s.favorites} favourites · ${"%,d".format(s.totalCharacters)} characters captured",
                        style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
                    if (s.tasksOverdue > 0) Text("${s.tasksOverdue} overdue task(s)", color = UltronColors.RedBright, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (s.byCategory.isNotEmpty()) item { BarCard("By category", s.byCategory) }
            if (s.byType.isNotEmpty()) item { BarCard("By knowledge type", s.byType.map { it.first.lowercase() to it.second }) }
            if (s.topTags.isNotEmpty()) item { BarCard("Top tags", s.topTags.take(12)) }
            if (s.mostReferenced.isNotEmpty()) item {
                GlassCard(padding = 12.dp) {
                    SectionTitle("Most referenced")
                    s.mostReferenced.take(8).forEach { e ->
                        Text("${e.entry.title} · ${e.references}", style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                            modifier = Modifier.fillMaxWidth().clickableRow { nav.navigate("entry/${e.id}") }.padding(vertical = 4.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun BarCard(title: String, rows: List<Pair<String, Int>>) {
    val max = rows.maxOf { it.second }.coerceAtLeast(1)
    GlassCard(padding = 12.dp) {
        SectionTitle(title)
        rows.forEach { (label, n) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(0.4f), maxLines = 1)
                LinearProgressIndicator(progress = { n.toFloat() / max }, modifier = Modifier.weight(0.5f), color = UltronColors.forCategory(label), trackColor = UltronColors.SurfaceHighest)
                Text("  $n", style = MaterialTheme.typography.bodySmall, color = UltronColors.Silver)
            }
        }
    }
}
