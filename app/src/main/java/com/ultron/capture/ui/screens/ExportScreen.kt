package com.ultron.capture.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ultron.capture.data.ExportFormat
import com.ultron.capture.data.ExportScope
import com.ultron.capture.data.ExportedFile
import com.ultron.capture.ui.ExportUi
import com.ultron.capture.ui.UltronViewModel
import com.ultron.capture.ui.components.*
import com.ultron.capture.ui.theme.UltronColors

private fun parseScope(raw: String, selection: Set<Long>): ExportScope = when {
    raw == "sel" -> ExportScope.Selected(selection)
    raw.startsWith("entry:") -> ExportScope.Single(raw.removePrefix("entry:").toLongOrNull() ?: -1)
    raw.startsWith("cat:") -> ExportScope.Category(raw.removePrefix("cat:").toLongOrNull() ?: -1)
    else -> ExportScope.Everything
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExportScreen(vm: UltronViewModel, nav: NavHostController, initialScope: String) {
    val snap by vm.snapshot.collectAsState()
    val state by vm.exportState.collectAsState()
    val selection by vm.exportSelection.collectAsState()
    val ctx = LocalContext.current
    var scopeRaw by rememberSaveable { mutableStateOf(initialScope) }
    var format by rememberSaveable { mutableStateOf(ExportFormat.MARKDOWN) }
    var catMenu by remember { mutableStateOf(false) }
    val scope = remember(scopeRaw, selection) { parseScope(scopeRaw, selection) }
    DisposableEffect(Unit) { vm.resetExport(); onDispose { vm.resetExport() } }
    LaunchedEffect(scopeRaw, format) { vm.resetExport() }

    val count = remember(scope, snap) {
        when (scope) {
            ExportScope.Everything -> snap.entries.size + snap.archived.size
            is ExportScope.Category -> (snap.entries + snap.archived).count { e -> e.category?.id == scope.id || e.subcategory?.id == scope.id }
            is ExportScope.Selected -> scope.ids.count { snap.byId.containsKey(it) }
            is ExportScope.Single -> if (snap.byId.containsKey(scope.id)) 1 else 0
        }
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(format.mime)) { uri ->
        val ready = (state as? ExportUi.Ready)?.file
        if (uri != null && ready != null) vm.saveExport(ready, uri)
    }

    Column(Modifier.fillMaxSize()) {
        UltronTopBar("Export centre", nav)
        LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                GlassCard {
                    Text("What to export", style = MaterialTheme.typography.titleSmall, color = UltronColors.Silver)
                    Spacer(Modifier.size(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(scope is ExportScope.Everything, { scopeRaw = "all" }, label = { Text("Everything") }, colors = chipColors())
                        Box {
                            FilterChip(scope is ExportScope.Category, { catMenu = true }, label = { Text(((scope as? ExportScope.Category)?.let { s -> snap.categories.firstOrNull { it.id == s.id }?.name }) ?: "A category") }, colors = chipColors(), trailingIcon = { Icon(Icons.Outlined.ArrowDropDown, null) })
                            DropdownMenu(catMenu, { catMenu = false }) {
                                snap.topCategories.forEach { c -> DropdownMenuItem({ Text(c.name) }, { scopeRaw = "cat:${c.id}"; catMenu = false }) }
                            }
                        }
                        if (selection.isNotEmpty()) FilterChip(scope is ExportScope.Selected, { scopeRaw = "sel" }, label = { Text("Selected (${selection.size})") }, colors = chipColors())
                        if (scope is ExportScope.Single) FilterChip(true, {}, label = { Text("This entry") }, colors = chipColors())
                    }
                    Text("$count ${if (count == 1) "entry" else "entries"} will be exported. Recently deleted entries are never included.", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted, modifier = Modifier.padding(top = 8.dp))
                }
            }
            item {
                GlassCard {
                    Text("Format", style = MaterialTheme.typography.titleSmall, color = UltronColors.Silver)
                    ExportFormat.entries.forEach { f ->
                        Row(Modifier.fillMaxWidth().selectable(format == f, role = Role.RadioButton, onClick = { format = f }).padding(vertical = 4.dp).testTag("format_${f.name}"), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(format == f, null)
                            Spacer(Modifier.width(10.dp))
                            Column { Text(f.label + " (.${f.extension})", style = MaterialTheme.typography.bodyLarge); Text(f.blurb, style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted) }
                        }
                    }
                }
            }
            item {
                Button(
                    onClick = { vm.buildExport(scope, format) },
                    enabled = count > 0 && state !is ExportUi.Working,
                    modifier = Modifier.fillMaxWidth().height(52.dp).testTag("export_create"),
                    colors = ButtonDefaults.buttonColors(containerColor = UltronColors.Red, contentColor = UltronColors.OnAccent),
                ) {
                    if (state is ExportUi.Working) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = UltronColors.OnAccent); Spacer(Modifier.width(8.dp)); Text("Creating file…") }
                    else Text("Create ${format.label} export")
                }
            }
            item {
                when (val st = state) {
                    is ExportUi.Ready -> ResultCard(st.file, saved = false, onSave = { saver.launch(st.file.displayName) }, onShare = { share(ctx, vm, st.file) })
                    is ExportUi.Saved -> ResultCard(st.file, saved = true, bytes = st.bytes, onSave = { saver.launch(st.file.displayName) }, onShare = { share(ctx, vm, st.file) })
                    is ExportUi.Failed -> GlassCard(highlight = true) {
                        Text("Export failed", style = MaterialTheme.typography.titleMedium, color = UltronColors.RedBright)
                        Text(st.message, style = MaterialTheme.typography.bodyMedium, color = UltronColors.TextMuted)
                    }
                    else -> {}
                }
            }
            item { Text("API keys are never included in exports. JSON and ZIP exports can be restored from Settings → Backup & restore.", style = MaterialTheme.typography.bodySmall, color = UltronColors.SilverDim) }
        }
    }
}

@Composable
private fun ResultCard(file: ExportedFile, saved: Boolean, bytes: Long = file.file.length(), onSave: () -> Unit, onShare: () -> Unit) {
    GlassCard(highlight = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (saved) Icons.Outlined.CheckCircle else Icons.Outlined.Description, null, tint = if (saved) UltronColors.Success else UltronColors.Silver)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(if (saved) "Saved to your device" else "File ready — not saved yet", style = MaterialTheme.typography.titleMedium)
                Text("${file.displayName} · ${file.entryCount} ${if (file.entryCount == 1) "entry" else "entries"} · ${humanSize(bytes)}", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
            }
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onSave, colors = ButtonDefaults.buttonColors(containerColor = UltronColors.Red, contentColor = UltronColors.OnAccent), modifier = Modifier.testTag("export_save")) { Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(if (saved) "Save again" else "Save to device") }
            OutlinedButton(onClick = onShare) { Icon(Icons.Outlined.IosShare, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Share") }
        }
    }
}

private fun humanSize(b: Long) = when { b < 1024 -> "$b B"; b < 1024 * 1024 -> "%.1f KB".format(b / 1024.0); else -> "%.1f MB".format(b / 1048576.0) }

private fun share(ctx: android.content.Context, vm: UltronViewModel, file: ExportedFile) {
    runCatching {
        val uri = vm.container.exporter.shareUri(file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = file.mime; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_SUBJECT, file.displayName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, "Share export"))
        vm.exportShared(file)
    }.onFailure { vm.toast("Could not open the share sheet") }
}
