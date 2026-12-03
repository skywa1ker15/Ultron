package com.ultron.capture.data

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.ultron.capture.core.export.ExportRenderer
import com.ultron.capture.core.export.MarkdownExporter
import com.ultron.capture.core.export.VaultArchive
import com.ultron.capture.core.export.VaultCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

enum class ExportFormat(val label: String, val extension: String, val mime: String, val blurb: String) {
    MARKDOWN("Markdown", "md", "text/markdown", "Readable notes with front matter"),
    JSON("JSON", "json", "application/json", "Complete data, restorable"),
    TEXT("Plain text", "txt", "text/plain", "Simple and universal"),
    CSV("CSV", "csv", "text/csv", "Spreadsheet-ready table"),
    ZIP("ZIP", "zip", "application/zip", "Folders by category + metadata"),
}

sealed interface ExportScope {
    data object Everything : ExportScope
    data class Category(val id: Long) : ExportScope
    data class Selected(val ids: Set<Long>) : ExportScope
    data class Single(val id: Long) : ExportScope
}

/** A finished export: the file exists, is non-empty and has been read back successfully. */
data class ExportedFile(val file: File, val displayName: String, val mime: String, val entryCount: Int, val scopeLabel: String)

class ExportService(
    private val context: Context,
    private val backup: BackupManager,
    private val repository: VaultRepository,
    private val authority: String = "${context.packageName}.files",
) {
    private val dir get() = File(context.cacheDir, "exports").apply { mkdirs() }

    /**
     * Builds the export in app storage and verifies it. Nothing is reported as exported until
     * the file exists, has content, and (for JSON/ZIP) parses back to the same number of entries.
     */
    suspend fun build(scope: ExportScope, format: ExportFormat): Result<ExportedFile> = withContext(Dispatchers.IO) {
        runCatching {
            val full = backup.buildVault()
            val live = full.entries.filter { it.deletedAt == null }
            val cats = full.categories.associateBy { it.id }
            val (ids, label) = when (scope) {
                ExportScope.Everything -> live.map { it.id }.toSet() to "everything"
                is ExportScope.Category -> {
                    val name = cats[scope.id]?.name ?: error("Category no longer exists")
                    val family = cats.values.filter { it.id == scope.id || it.parentId == scope.id }.map { it.id }.toSet()
                    live.filter { it.categoryId in family || it.subcategoryId in family }.map { it.id }.toSet() to "category-" + MarkdownExporter.slug(name)
                }
                is ExportScope.Selected -> live.map { it.id }.filter { it in scope.ids }.toSet() to "selection"
                is ExportScope.Single -> live.map { it.id }.filter { it == scope.id }.toSet() to "entry"
            }
            require(ids.isNotEmpty()) { "There is nothing to export for this selection" }
            val vault = ExportRenderer.subset(full, ids).let { v -> v.copy(entries = v.entries.sortedByDescending { it.createdAt }) }
            val base = (if (scope is ExportScope.Single) MarkdownExporter.slug(vault.entries.first().title) else "ultron-$label") + "-" + LocalDate.now()
            val name = "$base.${format.extension}"
            val file = File(dir, name)
            dir.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 24 * 3_600_000L }?.forEach { it.delete() }
            file.outputStream().use { out ->
                when (format) {
                    ExportFormat.MARKDOWN -> out.write(ExportRenderer.markdown(vault).toByteArray())
                    ExportFormat.JSON -> out.write(VaultCodec.encode(vault).toByteArray())
                    ExportFormat.TEXT -> out.write(ExportRenderer.txt(vault).toByteArray())
                    ExportFormat.CSV -> out.write(ExportRenderer.csv(vault).toByteArray())
                    ExportFormat.ZIP -> VaultArchive.write(out, vault, includeMarkdown = true, scope = if (scope is ExportScope.Everything) "everything" else label)
                }
            }
            verify(file, format, vault.entries.size)
            ExportedFile(file, name, format.mime, vault.entries.size, label)
        }
    }

    private fun verify(file: File, format: ExportFormat, expected: Int) {
        check(file.exists() && file.length() > 0) { "The export file could not be created" }
        when (format) {
            ExportFormat.JSON -> check(VaultCodec.decode(file.readText()).entries.size == expected) { "Export verification failed" }
            ExportFormat.ZIP -> check(file.inputStream().use { VaultArchive.readVault(it) }.entries.size == expected) { "Export verification failed" }
            else -> {}
        }
    }

    /** Copies a verified export to a location the user chose (Storage Access Framework) and checks the copy. */
    suspend fun saveTo(exported: ExportedFile, destination: Uri): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val out = context.contentResolver.openOutputStream(destination, "wt") ?: error("Could not open the destination")
            val written = out.use { o -> exported.file.inputStream().use { it.copyTo(o) } }
            check(written == exported.file.length()) { "The file was only partly written" }
            repository.logExport("${exported.displayName} saved", exported.entryCount)
            written
        }
    }

    /** A content:// URI another app can read, for the share sheet. */
    fun shareUri(exported: ExportedFile): Uri = FileProvider.getUriForFile(context, authority, exported.file)

    suspend fun noteShared(exported: ExportedFile) = repository.logExport("${exported.displayName} shared", exported.entryCount)
}
