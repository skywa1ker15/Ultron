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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.ultron.capture.core.ai.ProviderType
import com.ultron.capture.openEntry
import com.ultron.capture.ui.UltronViewModel
import com.ultron.capture.ui.components.UltronCore
import com.ultron.capture.ui.theme.UltronColors

private val quickPrompts = listOf(
    "What projects am I working on?",
    "What tasks are still open?",
    "Which ideas haven't I acted on?",
    "Summarise what I captured recently",
    "What gaps are there in my knowledge?",
    "How could my vault be better organised?",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssistantScreen(vm: UltronViewModel, nav: NavHostController) {
    val chat by vm.chat.collectAsState()
    val asking by vm.asking.collectAsState()
    val settings by vm.settings.collectAsState()
    val snap by vm.snapshot.collectAsState()
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    LaunchedEffect(chat.size, asking) { if (chat.isNotEmpty()) listState.animateScrollToItem(chat.size + if (asking) 1 else 0) }
    val aiOn = settings.providerType != ProviderType.NONE && (!settings.providerType.needsApiKey || settings.hasApiKey)

    fun send(q: String) { if (q.isNotBlank() && !asking) { vm.ask(q.trim()); input = "" } }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp, 8.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
            UltronCore(36.dp, busy = asking)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text("Assistant", style = MaterialTheme.typography.headlineSmall)
                Text(
                    if (aiOn) "${settings.providerType.displayName} · answers only from your vault" else "Offline · retrieval answers from your vault",
                    style = MaterialTheme.typography.labelSmall, color = UltronColors.SilverDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (chat.isNotEmpty()) IconButton(onClick = { vm.clearChat() }) { Icon(Icons.Outlined.DeleteSweep, "Clear conversation", tint = UltronColors.Silver) }
        }
        LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(16.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (chat.isEmpty()) item {
                Column {
                    Text(
                        "Ask about anything you've captured. Answers cite the entries they come from and say so when your vault doesn't contain the answer.",
                        style = MaterialTheme.typography.bodyMedium, color = UltronColors.TextMuted,
                    )
                    if (snap.entries.isEmpty()) Text("Your vault is empty — capture something first.", style = MaterialTheme.typography.bodySmall, color = UltronColors.Warning, modifier = Modifier.padding(top = 6.dp))
                    Spacer(Modifier.size(12.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        quickPrompts.forEach { p ->
                            AssistChip({ send(p) }, { Text(p) }, colors = AssistChipDefaults.assistChipColors(containerColor = UltronColors.SurfaceHigh, labelColor = UltronColors.Silver))
                        }
                    }
                }
            }
            items(chat, key = { it.id }) { m ->
                val mine = m.role == "USER"
                Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
                    Column(
                        Modifier.widthIn(max = 340.dp).clip(RoundedCornerShape(16.dp))
                            .background(if (mine) UltronColors.RedDeep else if (m.isError) UltronColors.SurfaceHighest else UltronColors.SurfaceHigh)
                            .padding(12.dp),
                    ) {
                        SelectionContainer { Text(m.content, style = MaterialTheme.typography.bodyMedium, color = if (m.isError) MaterialTheme.colorScheme.error else UltronColors.Text) }
                        if (!mine) {
                            val cited = m.citedIds.mapNotNull { snap.byId[it] }
                            if (cited.isNotEmpty()) FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                cited.forEach { e ->
                                    AssistChip({ nav.openEntry(e.id) }, { Text("#${e.id} ${e.entry.title}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        colors = AssistChipDefaults.assistChipColors(containerColor = UltronColors.Black, labelColor = UltronColors.RedBright))
                                }
                            }
                            Text(if (m.usedAi) "AI · ${m.model ?: "model"}" else "Offline retrieval", style = MaterialTheme.typography.labelSmall,
                                color = UltronColors.SilverDim, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                }
            }
            if (asking) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = UltronColors.Red)
                    Text("  Searching your vault…", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                input, { input = it.take(4000) }, placeholder = { Text("Ask your vault…") },
                modifier = Modifier.weight(1f).testTag("assistant_input"), maxLines = 4,
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = UltronColors.Red, unfocusedBorderColor = UltronColors.Steel),
            )
            IconButton(onClick = { send(input) }, enabled = input.isNotBlank() && !asking, modifier = Modifier.testTag("assistant_send")) {
                Icon(Icons.AutoMirrored.Filled.Send, "Ask", tint = if (input.isNotBlank()) UltronColors.RedBright else UltronColors.SilverDim)
            }
        }
    }
}
