package com.ultron.capture.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.ultron.capture.core.ai.ProviderType
import com.ultron.capture.core.stats.Insights
import com.ultron.capture.openEntry
import com.ultron.capture.ui.CaptureStage
import com.ultron.capture.ui.UltronViewModel
import com.ultron.capture.ui.components.*
import com.ultron.capture.ui.theme.UltronColors
import com.ultron.capture.ui.toInsight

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
        colors = TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent, titleContentColor = UltronColors.Text),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(vm: UltronViewModel, nav: NavHostController) {
    val snap by vm.snapshot.collectAsState()
    val settings by vm.settings.collectAsState()
    val stage by vm.captureStage.collectAsState()
    var text by rememberSaveable { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    val organising = stage == CaptureStage.Organising

    // The input is cleared only once the entry is safely stored and organised.
    LaunchedEffect(stage) { if (stage is CaptureStage.Done) text = "" }

    val stats = remember(snap) { vm.stats() }
    val insights = remember(snap) { snap.entries.map { it.toInsight() } }
    val today = remember { java.time.LocalDate.now() }
    val daily = remember(insights) { Insights.daily(insights, today, 14).map { it.count } }
    val growth = remember(insights) { Insights.growthPercent(insights, today, 7) }
    val addedWeek = remember(insights) { Insights.addedWithin(insights, today, 7) }
    val recent = remember(snap) { snap.entries.take(6) }
    val hour = remember { java.time.LocalTime.now().hour }
    val greeting = when { hour < 5 -> "Still up"; hour < 12 -> "Good morning"; hour < 18 -> "Good afternoon"; else -> "Good evening" }
    var toDelete by remember { mutableStateOf<Long?>(null) }
    val words = remember(text) { if (text.isBlank()) 0 else text.trim().split(Regex("\\s+")).size }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    UltronCore(52.dp, busy = stats.aiPending > 0 || organising)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("ULTRON", style = MaterialTheme.typography.displaySmall, color = UltronColors.Text)
                        val status = when {
                            settings.providerType == ProviderType.NONE -> "On-device organising"
                            settings.providerType.needsApiKey && !settings.hasApiKey -> "${settings.providerType.displayName} · key missing"
                            else -> "${settings.providerType.displayName} · ${settings.chatModel}"
                        }
                        Text("$greeting · ${status}", style = MaterialTheme.typography.labelMedium, color = UltronColors.SilverDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { nav.navigate("knowledge") }, modifier = Modifier.testTag("open_search")) { Icon(Icons.Outlined.Search, "Search knowledge", tint = UltronColors.Silver) }
                    IconButton(onClick = { nav.navigate("settings") }, modifier = Modifier.testTag("open_settings")) { Icon(Icons.Outlined.Settings, "Settings", tint = UltronColors.Silver) }
                }
            }
            item {
                GlassCard(highlight = text.isNotBlank()) {
                    OutlinedTextField(
                        text, { if (!organising) text = it },
                        placeholder = { Text("Type or paste anything — Ultron will understand, categorise and store it.", color = UltronColors.TextMuted) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 170.dp).testTag("capture_text"),
                        minLines = 7, maxLines = 18, readOnly = organising,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = UltronColors.Red, unfocusedBorderColor = UltronColors.Steel,
                            focusedContainerColor = UltronColors.Black.copy(alpha = 0.4f), unfocusedContainerColor = UltronColors.Black.copy(alpha = 0.4f),
                        ),
                    )
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { clipboard.getText()?.text?.let { text = if (text.isBlank()) it else "$text\n\n$it" } }, enabled = !organising, modifier = Modifier.testTag("paste")) {
                            Icon(Icons.Outlined.ContentPaste, "Paste from clipboard", tint = UltronColors.Silver)
                        }
                        if (text.isNotEmpty()) IconButton(onClick = { text = ""; vm.resetCapture() }, enabled = !organising) { Icon(Icons.Outlined.Close, "Clear input", tint = UltronColors.Silver) }
                        Text(
                            if (text.isEmpty()) "" else "$words ${if (words == 1) "word" else "words"} · ${"%,d".format(text.length)} characters",
                            style = MaterialTheme.typography.labelMedium, color = UltronColors.SilverDim, modifier = Modifier.weight(1f).padding(start = 4.dp),
                        )
                    }
                    Spacer(Modifier.size(8.dp))
                    OrganiseButton(enabled = text.isNotBlank() && !organising, organising = organising, onClick = { vm.organise(text) })
                    when (val st = stage) {
                        is CaptureStage.Failed -> Text(st.message + " Your text is still here.", style = MaterialTheme.typography.bodySmall, color = UltronColors.RedBright, modifier = Modifier.padding(top = 8.dp))
                        else -> {}
                    }
                }
            }
            item {
                AnimatedVisibility(stage is CaptureStage.Done, enter = fadeIn(tween(motionMs(300))) + expandVertically(tween(motionMs(300))), exit = fadeOut()) {
                    val d = stage as? CaptureStage.Done
                    if (d != null) GlassCard(highlight = true, modifier = Modifier.testTag("organised_card")) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.CheckCircle, null, tint = UltronColors.Success)
                            Spacer(Modifier.width(8.dp))
                            Text("Organised and stored", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            IconButton(onClick = { vm.resetCapture() }) { Icon(Icons.Outlined.Close, "Dismiss") }
                        }
                        Text(d.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 6.dp))
                        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            CategoryPill(d.category); d.tags.take(5).forEach { TagChip(it) }
                        }
                        if (d.needsReview) Text("Ultron wasn't certain about this one, so it is waiting in Needs review where you can confirm or change it.", style = MaterialTheme.typography.bodySmall, color = UltronColors.Warning, modifier = Modifier.padding(top = 8.dp))
                        if (d.duplicateOf != null) Text("This looks very similar to an existing entry. Nothing was merged or deleted.", style = MaterialTheme.typography.bodySmall, color = UltronColors.Warning, modifier = Modifier.padding(top = 4.dp))
                        if (d.aiQueued) Text("AI refinement is running in the background; the on-device result is already saved.", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted, modifier = Modifier.padding(top = 4.dp))
                        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { vm.resetCapture(); nav.openEntry(d.id) }, colors = ButtonDefaults.buttonColors(containerColor = UltronColors.Red, contentColor = UltronColors.OnAccent)) { Text("Open") }
                            if (d.needsReview) OutlinedButton(onClick = { nav.navigate("inbox") }) { Text("Review") }
                            if (d.duplicateOf != null) OutlinedButton(onClick = { nav.openEntry(d.duplicateOf) }) { Text("See similar") }
                        }
                    }
                }
            }

            if (!snap.loaded) {
                item { SkeletonCard() }
                item { SkeletonCard() }
            } else {
                if (stats.inbox > 0 || stats.aiPending > 0 || stats.aiFailed > 0) {
                    item {
                        GlassCard(onClick = { nav.navigate("inbox") }, highlight = stats.inbox > 0) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Inbox, null, tint = UltronColors.RedBright)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(if (stats.inbox > 0) "${stats.inbox} awaiting your review" else "Review clear", style = MaterialTheme.typography.titleMedium)
                                    val parts = buildList {
                                        if (stats.aiPending > 0) add("${stats.aiPending} being analysed")
                                        if (stats.aiFailed > 0) add("${stats.aiFailed} AI failures (on-device result kept)")
                                    }
                                    if (parts.isNotEmpty()) Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
                                }
                                if (stats.inbox > 0) Text("Review", color = UltronColors.RedBright, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
                item { SectionTitle("Knowledge overview") }
                if (snap.entries.isEmpty()) {
                    item {
                        GlassCard {
                            Text("Your knowledge base is empty", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.size(4.dp))
                            Text(
                                "Paste or type anything above and tap Organise. Ultron keeps your original, structures it, files it in the right category, " +
                                    "tags it, extracts tasks and dates, and links it to related knowledge. You can also share text into Ultron from any app.",
                                style = MaterialTheme.typography.bodyMedium, color = UltronColors.TextMuted,
                            )
                        }
                    }
                } else {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CounterTile("Entries", stats.total, Modifier.weight(1f)) { nav.navigate("knowledge") }
                                CounterTile("Categories", insights.map { it.category }.distinct().size, Modifier.weight(1f)) { nav.navigate("visuals") }
                                CounterTile("Open tasks", stats.tasksOpen, Modifier.weight(1f)) { nav.navigate("list/tasks") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CounterTile("Projects", insights.count { it.isProject }, Modifier.weight(1f)) { nav.navigate("knowledge") }
                                CounterTile("Ideas", insights.count { it.isIdea }, Modifier.weight(1f)) { nav.navigate("knowledge") }
                                CounterTile("This week", addedWeek, Modifier.weight(1f), suffixNote = growth?.let { (if (it >= 0) "+" else "") + "$it%" }) { nav.navigate("visuals") }
                            }
                        }
                    }
                    item {
                        GlassCard {
                            Text("Last 14 days", style = MaterialTheme.typography.titleSmall, color = UltronColors.Silver)
                            Spacer(Modifier.size(6.dp))
                            LineChart(daily, description = "Entries added per day over the last 14 days: " + daily.joinToString())
                            Spacer(Modifier.size(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                DonutChart(stats.byCategory.take(8), size = 96.dp, centerLabel = "${stats.total}")
                                BarRows(stats.byCategory.take(4), Modifier.weight(1f))
                            }
                        }
                    }
                }
                val due = vm.dueTasks()
                if (due.isNotEmpty()) {
                    item { SectionTitle("Due soon") }
                    items(due.take(4), key = { "t${it.first.id}" }) { (task, entry) ->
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
                if (recent.isNotEmpty()) {
                    item {
                        SectionTitle("Recent additions") {
                            TextButton(onClick = { vm.exportSelection.value = emptySet(); nav.navigate("export/all") }) { Text("Export") }
                            TextButton(onClick = { nav.navigate("knowledge") }) { Text("See all") }
                        }
                    }
                    items(recent, key = { "h${it.id}" }) { e ->
                        EntryCard(
                            e,
                            EntryActions(
                                onOpen = { nav.openEntry(e.id) },
                                onFavorite = { vm.setFavorite(e.id, !e.entry.favorite) },
                                onExport = { nav.navigate("export/entry:${e.id}") },
                                onDelete = { toDelete = e.id },
                            ),
                        )
                    }
                }
            }
        }
    }
    toDelete?.let { id ->
        ConfirmDialog("Delete this entry?", "It moves to Recently deleted, where you can restore it for 30 days.", "Delete", { vm.deleteWithUndo(id); toDelete = null }, { toDelete = null }, destructive = true)
    }
}

