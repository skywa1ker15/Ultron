package com.ultron.capture.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ultron.capture.core.search.SearchFilters
import com.ultron.capture.core.search.SortMode
import com.ultron.capture.openEntry
import com.ultron.capture.ui.UltronViewModel
import com.ultron.capture.ui.components.EmptyState
import com.ultron.capture.ui.components.EntryRow
import com.ultron.capture.ui.components.SectionTitle
import com.ultron.capture.ui.theme.UltronColors

private enum class DatePreset(val label: String, val days: Int?) { ANY("Any time", null), WEEK("7 days", 7), MONTH("30 days", 30), YEAR("1 year", 365) }

@Composable
fun SearchScreen(vm: UltronViewModel, nav: NavHostController) {
    val query by vm.query.collectAsState()
    val filters by vm.filters.collectAsState()
    val sort by vm.sort.collectAsState()
    val state by vm.search.collectAsState()
    val snap by vm.snapshot.collectAsState()
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var datePreset by rememberSaveable { mutableStateOf(DatePreset.ANY) }
    val topTags = remember(snap) { snap.entries.flatMap { it.tags }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(30).map { it.key } }
    val usedTypes = remember(snap) { snap.entries.map { it.entry.primaryType }.distinct().sorted() }
    val active = query.isNotBlank() || !filters.isEmpty

    Column(Modifier.padding(horizontal = 16.dp)) {
        Text("Search", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))
        OutlinedTextField(
            query, { vm.query.value = it.take(500) },
            leadingIcon = { Icon(Icons.Outlined.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { vm.query.value = "" }) { Icon(Icons.Outlined.Close, "Clear") } },
            placeholder = { Text("Words, ideas or meaning — e.g. “my laptop graphics card”") },
            singleLine = true, modifier = Modifier.fillMaxWidth().testTag("search_field"),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = UltronColors.Red, unfocusedBorderColor = UltronColors.Steel),
        )
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { showFilters = !showFilters }) {
                Icon(Icons.Outlined.Tune, null); Text(if (filters.isEmpty) " Filters" else " Filters (on)")
            }
            if (!filters.isEmpty) TextButton(onClick = { vm.filters.value = SearchFilters(); datePreset = DatePreset.ANY }) { Text("Reset") }
            Text("", Modifier.weight(1f))
            TextButton(onClick = { sortMenu = true }) { Text("Sort: " + sortLabel(sort)) }
            DropdownMenu(sortMenu, { sortMenu = false }) {
                SortMode.entries.forEach { m -> DropdownMenuItem({ Text(sortLabel(m)) }, { vm.sort.value = m; sortMenu = false }) }
            }
        }
        if (showFilters) {
            FilterRow("Category", snap.topCategories.map { it.name }, filters.categories) { c ->
                vm.filters.value = filters.copy(categories = filters.categories.toggle(c))
            }
            if (topTags.isNotEmpty()) FilterRow("Tag", topTags, filters.tags) { t -> vm.filters.value = filters.copy(tags = filters.tags.toggle(t)) }
            if (usedTypes.isNotEmpty()) FilterRow("Type", usedTypes, filters.types, label = { it.lowercase() }) { t ->
                vm.filters.value = filters.copy(types = filters.types.toggle(t))
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                items(DatePreset.entries) { p ->
                    FilterChip(datePreset == p, {
                        datePreset = p
                        vm.filters.value = filters.copy(fromMillis = p.days?.let { System.currentTimeMillis() - it * 86_400_000L }, toMillis = null)
                    }, { Text(p.label) }, colors = chipColors())
                }
                item { FilterChip(filters.favoritesOnly, { vm.filters.value = filters.copy(favoritesOnly = !filters.favoritesOnly) }, { Text("★ Favourites") }, colors = chipColors()) }
            }
        }
        if (state.searching) LinearProgressIndicator(Modifier.fillMaxWidth(), color = UltronColors.Red)
        LazyColumn(contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!active) {
                item { SectionTitle("Quick views") }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile("Recent", "${snap.entries.size}", Modifier.weight(1f)) { nav.navigate("list/history") }
                        StatTile("Referenced", "${snap.entries.count { it.references > 0 }}", Modifier.weight(1f)) { nav.navigate("list/referenced") }
                        StatTile("Favourites", "${snap.entries.count { it.entry.favorite }}", Modifier.weight(1f)) { nav.navigate("list/favorites") }
                        StatTile("Modified", "", Modifier.weight(1f)) { nav.navigate("list/updated") }
                    }
                }
                item { SectionTitle("Recent") }
                items(snap.entries.take(10), key = { it.id }) { e -> EntryRow(e, { nav.openEntry(e.id) }) }
            } else {
                if (!state.searching && state.hits.isEmpty()) item { EmptyState("No matches", "Try different words, or remove filters.") }
                else item { Text("${state.hits.size} result${if (state.hits.size == 1) "" else "s"}", style = MaterialTheme.typography.labelMedium, color = UltronColors.SilverDim) }
                items(state.hits, key = { it.doc.id }) { h ->
                    val e = snap.byId[h.doc.id] ?: return@items
                    EntryRow(e, { nav.openEntry(e.id) }, Modifier.testTag("result_${e.id}"), snippet = h.snippet.ifBlank { null },
                        badge = if (h.semanticOnly) "MATCHED BY MEANING" else null)
                }
            }
        }
    }
}

@Composable
private fun FilterRow(title: String, values: List<String>, selected: Set<String>, label: (String) -> String = { it }, onToggle: (String) -> Unit) {
    Column(Modifier.padding(vertical = 2.dp)) {
        Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = UltronColors.SilverDim)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(values) { v -> FilterChip(v in selected, { onToggle(v) }, { Text(label(v)) }, colors = chipColors()) }
        }
    }
}

private fun Set<String>.toggle(v: String) = if (v in this) this - v else this + v

private fun sortLabel(m: SortMode) = when (m) {
    SortMode.RELEVANCE -> "Relevance"; SortMode.NEWEST -> "Newest"; SortMode.OLDEST -> "Oldest"
    SortMode.RECENTLY_UPDATED -> "Recently modified"; SortMode.MOST_REFERENCED -> "Most referenced"
    SortMode.TITLE_AZ -> "Title A–Z"; SortMode.TITLE_ZA -> "Title Z–A"
}
