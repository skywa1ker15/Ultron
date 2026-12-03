package com.ultron.capture.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ultron.capture.data.AnalysisCodec
import com.ultron.capture.data.EntryUi
import com.ultron.capture.data.db.AiState
import com.ultron.capture.data.db.CategoryEntity
import com.ultron.capture.data.db.EntryStatus
import com.ultron.capture.openEntry
import com.ultron.capture.ui.UltronViewModel
import com.ultron.capture.ui.components.AiStateBadge
import com.ultron.capture.ui.components.CategoryPickerDialog
import com.ultron.capture.ui.components.CategoryPill
import com.ultron.capture.ui.components.ConfirmDialog
import com.ultron.capture.ui.components.EmptyState
import com.ultron.capture.ui.components.EntryPickerDialog
import com.ultron.capture.ui.components.GlassCard
import com.ultron.capture.ui.components.SectionTitle
import com.ultron.capture.ui.components.TagChip
import com.ultron.capture.ui.components.formatDateTime
import com.ultron.capture.ui.theme.UltronColors

private enum class EntryDialog { EDIT, MOVE, MERGE, LINK, DELETE, ADD_TASK }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EntryScreen(vm: UltronViewModel, nav: NavHostController, id: Long) {
    val snap by vm.snapshot.collectAsState()
    val context = LocalContext.current
    var dialog by remember { mutableStateOf<EntryDialog?>(null) }
    var menu by remember { mutableStateOf(false) }
    var showOriginal by remember { mutableStateOf(true) }
    var showOrganised by remember { mutableStateOf(true) }
    var confirmMerge by remember { mutableStateOf<Long?>(null) }
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    LaunchedEffect(id) { vm.markViewed(id) }

