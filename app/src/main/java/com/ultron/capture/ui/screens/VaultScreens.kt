package com.ultron.capture.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ultron.capture.core.taxonomy.DefaultTaxonomy
import com.ultron.capture.data.EntryUi
import com.ultron.capture.data.db.CategoryEntity
import com.ultron.capture.data.db.EntryStatus
import com.ultron.capture.openEntry
import com.ultron.capture.ui.UltronViewModel
import com.ultron.capture.ui.components.CategoryPickerDialog
import com.ultron.capture.ui.components.ConfirmDialog
import com.ultron.capture.ui.components.EmptyState
import com.ultron.capture.ui.components.EntryRow
import com.ultron.capture.ui.components.GlassCard
import com.ultron.capture.ui.components.SectionTitle
import com.ultron.capture.ui.components.TextInputDialog
import com.ultron.capture.ui.components.formatDateTime
import com.ultron.capture.ui.theme.UltronColors

private sealed interface CategoryDialog {
    data class Rename(val c: CategoryEntity) : CategoryDialog
    data class AddSub(val c: CategoryEntity) : CategoryDialog
    data object AddTop : CategoryDialog
    data class Merge(val c: CategoryEntity) : CategoryDialog
    data class Move(val c: CategoryEntity) : CategoryDialog
    data class Delete(val c: CategoryEntity) : CategoryDialog
}

@Composable
private fun CategoryDialogs(vm: UltronViewModel, dialog: CategoryDialog?, categories: List<CategoryEntity>, onClose: () -> Unit) {
    when (val d = dialog) {
        null -> {}
        is CategoryDialog.Rename -> TextInputDialog("Rename category", d.c.name, onConfirm = { vm.renameCategory(d.c.id, it) }, onDismiss = onClose)
        is CategoryDialog.AddSub -> TextInputDialog("New subcategory in ${d.c.name}", onConfirm = { vm.createCategory(it, d.c.id) }, onDismiss = onClose)
        CategoryDialog.AddTop -> TextInputDialog("New category", onConfirm = { vm.createCategory(it, null) }, onDismiss = onClose)
        is CategoryDialog.Merge -> {
            val sameLevel = categories.filter { (it.parentId == null) == (d.c.parentId == null) && it.id != d.c.id }
            CategoryPickerDialog(
                categories = if (d.c.parentId == null) sameLevel else categories.filter { it.id != d.c.id },
                title = "Merge “${d.c.name}” into…", allowTopOnly = d.c.parentId == null, excludeId = d.c.id,
                onPick = { top, sub -> vm.mergeCategories(d.c.id, sub?.id ?: top.id) }, onDismiss = onClose,
            )
        }
        is CategoryDialog.Move -> {
            if (d.c.parentId != null) {
                CategoryPickerDialog(categories.filter { it.parentId == null }, "Move “${d.c.name}” under…", allowTopOnly = true, excludeId = d.c.id,
                    onPick = { top, _ -> vm.moveCategory(d.c.id, top.id) }, onDismiss = onClose)
            } else {
                CategoryPickerDialog(categories.filter { it.parentId == null }, "Make “${d.c.name}” a subcategory of…", allowTopOnly = true, excludeId = d.c.id,
                    onPick = { top, _ -> vm.moveCategory(d.c.id, top.id) }, onDismiss = onClose)
            }
        }
        is CategoryDialog.Delete -> ConfirmDialog(
            "Delete “${d.c.name}”?",
            if (d.c.parentId == null) "Its entries move to Uncategorized and its subcategories are removed. No entries are deleted."
            else "Its entries stay in the parent category. No entries are deleted.",
            "Delete", { vm.deleteCategory(d.c.id) }, onClose, destructive = true,
        )
    }
}

