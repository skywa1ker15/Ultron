package com.ultron.capture.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.ultron.capture.core.stats.Insights
import com.ultron.capture.openEntry
import com.ultron.capture.ui.UltronViewModel
import com.ultron.capture.ui.components.*
import com.ultron.capture.ui.theme.UltronColors
import com.ultron.capture.ui.toInsight
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

private enum class VisualTab(val label: String) { OVERVIEW("Overview"), MAP("Category map"), GRAPH("Connections"), TIMELINE("Timeline"), TAGS("Tags") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VisualsScreen(vm: UltronViewModel, nav: NavHostController) {
    val snap by vm.snapshot.collectAsState()
    var tab by rememberSaveable { mutableStateOf(VisualTab.OVERVIEW) }
    val insights = remember(snap) { snap.entries.map { it.toInsight() } }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Visuals") }, colors = TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent, titleContentColor = UltronColors.Text))
        LazyRow(contentPadding = PaddingValues(16.dp, 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(VisualTab.entries.toList()) { t -> FilterChip(tab == t, { tab = t }, label = { Text(t.label) }, colors = chipColors()) }
        }
        if (!snap.loaded) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { repeat(3) { SkeletonCard() } }; return@Column }
        if (snap.entries.isEmpty()) { EmptyState("Nothing to visualise yet", "Charts and maps are built only from what you have stored. Organise a few entries first."); return@Column }
        when (tab) {
            VisualTab.OVERVIEW -> Overview(vm, nav, insights)
            VisualTab.MAP -> CategoryMap(vm, nav, insights)
            VisualTab.GRAPH -> GraphCard(vm, nav)
            VisualTab.TIMELINE -> Timeline(vm, nav, insights)
            VisualTab.TAGS -> TagsView(vm, nav, insights)
        }
    }
}

