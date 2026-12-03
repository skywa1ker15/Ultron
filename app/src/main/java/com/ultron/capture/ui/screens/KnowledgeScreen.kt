package com.ultron.capture.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ultron.capture.data.EntryUi
import com.ultron.capture.data.db.EntryStatus
import com.ultron.capture.openEntry
import com.ultron.capture.ui.UltronViewModel
import com.ultron.capture.ui.components.*
import com.ultron.capture.ui.theme.UltronColors

private enum class Lens(val label: String) { ALL("All"), FAVORITES("Favourites"), RECENT("Recent"), ARCHIVED("Archived"), REVIEW("Needs review") }
private enum class KSort(val label: String) {
    DEFAULT("Best match / newest"), NEWEST("Newest first"), OLDEST("Oldest first"), AZ("Title A–Z"), ZA("Title Z–A"), MODIFIED("Recently modified")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun KnowledgeScreen(vm: UltronViewModel, nav: NavHostController) {
    val snap by vm.snapshot.collectAsState()
    val search by vm.search.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var lens by rememberSaveable { mutableStateOf(Lens.ALL) }
    var sort by rememberSaveable { mutableStateOf(KSort.DEFAULT) }
    var cats by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val pendingTag by vm.knowledgeTag.collectAsState()
    var tag by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf(emptySet<Long>()) }
    var sortMenu by remember { mutableStateOf(false) }
    var tagMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<Set<Long>?>(null) }
    var movePicker by remember { mutableStateOf(false) }
    val selecting = selected.isNotEmpty()

    LaunchedEffect(pendingTag) { pendingTag?.let { tag = it; lens = Lens.ALL; vm.knowledgeTag.value = null } }
    LaunchedEffect(query) { vm.query.value = query.trim(); vm.filters.value = com.ultron.capture.core.search.SearchFilters(); vm.sort.value = com.ultron.capture.core.search.SortMode.RELEVANCE }

    val base = if (lens == Lens.ARCHIVED) snap.archived else snap.entries
    val topTags = remember(snap) { snap.entries.flatMap { it.tags }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(40).map { it.key } }
    val catNames = remember(snap) { snap.entries.groupingBy { it.categoryName }.eachCount().entries.sortedByDescending { it.value }.map { it.key } }
    val now = remember(snap) { System.currentTimeMillis() }

    val shown: List<EntryUi> = remember(snap, search, query, lens, sort, cats, tag) {
        val q = query.trim()
        var list: List<EntryUi> = when {
            q.isEmpty() -> base
            lens == Lens.ARCHIVED -> base.filter { e -> e.entry.title.contains(q, true) || e.entry.originalText.contains(q, true) || e.tags.any { it.contains(q, true) } }
            search.query == q -> search.hits.mapNotNull { snap.byId[it.doc.id] }
            else -> emptyList()
        }
        list = when (lens) {
            Lens.FAVORITES -> list.filter { it.entry.favorite }
            Lens.RECENT -> list.filter { now - maxOf(it.entry.updatedAt, it.entry.lastViewedAt ?: 0L) < 14L * 86_400_000L }
            Lens.REVIEW -> list.filter { it.entry.status == EntryStatus.INBOX }
            else -> list
        }
        if (cats.isNotEmpty()) list = list.filter { it.categoryName in cats }
        tag?.let { t -> list = list.filter { t in it.tags } }
        when (sort) {
            KSort.DEFAULT -> if (q.isEmpty()) (if (lens == Lens.RECENT) list.sortedByDescending { it.entry.updatedAt } else list.sortedByDescending { it.entry.createdAt }) else list
            KSort.NEWEST -> list.sortedByDescending { it.entry.createdAt }
            KSort.OLDEST -> list.sortedBy { it.entry.createdAt }
            KSort.AZ -> list.sortedBy { it.entry.title.lowercase() }
            KSort.ZA -> list.sortedByDescending { it.entry.title.lowercase() }
            KSort.MODIFIED -> list.sortedByDescending { it.entry.updatedAt }
        }
    }
    // Drop selections that no longer exist (deleted or moved elsewhere).
    LaunchedEffect(snap) { if (selected.isNotEmpty()) selected = selected.filter { snap.byId.containsKey(it) }.toSet() }

    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            TopAppBar(
                title = { Text("${selected.size} selected") },
                navigationIcon = { IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Outlined.Close, "Cancel selection") } },
                actions = {
                    IconButton(onClick = { selected = shown.map { it.id }.toSet() }) { Icon(Icons.Outlined.SelectAll, "Select all ${shown.size}") }
                    IconButton(onClick = { vm.favoriteMany(selected, true); selected = emptySet() }) { Icon(Icons.Outlined.StarOutline, "Favourite selected") }
                    IconButton(onClick = { vm.archiveMany(selected, lens != Lens.ARCHIVED); selected = emptySet() }) { Icon(Icons.Outlined.Archive, if (lens == Lens.ARCHIVED) "Unarchive selected" else "Archive selected") }
                    IconButton(onClick = { movePicker = true }) { Icon(Icons.Outlined.DriveFileMove, "Move selected") }
                    IconButton(onClick = { vm.exportSelection.value = selected; nav.navigate("export/sel") }) { Icon(Icons.Outlined.IosShare, "Export selected") }
                    IconButton(onClick = { confirmDelete = selected }, modifier = Modifier.testTag("bulk_delete")) { Icon(Icons.Outlined.Delete, "Delete selected", tint = UltronColors.RedBright) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = UltronColors.SurfaceHigh, titleContentColor = UltronColors.Text),
            )
        } else {
            TopAppBar(
                title = { Text("Knowledge") },
                actions = {
                    IconButton(onClick = { vm.exportSelection.value = emptySet(); nav.navigate("export/all") }) { Icon(Icons.Outlined.IosShare, "Export centre") }
                    Box {
                        IconButton(onClick = { moreMenu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                        DropdownMenu(moreMenu, { moreMenu = false }) {
                            DropdownMenuItem({ Text("Manage categories") }, { moreMenu = false; nav.navigate("vault") }, leadingIcon = { Icon(Icons.Outlined.Folder, null) })
                            DropdownMenuItem({ Text("Recently deleted") }, { moreMenu = false; nav.navigate("trash") }, leadingIcon = { Icon(Icons.Outlined.DeleteSweep, null) })
                            DropdownMenuItem({ Text("Ask the assistant") }, { moreMenu = false; nav.navigate("assistant") }, leadingIcon = { Icon(Icons.Outlined.AutoAwesome, null) })
                            DropdownMenuItem({ Text("Advanced search") }, { moreMenu = false; nav.navigate("search") }, leadingIcon = { Icon(Icons.Outlined.ManageSearch, null) })
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent, titleContentColor = UltronColors.Text),
            )
        }

        OutlinedTextField(
            query, { query = it.take(300) }, singleLine = true,
            placeholder = { Text("Search titles, text, tags…") },
            leadingIcon = { Icon(Icons.Outlined.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "Clear search") } },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("search_field"),
        )
        LazyRow(contentPadding = PaddingValues(16.dp, 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(Lens.entries.toList()) { l ->
                val n = when (l) { Lens.ARCHIVED -> snap.archived.size; Lens.REVIEW -> snap.entries.count { it.entry.status == EntryStatus.INBOX }; else -> -1 }
                FilterChip(lens == l, { lens = l }, label = { Text(if (n >= 0) "${l.label} ($n)" else l.label) }, colors = chipColors(), modifier = Modifier.testTag("lens_${l.name}"))
            }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            item {
                Box {
                    AssistChip({ sortMenu = true }, label = { Text(sort.label) }, leadingIcon = { Icon(Icons.Outlined.SwapVert, null, Modifier.size(18.dp)) })
                    DropdownMenu(sortMenu, { sortMenu = false }) { KSort.entries.forEach { s -> DropdownMenuItem({ Text(s.label) }, { sort = s; sortMenu = false }) } }
                }
            }
            item {
                Box {
                    AssistChip({ tagMenu = true }, label = { Text(tag?.let { "#$it" } ?: "Tag") }, leadingIcon = { Icon(Icons.Outlined.Tag, null, Modifier.size(18.dp)) })
                    DropdownMenu(tagMenu, { tagMenu = false }) {
                        DropdownMenuItem({ Text("Any tag") }, { tag = null; tagMenu = false })
                        topTags.forEach { t -> DropdownMenuItem({ Text("#$t") }, { tag = t; tagMenu = false }) }
                    }
                }
            }
            items(catNames) { c ->
                FilterChip(c in cats, { cats = if (c in cats) cats - c else cats + c }, label = { Text(c) }, colors = chipColors())
            }
        }

        when {
            !snap.loaded -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { repeat(4) { SkeletonCard() } }
            shown.isEmpty() -> EmptyState(
                if (query.isNotBlank() || cats.isNotEmpty() || tag != null || lens != Lens.ALL) "Nothing matches" else "No knowledge yet",
                if (query.isNotBlank() || cats.isNotEmpty() || tag != null || lens != Lens.ALL) "Try a different search or clear the filters." else "Organise something on the Home tab and it will appear here.",
            )
            else -> LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { Text("${shown.size} ${if (shown.size == 1) "entry" else "entries"}", style = MaterialTheme.typography.labelMedium, color = UltronColors.SilverDim) }
                items(shown, key = { it.id }) { e ->
                    val hitSnippet = if (query.isNotBlank() && lens != Lens.ARCHIVED) search.hits.firstOrNull { it.doc.id == e.id }?.snippet?.takeIf { it.isNotBlank() } else null
                    EntryCard(
                        e,
                        EntryActions(
                            onOpen = { nav.openEntry(e.id) },
                            onFavorite = { vm.setFavorite(e.id, !e.entry.favorite) },
                            onArchive = { vm.archive(e.id, !e.isArchived) },
                            onDuplicate = { vm.duplicate(e.id) },
                            onExport = { nav.navigate("export/entry:${e.id}") },
                            onDelete = { confirmDelete = setOf(e.id) },
                        ),
                        modifier = Modifier.testTag("result_${e.id}"),
                        selecting = selecting, selected = e.id in selected,
                        onLongPress = { selected = selected + e.id },
                        onToggleSelect = { selected = if (e.id in selected) selected - e.id else selected + e.id },
                        snippet = hitSnippet,
                    )
                }
            }
        }
    }

    confirmDelete?.let { ids ->
        ConfirmDialog(
            "Delete ${ids.size} ${if (ids.size == 1) "entry" else "entries"}?",
            "They move to Recently deleted and can be restored for 30 days. You can also undo right after.",
            "Delete", { vm.deleteMany(ids); selected = emptySet() }, { confirmDelete = null }, destructive = true,
        )
    }
    if (movePicker) CategoryPickerDialog(snap.categories, title = "Move ${selected.size} to", onPick = { top, sub -> vm.moveMany(selected, top, sub); selected = emptySet() }, onDismiss = { movePicker = false })
}