@Composable
private fun CategoryMenu(c: CategoryEntity, onAction: (CategoryDialog?) -> Unit, onReorder: (Boolean) -> Unit, onPromote: (() -> Unit)?) {
    var open by remember { mutableStateOf(false) }
    val locked = c.parentId == null && c.name == DefaultTaxonomy.UNCATEGORIZED
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Outlined.MoreVert, "Manage ${c.name}", tint = UltronColors.SilverDim) }
        DropdownMenu(open, { open = false }) {
            if (!locked) DropdownMenuItem({ Text("Rename") }, { open = false; onAction(CategoryDialog.Rename(c)) })
            if (c.parentId == null && !locked) DropdownMenuItem({ Text("Add subcategory") }, { open = false; onAction(CategoryDialog.AddSub(c)) })
            DropdownMenuItem({ Text("Move up") }, { open = false; onReorder(true) })
            DropdownMenuItem({ Text("Move down") }, { open = false; onReorder(false) })
            if (!locked) DropdownMenuItem({ Text(if (c.parentId == null) "Make subcategory of…" else "Move to another category…") }, { open = false; onAction(CategoryDialog.Move(c)) })
            if (onPromote != null) DropdownMenuItem({ Text("Promote to top level") }, { open = false; onPromote() })
            if (!locked) DropdownMenuItem({ Text("Merge into…") }, { open = false; onAction(CategoryDialog.Merge(c)) })
            if (!locked) DropdownMenuItem({ Text("Delete", color = MaterialTheme.colorScheme.error) }, { open = false; onAction(CategoryDialog.Delete(c)) })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VaultScreen(vm: UltronViewModel, nav: NavHostController) {
    val snap by vm.snapshot.collectAsState()
    val trash by vm.trash.collectAsState()
    var dialog by remember { mutableStateOf<CategoryDialog?>(null) }
    val counts = remember(snap) {
        val m = HashMap<Long, Int>()
        snap.entries.forEach { e -> e.entry.categoryId?.let { m.merge(it, 1, Int::plus) }; e.entry.subcategoryId?.let { m.merge(it, 1, Int::plus) } }
        m
    }
    Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent, topBar = {
        UltronTopBar("Knowledge Vault", null) {
            IconButton(onClick = { dialog = CategoryDialog.AddTop }) { Icon(Icons.Outlined.CreateNewFolder, "New category") }
        }
    }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickTile(Icons.Outlined.Inbox, "Inbox", snap.entries.count { it.entry.status == EntryStatus.INBOX }, Modifier.weight(1f)) { nav.navigate("inbox") }
                    QuickTile(Icons.Outlined.StarOutline, "Favourites", snap.entries.count { it.entry.favorite }, Modifier.weight(1f)) { nav.navigate("list/favorites") }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickTile(Icons.Outlined.Checklist, "Tasks", snap.tasks.count { !it.done }, Modifier.weight(1f)) { nav.navigate("list/tasks") }
                    QuickTile(Icons.Outlined.DeleteOutline, "Recently deleted", trash.size, Modifier.weight(1f)) { nav.navigate("trash") }
                }
            }
            item { SectionTitle("Categories") }
            items(snap.topCategories, key = { it.id }) { top ->
                val color = UltronColors.forCategory(top.name)
                GlassCard(onClick = { nav.navigate("category/${top.id}") }, padding = 12.dp, modifier = Modifier.testTag("category_${top.name}")) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(width = 4.dp, height = 28.dp).clip(RoundedCornerShape(2.dp)).background(color))
                        Spacer(Modifier.width(10.dp))
                        Text(top.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Text("${counts[top.id] ?: 0}", style = MaterialTheme.typography.titleMedium, color = color)
                        CategoryMenu(top, { dialog = it }, { vm.reorderCategory(top.id, it) }, null)
                    }
                    val subs = snap.childrenOf(top.id)
                    if (subs.isNotEmpty()) {
                        FlowRow(Modifier.padding(start = 14.dp, top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            subs.forEach { s ->
                                val n = counts[s.id] ?: 0
                                Text(
                                    "${s.name}${if (n > 0) " · $n" else ""}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (n > 0) UltronColors.Silver else UltronColors.SilverDim,
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(UltronColors.SurfaceHighest)
                                        .clickableRow { nav.navigate("category/${s.id}") }.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    CategoryDialogs(vm, dialog, snap.categories) { dialog = null }
}

@Composable
private fun QuickTile(icon: ImageVector, label: String, count: Int, modifier: Modifier, onClick: () -> Unit) {
    GlassCard(modifier, onClick = onClick, padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = UltronColors.RedBright)
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text("$count", style = MaterialTheme.typography.titleMedium, color = UltronColors.Silver)
        }
    }
}

@Composable
fun CategoryScreen(vm: UltronViewModel, nav: NavHostController, id: Long) {
    val snap by vm.snapshot.collectAsState()
    var dialog by remember { mutableStateOf<CategoryDialog?>(null) }
    var subFilter by rememberSaveable { mutableStateOf<Long?>(null) }
    val cat = snap.category(id)
    if (cat == null) {
        Column { UltronTopBar("Category", nav); if (snap.loaded) EmptyState("Category not found", "It may have been merged or deleted.") }
        return
    }
    val parent = snap.category(cat.parentId)
    val subs = if (cat.parentId == null) snap.childrenOf(cat.id) else emptyList()
    val entries = remember(snap, id, subFilter) {
        snap.entries.filter { e ->
            if (cat.parentId == null) e.entry.categoryId == id && (subFilter == null || e.entry.subcategoryId == subFilter)
            else e.entry.subcategoryId == id
        }
    }
    Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent, topBar = {
        UltronTopBar(listOfNotNull(parent?.name, cat.name).joinToString(" › "), nav) {
            CategoryMenu(cat, { dialog = it }, { vm.reorderCategory(cat.id, it) }, if (cat.parentId != null) ({ vm.moveCategory(cat.id, null) }) else null)
        }
    }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (subs.isNotEmpty()) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { FilterChip(subFilter == null, { subFilter = null }, { Text("All") }, colors = chipColors()) }
                        items(subs, key = { it.id }) { s -> FilterChip(subFilter == s.id, { subFilter = if (subFilter == s.id) null else s.id }, { Text(s.name) }, colors = chipColors()) }
                    }
                }
            }
            if (entries.isEmpty()) item { EmptyState("Nothing here yet", "Captures that belong in ${cat.name} will appear here automatically.") }
            items(entries, key = { it.id }) { e -> EntryRow(e, { nav.openEntry(e.id) }) }
        }
    }
    CategoryDialogs(vm, dialog, snap.categories) {
        dialog = null
    }
}

