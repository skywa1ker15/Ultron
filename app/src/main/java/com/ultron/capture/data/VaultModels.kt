package com.ultron.capture.data

import com.ultron.capture.core.analysis.Analysis
import com.ultron.capture.core.search.SearchDoc
import com.ultron.capture.core.search.SearchEngine
import com.ultron.capture.core.search.Vectors
import com.ultron.capture.data.db.CategoryEntity
import com.ultron.capture.data.db.EntryEntity
import com.ultron.capture.data.db.LinkEntity
import com.ultron.capture.data.db.TaskEntity
import kotlinx.serialization.json.Json

data class EntryUi(
    val entry: EntryEntity,
    val category: CategoryEntity?,
    val subcategory: CategoryEntity?,
    val tags: List<String>,
    val inbound: Int,
    val openTasks: Int,
) {
    val id get() = entry.id
    val categoryName get() = category?.name ?: "Uncategorized"
    val categoryPath get() = listOfNotNull(category?.name ?: "Uncategorized", subcategory?.name).joinToString(" › ")
    val references get() = inbound + entry.citationCount
    val isArchived get() = entry.archivedAt != null

    fun toSearchDoc(maxBody: Int = Int.MAX_VALUE) = SearchDoc(
        id = entry.id,
        title = entry.title,
        body = if (entry.originalText.length > maxBody) entry.originalText.take(maxBody) else entry.originalText,
        summary = entry.summary,
        tags = tags,
        category = category?.name,
        subcategory = subcategory?.name,
        type = entry.primaryType,
        createdAt = entry.createdAt,
        updatedAt = entry.updatedAt,
        favorite = entry.favorite,
        refCount = references,
        projectName = entry.projectName,
        aiEmbedding = Vectors.fromBytes(entry.embedding),
        aiEmbeddingModel = entry.embeddingModel,
    )
}

class VaultSnapshot(
    rawEntries: List<EntryEntity>,
    val categories: List<CategoryEntity>,
    tagRows: Map<Long, List<String>>,
    val tasks: List<TaskEntity>,
    val links: List<LinkEntity>,
    inbound: Map<Long, Int>,
    val loaded: Boolean = true,
) {
    private val catById = categories.associateBy { it.id }
    private val openTaskCounts = tasks.filter { !it.done }.groupingBy { it.entryId }.eachCount()

    private val everything: List<EntryUi> = rawEntries.map { e ->
        EntryUi(e, e.categoryId?.let(catById::get), e.subcategoryId?.let(catById::get), tagRows[e.id].orEmpty(), inbound[e.id] ?: 0, openTaskCounts[e.id] ?: 0)
    }
    /** The live library: everything that is neither deleted nor archived. */
    val entries: List<EntryUi> = everything.filter { it.entry.archivedAt == null }
    /** Archived entries: kept, but hidden from search, statistics and the graph. */
    val archived: List<EntryUi> = everything.filter { it.entry.archivedAt != null }.sortedByDescending { it.entry.archivedAt }
    val byId: Map<Long, EntryUi> = everything.associateBy { it.id }
    val topCategories get() = categories.filter { it.parentId == null }
    fun childrenOf(id: Long) = categories.filter { it.parentId == id }
    fun category(id: Long?) = id?.let(catById::get)

    /** Built lazily (and on a background thread by callers) because it embeds every entry. */
    val searchEngine: SearchEngine by lazy { SearchEngine(entries.map { it.toSearchDoc(maxBody = 20_000) }) }

    companion object {
        val EMPTY = VaultSnapshot(emptyList(), emptyList(), emptyMap(), emptyList(), emptyList(), emptyMap(), loaded = false)
    }
}

data class VaultStats(
    val total: Int,
    val inbox: Int,
    val aiProcessed: Int,
    val aiFailed: Int,
    val aiPending: Int,
    val favorites: Int,
    val topCategories: Int,
    val subcategories: Int,
    val tags: Int,
    val connections: Int,
    val tasksOpen: Int,
    val tasksDone: Int,
    val tasksOverdue: Int,
    val addedThisWeek: Int,
    val byCategory: List<Pair<String, Int>>,
    val byType: List<Pair<String, Int>>,
    val topTags: List<Pair<String, Int>>,
    val mostReferenced: List<EntryUi>,
    val totalCharacters: Long,
) {
    fun toText(): String = buildString {
        appendLine("Entries: $total (inbox $inbox, AI-organised $aiProcessed), connections: $connections, tags: $tags")
        appendLine("Open tasks: $tasksOpen (overdue $tasksOverdue)")
        appendLine("Entries per category: " + byCategory.joinToString(", ") { "${it.first} ${it.second}" })
        appendLine("Knowledge types: " + byType.joinToString(", ") { "${it.first} ${it.second}" })
        append("Top tags: " + topTags.take(15).joinToString(", ") { "${it.first} (${it.second})" })
    }
}

object AnalysisCodec {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    fun encode(a: Analysis): String = json.encodeToString(Analysis.serializer(), a)
    fun decode(s: String?): Analysis? = s?.let { runCatching { json.decodeFromString(Analysis.serializer(), it) }.getOrNull() }
}

sealed interface CaptureResult {
    data class Saved(val id: Long, val duplicateOf: Long?, val queuedForAi: Boolean) : CaptureResult
    data class Rejected(val reason: String) : CaptureResult
}