/** The main call to action. Shows honest progress while the entry is being stored and organised. */
@Composable
private fun OrganiseButton(enabled: Boolean, organising: Boolean, onClick: () -> Unit) {
    val steps = listOf("Saving your original…", "Reading and structuring…", "Categorising and tagging…")
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(organising) {
        step = 0
        while (organising && step < steps.lastIndex) { kotlinx.coroutines.delay(450); step++ }
    }
    Button(
        onClick = onClick, enabled = enabled || organising,
        colors = ButtonDefaults.buttonColors(containerColor = UltronColors.Red, contentColor = UltronColors.OnAccent, disabledContainerColor = if (organising) UltronColors.RedDeep else UltronColors.SurfaceHighest),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().height(54.dp).testTag("capture_submit"),
    ) {
        if (organising) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = UltronColors.OnAccent)
            Spacer(Modifier.width(10.dp))
            Text(steps[step], style = MaterialTheme.typography.labelLarge)
        } else {
            Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("ORGANISE WITH ULTRON", style = MaterialTheme.typography.labelLarge, letterSpacing = 1.2.sp)
        }
    }
}

@Composable
private fun CounterTile(label: String, value: Int, modifier: Modifier = Modifier, suffixNote: String? = null, onClick: () -> Unit) {
    GlassCard(modifier, onClick = onClick, padding = 12.dp) {
        AnimatedCount(value, MaterialTheme.typography.headlineSmall)
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = UltronColors.SilverDim, maxLines = 1)
        if (suffixNote != null) Text(suffixNote + " vs prior week", style = MaterialTheme.typography.labelSmall, color = UltronColors.Success, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
