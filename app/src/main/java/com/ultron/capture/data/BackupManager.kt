package com.ultron.capture.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.withTransaction
import com.ultron.capture.core.export.ImportSplitter
import com.ultron.capture.core.export.PortableCategory
import com.ultron.capture.core.export.PortableEntry
import com.ultron.capture.core.export.PortableLink
import com.ultron.capture.core.export.PortableTask
import com.ultron.capture.core.export.PortableVault
import com.ultron.capture.core.export.VaultArchive
import com.ultron.capture.core.export.VaultCodec
import com.ultron.capture.core.text.TextNormalizer
import com.ultron.capture.data.db.AiState
import com.ultron.capture.data.db.CategoryEntity
import com.ultron.capture.data.db.EntryEntity
import com.ultron.capture.data.db.EntryStatus
import com.ultron.capture.data.db.EntryTagCrossRef
import com.ultron.capture.data.db.LinkEntity
import com.ultron.capture.data.db.TagEntity
import com.ultron.capture.data.db.TaskEntity
import com.ultron.capture.data.db.UltronDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant

class BackupManager(
    private val context: Context,
    private val db: UltronDatabase,
    private val repository: VaultRepository,
) {
    companion object {
        const val MAX_IMPORT_FILE_BYTES = 5L * 1024 * 1024
    }

    suspend fun buildVault(): PortableVault = withContext(Dispatchers.IO) {
        val tags = db.tags().allEntryTags().groupBy({ it.entryId }, { it.name })
        val tasks = db.tasks().all().groupBy { it.entryId }
        PortableVault(
            exportedAt = Instant.now().toString(),
            categories = db.categories().all().map { PortableCategory(it.id, it.name, it.parentId, it.sortOrder, it.isSystem) },
            entries = db.entries().all().map { e ->
                PortableEntry(
                    id = e.id, title = e.title, originalText = e.originalText, summary = e.summary, keyPoints = e.keyPoints,
                    categoryId = e.categoryId, subcategoryId = e.subcategoryId, primaryType = e.primaryType, types = e.types,
                    tags = tags[e.id].orEmpty(),
                    tasks = tasks[e.id].orEmpty().map { PortableTask(it.text, it.dueDate, it.done, it.createdAt, it.completedAt) },
                    status = e.status.name, source = e.source, provider = e.provider, model = e.model, importance = e.importance,
                    projectName = e.projectName, favorite = e.favorite, createdAt = e.createdAt, updatedAt = e.updatedAt,
                    deletedAt = e.deletedAt, titleManual = e.titleManual, analysisJson = e.analysisJson,
                    organizedContent = e.organizedContent, urls = e.urls, archivedAt = e.archivedAt,
                )
            },
            links = db.links().all().map { PortableLink(it.fromId, it.toId, it.score, it.kind, it.reason) },
        )
    }

    /** Full backup: vault.json + Markdown + raw SQLite copy. */
    suspend fun writeBackupZip(out: OutputStream, includeDatabase: Boolean = true) = withContext(Dispatchers.IO) {
        val vault = buildVault()
        val dbCopy = if (includeDatabase) snapshotDatabaseFile() else null
        try {
            VaultArchive.write(out, vault, includeMarkdown = true, databaseFile = dbCopy?.let { UltronDatabase.NAME to it.inputStream() })
        } finally { dbCopy?.delete() }
    }

    suspend fun writeJson(out: OutputStream) = withContext(Dispatchers.IO) {
        out.bufferedWriter().use { it.write(VaultCodec.encode(buildVault())) }
    }

    suspend fun writeMarkdownZip(out: OutputStream) = withContext(Dispatchers.IO) {
        VaultArchive.write(out, buildVault(), includeMarkdown = true, databaseFile = null)
    }

    /** Consistent copy of the live database (WAL checkpointed first). */
    private fun snapshotDatabaseFile(): File? = runCatching {
        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() }
        val src = context.getDatabasePath(UltronDatabase.NAME)
        if (!src.exists()) return null
        File(context.cacheDir, "backup-${System.currentTimeMillis()}.db").also { src.copyTo(it, overwrite = true) }
    }.getOrNull()

    suspend fun exportTo(uri: Uri, kind: String) = withContext(Dispatchers.IO) {
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: error("Could not open destination")
        out.use {
            when (kind) {
                "json" -> writeJson(it)
                "markdown" -> writeMarkdownZip(it)
                else -> writeBackupZip(it)
            }
        }
    }

    /**
     * Replaces the vault with a backup. A safety backup of the current vault is written to
     * app storage first, so a mistaken restore can be undone.
     */
    suspend fun restoreFrom(uri: Uri): Result<Int> = runCatching {
        withContext(Dispatchers.IO) {
            val vault = context.contentResolver.openInputStream(uri)?.use { readVault(it) } ?: error("Could not open backup")
            val safety = File(context.filesDir, "safety-backups").apply { mkdirs() }
            File(safety, "before-restore-${System.currentTimeMillis()}.zip").outputStream().use { writeBackupZip(it, includeDatabase = false) }
            safety.listFiles()?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach { it.delete() }
            restore(vault)
            vault.entries.size
        }
    }

    private fun readVault(input: InputStream): PortableVault {
        val bytes = input.readBytes()
        val isZip = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        return if (isZip) VaultArchive.readVault(bytes.inputStream()) else VaultCodec.decode(bytes.decodeToString())
    }

    suspend fun restore(vault: PortableVault) {
        val catIds = vault.categories.map { it.id }.toSet()
        val entryIds = vault.entries.map { it.id }.toSet()
        db.withTransaction {
            db.links().deleteAll(); db.tasks().deleteAll(); db.tags().deleteAll(); db.entries().deleteAll(); db.categories().deleteAll()
            // parents first so the self-referencing foreign key is satisfied
            val ordered = vault.categories.sortedBy { if (it.parentId == null) 0 else 1 }
            db.categories().insertAll(ordered.map { CategoryEntity(it.id, it.name.take(40), it.parentId?.takeIf { p -> p in catIds }, it.sortOrder, it.isSystem) })
            db.entries().insertAll(vault.entries.map { e ->
                EntryEntity(
                    id = e.id, title = e.title, titleManual = e.titleManual, originalText = e.originalText, summary = e.summary,
                    keyPoints = e.keyPoints, categoryId = e.categoryId?.takeIf { it in catIds }, subcategoryId = e.subcategoryId?.takeIf { it in catIds },
                    primaryType = e.primaryType, types = e.types, tagsText = e.tags.joinToString(" "),
                    status = runCatching { EntryStatus.valueOf(e.status) }.getOrDefault(EntryStatus.ORGANIZED),
                    source = e.source, provider = e.provider, model = e.model,
                    aiState = if (e.source == "AI") AiState.DONE else AiState.NONE,
                    importance = e.importance, projectName = e.projectName, favorite = e.favorite, createdAt = e.createdAt,
                    updatedAt = e.updatedAt, deletedAt = e.deletedAt, contentHash = TextNormalizer.contentHash(e.originalText),
                    analysisJson = e.analysisJson, captureSource = "RESTORE",
                    organizedContent = e.organizedContent, urls = e.urls, archivedAt = e.archivedAt,
                )
            })
            vault.entries.forEach { e ->
                e.tags.map { it.lowercase().trim() }.filter { it.isNotEmpty() }.distinct().forEach { name ->
                    val id = db.tags().find(name)?.id ?: db.tags().insert(TagEntity(name = name))
                    db.tags().link(EntryTagCrossRef(e.id, id))
                }
                if (e.tasks.isNotEmpty()) db.tasks().insertAll(e.tasks.map { TaskEntity(entryId = e.id, text = it.text, dueDate = it.dueDate, done = it.done, auto = false, createdAt = it.createdAt, completedAt = it.completedAt) })
            }
            db.links().upsertAll(vault.links.filter { it.fromId in entryIds && it.toId in entryIds && it.fromId != it.toId }
                .map { LinkEntity(fromId = it.fromId, toId = it.toId, score = it.score, kind = it.kind, reason = it.reason) })
        }
    }

    data class ImportReport(val files: Int, val captured: Int, val skipped: List<String>)

    /** Bulk import of text/Markdown files: each file (or each `---`-separated section) becomes a capture. */
    suspend fun importTextFiles(uris: List<Uri>): ImportReport = withContext(Dispatchers.IO) {
        var captured = 0
        val skipped = mutableListOf<String>()
        uris.forEach { uri ->
            val name = displayName(uri) ?: "import.txt"
            val size = fileSize(uri)
            if (size != null && size > MAX_IMPORT_FILE_BYTES) { skipped += "$name (larger than 5 MB)"; return@forEach }
            val text = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }.getOrNull()
            if (text == null) { skipped += "$name (unreadable)"; return@forEach }
            if (text.count { it == '\u0000' } > 0) { skipped += "$name (not a text file)"; return@forEach }
            val parts = ImportSplitter.split(name, text)
            if (parts.isEmpty()) { skipped += "$name (empty)"; return@forEach }
            parts.forEach { (title, body) ->
                when (val r = repository.capture(body, title, captureSource = "IMPORT")) {
                    is CaptureResult.Saved -> captured++
                    is CaptureResult.Rejected -> skipped += "$name: ${r.reason}"
                }
            }
        }
        ImportReport(uris.size, captured, skipped)
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment

    private fun fileSize(uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }.getOrNull()
}
