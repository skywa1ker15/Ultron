package com.ultron.capture.ui.components

import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HourglassTop
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ultron.capture.data.EntryUi
import com.ultron.capture.data.db.AiState
import com.ultron.capture.data.db.CategoryEntity
import com.ultron.capture.data.db.EntryStatus
import com.ultron.capture.ui.theme.UltronColors
import java.text.DateFormat
import java.util.Date

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    highlight: Boolean = false,
    padding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(
        if (pressed) 0.97f else 1f, androidx.compose.animation.core.spring(dampingRatio = 0.55f, stiffness = 500f), label = "press",
    )
    val reduced = com.ultron.capture.ui.theme.LocalReducedMotion.current
    val sheen = if (highlight && !reduced) {
        val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "sheen")
        val v by t.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(4200, easing = androidx.compose.animation.core.LinearEasing)), label = "sheenx")
        v
    } else -1f
    val light = UltronColors.light
    Column(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .drawBehind {
                if (highlight) {
                    val r = 20.dp.toPx()
                    drawRoundRect(
                        Brush.radialGradient(listOf(UltronColors.Red.copy(alpha = 0.30f), Color.Transparent), center, size.maxDimension * 0.75f),
                        topLeft = Offset(-28f, -28f), size = androidx.compose.ui.geometry.Size(size.width + 56f, size.height + 56f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(r + 28f),
                    )
                }
            }
            .clip(shape)
            .background(Brush.verticalGradient(listOf(UltronColors.SurfaceHigh.copy(alpha = 0.66f), UltronColors.Surface.copy(alpha = 0.52f))))
            .background(UltronColors.GlassFill)
            .drawBehind {
                // specular highlight along the top edge, like light catching glass
                drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = if (light) 0.55f else 0.10f), Color.Transparent), endY = size.height * 0.5f))
                if (sheen >= 0f) {
                    val x = size.width * (sheen * 1.8f - 0.4f)
                    drawRect(
                        Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.11f), Color.Transparent), Offset(x - 120f, 0f), Offset(x + 120f, size.height)),
                    )
                }
            }
            .border(BorderStroke(1.dp, if (highlight) Brush.linearGradient(listOf(UltronColors.RedBright, UltronColors.RedDeep, UltronColors.RedBright.copy(alpha = 0.5f))) else UltronColors.GlassBorder), shape)
            .then(
                if (onClick != null) Modifier.clickable(interactionSource = interaction, indication = null, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
                else Modifier,
            )
            .padding(padding),
        content = content,
    )
}

/** The animated "core": a pulsing red eye with rotating silver arcs. Spins faster while busy. */
@Composable
fun UltronCore(size: Dp, busy: Boolean = false, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "core")
    val pulse by t.animateFloat(0.82f, 1f, infiniteRepeatable(tween(if (busy) 700 else 2200), RepeatMode.Reverse), label = "pulse")
    val angle by t.animateFloat(0f, 360f, infiniteRepeatable(tween(if (busy) 1600 else 9000, easing = LinearEasing)), label = "angle")
    Canvas(modifier.size(size)) {
        val r = this.size.minDimension / 2
        drawCircle(Brush.radialGradient(listOf(UltronColors.RedGlow, Color.Transparent), center, r), r)
        drawCircle(Brush.radialGradient(listOf(UltronColors.RedBright, UltronColors.Red, UltronColors.RedDeep), center, r * 0.42f * pulse), r * 0.36f * pulse)
        drawCircle(Color(0xFFFFB3B8), r * 0.09f * pulse)
        val stroke = Stroke(width = r * 0.05f)
        drawArc(UltronColors.Silver.copy(alpha = 0.75f), angle, 100f, false, topLeft = Offset(center.x - r * 0.72f, center.y - r * 0.72f), size = androidx.compose.ui.geometry.Size(r * 1.44f, r * 1.44f), style = stroke)
        drawArc(UltronColors.Silver.copy(alpha = 0.35f), angle + 180f, 70f, false, topLeft = Offset(center.x - r * 0.72f, center.y - r * 0.72f), size = androidx.compose.ui.geometry.Size(r * 1.44f, r * 1.44f), style = stroke)
        drawArc(UltronColors.Red.copy(alpha = 0.6f), -angle * 1.5f, 50f, false, topLeft = Offset(center.x - r * 0.9f, center.y - r * 0.9f), size = androidx.compose.ui.geometry.Size(r * 1.8f, r * 1.8f), style = Stroke(r * 0.025f))
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(UltronColors.Red))
        Spacer(Modifier.width(8.dp))
        Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = UltronColors.SilverDim, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@Composable
