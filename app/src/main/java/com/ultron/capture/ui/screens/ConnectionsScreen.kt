package com.ultron.capture.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.ultron.capture.core.graph.LinkKind
import com.ultron.capture.openEntry
import com.ultron.capture.ui.UltronViewModel
import com.ultron.capture.ui.components.EmptyState
import com.ultron.capture.ui.components.GlassCard
import com.ultron.capture.ui.theme.UltronColors
import kotlin.math.sqrt

@Composable
fun ConnectionsScreen(vm: UltronViewModel, nav: NavHostController) {
    val graph by vm.graph.collectAsState()
    val snap by vm.snapshot.collectAsState()
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    var focus by rememberSaveable { mutableStateOf(false) }
    var categoryFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    val measurer = rememberTextMeasurer()

    val visibleIds = remember(graph, selected, focus, categoryFilter) {
        var ids = graph.nodes.filter { categoryFilter == null || it.group == categoryFilter }.map { it.id }.toSet()
        val sel = selected
        if (focus && sel != null) {
            val neigh = graph.edges.filter { it.from == sel || it.to == sel }.flatMap { listOf(it.from, it.to) }.toSet() + sel
            ids = ids.intersect(neigh) + sel
        }
        ids
    }
    val groups = remember(graph) { graph.nodes.map { it.group }.distinct().sorted() }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp, 16.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Connections", style = MaterialTheme.typography.headlineSmall)
                Text("${graph.nodes.size} entries · ${graph.edges.size} links" + if (graph.truncated) " · showing most connected" else "",
                    style = MaterialTheme.typography.labelSmall, color = UltronColors.SilverDim)
            }
            TextButton(onClick = { scale = 1f; pan = Offset.Zero }) { Text("Reset view") }
        }
        if (groups.size > 1) LazyRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item { FilterChip(categoryFilter == null, { categoryFilter = null }, { Text("All") }, colors = chipColors()) }
            items(groups) { g -> FilterChip(categoryFilter == g, { categoryFilter = if (categoryFilter == g) null else g }, { Text(g) }, colors = chipColors()) }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                !graph.ready -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = UltronColors.Red)
                graph.nodes.isEmpty() -> EmptyState("No knowledge yet", "Capture a few related notes and Ultron will connect them here.", Modifier.align(Alignment.Center))
                graph.edges.isEmpty() && graph.nodes.size < 2 -> EmptyState("Nothing connected yet", "Links appear as related captures accumulate.", Modifier.align(Alignment.Center))
                else -> Canvas(
                    Modifier.fillMaxSize().testTag("graph_canvas")
                        .pointerInput(Unit) {
                            detectTransformGestures { _, p, zoom, _ ->
                                scale = (scale * zoom).coerceIn(0.3f, 6f); pan += p
                            }
                        }
                        .pointerInput(graph, visibleIds) {
                            detectTapGestures { tap ->
                                val base = minOf(size.width, size.height) / 1000f
                                val cx = size.width / 2f; val cy = size.height / 2f
                                var best: Long? = null; var bestD = Float.MAX_VALUE
                                graph.positions.values.forEach { p ->
                                    if (p.id !in visibleIds) return@forEach
                                    val x = cx + ((p.x - 500f) * base) * scale + pan.x
                                    val y = cy + ((p.y - 500f) * base) * scale + pan.y
                                    val d = sqrt((x - tap.x) * (x - tap.x) + (y - tap.y) * (y - tap.y))
                                    if (d < bestD) { bestD = d; best = p.id }
                                }
                                selected = if (bestD < 48f) best else null
                            }
                        },
                ) {
                    val base = minOf(size.width, size.height) / 1000f
                    val cx = size.width / 2f; val cy = size.height / 2f
                    fun pos(id: Long): Offset? = graph.positions[id]?.let { Offset(cx + (it.x - 500f) * base * scale + pan.x, cy + (it.y - 500f) * base * scale + pan.y) }
                    val sel = selected
                    graph.edges.forEach { e ->
                        if (e.from !in visibleIds || e.to !in visibleIds) return@forEach
                        val a = pos(e.from) ?: return@forEach; val b = pos(e.to) ?: return@forEach
                        val hot = sel != null && (e.from == sel || e.to == sel)
                        val color = when {
                            hot -> UltronColors.RedBright
                            e.kind == LinkKind.DUPLICATE -> UltronColors.Warning
                            e.kind == LinkKind.MANUAL || e.kind == LinkKind.SAME_PROJECT -> UltronColors.Silver.copy(alpha = 0.55f)
                            else -> UltronColors.SilverDim.copy(alpha = (0.15f + e.strength.toFloat() * 0.5f).coerceAtMost(0.7f))
                        }
                        drawLine(color, a, b, strokeWidth = if (hot) 3f else 1.2f + e.strength.toFloat() * 2f)
                    }
                    graph.nodes.forEach { n ->
                        if (n.id !in visibleIds) return@forEach
                        val p = pos(n.id) ?: return@forEach
                        val r = (6f + sqrt(n.weight.toFloat()) * 3f).coerceAtMost(22f) * scale.coerceIn(0.6f, 1.6f)
                        val c = UltronColors.forCategory(n.group)
                        drawCircle(c.copy(alpha = 0.25f), r * 1.8f, p)
                        drawCircle(c, r, p)
                        if (n.id == sel) drawCircle(UltronColors.Text, r + 5f, p, style = Stroke(2.5f))
                        if (scale > 1.4f || n.id == sel || n.weight >= 4) {
                            val layout = measurer.measure(n.label.take(32), TextStyle(color = UltronColors.Text, fontSize = 11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            drawText(layout, topLeft = Offset(p.x - layout.size.width / 2f, p.y + r + 4f))
                        }
                    }
                }
            }
        }
        val sel = selected?.let { snap.byId[it] }
        if (sel != null) {
            val count = graph.edges.count { it.from == sel.id || it.to == sel.id }
            GlassCard(Modifier.fillMaxWidth().padding(16.dp, 8.dp, 16.dp, 88.dp), padding = 12.dp) {
                Text(sel.entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${sel.categoryPath} · $count connection${if (count == 1) "" else "s"}", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { focus = !focus }) { Text(if (focus) "Show all" else "Focus") }
                    OutlinedButton(onClick = { nav.openEntry(sel.id) }) { Text("Open") }
                }
            }
        } else {
            Text("Pinch to zoom · drag to pan · tap a node", style = MaterialTheme.typography.labelSmall, color = UltronColors.SilverDim,
                modifier = Modifier.padding(16.dp, 4.dp, 16.dp, 88.dp))
        }
    }
}
