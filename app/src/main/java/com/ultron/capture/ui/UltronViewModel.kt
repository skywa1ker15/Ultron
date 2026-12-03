package com.ultron.capture.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultron.capture.AppContainer
import com.ultron.capture.core.ai.ProviderConfig
import com.ultron.capture.core.ai.ProviderType
import com.ultron.capture.core.graph.GraphEdge
import com.ultron.capture.core.graph.GraphLayout
import com.ultron.capture.core.graph.GraphNode
import com.ultron.capture.core.graph.LinkKind
import com.ultron.capture.core.graph.NodePosition
import com.ultron.capture.core.search.SearchFilters
import com.ultron.capture.core.search.SearchHit
import com.ultron.capture.core.search.SortMode
import com.ultron.capture.data.CaptureResult
import com.ultron.capture.data.ExportFormat
import com.ultron.capture.data.ExportScope
import com.ultron.capture.data.ExportedFile
import com.ultron.capture.data.VaultSnapshot
import com.ultron.capture.data.db.CategoryEntity
import com.ultron.capture.data.db.TaskEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers

/** What the Home organise button is doing. The input is only cleared by the screen on [Done]. */
sealed interface CaptureStage {
    data object Idle : CaptureStage
    data object Organising : CaptureStage
    data class Done(val id: Long, val title: String, val category: String, val tags: List<String>, val duplicateOf: Long?, val needsReview: Boolean, val aiQueued: Boolean) : CaptureStage
    data class Failed(val message: String) : CaptureStage
}

data class UndoEvent(val text: String, val label: String = "Undo", val action: () -> Unit)

sealed interface ExportUi {
    data object Idle : ExportUi
    data object Working : ExportUi
    data class Ready(val file: ExportedFile) : ExportUi
    data class Saved(val file: ExportedFile, val bytes: Long) : ExportUi
    data class Failed(val message: String) : ExportUi
}

data class SearchUiState(val query: String = "", val hits: List<SearchHit> = emptyList(), val searching: Boolean = false)