@Composable
private fun Overview(vm: UltronViewModel, nav: NavHostController, insights: List<com.ultron.capture.core.stats.InsightEntry>) {
    val snap by vm.snapshot.collectAsState()
    val today = remember { java.time.LocalDate.now() }
    val cats = remember(insights) { Insights.categoryCounts(insights) }
    val cumulative = remember(insights) { Insights.cumulative(insights, today, 30).map { it.count } }
    val daily = remember(insights) { Insights.daily(insights, today, 30) }
    val stats = remember(snap) { vm.stats() }
    LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigStat("Entries", stats.total, Modifier.weight(1f))
                BigStat("Categories", cats.size, Modifier.weight(1f))
                BigStat("Tags", stats.tags, Modifier.weight(1f))
                BigStat("Links", stats.connections, Modifier.weight(1f))
            }
        }
        item {
            GlassCard {
                Text("Growth · last 30 days", style = MaterialTheme.typography.titleSmall, color = UltronColors.Silver)
                Text("${daily.sumOf { it.count }} added · ${cumulative.lastOrNull() ?: 0} total", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
                Spacer(Modifier.size(6.dp))
                LineChart(cumulative, description = "Total entries over the last 30 days, ending at ${cumulative.lastOrNull() ?: 0}")
            }
        }
        item {
            GlassCard {
                Text("Distribution", style = MaterialTheme.typography.titleSmall, color = UltronColors.Silver)
                Spacer(Modifier.size(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    DonutChart(cats.take(10), size = 130.dp, centerLabel = "${stats.total}")
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        cats.take(6).forEach { (n, c) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(10.dp).clip(CircleShape).background(UltronColors.forCategory(n)))
                                Spacer(Modifier.width(6.dp))
                                Text("$n · $c · ${c * 100 / stats.total.coerceAtLeast(1)}%", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
        item { GlassCard { Text("By category", style = MaterialTheme.typography.titleSmall, color = UltronColors.Silver); Spacer(Modifier.size(8.dp)); BarRows(cats.take(12)) } }
        if (stats.byType.isNotEmpty()) item { GlassCard { Text("By type", style = MaterialTheme.typography.titleSmall, color = UltronColors.Silver); Spacer(Modifier.size(8.dp)); BarRows(stats.byType.map { it.first.lowercase().replaceFirstChar { c -> c.uppercase() } to it.second }.take(8), colorFor = { UltronColors.Red }) } }
    }
}

@Composable
private fun BigStat(label: String, value: Int, modifier: Modifier) {
    GlassCard(modifier, padding = 10.dp) {
        AnimatedCount(value, MaterialTheme.typography.titleLarge)
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = UltronColors.SilverDim, maxLines = 1)
    }
}

/** Categories as nodes (size = entries) joined when they share tags (width = shared tag count). */
@Composable
private fun CategoryMap(vm: UltronViewModel, nav: NavHostController, insights: List<com.ultron.capture.core.stats.InsightEntry>) {
    val snap by vm.snapshot.collectAsState()
    val counts = remember(insights) { Insights.categoryCounts(insights).take(14) }
    val relations = remember(insights) { Insights.categoryRelations(insights) }
    var picked by remember { mutableStateOf<String?>(null) }
    val measurer = rememberTextMeasurer()
    val labelColor = UltronColors.Text
    val edgeColor = UltronColors.Silver
    val centres = remember { object { var map: Map<String, Offset> = emptyMap() } }
    LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            GlassCard {
                Text("Category map", style = MaterialTheme.typography.titleSmall, color = UltronColors.Silver)
                Text(
                    if (relations.isEmpty()) "Categories are joined when they share tags. None share tags yet." else "Lines join categories that share tags; thicker means more shared tags. Tap a category.",
                    style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted,
                )
                Spacer(Modifier.size(8.dp))
                val max = counts.maxOfOrNull { it.second }?.coerceAtLeast(1) ?: 1
                Canvas(
                    Modifier.fillMaxWidth().height(320.dp)
                        .semantics { contentDescription = "Category map with ${counts.size} categories and ${relations.size} relations" }
                        .pointerInput(counts) {
                            detectTapGestures { p -> picked = centres.map.minByOrNull { hypot(it.value.x - p.x, it.value.y - p.y) }?.takeIf { hypot(it.value.x - p.x, it.value.y - p.y) < 90f }?.key }
                        },
                ) {
                    val c = Offset(size.width / 2, size.height / 2)
                    val rad = minOf(size.width, size.height) * 0.34f
                    val pos = counts.mapIndexed { i, (n, _) ->
                        val a = (2 * Math.PI * i / counts.size - Math.PI / 2)
                        n to (if (counts.size == 1) c else Offset(c.x + (rad * cos(a)).toFloat(), c.y + (rad * sin(a)).toFloat()))
                    }.toMap()
                    centres.map = pos
                    val maxShared = relations.maxOfOrNull { it.shared }?.coerceAtLeast(1) ?: 1
                    relations.forEach { r ->
                        val a = pos[r.a]; val b = pos[r.b]
                        if (a != null && b != null) drawLine(edgeColor.copy(alpha = 0.18f + 0.5f * r.shared / maxShared), a, b, strokeWidth = 2f + 8f * r.shared / maxShared)
                    }
                    counts.forEach { (n, cnt) ->
                        val p = pos.getValue(n)
                        val r = 14f + 30f * sqrt(cnt.toFloat() / max)
                        drawCircle(UltronColors.forCategory(n).copy(alpha = 0.85f), r, p)
                        if (n == picked) drawCircle(UltronColors.Text, r + 5f, p, style = Stroke(3f))
                        val layout = measurer.measure(n, TextStyle(color = labelColor, fontSize = 11.sp), maxLines = 1)
                        drawText(layout, topLeft = Offset((p.x - layout.size.width / 2f).coerceIn(0f, size.width - layout.size.width), p.y + r + 2f))
                    }
                }
            }
        }
        picked?.let { name ->
            val members = snap.entries.filter { it.categoryName == name }
            item {
                GlassCard(highlight = true) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CategoryPill(name); Spacer(Modifier.width(8.dp)); Text("${members.size} entries", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { vm.exportSelection.value = emptySet(); snap.categories.firstOrNull { it.parentId == null && it.name == name }?.let { nav.navigate("category/${it.id}") } }) { Text("Open") }
                    }
                    relations.filter { it.a == name || it.b == name }.take(4).forEach { r ->
                        Text("Shares ${r.shared} ${if (r.shared == 1) "tag" else "tags"} with ${if (r.a == name) r.b else r.a}", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
                    }
                    members.take(5).forEach { e -> Text("• ${e.entry.title}", style = MaterialTheme.typography.bodyMedium, maxLines = 1, modifier = Modifier.clickable { nav.openEntry(e.id) }.padding(vertical = 4.dp)) }
                }
            }
        }
    }
}

