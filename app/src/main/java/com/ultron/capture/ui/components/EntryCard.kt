package com.ultron.capture.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ultron.capture.data.EntryUi
import com.ultron.capture.ui.theme.UltronColors

/** What the three-dot menu on a card can do. Null callbacks are hidden. */
data class EntryActions(
    val onOpen: () -> Unit,
    val onFavorite: (() -> Unit)? = null,
    val onArchive: (() -> Unit)? = null,
    val onDuplicate: (() -> Unit)? = null,
    val onExport: (() -> Unit)? = null,
    val onDelete: (() -> Unit)? = null,
)

/**
 * A knowledge card: title, category, date, short description, tags and an actions menu.
 * In selection mode the whole card toggles selection; long-press starts selecting.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun EntryCard(
    e: EntryUi,
    actions: EntryActions,
    modifier: Modifier = Modifier,
    selecting: Boolean = false,
    selected: Boolean = false,
    onLongPress: (() -> Unit)? = null,
    onToggleSelect: (() -> Unit)? = null,
    snippet: String? = null,
) {
    val border by animateColorAsState(if (selected) UltronColors.RedBright else Color0, label = "sel")
    val shape = RoundedCornerShape(18.dp)
    var menu by remember { mutableStateOf(false) }
    Column(
        modifier.fillMaxWidth().clip(shape)
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(UltronColors.SurfaceHigh.copy(alpha = 0.92f), UltronColors.Surface.copy(alpha = 0.92f))))
            .background(if (selected) UltronColors.RedDeep.copy(alpha = 0.25f) else UltronColors.GlassFill)
            .border(BorderStroke(1.dp, if (selected) androidx.compose.ui.graphics.SolidColor(border) else UltronColors.GlassBorder), shape)
            .combinedClickable(
                onClick = { if (selecting) onToggleSelect?.invoke() else actions.onOpen() },
                onLongClick = onLongPress,
                role = Role.Button,
            )
            .semantics { contentDescription = "${e.entry.title}, ${e.categoryName}" }
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (selecting) { Checkbox(selected, { onToggleSelect?.invoke() }); Spacer(Modifier.width(4.dp)) }
            Text(e.entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (e.entry.favorite) Icon(Icons.Filled.Star, "Favourite", tint = UltronColors.Red, modifier = Modifier.size(18.dp))
            if (!selecting) Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(32.dp)) { Icon(Icons.Outlined.MoreVert, "Actions for ${e.entry.title}", tint = UltronColors.Silver) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Open / edit") }, { menu = false; actions.onOpen() }, leadingIcon = { Icon(Icons.Outlined.Edit, null) })
                    actions.onFavorite?.let { f -> DropdownMenuItem({ Text(if (e.entry.favorite) "Remove favourite" else "Favourite") }, { menu = false; f() }, leadingIcon = { Icon(Icons.Outlined.StarOutline, null) }) }
                    actions.onDuplicate?.let { f -> DropdownMenuItem({ Text("Duplicate") }, { menu = false; f() }, leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) }) }
                    actions.onArchive?.let { f -> DropdownMenuItem({ Text(if (e.isArchived) "Unarchive" else "Archive") }, { menu = false; f() }, leadingIcon = { Icon(Icons.Outlined.Archive, null) }) }
                    actions.onExport?.let { f -> DropdownMenuItem({ Text("Export…") }, { menu = false; f() }, leadingIcon = { Icon(Icons.Outlined.IosShare, null) }) }
                    actions.onDelete?.let { f -> DropdownMenuItem({ Text("Delete", color = UltronColors.RedBright) }, { menu = false; f() }, leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = UltronColors.RedBright) }) }
                }
            }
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
            if (e.isArchived) MiniStat(Icons.Outlined.Archive, "archived")
        }
        Spacer(Modifier.size(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(formatDate(e.entry.createdAt), style = MaterialTheme.typography.labelSmall, color = UltronColors.SilverDim, modifier = Modifier.weight(1f))
            AiStateBadge(e.entry.aiState, e.entry.source)
        }
    }
}

private val Color0 = androidx.compose.ui.graphics.Color.Transparent
