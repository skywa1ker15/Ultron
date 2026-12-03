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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ultron.capture.data.db.ActivityEntity
import com.ultron.capture.data.db.AiState
import com.ultron.capture.openEntry
import com.ultron.capture.ui.UltronViewModel
import com.ultron.capture.ui.components.*
import com.ultron.capture.ui.theme.UltronColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private enum class ActFilter(val label: String, val kinds: Set<String>?) {
    ALL("All", null),
    CAPTURED("Captured", setOf("CAPTURED", "IMPORTED", "DUPLICATED")),
    ORGANISED("Organised", setOf("ORGANISED", "AI_ORGANISED", "AI_FAILED")),
    CHANGES("Changes", setOf("EDITED", "MOVED", "ARCHIVED", "UNARCHIVED", "DELETED", "RESTORED", "MERGED")),
    EXPORTS("Exports & backups", setOf("EXPORTED", "BACKUP")),
}

private fun iconFor(kind: String): ImageVector = when (kind) {
    "CAPTURED" -> Icons.Outlined.Bolt; "ORGANISED" -> Icons.Outlined.AutoFixHigh; "AI_ORGANISED" -> Icons.Outlined.AutoAwesome
    "AI_FAILED" -> Icons.Outlined.ErrorOutline; "EDITED" -> Icons.Outlined.Edit; "MOVED" -> Icons.Outlined.DriveFileMove
    "ARCHIVED", "UNARCHIVED" -> Icons.Outlined.Archive; "DELETED" -> Icons.Outlined.Delete; "RESTORED" -> Icons.Outlined.Restore
    "DUPLICATED" -> Icons.Outlined.ContentCopy; "EXPORTED" -> Icons.Outlined.IosShare; "BACKUP" -> Icons.Outlined.Backup
    "MERGED" -> Icons.Outlined.CallMerge; else -> Icons.Outlined.History
}

private fun labelFor(kind: String) = when (kind) {
    "CAPTURED" -> "Captured"; "ORGANISED" -> "Organised on device"; "AI_ORGANISED" -> "Organised with AI"; "AI_FAILED" -> "AI failed"
    "EDITED" -> "Edited"; "MOVED" -> "Moved"; "ARCHIVED" -> "Archived"; "UNARCHIVED" -> "Unarchived"; "DELETED" -> "Deleted"
    "RESTORED" -> "Restored"; "DUPLICATED" -> "Duplicated"; "EXPORTED" -> "Exported"; "BACKUP" -> "Backup"; "MERGED" -> "Merged"; "IMPORTED" -> "Imported"
    else -> kind.lowercase().replaceFirstChar { it.uppercase() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityScreen(vm: UltronViewModel, nav: NavHostController) {
    val items by vm.activity.collectAsState()
    val snap by vm.snapshot.collectAsState()
    var filter by rememberSaveable { mutableStateOf(ActFilter.ALL) }
    var confirmClear by remember { mutableStateOf(false) }
    val zone = remember { ZoneId.systemDefault() }
    val today = remember { LocalDate.now() }

    val shown = remember(items, filter) { val kinds = filter.kinds; items.filter { kinds == null || it.kind in kinds } }
    val grouped = remember(shown) { shown.groupBy { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() } }
    val pending = remember(snap) { snap.entries.filter { it.entry.aiState == AiState.QUEUED || it.entry.aiState == AiState.PROCESSING } }
    val failed = remember(snap) { snap.entries.filter { it.entry.aiState == AiState.FAILED } }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Activity") },
            actions = { if (items.isNotEmpty()) IconButton(onClick = { confirmClear = true }) { Icon(Icons.Outlined.DeleteSweep, "Clear activity log") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent, titleContentColor = UltronColors.Text),
        )
        LazyRow(contentPadding = PaddingValues(16.dp, 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ActFilter.entries.toList()) { f -> FilterChip(filter == f, { filter = f }, label = { Text(f.label) }, colors = chipColors()) }
        }
        LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (pending.isNotEmpty() || failed.isNotEmpty()) {
                item {
                    GlassCard(highlight = failed.isNotEmpty()) {
                        Text("Processing", style = MaterialTheme.typography.titleSmall, color = UltronColors.Silver)
                        if (pending.isNotEmpty()) Text("${pending.size} waiting for AI refinement. Their on-device organisation is already saved.", style = MaterialTheme.typography.bodyMedium, color = UltronColors.TextMuted, modifier = Modifier.padding(top = 4.dp))
                        if (failed.isNotEmpty()) {
                            Text("${failed.size} AI ${if (failed.size == 1) "failure" else "failures"}. Nothing was lost; the on-device result is kept.", style = MaterialTheme.typography.bodyMedium, color = UltronColors.Warning, modifier = Modifier.padding(top = 4.dp))
                            TextButton(onClick = { vm.queueAllForAi() }) { Text("Retry with AI") }
                        }
                    }
                }
            }
            if (!snap.loaded) { item { SkeletonCard() }; item { SkeletonCard() } }
            else if (shown.isEmpty()) item {
                EmptyState("No activity yet", "Everything Ultron does — capturing, organising, moving, exporting — is recorded here.")
            }
            grouped.forEach { (day, rows) ->
                item(key = "d$day") {
                    val label = when (day) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> day.toString() }
                    Text(label.uppercase(), style = MaterialTheme.typography.labelMedium, color = UltronColors.SilverDim, modifier = Modifier.padding(top = 8.dp))
                }
                items(rows, key = { it.id }) { a -> ActivityRow(a, snap.byId.containsKey(a.entryId ?: -1)) { a.entryId?.let { nav.openEntry(it) } } }
            }
        }
    }
    if (confirmClear) ConfirmDialog("Clear the activity log?", "This only removes the history list. Your entries are not touched.", "Clear", { vm.clearActivity() }, { confirmClear = false }, destructive = true)
}

@Composable
private fun ActivityRow(a: ActivityEntity, canOpen: Boolean, onOpen: () -> Unit) {
    val tint = when (a.kind) { "AI_FAILED" -> UltronColors.Warning; "DELETED" -> UltronColors.RedBright; "AI_ORGANISED" -> UltronColors.Success; else -> UltronColors.Silver }
    GlassCard(onClick = if (canOpen) onOpen else null, padding = 12.dp) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(iconFor(a.kind), null, tint = tint, modifier = Modifier.size(22.dp).padding(top = 2.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(labelFor(a.kind), style = MaterialTheme.typography.labelMedium, color = tint)
                Text(a.title.ifBlank { "—" }, style = MaterialTheme.typography.bodyLarge, maxLines = 2)
                if (a.detail.isNotBlank()) Text(a.detail, style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted, maxLines = 3)
            }
            Text(java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(a.at)), style = MaterialTheme.typography.labelSmall, color = UltronColors.SilverDim)
        }
    }
}
