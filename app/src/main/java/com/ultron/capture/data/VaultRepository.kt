package com.ultron.capture.data

import androidx.room.withTransaction
import com.ultron.capture.core.ai.AiAnalyzer
import com.ultron.capture.core.ai.AiException
import com.ultron.capture.core.ai.AnalysisContext
import com.ultron.capture.core.ai.AssistantEngine
import com.ultron.capture.core.ai.ChatMessage
import com.ultron.capture.core.ai.ContextEntry
import com.ultron.capture.core.ai.Intent
import com.ultron.capture.core.ai.OfflineAssistant
import com.ultron.capture.core.ai.RelatedCandidate
import com.ultron.capture.core.ai.RetrievalPlanner
import com.ultron.capture.core.analysis.Analysis
import com.ultron.capture.core.analysis.AnalysisSource
import com.ultron.capture.core.analysis.LocalAnalyzer
import com.ultron.capture.core.graph.ConnectionEngine
import com.ultron.capture.core.graph.LinkKind
import com.ultron.capture.core.review.ReviewCandidate
import com.ultron.capture.core.review.Resurfacer
import com.ultron.capture.core.search.SearchFilters
import com.ultron.capture.core.search.SearchHit
import com.ultron.capture.core.search.SortMode
import com.ultron.capture.core.search.Vectors
import com.ultron.capture.core.taxonomy.CategoryRef
import com.ultron.capture.core.taxonomy.DefaultTaxonomy
import com.ultron.capture.core.text.TextNormalizer
import com.ultron.capture.data.db.ActivityEntity
import com.ultron.capture.data.db.AiState
import com.ultron.capture.data.db.CategoryEntity
import com.ultron.capture.data.db.ChatMessageEntity
import com.ultron.capture.data.db.EntryEntity
import com.ultron.capture.data.db.EntryStatus
import com.ultron.capture.data.db.EntryTagCrossRef
import com.ultron.capture.data.db.LinkEntity
import com.ultron.capture.data.db.TagEntity
import com.ultron.capture.data.db.TaskEntity
import com.ultron.capture.data.db.UltronDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.ZoneId

interface WorkScheduler {
    fun enqueueProcessing(entryId: Long)
    fun scheduleDigest(enabled: Boolean)
}