fun CategoryPill(name: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val c = UltronColors.forCategory(name.substringBefore(" › "))
    Surface(
        shape = RoundedCornerShape(50),
        color = c.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, c.copy(alpha = 0.5f)),
        modifier = modifier.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Text(name, style = MaterialTheme.typography.labelMedium, color = c, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun TagChip(tag: String, onClick: (() -> Unit)? = null) {
    Text(
        "#$tag",
        style = MaterialTheme.typography.labelMedium,
        color = UltronColors.Silver,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(UltronColors.SurfaceHighest)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

fun formatDate(millis: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(millis))
fun formatDateTime(millis: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))

@Composable
fun AiStateBadge(state: AiState, source: String) {
    val (icon, label, color) = when (state) {
        AiState.QUEUED -> Triple(Icons.Outlined.HourglassTop, "Queued for AI", UltronColors.Warning)
        AiState.PROCESSING -> Triple(Icons.Outlined.AutoAwesome, "Analysing…", UltronColors.RedBright)
        AiState.FAILED -> Triple(Icons.Outlined.ErrorOutline, "AI failed · offline result", Color(0xFFFF6B6B))
        AiState.DONE -> Triple(Icons.Outlined.AutoAwesome, if (source == "MANUAL") "Edited by you" else "AI organised", UltronColors.Success)
        AiState.NONE -> Triple(Icons.Outlined.CloudOff, if (source == "MANUAL") "Edited by you" else "Organised offline", UltronColors.SilverDim)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = color, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EntryRow(e: EntryUi, onClick: () -> Unit, modifier: Modifier = Modifier, snippet: String? = null, badge: String? = null) {
    GlassCard(modifier.fillMaxWidth(), onClick = onClick, padding = 14.dp, highlight = e.entry.status == EntryStatus.INBOX && badge == null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(e.entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (e.entry.favorite) Icon(Icons.Filled.Star, "Favourite", tint = UltronColors.Red, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.size(4.dp))
        Text(
            snippet ?: e.entry.summary.ifBlank { e.entry.originalText },
            style = MaterialTheme.typography.bodyMedium, color = UltronColors.TextMuted, maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.size(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CategoryPill(e.categoryPath)
            e.tags.take(3).forEach { TagChip(it) }
            if (e.openTasks > 0) MiniStat(Icons.Outlined.TaskAlt, "${e.openTasks}")
            if (e.inbound > 0) MiniStat(Icons.Outlined.Link, "${e.inbound}")
            if (badge != null) Text(badge, style = MaterialTheme.typography.labelSmall, color = UltronColors.RedBright, modifier = Modifier.align(Alignment.CenterVertically))
        }
        Spacer(Modifier.size(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(formatDate(e.entry.createdAt), style = MaterialTheme.typography.labelSmall, color = UltronColors.SilverDim, modifier = Modifier.weight(1f))
            AiStateBadge(e.entry.aiState, e.entry.source)
        }
    }
}

@Composable
fun MiniStat(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = UltronColors.SilverDim, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(2.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = UltronColors.SilverDim)
    }
}

@Composable
fun EmptyState(title: String, message: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        UltronCore(72.dp)
        Spacer(Modifier.size(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.size(4.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium, color = UltronColors.TextMuted)
    }
}

@Composable
fun ConfirmDialog(title: String, message: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, destructive: Boolean = false) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = { onConfirm(); onDismiss() }) { Text(confirm, color = if (destructive) Color(0xFFFF6B6B) else UltronColors.RedBright) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = UltronColors.SurfaceHigh,
    )
}

@Composable
fun TextInputDialog(title: String, initial: String = "", label: String = "Name", confirm: String = "Save", onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value, { value = it.take(200) }, label = { Text(label) }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onConfirm(value); onDismiss() }, enabled = value.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = UltronColors.SurfaceHigh,
    )
}

/** Picks a category (top-level) and optional subcategory. */
@Composable
fun CategoryPickerDialog(
    categories: List<CategoryEntity>,
    title: String = "Move to",
    allowTopOnly: Boolean = true,
    excludeId: Long? = null,
    onPick: (top: CategoryEntity, sub: CategoryEntity?) -> Unit,
    onDismiss: () -> Unit,
) {
    val tops = categories.filter { it.parentId == null && it.id != excludeId }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                tops.forEach { top ->
                    item(key = "t${top.id}") {
                        Text(
                            top.name, style = MaterialTheme.typography.titleSmall, color = UltronColors.forCategory(top.name),
                            modifier = Modifier.fillMaxWidth().clickable(enabled = allowTopOnly) { onPick(top, null); onDismiss() }.padding(vertical = 10.dp),
                        )
                    }
                    items(categories.filter { it.parentId == top.id && it.id != excludeId }, key = { "s${it.id}" }) { sub ->
                        Text(
                            "   › ${sub.name}", style = MaterialTheme.typography.bodyMedium, color = UltronColors.TextMuted,
                            modifier = Modifier.fillMaxWidth().clickable { onPick(top, sub); onDismiss() }.padding(vertical = 8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = UltronColors.SurfaceHigh,
    )
}

/** Picks one or more entries (for merging or manual linking) with a filter box. */
@Composable
fun EntryPickerDialog(
    entries: List<EntryUi>,
    title: String,
    multi: Boolean,
    confirm: String,
    onConfirm: (List<Long>) -> Unit,
    onDismiss: () -> Unit,
) {
    var filter by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    val shown = remember(filter, entries) {
        val f = filter.trim().lowercase()
        (if (f.isEmpty()) entries else entries.filter { it.entry.title.lowercase().contains(f) || it.tags.any { t -> t.contains(f) } }).take(100)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(filter, { filter = it }, label = { Text("Filter") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(shown, key = { it.id }) { e ->
                        val isSel = e.id in selected
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                if (multi) selected = if (isSel) selected - e.id else selected + e.id
                                else { onConfirm(listOf(e.id)); onDismiss() }
                            }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (multi) androidx.compose.material3.Checkbox(isSel, null)
                            Column(Modifier.weight(1f)) {
                                Text(e.entry.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(e.categoryPath, style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { if (multi) TextButton(onClick = { onConfirm(selected.toList()); onDismiss() }, enabled = selected.isNotEmpty()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = UltronColors.SurfaceHigh,
    )
}