data class GraphState(
    val nodes: List<GraphNode> = emptyList(),
    val edges: List<GraphEdge> = emptyList(),
    val positions: Map<Long, NodePosition> = emptyMap(),
    val truncated: Boolean = false,
    val ready: Boolean = false,
)

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class UltronViewModel(val container: AppContainer) : ViewModel() {
    private val repo = container.repository
    val snapshot: StateFlow<VaultSnapshot> = repo.snapshot
    val settings = container.settings.state
    val chat = repo.chat.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val usage = repo.usage.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val trash = repo.trash.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()
    fun toast(msg: String) { _messages.tryEmit(msg) }

    private fun launchSafe(block: suspend () -> Unit) = viewModelScope.launch {
        try { block() } catch (e: Exception) { toast(e.message ?: "Something went wrong") }
    }
    private fun <T> Result<T>.report(success: String? = null): Result<T> {
        onSuccess { if (success != null) toast(success) }
        onFailure { toast(it.message ?: "Operation failed") }
        return this
    }

    // ---------------------------------------------------------------- capture

    val capturing = MutableStateFlow(false)
    val captureStage = MutableStateFlow<CaptureStage>(CaptureStage.Idle)
    fun resetCapture() { captureStage.value = CaptureStage.Idle }

    /** Saves the original first, organises it on-device, and reports honestly what happened. */
    fun organise(text: String) = viewModelScope.launch {
        if (captureStage.value == CaptureStage.Organising) return@launch
        captureStage.value = CaptureStage.Organising
        val started = System.currentTimeMillis()
        val result = try { repo.capture(text, null) } catch (e: Exception) { CaptureResult.Rejected(e.message ?: "Could not save this capture. Your text is still in the box.") }
        // Let the progress animation be perceived, never hide a fast result for long.
        val spent = System.currentTimeMillis() - started
        if (spent < 600) kotlinx.coroutines.delay(600 - spent)
        captureStage.value = when (result) {
            is CaptureResult.Saved -> {
                val e = repo.snapshot.first { s -> s.byId.containsKey(result.id) }.byId.getValue(result.id)
                CaptureStage.Done(result.id, e.entry.title, e.categoryPath, e.tags, result.duplicateOf, e.entry.status == com.ultron.capture.data.db.EntryStatus.INBOX, result.queuedForAi)
            }
            is CaptureResult.Rejected -> CaptureStage.Failed(result.reason)
        }
    }

    val activity = repo.activity.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val _undo = MutableSharedFlow<UndoEvent>(extraBufferCapacity = 4)
    val undoEvents = _undo.asSharedFlow()

    fun archive(id: Long, archive: Boolean) = launchSafe {
        repo.archive(id, archive)
        if (archive) _undo.tryEmit(UndoEvent("Archived") { launchSafe { repo.archive(id, false) } }) else toast("Moved back to the library")
    }
    fun archiveMany(ids: Set<Long>, archive: Boolean) = launchSafe {
        val n = repo.archiveMany(ids, archive)
        _undo.tryEmit(UndoEvent(if (archive) "Archived $n" else "Unarchived $n") { launchSafe { repo.archiveMany(ids, !archive) } })
    }
    fun deleteWithUndo(id: Long) = launchSafe { repo.softDelete(id); _undo.tryEmit(UndoEvent("Moved to Recently deleted") { launchSafe { repo.restore(id) } }) }
    fun deleteMany(ids: Set<Long>) = launchSafe {
        val n = repo.softDeleteMany(ids)
        _undo.tryEmit(UndoEvent("Deleted $n ${if (n == 1) "entry" else "entries"}") { launchSafe { repo.restoreMany(ids) } })
    }
    fun restoreMany(ids: Set<Long>) = launchSafe { toast("Restored ${repo.restoreMany(ids)}") }
    fun moveMany(ids: Set<Long>, top: CategoryEntity, sub: CategoryEntity?) = launchSafe { toast("Moved ${repo.moveMany(ids, top.id, sub?.id)} to ${top.name}") }
    fun favoriteMany(ids: Set<Long>, v: Boolean) = launchSafe { repo.setFavoriteMany(ids, v); toast(if (v) "Added to favourites" else "Removed from favourites") }
    fun duplicate(id: Long, onDone: (Long) -> Unit = {}) = launchSafe { repo.duplicateEntry(id).report("Duplicated").onSuccess(onDone) }

    // ---- export centre
    /** Entries chosen for export on the Knowledge tab (scope "selected"). */
    val exportSelection = MutableStateFlow<Set<Long>>(emptySet())
    /** Tag picked on the Visuals tab to pre-filter the Knowledge tab. */
    val knowledgeTag = MutableStateFlow<String?>(null)
    val exportState = MutableStateFlow<ExportUi>(ExportUi.Idle)
    fun buildExport(scope: ExportScope, format: ExportFormat) = viewModelScope.launch {
        exportState.value = ExportUi.Working
        exportState.value = container.exporter.build(scope, format).fold({ ExportUi.Ready(it) }, { ExportUi.Failed(it.message ?: "Export failed") })
    }
    fun saveExport(file: ExportedFile, dest: Uri) = viewModelScope.launch {
        exportState.value = container.exporter.saveTo(file, dest).fold({ ExportUi.Saved(file, it) }, { ExportUi.Failed(it.message ?: "Could not save the file") })
    }
    fun exportShared(file: ExportedFile) = launchSafe { container.exporter.noteShared(file) }
    fun resetExport() { exportState.value = ExportUi.Idle }

    fun clearActivity() = launchSafe { repo.clearActivity(); toast("Activity log cleared") }
    fun setTheme(v: String) = container.settings.setTheme(v)
    fun setMotion(v: String) = container.settings.setMotion(v)
    fun setAccent(v: String) = container.settings.setAccent(v)

    fun capture(text: String, title: String?, onSaved: (Long) -> Unit = {}) = launchSafe {
        capturing.value = true
        try {
            when (val r = repo.capture(text, title)) {
                is CaptureResult.Saved -> {
                    val e = repo.snapshot.value.byId[r.id]
                    val where = e?.categoryPath ?: "vault"
                    toast(buildString {
                        append("Captured → $where")
                        if (r.duplicateOf != null) append(" · possible duplicate found")
                        if (r.queuedForAi) append(" · AI analysis queued")
                    })
                    onSaved(r.id)
                }
                is CaptureResult.Rejected -> toast(r.reason)
            }
        } finally { capturing.value = false }
    }

    // ---------------------------------------------------------------- entries

    fun approve(id: Long) = launchSafe { repo.approve(id) }
    fun approveAll() = launchSafe { toast("Approved ${repo.approveAll()} entries") }
    fun setFavorite(id: Long, v: Boolean) = launchSafe { repo.setFavorite(id, v) }
    fun delete(id: Long) = launchSafe { repo.softDelete(id); toast("Moved to trash") }
    fun restore(id: Long) = launchSafe { repo.restore(id); toast("Restored") }
    fun purge(id: Long) = launchSafe { repo.purge(id) }
    fun emptyTrash() = launchSafe { toast("Deleted ${repo.emptyTrash()} entries permanently") }
    fun markViewed(id: Long) = launchSafe { repo.markViewed(id) }
    fun move(id: Long, top: CategoryEntity, sub: CategoryEntity?) = launchSafe { repo.moveEntry(id, top.id, sub?.id); toast("Moved to ${top.name}${sub?.let { " › ${it.name}" } ?: ""}") }
    fun updateEntry(id: Long, title: String, summary: String, top: Long?, sub: Long?, tags: List<String>, done: () -> Unit) = launchSafe {
        repo.updateEntry(id, title, summary, top, sub, tags).report("Saved").onSuccess { done() }
    }
    fun merge(target: Long, sources: List<Long>) = launchSafe { repo.mergeEntries(target, sources).report("Merged ${sources.size} entr${if (sources.size == 1) "y" else "ies"}") }
    fun reprocess(id: Long) = launchSafe {
        if (!container.ai.isConfigured) { toast("Configure an AI provider in Settings first"); return@launchSafe }
        repo.markQueued(id); repo.requeueAi(id); toast("Queued for AI analysis")
    }
    fun addTask(entryId: Long, text: String, due: String?) = launchSafe { repo.addTask(entryId, text, due).report() }
    fun setTaskDone(t: TaskEntity, done: Boolean) = launchSafe { repo.setTaskDone(t, done) }
    fun deleteTask(id: Long) = launchSafe { repo.deleteTask(id) }
    fun link(a: Long, b: Long) = launchSafe { repo.addManualLink(a, b); toast("Linked") }
    fun unlink(a: Long, b: Long) = launchSafe { repo.removeLink(a, b) }
    fun observeEntry(id: Long) = repo.observeEntry(id)
    fun observeTasks(id: Long) = repo.observeTasks(id)
    fun observeLinks(id: Long) = repo.observeLinks(id)

    // ---------------------------------------------------------------- categories

    fun createCategory(name: String, parent: Long?) = launchSafe { repo.createCategory(name, parent).report("Created “${name.trim()}”") }
    fun renameCategory(id: Long, name: String) = launchSafe { repo.renameCategory(id, name).report("Renamed") }
    fun moveCategory(id: Long, parent: Long?) = launchSafe { repo.moveCategory(id, parent).report("Moved") }
    fun reorderCategory(id: Long, up: Boolean) = launchSafe { repo.reorderCategory(id, up) }
    fun mergeCategories(source: Long, target: Long) = launchSafe { repo.mergeCategories(source, target).report("Merged") }
    fun deleteCategory(id: Long) = launchSafe { repo.deleteCategory(id).report("Deleted — entries kept") }

    // ---------------------------------------------------------------- search

    val query = MutableStateFlow("")
    val filters = MutableStateFlow(SearchFilters())
    val sort = MutableStateFlow(SortMode.RELEVANCE)
    private val searching = MutableStateFlow(false)

    val search: StateFlow<SearchUiState> = combine(query.debounce(250).distinctUntilChanged(), filters, sort, snapshot) { q, f, s, snap -> Triple(q, f, s) to snap }
        .mapLatest { (params, _) ->
            val (q, f, s) = params
            searching.value = true
            val hits = runCatching { repo.search(q, f, s) }.getOrDefault(emptyList())
            searching.value = false
            SearchUiState(q, hits)
        }
        .combine(searching) { st, busy -> st.copy(searching = busy) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SearchUiState())

    // ---------------------------------------------------------------- assistant

    val asking = MutableStateFlow(false)
    fun ask(q: String) = launchSafe {
        if (q.isBlank() || asking.value) return@launchSafe
        asking.value = true
        try { repo.ask(q) } finally { asking.value = false }
    }
    fun clearChat() = launchSafe { repo.clearChat() }

    // ---------------------------------------------------------------- graph

    val graph: StateFlow<GraphState> = snapshot
        .map { snap -> snap.entries.map { it.id to it.categoryName } to snap.links.map { Triple(it.fromId, it.toId, it.kind) } }
        .distinctUntilChanged()
        .mapLatest { buildGraph(snapshot.value) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), GraphState())

    private fun buildGraph(snap: VaultSnapshot): GraphState {
        if (!snap.loaded) return GraphState()
        val maxNodes = 400
        val degree = snap.links.groupingBy { it.fromId }.eachCount()
        val chosen = snap.entries.sortedWith(compareByDescending<com.ultron.capture.data.EntryUi> { degree[it.id] ?: 0 }.thenByDescending { it.entry.createdAt }).take(maxNodes)
        val ids = chosen.map { it.id }.toSet()
        val nodes = chosen.map { GraphNode(it.id, it.entry.title, it.categoryName, degree[it.id] ?: 0) }
        val edges = snap.links.filter { it.fromId < it.toId && it.fromId in ids && it.toId in ids }
            .map { GraphEdge(it.fromId, it.toId, it.score, runCatching { LinkKind.valueOf(it.kind) }.getOrDefault(LinkKind.RELATED)) }
        val iterations = when { nodes.size > 250 -> 120; nodes.size > 120 -> 200; else -> 300 }
        return GraphState(nodes, edges, GraphLayout.layout(nodes, edges, iterations), snap.entries.size > maxNodes, true)
    }

    // ---------------------------------------------------------------- settings

    fun storedFor(type: ProviderType) = container.settings.storedFor(type)
    val testing = MutableStateFlow(false)
    val testResult = MutableStateFlow<String?>(null)
    val models = MutableStateFlow<List<String>>(emptyList())

    private fun formConfig(type: ProviderType, baseUrl: String, chat: String, embed: String, apiKey: String?): ProviderConfig {
        val existing = container.settings.providerConfig(container.settings.storedFor(type))
        return ProviderConfig(type, baseUrl.trim(), apiKey?.takeIf { it.isNotBlank() } ?: existing?.apiKey.orEmpty(), chat.trim(), embed.trim().ifBlank { null })
    }

    fun saveProvider(type: ProviderType, baseUrl: String, chat: String, embed: String, apiKey: String?) = launchSafe {
        if (type != ProviderType.NONE) {
            com.ultron.capture.core.ai.EndpointPolicy.validate(baseUrl)?.let { toast(it); return@launchSafe }
            if (chat.isBlank()) { toast("Enter a model name"); return@launchSafe }
        }
        container.settings.saveProvider(type, baseUrl, chat, embed, apiKey?.takeIf { it.isNotBlank() })
        toast(if (type == ProviderType.NONE) "Offline mode: captures are organised on-device" else "Saved ${type.displayName}")
    }

    fun clearKey(type: ProviderType) = launchSafe { container.settings.clearApiKey(type); toast("API key removed from this device") }

    fun testProvider(type: ProviderType, baseUrl: String, chat: String, embed: String, apiKey: String?) = launchSafe {
        testing.value = true; testResult.value = null
        try {
            val cfg = formConfig(type, baseUrl, chat, embed, apiKey)
            testResult.value = container.ai.test(cfg).fold({ "✓ $it" }, { "✗ ${it.message}" })
        } finally { testing.value = false }
    }

    fun fetchModels(type: ProviderType, baseUrl: String, chat: String, embed: String, apiKey: String?) = launchSafe {
        val cfg = formConfig(type, baseUrl, chat, embed, apiKey)
        models.value = runCatching { container.ai.listModels(cfg) }.getOrElse { toast("Could not list models: ${(it as? com.ultron.capture.core.ai.AiException)?.userMessage() ?: it.message}"); emptyList() }
        if (models.value.isEmpty()) toast("No models returned")
    }

    fun setAutoOrganize(v: Boolean) = container.settings.setAutoOrganize(v)
    fun setUseEmbeddings(v: Boolean) = container.settings.setUseEmbeddings(v)
    fun setAiSemanticSearch(v: Boolean) = container.settings.setAiSemanticSearch(v)
    fun setDailyDigest(v: Boolean) { container.settings.setDailyDigest(v); container.workScheduler.scheduleDigest(v) }
    fun queueAllForAi() = launchSafe {
        if (!container.ai.isConfigured) { toast("Configure an AI provider first"); return@launchSafe }
        toast("Queued ${repo.queueAllForAi()} entries for AI organisation")
    }

    // ---------------------------------------------------------------- data

    val busy = MutableStateFlow<String?>(null)
    fun export(uri: Uri, kind: String) = launchSafe {
        busy.value = "Exporting…"
        try { container.backup.exportTo(uri, kind); toast("Export complete") } finally { busy.value = null }
    }
    fun restore(uri: Uri) = launchSafe {
        busy.value = "Restoring…"
        try { container.backup.restoreFrom(uri).report().onSuccess { toast("Restored $it entries (previous vault saved as a safety backup)") } } finally { busy.value = null }
    }
    fun importFiles(uris: List<Uri>) = launchSafe {
        busy.value = "Importing ${uris.size} file(s)…"
        try {
            val r = container.backup.importTextFiles(uris)
            toast("Imported ${r.captured} capture(s) from ${r.files} file(s)" + if (r.skipped.isNotEmpty()) " · skipped: ${r.skipped.joinToString("; ").take(160)}" else "")
        } finally { busy.value = null }
    }

    fun stats() = repo.stats(snapshot.value)
    fun dailyReview() = repo.dailyReview(snapshot.value)
    fun dueTasks() = repo.dueTasks(snapshot.value)
}