class VaultRepository(
    private val db: UltronDatabase,
    private val settings: SettingsStore,
    private val ai: AiService,
    private val scheduler: WorkScheduler,
    scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val local = LocalAnalyzer()
    private val connections = ConnectionEngine()
    private val writeLock = Mutex()
    private val zone: ZoneId = ZoneId.systemDefault()

    companion object {
        /** Local results below this confidence wait in the review inbox instead of being filed silently. */
        const val REVIEW_CONFIDENCE = 0.4f
        const val MAX_CAPTURE_CHARS = 1_000_000
        const val TRASH_RETENTION_DAYS = 30L
        private const val DAY = 86_400_000L
    }

    val snapshot: StateFlow<VaultSnapshot> = combine(
        db.entries().observeActive(),
        db.categories().observeAll(),
        db.tags().observeEntryTags(),
        db.tasks().observeAll(),
        db.links().observeAll(),
    ) { entries, cats, tagRows, tasks, links ->
        val tagMap = tagRows.groupBy({ it.entryId }, { it.name }).mapValues { it.value.sorted() }
        val activeIds = entries.map { it.id }.toHashSet()
        val inbound = links.filter { it.fromId in activeIds }.groupingBy { it.toId }.eachCount()
        VaultSnapshot(entries, cats, tagMap, tasks.filter { it.entryId in activeIds }, links.filter { it.fromId in activeIds && it.toId in activeIds }, inbound)
    }.stateIn(scope, SharingStarted.Eagerly, VaultSnapshot.EMPTY)

    val trash: Flow<List<EntryEntity>> = db.entries().observeTrash()
    val chat = db.chat().observe()
    val usage = db.usage().observeRecent()
    val activity = db.activity().observeRecent()

    /** Appends to the Activity tab. Never throws: logging must not break the operation it describes. */
    private suspend fun log(kind: String, entryId: Long?, title: String, detail: String = "") {
        runCatching { db.activity().insert(ActivityEntity(at = clock(), kind = kind, entryId = entryId, title = title.take(120), detail = detail.take(300))); if (Math.random() < 0.05) db.activity().prune(1000) }
    }

    fun observeEntry(id: Long) = db.entries().observe(id)
    fun observeTasks(id: Long) = db.tasks().observeFor(id)
    fun observeLinks(id: Long) = db.links().observeFrom(id)

    private fun today(): LocalDate = java.time.Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()

    // ------------------------------------------------------------------ setup

    suspend fun ensureSeeded() = writeLock.withLock {
        if (settings.seeded && db.categories().count() > 0) return@withLock
        db.withTransaction {
            if (db.categories().count() == 0) {
                DefaultTaxonomy.categories.forEachIndexed { i, spec ->
                    val id = db.categories().insert(CategoryEntity(name = spec.name, sortOrder = i, isSystem = true, createdAt = clock()))
                    spec.subcategories.forEachIndexed { j, sub ->
                        db.categories().insert(CategoryEntity(name = sub.name, parentId = id, sortOrder = j, isSystem = true, createdAt = clock()))
                    }
                }
            }
        }
        settings.seeded = true
    }

    /** Re-enqueues entries whose processing was interrupted and purges expired trash. */
    suspend fun maintenance() {
        if (ai.isConfigured) db.entries().idsQueued().forEach(scheduler::enqueueProcessing)
        db.entries().purgeTrashBefore(clock() - TRASH_RETENTION_DAYS * DAY)
        db.usage().prune(clock() - 90 * DAY)
    }

    // ------------------------------------------------------------------ capture

    suspend fun capture(text: String, manualTitle: String? = null, captureSource: String = "APP"): CaptureResult = withContext(Dispatchers.Default) {
        val clean = text.replace("\u0000", "").trim()
        if (clean.isEmpty()) return@withContext CaptureResult.Rejected("Nothing to capture")
        if (clean.length > MAX_CAPTURE_CHARS) return@withContext CaptureResult.Rejected("Capture is too large (max ${MAX_CAPTURE_CHARS / 1000}k characters). Split it or use bulk import.")
        ensureSeeded()
        val title = manualTitle?.trim()?.take(200)?.takeIf { it.isNotEmpty() }
        val cats = categoryRefs()
        val analysis = local.analyze(clean, today(), cats, title)
        val now = clock()
        val queue = ai.isConfigured
        val id = writeLock.withLock {
            db.withTransaction {
                // The original is written first and is never altered by later processing.
                val id = db.entries().insert(
                    EntryEntity(
                        title = analysis.title, titleManual = title != null, originalText = clean,
                        status = if (settings.state.value.autoOrganize && analysis.confidence >= REVIEW_CONFIDENCE) EntryStatus.ORGANIZED else EntryStatus.INBOX,
                        aiState = if (queue) AiState.QUEUED else AiState.NONE,
                        createdAt = now, updatedAt = now, contentHash = TextNormalizer.contentHash(clean), captureSource = captureSource,
                    ),
                )
                applyAnalysisLocked(db.entries().get(id)!!, analysis, preserveManual = false)
                id
            }
        }
        val dup = refreshConnections(id, emptyList())
        if (dup != null) updateEntryFields(id, touch = false) { it.copy(status = EntryStatus.INBOX) } // duplicates always need a human decision
        log("CAPTURED", id, analysis.title, "${clean.length} characters via ${captureSource.lowercase()}")
        log("ORGANISED", id, analysis.title, "On device: ${analysis.category}" + (if (analysis.tags.isNotEmpty()) " · ${analysis.tags.size} tags" else "") + (if (dup != null) " · possible duplicate" else ""))
        if (queue) scheduler.enqueueProcessing(id)
        CaptureResult.Saved(id, dup, queue)
    }

    // ------------------------------------------------------------------ AI processing

    sealed interface AiOutcome {
        data object Success : AiOutcome
        data class Skipped(val reason: String) : AiOutcome
        data class Failed(val error: AiException, val willRetry: Boolean) : AiOutcome
    }

    /**
     * Runs AI organisation for one entry. On any failure the existing (offline) organisation
     * and the original text are kept untouched.
     */
    suspend fun processWithAi(entryId: Long, attempt: Int = 0, maxAttempts: Int = 3): AiOutcome = withContext(Dispatchers.Default) {
        val entry = db.entries().get(entryId) ?: return@withContext AiOutcome.Skipped("Entry no longer exists")
        if (entry.deletedAt != null) return@withContext AiOutcome.Skipped("Entry is in the trash")
        val provider = try { ai.provider() } catch (e: AiException) {
            db.entries().setAiState(entryId, AiState.FAILED, e.userMessage())
            return@withContext AiOutcome.Failed(e, false)
        } ?: run {
            db.entries().setAiState(entryId, AiState.NONE, null)
            return@withContext AiOutcome.Skipped("No AI provider configured")
        }
        db.entries().setAiState(entryId, AiState.PROCESSING, null)
        try {
            val candidates = relatedCandidates(entry)
            val ctx = AnalysisContext(today(), categoryRefs(), candidates, manualTitle = entry.title.takeIf { entry.titleManual })
            val analysis = ai.tracked("ANALYZE", entryId, provider) {
                val a = AiAnalyzer(provider, local).analyze(entry.originalText, ctx)
                a to (0 to 0)
            }
            var embedding: FloatArray? = null
            if (provider.supportsEmbeddings && settings.state.value.useEmbeddings) {
                embedding = runCatching {
                    ai.tracked("EMBED", entryId, provider) {
                        provider.embed(listOf(embeddingText(entry.title, analysis.summary, entry.originalText))).first() to (0 to 0)
                    }
                }.getOrNull()
            }
            writeLock.withLock {
                db.withTransaction {
                    val fresh = db.entries().get(entryId) ?: return@withTransaction
                    val applied = applyAnalysisLocked(fresh, analysis, preserveManual = true)
                    db.entries().update(
                        applied.copy(
                            aiState = AiState.DONE, aiError = null, aiAttempts = fresh.aiAttempts + 1,
                            embedding = embedding?.let(Vectors::toBytes) ?: fresh.embedding,
                            embeddingModel = if (embedding != null) provider.config.embeddingModel else fresh.embeddingModel,
                        ),
                    )
                }
            }
            refreshConnections(entryId, analysis.relations.map { it.entryId to it.reason })
            log("AI_ORGANISED", entryId, analysis.title, "${provider.config.type.name.lowercase()} · ${analysis.category}")
            AiOutcome.Success
        } catch (e: AiException) {
            val retry = e.retryable && attempt + 1 < maxAttempts
            db.entries().get(entryId)?.let {
                db.entries().update(it.copy(aiState = if (retry) AiState.QUEUED else AiState.FAILED, aiError = e.userMessage(), aiAttempts = it.aiAttempts + 1))
            }
            if (!retry) log("AI_FAILED", entryId, entry.title, e.userMessage())
            AiOutcome.Failed(e, retry)
        } catch (e: Exception) {
            val wrapped = AiException(AiException.Kind.BAD_RESPONSE, e.message ?: e.javaClass.simpleName)
            db.entries().setAiState(entryId, AiState.FAILED, wrapped.userMessage())
            AiOutcome.Failed(wrapped, false)
        }
    }

    private fun embeddingText(title: String, summary: String, text: String) = "$title\n$summary\n${text.take(6000)}"

    private suspend fun relatedCandidates(entry: EntryEntity): List<RelatedCandidate> {
        val snap = snapshot.value
        val hits = runCatching { snap.searchEngine.search("${entry.title} ${entry.originalText.take(400)}", limit = 13) }.getOrDefault(emptyList())
        return hits.filter { it.doc.id != entry.id }.take(12).map {
            RelatedCandidate(it.doc.id, it.doc.title, it.doc.summary, it.doc.tags, it.doc.category)
        }
    }

    fun requeueAi(entryId: Long) {
        if (!ai.isConfigured) return
        scheduler.enqueueProcessing(entryId)
    }

    suspend fun queueAllForAi(): Int {
        if (!ai.isConfigured) return 0
        val ids = db.entries().idsNeedingAi()
        ids.forEach { db.entries().setAiState(it, AiState.QUEUED, null); scheduler.enqueueProcessing(it) }
        return ids.size
    }

    suspend fun markQueued(entryId: Long) = db.entries().setAiState(entryId, AiState.QUEUED, null)

    // ------------------------------------------------------------------ analysis application

    private suspend fun categoryRefs(): List<CategoryRef> {
        val all = db.categories().all()
        val byId = all.associateBy { it.id }
        return all.map { CategoryRef(it.name, it.parentId?.let { p -> byId[p]?.name }) }
    }

    /** Must be called inside writeLock + transaction. */
    private suspend fun applyAnalysisLocked(entry: EntryEntity, a: Analysis, preserveManual: Boolean): EntryEntity {
        val manual = preserveManual && entry.source == AnalysisSource.MANUAL.name
        var updated = entry
        if (!manual) {
            val (top, sub) = resolveCategory(a.category, a.subcategory)
            updated = updated.copy(
                title = if (entry.titleManual) entry.title else a.title,
                summary = a.summary,
                keyPoints = a.keyPoints,
                categoryId = top.id,
                subcategoryId = sub?.id,
                primaryType = a.primaryType.name,
                types = a.types.map { it.name },
                importance = a.importance,
                projectName = a.projectName,
                source = a.source.name,
                provider = a.provider,
                model = a.model,
                tagsText = a.tags.joinToString(" "),
                organizedContent = a.organizedContent.ifBlank { entry.organizedContent },
                urls = a.urls,
            )
            setTagsLocked(entry.id, a.tags)
        }
        updated = updated.copy(analysisJson = AnalysisCodec.encode(a), updatedAt = clock())
        db.entries().update(updated)
        db.tasks().clearAutoOpen(entry.id)
        val existing = db.tasks().tasksFor(entry.id).map { it.text.lowercase() }.toSet()
        val newTasks = a.tasks.filter { it.text.lowercase() !in existing }
            .map { TaskEntity(entryId = entry.id, text = it.text, dueDate = it.dueDate, auto = true, createdAt = clock()) }
        if (newTasks.isNotEmpty()) db.tasks().insertAll(newTasks)
        return updated
    }

    private suspend fun resolveCategory(name: String, subName: String?): Pair<CategoryEntity, CategoryEntity?> {
        val cats = db.categories()
        val top = cats.findTop(name) ?: cats.findTop(DefaultTaxonomy.UNCATEGORIZED)
            ?: cats.get(cats.insert(CategoryEntity(name = DefaultTaxonomy.UNCATEGORIZED, sortOrder = 99, isSystem = true, createdAt = clock())))!!
        val sub = subName?.trim()?.takeIf { it.isNotEmpty() && top.name != DefaultTaxonomy.UNCATEGORIZED }?.let { s ->
            cats.findChild(top.id, s) ?: cats.get(cats.insert(CategoryEntity(name = s.take(40), parentId = top.id, sortOrder = cats.maxSort(top.id) + 1, createdAt = clock())))
        }
        return top to sub
    }

    private suspend fun setTagsLocked(entryId: Long, tags: List<String>) {
        db.tags().clearFor(entryId)
        tags.map { it.trim().trimStart('#').trim().lowercase() }.filter { it.isNotEmpty() }.distinct().forEach { name ->
            val id = db.tags().find(name)?.id ?: db.tags().insert(TagEntity(name = name)).let { if (it > 0) it else db.tags().find(name)!!.id }
            db.tags().link(EntryTagCrossRef(entryId, id))
        }
        db.tags().deleteOrphans()
    }

    /** Recomputes automatic links for an entry. Returns the id of a likely duplicate, if any. */
    suspend fun refreshConnections(entryId: Long, aiRelations: List<Pair<Long, String>>): Long? = withContext(Dispatchers.Default) {
        val entries = db.entries().active()
        val target = entries.firstOrNull { it.id == entryId } ?: return@withContext null
        val tagMap = db.tags().allEntryTags().groupBy({ it.entryId }, { it.name })
        val catById = db.categories().all().associateBy { it.id }
        fun doc(e: EntryEntity) = EntryUi(e, e.categoryId?.let(catById::get), e.subcategoryId?.let(catById::get), tagMap[e.id].orEmpty(), 0, 0).toSearchDoc(maxBody = 4000)
        val targetDoc = doc(target)
        val found = connections.findConnections(targetDoc, entries.filter { it.id != entryId }.map(::doc))
        val activeIds = entries.map { it.id }.toSet()
        val now = clock()
        val links = mutableListOf<LinkEntity>()
        found.forEach { c ->
            links += LinkEntity(fromId = entryId, toId = c.targetId, score = c.score, kind = c.kind.name, reason = c.reason, createdAt = now)
            links += LinkEntity(fromId = c.targetId, toId = entryId, score = c.score, kind = c.kind.name, reason = c.reason, createdAt = now)
        }
        aiRelations.filter { (id, _) -> id in activeIds && id != entryId && found.none { it.targetId == id } }.forEach { (id, reason) ->
            links += LinkEntity(fromId = entryId, toId = id, score = 0.6, kind = LinkKind.AI_SUGGESTED.name, reason = reason, createdAt = now)
            links += LinkEntity(fromId = id, toId = entryId, score = 0.6, kind = LinkKind.AI_SUGGESTED.name, reason = reason, createdAt = now)
        }
        val duplicate = found.filter { it.kind == LinkKind.DUPLICATE }.mapNotNull { c -> entries.firstOrNull { it.id == c.targetId } }
            .filter { it.createdAt <= target.createdAt }.minByOrNull { it.createdAt }?.id
        writeLock.withLock {
            db.withTransaction {
                db.links().clearAuto(entryId)
                if (links.isNotEmpty()) db.links().upsertAll(links)
                db.entries().get(entryId)?.let { if (it.duplicateOfId != duplicate) db.entries().update(it.copy(duplicateOfId = duplicate)) }
            }
        }
        duplicate
    }

    // ------------------------------------------------------------------ entry operations

    suspend fun approve(id: Long) = updateEntryFields(id) { it.copy(status = EntryStatus.ORGANIZED) }

    suspend fun approveAll(): Int = writeLock.withLock {
        val inbox = db.entries().active().filter { it.status == EntryStatus.INBOX }
        db.withTransaction { inbox.forEach { db.entries().update(it.copy(status = EntryStatus.ORGANIZED, updatedAt = clock())) } }
        inbox.size
    }

    suspend fun updateEntry(id: Long, title: String, summary: String, categoryId: Long?, subcategoryId: Long?, tags: List<String>): Result<Unit> = runCatching {
        val t = title.trim()
        require(t.isNotEmpty()) { "Title cannot be empty" }
        require(t.length <= 200) { "Title is too long" }
        writeLock.withLock {
            db.withTransaction {
                val e = db.entries().get(id) ?: error("Entry not found")
                val top = categoryId?.let { db.categories().get(it) }
                val sub = subcategoryId?.let { db.categories().get(it) }?.takeIf { it.parentId == top?.id }
                val cleanTags = tags.map { it.trim().lowercase().trimStart('#') }.filter { it.isNotEmpty() && it.length <= 30 }.distinct().take(20)
                db.entries().update(
                    e.copy(
                        title = t, titleManual = t != e.title || e.titleManual, summary = summary.trim().take(4000),
                        categoryId = top?.id, subcategoryId = sub?.id, tagsText = cleanTags.joinToString(" "),
                        source = AnalysisSource.MANUAL.name, status = EntryStatus.ORGANIZED, updatedAt = clock(),
                    ),
                )
                setTagsLocked(id, cleanTags)
            }
        }
        log("EDITED", id, t, "Title, summary, category or tags changed")
    }

    suspend fun moveEntry(id: Long, categoryId: Long, subcategoryId: Long?) {
        updateEntryFields(id) { it.copy(categoryId = categoryId, subcategoryId = subcategoryId, source = AnalysisSource.MANUAL.name, status = EntryStatus.ORGANIZED) }
        titleOf(id)?.let { log("MOVED", id, it, "Moved to ${db.categories().get(categoryId)?.name ?: "category"}") }
    }

    suspend fun setFavorite(id: Long, favorite: Boolean) = updateEntryFields(id, touch = false) { it.copy(favorite = favorite) }

    suspend fun softDelete(id: Long) { titleOf(id)?.let { log("DELETED", id, it, "Moved to Recently deleted") }; updateEntryFields(id) { it.copy(deletedAt = clock()) } }
    suspend fun restore(id: Long) { updateEntryFields(id) { it.copy(deletedAt = null, mergedIntoId = null) }; titleOf(id)?.let { log("RESTORED", id, it) } }

    private suspend fun titleOf(id: Long) = db.entries().get(id)?.title

    // ---- bulk operations (one transaction each; return how many entries changed) ----

    suspend fun softDeleteMany(ids: Collection<Long>): Int = bulk(ids) { it.copy(deletedAt = clock()) }.also { n -> if (n > 0) log("DELETED", null, "$n entries", "Moved to Recently deleted") }
    suspend fun restoreMany(ids: Collection<Long>): Int = bulk(ids) { it.copy(deletedAt = null, mergedIntoId = null) }.also { n -> if (n > 0) log("RESTORED", null, "$n entries") }
    suspend fun archiveMany(ids: Collection<Long>, archive: Boolean): Int =
        bulk(ids) { it.copy(archivedAt = if (archive) clock() else null) }.also { n -> if (n > 0) log(if (archive) "ARCHIVED" else "UNARCHIVED", null, "$n entries") }
    suspend fun moveMany(ids: Collection<Long>, categoryId: Long, subcategoryId: Long?): Int =
        bulk(ids) { it.copy(categoryId = categoryId, subcategoryId = subcategoryId, source = AnalysisSource.MANUAL.name, status = EntryStatus.ORGANIZED) }
            .also { n -> if (n > 0) log("MOVED", null, "$n entries", "Moved to ${db.categories().get(categoryId)?.name ?: "category"}") }
    suspend fun setFavoriteMany(ids: Collection<Long>, favorite: Boolean): Int = bulk(ids, touch = false) { it.copy(favorite = favorite) }

    private suspend fun bulk(ids: Collection<Long>, touch: Boolean = true, f: (EntryEntity) -> EntryEntity): Int = writeLock.withLock {
        if (ids.isEmpty()) return@withLock 0
        db.withTransaction {
            var n = 0
            ids.distinct().chunked(500).forEach { chunk ->
                db.entries().byIds(chunk).forEach { e -> val x = f(e); db.entries().update(if (touch) x.copy(updatedAt = clock()) else x); n++ }
            }
            n
        }
    }

    suspend fun archive(id: Long, archive: Boolean) {
        titleOf(id)?.let { log(if (archive) "ARCHIVED" else "UNARCHIVED", id, it) }
        updateEntryFields(id) { it.copy(archivedAt = if (archive) clock() else null) }
    }

    /** Creates an independent copy (same text, organisation and tags) without any links or AI state. */
    suspend fun duplicateEntry(id: Long): Result<Long> = runCatching {
        val newId = writeLock.withLock {
            db.withTransaction {
                val e = db.entries().get(id) ?: error("Entry not found")
                val now = clock()
                val copyId = db.entries().insert(e.copy(id = 0, title = ("Copy of " + e.title).take(200), titleManual = true, favorite = false, deletedAt = null, archivedAt = null,
                    createdAt = now, updatedAt = now, lastViewedAt = null, viewCount = 0, citationCount = 0, aiState = AiState.NONE, aiError = null, aiAttempts = 0,
                    mergedIntoId = null, duplicateOfId = null, captureSource = "DUPLICATE"))
                val tags = db.tags().tagNamesFor(id)
                setTagsLocked(copyId, tags)
                copyId
            }
        }
        refreshConnections(newId, emptyList())
        log("DUPLICATED", newId, titleOf(newId).orEmpty(), "Copied from entry #$id")
        newId
    }

    suspend fun logExport(detail: String, count: Int) = log("EXPORTED", null, "$count ${if (count == 1) "entry" else "entries"}", detail)
    suspend fun logBackup(kind: String, detail: String) = log("BACKUP", null, kind, detail)
    suspend fun clearActivity() = db.activity().clear()
    suspend fun purge(id: Long) = writeLock.withLock { db.entries().delete(id); db.tags().deleteOrphans() }
    suspend fun emptyTrash() = writeLock.withLock { db.entries().emptyTrash().also { db.tags().deleteOrphans() } }

    suspend fun markViewed(id: Long) = db.entries().markViewed(id, clock())

    private suspend fun updateEntryFields(id: Long, touch: Boolean = true, f: (EntryEntity) -> EntryEntity) = writeLock.withLock {
        val e = db.entries().get(id) ?: return@withLock
        val n = f(e)
        db.entries().update(if (touch) n.copy(updatedAt = clock()) else n)
    }

    /**
     * Merges [sourceIds] into [targetId]. Source originals are appended (never lost), tags, tasks
     * and manual links move to the target, and sources go to the trash (restorable).
     */
    suspend fun mergeEntries(targetId: Long, sourceIds: List<Long>): Result<Unit> = runCatching {
        val ids = sourceIds.filter { it != targetId }.distinct()
        require(ids.isNotEmpty()) { "Choose at least one entry to merge" }
        writeLock.withLock {
            db.withTransaction {
                val target = db.entries().get(targetId) ?: error("Target not found")
                val sources = db.entries().getMany(ids).filter { it.deletedAt == null }
                var text = target.originalText
                val tags = db.tags().tagsFor(targetId).toMutableSet()
                sources.forEach { s ->
                    text += "\n\n——— merged from “${s.title}” (captured ${java.time.Instant.ofEpochMilli(s.createdAt).atZone(zone).toLocalDate()}) ———\n\n${s.originalText}"
                    tags += db.tags().tagsFor(s.id)
                    db.tasks().reassign(s.id, targetId)
                    db.links().clearAll(s.id)
                    db.entries().update(s.copy(deletedAt = clock(), mergedIntoId = targetId, updatedAt = clock()))
                }
                require(text.length <= MAX_CAPTURE_CHARS) { "Merged entry would be too large" }
                db.entries().update(
                    target.copy(
                        originalText = text, contentHash = TextNormalizer.contentHash(text), tagsText = tags.joinToString(" "),
                        favorite = target.favorite || sources.any { it.favorite }, importance = maxOf(target.importance, sources.maxOfOrNull { it.importance } ?: 0),
                        duplicateOfId = null, updatedAt = clock(),
                        aiState = if (ai.isConfigured) AiState.QUEUED else target.aiState,
                    ),
                )
                setTagsLocked(targetId, tags.toList())
            }
        }
        refreshConnections(targetId, emptyList())
        if (ai.isConfigured) scheduler.enqueueProcessing(targetId)
    }

    suspend fun addTask(entryId: Long, text: String, dueDate: String?): Result<Unit> = runCatching {
        val t = text.trim()
        require(t.isNotEmpty() && t.length <= 300) { "Task must be 1–300 characters" }
        dueDate?.let { LocalDate.parse(it) }
        db.tasks().insert(TaskEntity(entryId = entryId, text = t, dueDate = dueDate, auto = false, createdAt = clock()))
    }

    suspend fun setTaskDone(task: TaskEntity, done: Boolean) =
        db.tasks().update(task.copy(done = done, completedAt = if (done) clock() else null, auto = false))

    suspend fun deleteTask(id: Long) = db.tasks().delete(id)

    suspend fun addManualLink(a: Long, b: Long, reason: String = "Linked manually") {
        if (a == b) return
        val now = clock()
        db.links().upsertAll(listOf(
            LinkEntity(fromId = a, toId = b, score = 1.0, kind = LinkKind.MANUAL.name, reason = reason, createdAt = now),
            LinkEntity(fromId = b, toId = a, score = 1.0, kind = LinkKind.MANUAL.name, reason = reason, createdAt = now),
        ))
    }

    suspend fun removeLink(a: Long, b: Long) = db.links().deletePair(a, b)

    // ------------------------------------------------------------------ categories

    private fun validName(name: String): String {
        val n = name.trim().replace(Regex("\\s+"), " ")
        require(n.isNotEmpty()) { "Name cannot be empty" }
        require(n.length <= 40) { "Name must be 40 characters or fewer" }
        return n
    }

    suspend fun createCategory(name: String, parentId: Long?): Result<Long> = runCatching {
        val n = validName(name)
        writeLock.withLock {
            val parent = parentId?.let { db.categories().get(it) ?: error("Parent not found") }
            require(parent?.parentId == null) { "Subcategories cannot contain further subcategories" }
            val exists = if (parentId == null) db.categories().findTop(n) else db.categories().findChild(parentId, n)
            require(exists == null) { "“$n” already exists here" }
            db.categories().insert(CategoryEntity(name = n, parentId = parentId, sortOrder = db.categories().maxSort(parentId) + 1, createdAt = clock()))
        }
    }

    suspend fun renameCategory(id: Long, name: String): Result<Unit> = runCatching {
        val n = validName(name)
        writeLock.withLock {
            val c = db.categories().get(id) ?: error("Category not found")
            require(c.name != DefaultTaxonomy.UNCATEGORIZED || c.parentId != null) { "Uncategorized cannot be renamed" }
            val clash = if (c.parentId == null) db.categories().findTop(n) else db.categories().findChild(c.parentId, n)
            require(clash == null || clash.id == id) { "“$n” already exists here — use Merge instead" }
            db.categories().update(c.copy(name = n))
        }
    }

    /** Moves a category: to top level (newParentId = null) or under another top-level category. */
    suspend fun moveCategory(id: Long, newParentId: Long?): Result<Unit> = runCatching {
        writeLock.withLock {
            db.withTransaction {
                val c = db.categories().get(id) ?: error("Category not found")
                require(c.name != DefaultTaxonomy.UNCATEGORIZED || c.parentId != null) { "Uncategorized cannot be moved" }
                if (newParentId != null) {
                    val p = db.categories().get(newParentId) ?: error("Destination not found")
                    require(p.parentId == null && p.id != id) { "Destination must be a top-level category" }
                    require(db.categories().children(id).isEmpty()) { "Move or merge its subcategories first" }
                    require(db.categories().findChild(newParentId, c.name) == null) { "A subcategory with that name already exists there — use Merge" }
                    db.categories().update(c.copy(parentId = newParentId, sortOrder = db.categories().maxSort(newParentId) + 1))
                    if (c.parentId == null) db.entries().demoteTop(id, newParentId, id) // former top-level becomes a subcategory
                    else db.entries().moveSubcategoryTo(id, newParentId, id) // subcategory changes parent
                } else {
                    if (c.parentId == null) return@withTransaction
                    require(db.categories().findTop(c.name) == null) { "A top-level category with that name exists — use Merge" }
                    db.categories().update(c.copy(parentId = null, sortOrder = db.categories().maxSort(null) + 1))
                    db.entries().moveSubcategoryTo(id, id, null)
                }
            }
        }
    }

    suspend fun reorderCategory(id: Long, up: Boolean) = writeLock.withLock {
        val c = db.categories().get(id) ?: return@withLock
        val siblings = db.categories().all().filter { it.parentId == c.parentId }.sortedWith(compareBy({ it.sortOrder }, { it.name.lowercase() }))
        val i = siblings.indexOfFirst { it.id == id }
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in siblings.indices) return@withLock
        val reordered = siblings.toMutableList().apply { add(j, removeAt(i)) }
        db.withTransaction { reordered.forEachIndexed { idx, s -> if (s.sortOrder != idx) db.categories().update(s.copy(sortOrder = idx)) } }
    }

    /** Merges [sourceId] into [targetId] (same level). Entries and subcategories move; source is removed. */
    suspend fun mergeCategories(sourceId: Long, targetId: Long): Result<Unit> = runCatching {
        require(sourceId != targetId) { "Choose a different category" }
        writeLock.withLock {
            db.withTransaction {
                val s = db.categories().get(sourceId) ?: error("Category not found")
                val t = db.categories().get(targetId) ?: error("Target not found")
                require((s.parentId == null) == (t.parentId == null)) { "Merge categories at the same level" }
                require(!(s.parentId == null && s.name == DefaultTaxonomy.UNCATEGORIZED)) { "Uncategorized cannot be merged away" }
                if (s.parentId == null) {
                    db.categories().children(sourceId).forEach { child ->
                        val clash = db.categories().findChild(targetId, child.name)
                        if (clash != null) {
                            db.entries().moveSubcategory(child.id, clash.id)
                            db.categories().delete(child.id)
                        } else db.categories().update(child.copy(parentId = targetId))
                    }
                    db.entries().moveCategory(sourceId, targetId)
                } else {
                    db.entries().moveSubcategoryTo(sourceId, t.parentId, targetId)
                }
                db.categories().delete(sourceId)
            }
        }
    }

    /** Deletes a category. Its entries move to Uncategorized (or to the parent for a subcategory); no entry is deleted. */
    suspend fun deleteCategory(id: Long): Result<Unit> = runCatching {
        writeLock.withLock {
            db.withTransaction {
                val c = db.categories().get(id) ?: error("Category not found")
                if (c.parentId == null) {
                    require(c.name != DefaultTaxonomy.UNCATEGORIZED) { "Uncategorized cannot be deleted" }
                    val unc = db.categories().findTop(DefaultTaxonomy.UNCATEGORIZED)
                        ?: db.categories().get(db.categories().insert(CategoryEntity(name = DefaultTaxonomy.UNCATEGORIZED, isSystem = true, sortOrder = 99, createdAt = clock())))!!
                    db.categories().children(id).forEach { ch -> db.entries().moveSubcategory(ch.id, null); db.categories().delete(ch.id) }
                    db.entries().moveCategory(id, unc.id)
                } else {
                    db.entries().moveSubcategory(id, null)
                }
                db.categories().delete(id)
            }
        }
    }

    // ------------------------------------------------------------------ search

    private val queryEmbeddingCache = object : LinkedHashMap<String, FloatArray>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?) = size > 30
    }

    suspend fun search(query: String, filters: SearchFilters = SearchFilters(), sort: SortMode = SortMode.RELEVANCE, limit: Int = 100): List<SearchHit> = withContext(Dispatchers.Default) {
        val snap = snapshot.value
        val engine = snap.searchEngine
        val q = query.trim().take(500)
        val qVec = if (q.isNotEmpty()) queryEmbedding(q, snap) else null
        val hits = engine.search(q, filters, sort, qVec, limit).toMutableList()
        // FTS prefix matching complements the in-memory engine for partial words ("pyth" -> python).
        if (q.length >= 3 && hits.size < limit) {
            val ftsQuery = q.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 2 }.joinToString(" ") { "$it*" }
            if (ftsQuery.isNotBlank()) {
                val extra = runCatching { db.entries().ftsSearch(ftsQuery, limit) }.getOrDefault(emptyList())
                val have = hits.map { it.doc.id }.toHashSet()
                val prefixHits = engine.search("", filters, sort, null, Int.MAX_VALUE).filter { it.doc.id in extra && it.doc.id !in have }
                    .map { it.copy(score = 0.05) }
                hits += prefixHits
            }
        }
        hits.take(limit)
    }

    private suspend fun queryEmbedding(q: String, snap: VaultSnapshot): FloatArray? {
        val s = settings.state.value
        if (!s.aiSemanticSearch || !s.useEmbeddings || !ai.isConfigured) return null
        if (snap.entries.none { it.entry.embedding != null && it.entry.embeddingModel == s.embeddingModel }) return null
        synchronized(queryEmbeddingCache) { queryEmbeddingCache[q] }?.let { return it }
        val provider = runCatching { ai.provider() }.getOrNull()?.takeIf { it.supportsEmbeddings } ?: return null
        val v = withTimeoutOrNull(8_000) { runCatching { provider.embed(listOf(q)).first() }.getOrNull() } ?: return null
        synchronized(queryEmbeddingCache) { queryEmbeddingCache[q] = v }
        return v
    }

    // ------------------------------------------------------------------ assistant

    suspend fun ask(question: String): ChatMessageEntity = withContext(Dispatchers.Default) {
        val q = question.trim().take(4000)
        require(q.isNotEmpty()) { "Ask something" }
        val history = db.chat().recent(8).reversed().filter { !it.isError }
            .map { ChatMessage(if (it.role == "USER") ChatMessage.Role.USER else ChatMessage.Role.ASSISTANT, it.content) }
        db.chat().insert(ChatMessageEntity(role = "USER", content = q, createdAt = clock()))

        val snap = snapshot.value
        val plan = RetrievalPlanner.plan(q)
        val picked = LinkedHashMap<Long, EntryUi>()
        fun add(list: List<EntryUi>) = list.forEach { if (picked.size < plan.limit + 6) picked.putIfAbsent(it.id, it) }
        if (plan.categoryHints.isNotEmpty()) add(snap.entries.filter { e -> plan.categoryHints.any { it.equals(e.category?.name, true) || it.equals(e.subcategory?.name, true) } }.sortedByDescending { it.entry.updatedAt })
        if (plan.typeHints.isNotEmpty()) add(snap.entries.filter { e -> plan.typeHints.any { it == e.entry.primaryType || it in e.entry.types } }.sortedByDescending { it.entry.createdAt })
        if (plan.intent == Intent.PROJECTS) {
            add(snap.entries.filter { it.entry.projectName != null }.sortedByDescending { it.entry.updatedAt })
            add(snap.entries.filter { e ->
                e.category?.name == DefaultTaxonomy.PROJECTS || Regex("""\bproject\b""", RegexOption.IGNORE_CASE).containsMatchIn(e.entry.title + " " + e.entry.originalText.take(2000))
            }.sortedByDescending { it.entry.updatedAt })
        }
        if (plan.intent == Intent.TASKS && plan.searchQuery.isBlank()) add(snap.entries.filter { it.openTasks > 0 }.sortedByDescending { it.entry.importance })
        if (plan.searchQuery.isNotBlank()) add(search(plan.searchQuery, limit = plan.limit).mapNotNull { snap.byId[it.doc.id] })
        if (picked.isEmpty() && plan.intent == Intent.GENERAL) add(search(q, limit = plan.limit).mapNotNull { snap.byId[it.doc.id] })

        val tasksByEntry = snap.tasks.filter { !it.done }.groupBy { it.entryId }
        val context = picked.values.take(plan.limit + 6).map { e ->
            ContextEntry(
                e.id, e.entry.title, e.category?.name, e.subcategory?.name,
                java.time.Instant.ofEpochMilli(e.entry.createdAt).atZone(zone).toLocalDate().toString(),
                e.entry.primaryType, e.tags, e.entry.summary, e.entry.originalText,
                tasksByEntry[e.id].orEmpty().map { t -> t.text + (t.dueDate?.let { " (due $it)" } ?: "") },
            )
        }
        val statsText = if (plan.includeVaultStats) stats(snap).toText() else null

        val provider = runCatching { ai.provider() }
        val message = try {
            val p = provider.getOrThrow()
            if (p == null) {
                val a = OfflineAssistant.answer(q, context, plan, statsText)
                ChatMessageEntity(role = "ASSISTANT", content = a.text, citedIds = a.citedIds, usedAi = false, createdAt = clock())
            } else {
                val a = ai.tracked("ASSISTANT", null, p) {
                    val r = AssistantEngine(p).answer(q, history, context, plan, statsText)
                    r to (r.inputTokens to r.outputTokens)
                }
                ChatMessageEntity(role = "ASSISTANT", content = a.text, citedIds = a.citedIds, usedAi = true, model = a.model, createdAt = clock())
            }
        } catch (e: Exception) {
            val reason = (e as? AiException)?.userMessage() ?: e.message ?: "AI unavailable"
            val fallback = OfflineAssistant.answer(q, context, plan, statsText)
            ChatMessageEntity(role = "ASSISTANT", content = "⚠ $reason\n\n${fallback.text}", citedIds = fallback.citedIds, usedAi = false, isError = true, createdAt = clock())
        }
        val id = db.chat().insert(message)
        if (message.citedIds.isNotEmpty() && message.usedAi) db.entries().incrementCitations(message.citedIds)
        message.copy(id = id)
    }

    suspend fun clearChat() = db.chat().clear()

    // ------------------------------------------------------------------ insights

    fun stats(snap: VaultSnapshot = snapshot.value): VaultStats {
        val now = clock()
        val today = today().toString()
        val entries = snap.entries
        return VaultStats(
            total = entries.size,
            inbox = entries.count { it.entry.status == EntryStatus.INBOX },
            aiProcessed = entries.count { it.entry.source == AnalysisSource.AI.name || it.entry.aiState == AiState.DONE },
            aiFailed = entries.count { it.entry.aiState == AiState.FAILED },
            aiPending = entries.count { it.entry.aiState == AiState.QUEUED || it.entry.aiState == AiState.PROCESSING },
            favorites = entries.count { it.entry.favorite },
            topCategories = snap.topCategories.size,
            subcategories = snap.categories.count { it.parentId != null },
            tags = entries.flatMap { it.tags }.distinct().size,
            connections = snap.links.size / 2,
            tasksOpen = snap.tasks.count { !it.done },
            tasksDone = snap.tasks.count { it.done },
            tasksOverdue = snap.tasks.count { !it.done && it.dueDate != null && it.dueDate < today },
            addedThisWeek = entries.count { now - it.entry.createdAt < 7 * DAY },
            byCategory = entries.groupingBy { it.categoryName }.eachCount().entries.sortedByDescending { it.value }.map { it.key to it.value },
            byType = entries.groupingBy { it.entry.primaryType }.eachCount().entries.sortedByDescending { it.value }.map { it.key to it.value },
            topTags = entries.flatMap { it.tags }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(20).map { it.key to it.value },
            mostReferenced = entries.filter { it.references > 0 }.sortedByDescending { it.references }.take(10),
            totalCharacters = entries.sumOf { it.entry.originalText.length.toLong() },
        )
    }

    fun dailyReview(snap: VaultSnapshot = snapshot.value, count: Int = 3): List<EntryUi> {
        val ids = Resurfacer.pick(
            snap.entries.map { ReviewCandidate(it.id, it.entry.createdAt, it.entry.lastViewedAt, it.entry.importance, it.entry.favorite, it.entry.viewCount) },
            today(), clock(), count,
        )
        return ids.mapNotNull { snap.byId[it] }
    }

    fun dueTasks(snap: VaultSnapshot = snapshot.value): List<Pair<TaskEntity, EntryUi>> {
        val horizon = today().plusDays(2).toString()
        return snap.tasks.filter { !it.done && it.dueDate != null && it.dueDate <= horizon }
            .sortedBy { it.dueDate }.mapNotNull { t -> snap.byId[t.entryId]?.let { t to it } }
    }
}