@Composable
private fun GraphCard(vm: UltronViewModel, nav: NavHostController) {
    val snap by vm.snapshot.collectAsState()
    val related = snap.links.size / 2
    val linked = remember(snap) { snap.links.flatMap { listOf(it.fromId, it.toId) }.toSet().size }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassCard(onClick = { nav.navigate("connections") }, highlight = true) {
            Text("Knowledge graph", style = MaterialTheme.typography.titleMedium)
            Text("$linked of ${snap.entries.size} entries are connected by $related relationships found from your own text (shared terms, concepts, references and links you added).", style = MaterialTheme.typography.bodyMedium, color = UltronColors.TextMuted, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.size(8.dp))
            Text("Open interactive graph →", color = UltronColors.RedBright, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun Timeline(vm: UltronViewModel, nav: NavHostController, insights: List<com.ultron.capture.core.stats.InsightEntry>) {
    val months = remember(insights) { Insights.timeline(insights) }
    LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        months.forEach { (month, list) ->
            item(key = "m$month") { Text("$month · ${list.size}", style = MaterialTheme.typography.titleSmall, color = UltronColors.Silver, modifier = Modifier.padding(top = 10.dp)) }
            items(list.take(60), key = { "t${it.id}" }) { e ->
                Row(Modifier.fillMaxWidth().clickable { nav.openEntry(e.id) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(UltronColors.forCategory(e.category)))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                        Text("${e.category} · ${formatDate(e.createdAt)}", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
                    }
                }
            }
            if (list.size > 60) item(key = "more$month") { Text("+${list.size - 60} more in $month", style = MaterialTheme.typography.bodySmall, color = UltronColors.SilverDim) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagsView(vm: UltronViewModel, nav: NavHostController, insights: List<com.ultron.capture.core.stats.InsightEntry>) {
    val tags = remember(insights) { Insights.tagCounts(insights, 60) }
    val pairs = remember(insights) { Insights.tagPairs(insights, minWeight = 1, limit = 20) }
    LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (tags.isEmpty()) item { EmptyState("No tags yet", "Tags are created automatically when entries are organised.") }
        else {
            item {
                GlassCard {
                    Text("Tag cloud", style = MaterialTheme.typography.titleSmall, color = UltronColors.Silver)
                    Spacer(Modifier.size(8.dp))
                    val max = tags.first().second.coerceAtLeast(1)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        tags.forEach { (t, n) ->
                            Text("#$t", fontSize = (12 + 12f * n / max).sp, color = if (n == max) UltronColors.RedBright else UltronColors.Silver,
                                modifier = Modifier.clickable { vm.knowledgeTag.value = t; nav.navigate("knowledge") })
                        }
                    }
                }
            }
            item {
                GlassCard {
                    Text("Tags that appear together", style = MaterialTheme.typography.titleSmall, color = UltronColors.Silver)
                    Spacer(Modifier.size(6.dp))
                    if (pairs.isEmpty()) Text("No entry has two tags yet.", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
                    pairs.forEach { p -> Text("#${p.a}  ↔  #${p.b}  ·  ${p.weight}×", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 3.dp)) }
                }
            }
        }
    }
}