    val e = snap.byId[id]
    if (e == null) {
        Column { UltronTopBar("Entry", nav); if (snap.loaded) EmptyState("Entry not available", "It may have been deleted, merged or moved to the trash.") }
        return
    }
    val entry = e.entry
    val analysis = remember(entry.analysisJson) { AnalysisCodec.decode(entry.analysisJson) }
    val tasks = remember(snap, id) { snap.tasks.filter { it.entryId == id } }
    val links = remember(snap, id) {
        snap.links.filter { it.fromId == id || it.toId == id }
            .mapNotNull { l -> val other = if (l.fromId == id) l.toId else l.fromId; snap.byId[other]?.let { it to l } }
            .distinctBy { it.first.id }.sortedByDescending { it.second.score }
    }
    val duplicate = entry.duplicateOfId?.let { snap.byId[it] }

    Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent, topBar = {
        UltronTopBar(e.categoryPath, nav) {
            IconButton(onClick = { vm.setFavorite(id, !entry.favorite) }, modifier = Modifier.testTag("favorite")) {
                Icon(if (entry.favorite) Icons.Filled.Star else Icons.Outlined.StarOutline, "Favourite", tint = if (entry.favorite) UltronColors.Warning else UltronColors.Silver)
            }
            IconButton(onClick = { dialog = EntryDialog.EDIT }, modifier = Modifier.testTag("edit_entry")) { Icon(Icons.Outlined.Edit, "Edit") }
            IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text(if (e.isArchived) "Unarchive" else "Archive") }, { menu = false; vm.archive(id, !e.isArchived) })
                DropdownMenuItem({ Text("Duplicate") }, { menu = false; vm.duplicate(id) { nav.openEntry(it) } })
                DropdownMenuItem({ Text("Export…") }, { menu = false; nav.navigate("export/entry:$id") })
                DropdownMenuItem({ Text("Move to category…") }, { menu = false; dialog = EntryDialog.MOVE })
                DropdownMenuItem({ Text("Merge other entries into this…") }, { menu = false; dialog = EntryDialog.MERGE })
                DropdownMenuItem({ Text("Link to entry…") }, { menu = false; dialog = EntryDialog.LINK })
                DropdownMenuItem({ Text("Add task") }, { menu = false; dialog = EntryDialog.ADD_TASK })
                DropdownMenuItem({ Text("Re-analyse with AI") }, { menu = false; vm.reprocess(id) })
                DropdownMenuItem({ Text("Share as Markdown") }, {
                    menu = false
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, entry.title).putExtra(Intent.EXTRA_TEXT, shareMarkdown(e))
                    context.startActivity(Intent.createChooser(send, "Share entry"))
                })
                DropdownMenuItem({ Text("Delete", color = MaterialTheme.colorScheme.error) }, { menu = false; dialog = EntryDialog.DELETE })
            }
        }
    }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(entry.title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.testTag("entry_title"))
                Spacer(Modifier.padding(2.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CategoryPill(e.categoryPath) { entry.subcategoryId?.let { nav.navigate("category/$it") } ?: entry.categoryId?.let { nav.navigate("category/$it") } }
                    TypeLabel(entry.primaryType)
                    if (entry.importance >= 2) TypeLabel(if (entry.importance == 3) "CRITICAL" else "IMPORTANT", UltronColors.RedBright)
                    entry.projectName?.let { TypeLabel("PROJECT · $it", UltronColors.Silver) }
                }
                Text(
                    "Captured ${formatDateTime(entry.createdAt)}" + (if (entry.updatedAt > entry.createdAt + 1000) " · edited ${formatDateTime(entry.updatedAt)}" else "") +
                        " · via ${entry.captureSource.lowercase()}",
                    style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted, modifier = Modifier.padding(top = 6.dp),
                )
            }
            if (entry.status == EntryStatus.INBOX) item {
                GlassCard(highlight = true, padding = 12.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("In your inbox — check the filing and approve.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = { vm.approve(id) }, modifier = Modifier.testTag("approve_entry")) { Text("Approve") }
                    }
                }
            }
            if (e.isArchived) item {
                GlassCard(padding = 12.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Archive, null, tint = UltronColors.Silver); Spacer(Modifier.width(8.dp))
                        Text("Archived — hidden from the library, search and statistics.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = { vm.archive(id, false) }) { Text("Unarchive") }
                    }
                }
            }
            item { AiPanel(e, onRetry = { vm.reprocess(id) }) }
            duplicate?.let { d ->
                item {
                    GlassCard(highlight = true, padding = 12.dp) {
                        Text("Possible duplicate", style = MaterialTheme.typography.titleSmall, color = UltronColors.Warning)
                        Text("This looks almost identical to “${d.entry.title}”.", style = MaterialTheme.typography.bodyMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { nav.openEntry(d.id) }) { Text("Open") }
                            OutlinedButton(onClick = { confirmMerge = d.id }) { Text("Merge into it") }
                        }
                    }
                }
            }
            if (entry.summary.isNotBlank() || entry.keyPoints.isNotEmpty()) item {
                GlassCard {
                    SectionTitle("Summary")
                    if (entry.summary.isNotBlank()) Text(entry.summary, style = MaterialTheme.typography.bodyLarge)
                    entry.keyPoints.forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) }
                }
            }
            if (entry.organizedContent.isNotBlank()) item {
                GlassCard(padding = 12.dp) {
                    SectionTitle("Organised content") { TextButton(onClick = { showOrganised = !showOrganised }) { Text(if (showOrganised) "Hide" else "Show") } }
                    if (showOrganised) SelectionContainer { Text(entry.organizedContent, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("organised_text")) }
                    Text("Same wording as your original, structured as Markdown. Your original below is never changed.", style = MaterialTheme.typography.bodySmall, color = UltronColors.SilverDim, modifier = Modifier.padding(top = 6.dp))
                }
            }
            if (entry.urls.isNotEmpty()) item {
                GlassCard(padding = 12.dp) {
                    SectionTitle("Links")
                    entry.urls.take(20).forEach { u ->
                        Text(u, style = MaterialTheme.typography.bodyMedium, color = UltronColors.RedBright, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().clickableRow { runCatching { uriHandler.openUri(u) } }.padding(vertical = 6.dp))
                    }
                }
            }
            if (tasks.isNotEmpty()) item {
                GlassCard(padding = 12.dp) {
                    SectionTitle("Tasks") { TextButton(onClick = { dialog = EntryDialog.ADD_TASK }) { Text("Add") } }
                    tasks.forEach { t ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(t.done, { vm.setTaskDone(t, it) })
                            Text(t.text + (t.dueDate?.let { " · due $it" } ?: ""), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                                color = if (t.done) UltronColors.SilverDim else UltronColors.Text)
                            IconButton(onClick = { vm.deleteTask(t.id) }) { Icon(Icons.Outlined.Close, "Remove task", tint = UltronColors.SilverDim) }
                        }
                    }
                }
            }
            val dates = analysis?.dates.orEmpty()
            if (dates.isNotEmpty()) item {
                GlassCard(padding = 12.dp) {
                    SectionTitle("Dates & deadlines")
                    dates.forEach { d ->
                        Text("${d.date}${if (d.isDeadline) " · deadline" else ""} — “${d.sourceText}”", style = MaterialTheme.typography.bodyMedium,
                            color = if (d.isDeadline) UltronColors.RedBright else UltronColors.Text, modifier = Modifier.padding(vertical = 2.dp))
                    }
                }
            }
            val caveats = analysis?.caveats.orEmpty()
            if (caveats.isNotEmpty()) item {
                GlassCard(padding = 12.dp) {
                    SectionTitle("Opinions & speculation")
                    caveats.forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium, color = UltronColors.TextMuted) }
                }
            }
            if (e.tags.isNotEmpty()) item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    e.tags.forEach { t -> TagChip(t) { vm.query.value = ""; vm.filters.value = com.ultron.capture.core.search.SearchFilters(tags = setOf(t)); nav.navigate("search") } }
                }
            }
            if (links.isNotEmpty()) item {
                GlassCard(padding = 12.dp) {
                    SectionTitle("Connected knowledge")
                    links.take(12).forEach { (other, link) ->
                        Row(Modifier.fillMaxWidth().clickableRow { nav.openEntry(other.id) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(other.entry.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                                Text("${link.kind.lowercase().replace('_', ' ')} · ${link.reason}", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted, maxLines = 2)
                            }
                            if (link.kind == "MANUAL") IconButton(onClick = { vm.unlink(id, other.id) }) { Icon(Icons.Outlined.Close, "Unlink", tint = UltronColors.SilverDim) }
                        }
                    }
                }
            }
            item {
                GlassCard(padding = 12.dp) {
                    SectionTitle("Original capture · ${entry.originalText.length} chars") {
                        TextButton(onClick = { showOriginal = !showOriginal }) { Text(if (showOriginal) "Hide" else "Show") }
                    }
                    if (showOriginal) SelectionContainer {
                        Text(entry.originalText, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = if (entry.primaryType == "DOCUMENTATION") FontFamily.Monospace else FontFamily.Default),
                            modifier = Modifier.testTag("original_text"))
                    }
                }
            }
        }
    }

    confirmMerge?.let { target ->
        ConfirmDialog("Merge into the other entry?", "This entry moves to Recently deleted (restorable) and its text, tags and tasks are added to “${snap.byId[target]?.entry?.title.orEmpty()}”. Nothing is merged unless you confirm.", "Merge",
            { vm.merge(target, listOf(id)); nav.popBackStack() }, { confirmMerge = null })
    }
    when (dialog) {
        null -> {}
        EntryDialog.EDIT -> EditEntryDialog(e, snap.categories, onSave = { t, s, top, sub, tags -> vm.updateEntry(id, t, s, top, sub, tags) { dialog = null } }, onDismiss = { dialog = null })
        EntryDialog.MOVE -> CategoryPickerDialog(snap.categories, "Move to", onPick = { t, s -> vm.move(id, t, s) }, onDismiss = { dialog = null })
        EntryDialog.MERGE -> EntryPickerDialog(snap.entries.filter { it.id != id }, "Merge into “${entry.title}”", multi = true, confirm = "Merge",
            onConfirm = { vm.merge(id, it) }, onDismiss = { dialog = null })
        EntryDialog.LINK -> EntryPickerDialog(snap.entries.filter { it.id != id && links.none { l -> l.first.id == it.id } }, "Link to…", multi = true, confirm = "Link",
            onConfirm = { ids -> ids.forEach { vm.link(id, it) } }, onDismiss = { dialog = null })
        EntryDialog.DELETE -> ConfirmDialog("Move to trash?", "You can restore it from the trash for 30 days.", "Delete",
            { vm.deleteWithUndo(id); nav.popBackStack() }, { dialog = null }, destructive = true)
        EntryDialog.ADD_TASK -> AddTaskDialog(onAdd = { text, due -> vm.addTask(id, text, due) }, onDismiss = { dialog = null })
    }
}

