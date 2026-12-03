package com.ultron.capture.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Title
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ultron.capture.core.ai.ProviderType
import com.ultron.capture.openEntry
import com.ultron.capture.ui.UltronViewModel
import com.ultron.capture.ui.components.EntryRow
import com.ultron.capture.ui.components.GlassCard
import com.ultron.capture.ui.components.SectionTitle
import com.ultron.capture.ui.components.UltronCore
import com.ultron.capture.ui.theme.UltronColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UltronTopBar(title: String, nav: NavHostController?, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            if (nav != null && nav.previousBackStackEntry != null) {
                IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            }
        },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = UltronColors.Black, titleContentColor = UltronColors.Text),
    )
}

@Composable
fun HomeScreen(vm: UltronViewModel, nav: NavHostController) {
    val snap by vm.snapshot.collectAsState()
    val settings by vm.settings.collectAsState()
    val capturing by vm.capturing.collectAsState()
    var text by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var showTitle by rememberSaveable { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current

    val stats = remember(snap) { vm.stats() }
    val review = remember(snap) { vm.dailyReview() }
    val due = remember(snap) { vm.dueTasks() }
    val recent = remember(snap) { snap.entries.take(8) }

    LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                UltronCore(56.dp, busy = stats.aiPending > 0 || capturing)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("ULTRON", style = MaterialTheme.typography.displaySmall, color = UltronColors.Text)
                    val status = when {
                        settings.providerType == ProviderType.NONE -> "Offline intelligence · on-device"
                        settings.providerType.needsApiKey && !settings.hasApiKey -> "${settings.providerType.displayName} · key missing"
                        else -> "${settings.providerType.displayName} · ${settings.chatModel}"
                    }
                    Text(status.uppercase(), style = MaterialTheme.typography.labelSmall, color = UltronColors.SilverDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { nav.navigate("settings") }, modifier = Modifier.testTag("open_settings")) { Icon(Icons.Outlined.Settings, "Settings", tint = UltronColors.Silver) }
            }
        }
        item {
            GlassCard(highlight = text.isNotBlank()) {
                OutlinedTextField(
                    text, { text = it },
                    placeholder = { Text("Feed Ultron anything — thoughts, research, code, tasks, articles…", color = UltronColors.TextMuted) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 170.dp).testTag("capture_text"),
                    minLines = 7, maxLines = 18,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = UltronColors.Red, unfocusedBorderColor = UltronColors.Steel,
                        focusedContainerColor = UltronColors.Black.copy(alpha = 0.4f), unfocusedContainerColor = UltronColors.Black.copy(alpha = 0.4f),
                    ),
                )
                if (showTitle) {
                    OutlinedTextField(title, { title = it.take(200) }, label = { Text("Title (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { clipboard.getText()?.text?.let { text = if (text.isBlank()) it else "$text\n\n$it" } }, modifier = Modifier.testTag("paste")) {
                        Icon(Icons.Outlined.ContentPaste, "Paste from clipboard", tint = UltronColors.Silver)
                    }
                    IconButton(onClick = { showTitle = !showTitle }) { Icon(Icons.Outlined.Title, "Add title", tint = if (showTitle) UltronColors.RedBright else UltronColors.Silver) }
                    if (text.isNotEmpty()) IconButton(onClick = { text = ""; title = "" }) { Icon(Icons.Outlined.Close, "Clear", tint = UltronColors.Silver) }
                    Text(if (text.isEmpty()) "" else "${text.length} chars", style = MaterialTheme.typography.labelSmall, color = UltronColors.SilverDim, modifier = Modifier.weight(1f))
                    Button(
                        onClick = { vm.capture(text, title.ifBlank { null }) { text = ""; title = ""; showTitle = false } },
                        enabled = text.isNotBlank() && !capturing,
                        colors = ButtonDefaults.buttonColors(containerColor = UltronColors.Red),
                        modifier = Modifier.testTag("capture_submit"),
                    ) {
                        if (capturing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = UltronColors.Text) else Text("Capture")
                    }
                }
            }
        }
        if (snap.loaded && snap.entries.isNotEmpty()) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("Entries", "${stats.total}", Modifier.weight(1f)) { nav.navigate("stats") }
                    StatTile("Links", "${stats.connections}", Modifier.weight(1f)) { nav.navigate("connections") }
                    StatTile("Tasks", "${stats.tasksOpen}", Modifier.weight(1f)) { nav.navigate("list/tasks") }
                    StatTile("Inbox", "${stats.inbox}", Modifier.weight(1f), highlight = stats.inbox > 0) { nav.navigate("inbox") }
                }
            }
        }
        if (stats.inbox > 0 || stats.aiPending > 0 || stats.aiFailed > 0) {
            item {
                GlassCard(onClick = { nav.navigate("inbox") }, highlight = stats.inbox > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Inbox, null, tint = UltronColors.RedBright)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(if (stats.inbox > 0) "${stats.inbox} awaiting your review" else "Inbox clear", style = MaterialTheme.typography.titleMedium)
                            val parts = buildList {
                                if (stats.aiPending > 0) add("${stats.aiPending} being analysed")
                                if (stats.aiFailed > 0) add("${stats.aiFailed} AI failures (offline result kept)")
                            }
                            if (parts.isNotEmpty()) Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
                        }
                        Text("Review", color = UltronColors.RedBright, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        if (due.isNotEmpty()) {
            item { SectionTitle("Due soon") }
            items(due.take(5), key = { "t${it.first.id}" }) { (task, entry) ->
                GlassCard(onClick = { nav.openEntry(entry.id) }, padding = 10.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(task.done, { vm.setTaskDone(task, it) })
                        Column(Modifier.weight(1f)) {
                            Text(task.text, style = MaterialTheme.typography.bodyLarge)
                            Text("${task.dueDate} · ${entry.entry.title}", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        if (review.isNotEmpty()) {
            item { SectionTitle("Daily review · rediscover") }
            items(review, key = { "r${it.id}" }) { e -> EntryRow(e, { nav.openEntry(e.id) }, badge = "RESURFACED") }
        }
        if (recent.isNotEmpty()) {
            item { SectionTitle("Capture history") { TextButton(onClick = { nav.navigate("list/history") }) { Text("See all") } } }
            items(recent, key = { "h${it.id}" }) { e -> EntryRow(e, { nav.openEntry(e.id) }) }
        } else if (snap.loaded) {
            item {
                GlassCard {
                    Text("Your vault is empty", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.size(4.dp))
                    Text(
                        "Paste or type anything above and tap Capture. Ultron files it into the right category, extracts tasks and dates, " +
                            "tags it and links it to related knowledge. You can also share text into Ultron from any app.",
                        style = MaterialTheme.typography.bodyMedium, color = UltronColors.TextMuted,
                    )
                }
            }
        }
    }
}

@Composable
fun StatTile(label: String, value: String, modifier: Modifier = Modifier, highlight: Boolean = false, onClick: () -> Unit) {
    GlassCard(modifier, onClick = onClick, padding = 10.dp, highlight = highlight) {
        Text(value, style = MaterialTheme.typography.headlineSmall, color = if (highlight) UltronColors.RedBright else UltronColors.Text)
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = UltronColors.SilverDim)
    }
}

/** Clickable wrapper kept for list rows that are not cards. */
fun Modifier.clickableRow(onClick: () -> Unit) = this.clickable(onClick = onClick)