@Composable
fun chipColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = UltronColors.RedDeep, selectedLabelColor = UltronColors.Text,
    containerColor = UltronColors.SurfaceHigh, labelColor = UltronColors.Silver,
)

@Composable
fun InboxScreen(vm: UltronViewModel, nav: NavHostController) {
    val snap by vm.snapshot.collectAsState()
    val settings by vm.settings.collectAsState()
    var moving by remember { mutableStateOf<EntryUi?>(null) }
    val inbox = remember(snap) { snap.entries.filter { it.entry.status == EntryStatus.INBOX } }
    Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent, topBar = {
        UltronTopBar("Inbox", nav) {
            if (inbox.isNotEmpty()) TextButton(onClick = { vm.approveAll() }, modifier = Modifier.testTag("approve_all")) {
                Icon(Icons.Outlined.DoneAll, null); Spacer(Modifier.width(4.dp)); Text("Approve all")
            }
        }
    }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                GlassCard(padding = 12.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Organise automatically", style = MaterialTheme.typography.titleSmall)
                            Text("File new captures without asking for approval", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
                        }
                        Switch(settings.autoOrganize, { vm.setAutoOrganize(it) })
                    }
                }
            }
            if (inbox.isEmpty()) item { EmptyState("Inbox clear", "New captures wait here for your approval unless automatic organisation is on.") }
            items(inbox, key = { it.id }) { e ->
                Column {
                    EntryRow(e, { nav.openEntry(e.id) })
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { moving = e }) { Text("Move") }
                        TextButton(onClick = { nav.openEntry(e.id) }) { Text("Edit") }
                        OutlinedButton(onClick = { vm.approve(e.id) }, modifier = Modifier.testTag("approve_${e.id}")) { Text("Approve") }
                    }
                }
            }
        }
    }
    moving?.let { e -> CategoryPickerDialog(snap.categories, "Move “${e.entry.title}” to", onPick = { t, s -> vm.move(e.id, t, s) }, onDismiss = { moving = null }) }
}