@Composable
private fun TypeLabel(text: String, color: androidx.compose.ui.graphics.Color = UltronColors.SilverDim) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = color,
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp))
}

@Composable
private fun AiPanel(e: EntryUi, onRetry: () -> Unit) {
    val entry = e.entry
    GlassCard(padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AiStateBadge(entry.aiState, entry.source)
            Spacer(Modifier.width(8.dp))
            val desc = when (entry.aiState) {
                AiState.QUEUED -> "Waiting for AI analysis (on-device result shown meanwhile)"
                AiState.PROCESSING -> "AI is analysing this capture…"
                AiState.DONE -> "Organised by ${entry.provider ?: "AI"}${entry.model?.let { " · $it" } ?: ""}"
                AiState.FAILED -> "AI analysis failed — on-device organisation kept"
                AiState.NONE -> when (entry.source) { "MANUAL" -> "Edited by you"; else -> "Organised on-device (offline intelligence)" }
            }
            Text(desc, style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted, modifier = Modifier.weight(1f))
            if (entry.aiState == AiState.FAILED) TextButton(onClick = onRetry) { Text("Retry") }
        }
        entry.aiError?.takeIf { entry.aiState == AiState.FAILED }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun EditEntryDialog(
    e: EntryUi, categories: List<CategoryEntity>,
    onSave: (String, String, Long?, Long?, List<String>) -> Unit, onDismiss: () -> Unit,
) {
    var title by remember { mutableStateOf(e.entry.title) }
    var summary by remember { mutableStateOf(e.entry.summary) }
    var tags by remember { mutableStateOf(e.tags.joinToString(", ")) }
    var top by remember { mutableStateOf(e.category) }
    var sub by remember { mutableStateOf(e.subcategory) }
    var picking by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit entry") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it.take(200) }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("edit_title"))
                OutlinedTextField(summary, { summary = it.take(4000) }, label = { Text("Summary") }, minLines = 3, maxLines = 6, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(tags, { tags = it }, label = { Text("Tags (comma separated)") }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(listOfNotNull(top?.name ?: "Uncategorized", sub?.name).joinToString(" › "))
                }
                Text("The original capture is never changed.", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
            }
        },
        confirmButton = {
            TextButton(enabled = title.isNotBlank(), onClick = {
                onSave(title.trim(), summary.trim(), top?.id, sub?.id, tags.split(',', '#').map { it.trim() }.filter { it.isNotEmpty() })
            }, modifier = Modifier.testTag("edit_save")) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = UltronColors.SurfaceHigh,
    )
    if (picking) CategoryPickerDialog(categories, "Category", onPick = { t, s -> top = t; sub = s }, onDismiss = { picking = false })
}

@Composable
private fun AddTaskDialog(onAdd: (String, String?) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var due by remember { mutableStateOf("") }
    val dueValid = due.isBlank() || Regex("""\d{4}-\d{2}-\d{2}""").matches(due.trim())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add task") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(text, { text = it.take(500) }, label = { Text("Task") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(due, { due = it.take(10) }, label = { Text("Due date (YYYY-MM-DD, optional)") }, singleLine = true, isError = !dueValid, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(enabled = text.isNotBlank() && dueValid, onClick = { onAdd(text.trim(), due.trim().ifBlank { null }); onDismiss() }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = UltronColors.SurfaceHigh,
    )
}

internal fun shareMarkdown(e: EntryUi): String = buildString {
    appendLine("# ${e.entry.title}")
    appendLine()
    appendLine("*${e.categoryPath}*" + if (e.tags.isNotEmpty()) " · " + e.tags.joinToString(" ") { "#$it" } else "")
    if (e.entry.summary.isNotBlank()) { appendLine(); appendLine(e.entry.summary) }
    if (e.entry.keyPoints.isNotEmpty()) { appendLine(); e.entry.keyPoints.forEach { appendLine("- $it") } }
    appendLine(); appendLine("---"); appendLine()
    append(e.entry.originalText)
}