@Composable
fun TrashScreen(vm: UltronViewModel, nav: NavHostController) {
    val trash by vm.trash.collectAsState()
    var confirmEmpty by remember { mutableStateOf(false) }
    var purgeId by remember { mutableStateOf<Long?>(null) }
    Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent, topBar = {
        UltronTopBar("Recently deleted", nav) { if (trash.isNotEmpty()) TextButton(onClick = { confirmEmpty = true }) { Text("Empty") } }
    }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Text("Deleted entries are kept for 30 days, then removed permanently.", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted) }
            if (trash.isEmpty()) item { EmptyState("Trash is empty", "Deleted and merged entries can be restored from here.") }
            items(trash, key = { it.id }) { e ->
                GlassCard(padding = 12.dp) {
                    Text(e.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        (if (e.mergedIntoId != null) "Merged · " else "Deleted · ") + formatDateTime(e.deletedAt ?: e.updatedAt),
                        style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted,
                    )
                    Text(e.originalText, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = UltronColors.TextMuted)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { purgeId = e.id }) { Text("Delete forever", color = MaterialTheme.colorScheme.error) }
                        OutlinedButton(onClick = { vm.restore(e.id) }) { Text("Restore") }
                    }
                }
            }
        }
    }
    if (confirmEmpty) ConfirmDialog("Empty trash?", "${trash.size} entries will be deleted permanently. This cannot be undone.", "Empty trash", { vm.emptyTrash() }, { confirmEmpty = false }, destructive = true)
    purgeId?.let { id -> ConfirmDialog("Delete permanently?", "This entry and its original text will be removed forever.", "Delete", { vm.purge(id) }, { purgeId = null }, destructive = true) }
}

@Composable
fun EntryListScreen(vm: UltronViewModel, nav: NavHostController, kind: String) {
    val snap by vm.snapshot.collectAsState()
    val title = when (kind) {
        "favorites" -> "Favourites"; "tasks" -> "Tasks"; "updated" -> "Recently modified"; "referenced" -> "Most referenced"; else -> "Capture history"
    }
    Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent, topBar = { UltronTopBar(title, nav) }) { pad ->
        if (kind == "tasks") {
            val grouped = remember(snap) { snap.tasks.sortedWith(compareBy({ it.done }, { it.dueDate ?: "9999" })).groupBy { it.entryId } }
            LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (grouped.isEmpty()) item { EmptyState("No tasks", "Tasks mentioned in your captures are extracted automatically.") }
                grouped.forEach { (entryId, tasks) ->
                    val e = snap.byId[entryId] ?: return@forEach
                    item(key = entryId) {
                        GlassCard(onClick = { nav.openEntry(entryId) }, padding = 12.dp) {
                            Text(e.entry.title, style = MaterialTheme.typography.titleSmall, color = UltronColors.Silver, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            tasks.forEach { t ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(t.done, { vm.setTaskDone(t, it) })
                                    Text(t.text + (t.dueDate?.let { " · due $it" } ?: ""), style = MaterialTheme.typography.bodyMedium,
                                        color = if (t.done) UltronColors.SilverDim else UltronColors.Text)
                                }
                            }
                        }
                    }
                }
            }
            return@Scaffold
        }
        val list = remember(snap, kind) {
            when (kind) {
                "favorites" -> snap.entries.filter { it.entry.favorite }
                "updated" -> snap.entries.sortedByDescending { it.entry.updatedAt }
                "referenced" -> snap.entries.filter { it.references > 0 }.sortedByDescending { it.references }
                else -> snap.entries
            }
        }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (list.isEmpty()) item { EmptyState("Nothing to show", "Entries will appear here as you capture.") }
            items(list, key = { it.id }) { e -> EntryRow(e, { nav.openEntry(e.id) }) }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}
