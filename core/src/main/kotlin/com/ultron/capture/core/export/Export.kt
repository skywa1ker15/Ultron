package com.ultron.capture.core.export

import com.ultron.capture.core.text.TextNormalizer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Open, documented, vendor-neutral export format (see docs/DATABASE.md). */
@Serializable
data class PortableVault(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val exportedAt: String,
    val app: String = "ULTRON CAPTURE",
    val categories: List<PortableCategory>,
    val entries: List<PortableEntry>,
    val links: List<PortableLink>,
) {
    companion object {
        const val FORMAT = "ultron-capture-vault"
        const val VERSION = 2
    }
}

@Serializable
data class PortableCategory(val id: Long, val name: String, val parentId: Long? = null, val sortOrder: Int = 0, val isSystem: Boolean = false)

@Serializable
data class PortableTask(val text: String, val dueDate: String? = null, val done: Boolean = false, val createdAt: Long = 0, val completedAt: Long? = null)

@Serializable
data class PortableEntry(
    val id: Long,
    val title: String,
    val originalText: String,
    val summary: String = "",
    val keyPoints: List<String> = emptyList(),
    val categoryId: Long? = null,
    val subcategoryId: Long? = null,
    val primaryType: String = "NOTE",
    val types: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val tasks: List<PortableTask> = emptyList(),
    val status: String = "ORGANIZED",
    val source: String = "LOCAL",
    val provider: String? = null,
    val model: String? = null,
    val importance: Int = 1,
    val projectName: String? = null,
    val favorite: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
    val titleManual: Boolean = false,
    val analysisJson: String? = null,
    val organizedContent: String = "",
    val urls: List<String> = emptyList(),
    val archivedAt: Long? = null,
)

@Serializable
data class PortableLink(val fromId: Long, val toId: Long, val score: Double, val kind: String, val reason: String)

object VaultCodec {
    val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(vault: PortableVault): String = json.encodeToString(PortableVault.serializer(), vault)

    fun decode(text: String): PortableVault {
        val v = json.decodeFromString(PortableVault.serializer(), text)
        require(v.format == PortableVault.FORMAT) { "Not an ULTRON CAPTURE vault export" }
        require(v.version <= PortableVault.VERSION) { "Export was made by a newer app version (${v.version})" }
        val ids = v.entries.map { it.id }.toSet()
        require(ids.size == v.entries.size) { "Duplicate entry ids in export" }
        return v
    }
}

object MarkdownExporter {
    fun slug(s: String): String =
        s.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(60).ifEmpty { "entry" }

    private fun yaml(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\""

    fun render(e: PortableEntry, categoryPath: String, relatedTitles: List<Pair<Long, String>> = emptyList()): String = buildString {
        appendLine("---")
        appendLine("id: ${e.id}")
        appendLine("title: ${yaml(e.title)}")
        appendLine("category: ${yaml(categoryPath)}")
        appendLine("type: ${e.primaryType.lowercase()}")
        if (e.tags.isNotEmpty()) appendLine("tags: [${e.tags.joinToString(", ") { yaml(it) }}]")
        appendLine("created: ${Instant.ofEpochMilli(e.createdAt)}")
        appendLine("updated: ${Instant.ofEpochMilli(e.updatedAt)}")
        if (e.favorite) appendLine("favorite: true")
        if (e.projectName != null) appendLine("project: ${yaml(e.projectName)}")
        if (e.archivedAt != null) appendLine("archived: true")
        appendLine("organised_by: ${e.source.lowercase()}" + (e.model?.let { " ($it)" } ?: ""))
        appendLine("---")
        appendLine()
        appendLine("# ${e.title}")
        appendLine()
        if (e.summary.isNotBlank()) { appendLine("> ${e.summary.replace("\n", "\n> ")}"); appendLine() }
        if (e.keyPoints.isNotEmpty()) { appendLine("## Key points"); e.keyPoints.forEach { appendLine("- $it") }; appendLine() }
        if (e.tasks.isNotEmpty()) {
            appendLine("## Tasks")
            e.tasks.forEach { appendLine("- [${if (it.done) "x" else " "}] ${it.text}" + (it.dueDate?.let { d -> " (due $d)" } ?: "")) }
            appendLine()
        }
        if (relatedTitles.isNotEmpty()) {
            appendLine("## Related")
            relatedTitles.forEach { (id, t) -> appendLine("- [[${slug(t)}-$id|$t]]") }
            appendLine()
        }
        if (e.organizedContent.isNotBlank()) { appendLine("## Organised"); appendLine(); appendLine(e.organizedContent.trim()); appendLine() }
        if (e.urls.isNotEmpty()) { appendLine("## Links"); e.urls.forEach { appendLine("- $it") }; appendLine() }
        appendLine("## Original")
        appendLine()
        appendLine(e.originalText)
    }

    fun fileName(e: PortableEntry) = "${slug(e.title)}-${e.id}.md"
}

object VaultArchive {
    const val VAULT_JSON = "vault.json"
    const val README = "README.txt"
    const val MANIFEST = "manifest.json"

    /**
     * Writes a ZIP containing vault.json (complete, restorable), one Markdown file per entry
     * grouped by category, and optionally a raw SQLite database copy.
     */
    fun write(out: OutputStream, vault: PortableVault, includeMarkdown: Boolean = true, databaseFile: Pair<String, InputStream>? = null, scope: String = "everything") {
        ZipOutputStream(out).use { zip ->
            fun put(name: String, bytes: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
            put(VAULT_JSON, VaultCodec.encode(vault).toByteArray())
            put(README, readme(vault).toByteArray())
            put(MANIFEST, ExportRenderer.manifest(vault, scope).toByteArray())
            if (includeMarkdown) {
                val cats = vault.categories.associateBy { it.id }
                val titles = vault.entries.associate { it.id to it.title }
                val related = vault.links.groupBy { it.fromId }
                val usedNames = mutableSetOf<String>()
                vault.entries.filter { it.deletedAt == null }.forEach { e ->
                    val top = e.categoryId?.let { cats[it]?.name } ?: "Uncategorized"
                    val sub = e.subcategoryId?.let { cats[it]?.name }
                    val path = listOfNotNull(top, sub).joinToString(" / ")
                    val dir = "markdown/" + listOfNotNull(top, sub).joinToString("/") { safeDir(it) }
                    var name = "$dir/${MarkdownExporter.fileName(e)}"
                    if (!usedNames.add(name)) name = "$dir/${e.id}-${MarkdownExporter.fileName(e)}"
                    val rel = related[e.id].orEmpty().mapNotNull { l -> titles[l.toId]?.let { l.toId to it } }
                    put(name, MarkdownExporter.render(e, path, rel).toByteArray())
                }
            }
            databaseFile?.let { (name, input) ->
                zip.putNextEntry(ZipEntry("database/$name")); input.use { it.copyTo(zip) }; zip.closeEntry()
            }
        }
    }

    /** Reads vault.json from a backup ZIP. */
    fun readVault(input: InputStream): PortableVault {
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == VAULT_JSON) {
                    val bytes = zip.readBytes()
                    require(bytes.size < 512 * 1024 * 1024) { "vault.json too large" }
                    return VaultCodec.decode(bytes.decodeToString())
                }
            }
        }
        throw IllegalArgumentException("Backup does not contain $VAULT_JSON")
    }

    private fun safeDir(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "_" }

    private fun readme(v: PortableVault) = """
        ULTRON CAPTURE backup
        Exported: ${v.exportedAt}
        Entries: ${v.entries.size}  Categories: ${v.categories.size}  Links: ${v.links.size}

        manifest.json   Scope, counts and per-category totals for this export.
        vault.json      Complete machine-readable export (format "${PortableVault.FORMAT}" v${PortableVault.VERSION}).
                        Restore it from Settings > Backup & restore.
        markdown/       One Markdown file per entry with YAML front matter (Obsidian-compatible).
        database/       Raw SQLite database copy (if included), readable with any SQLite tool.

        API keys are never included in exports.
    """.trimIndent()
}

/** Splits imported text files into captures. */
object ImportSplitter {
    private val separator = Regex("""(?m)^\s*(?:-{3,}|={3,}|\*{3,})\s*$""")

    fun split(fileName: String, content: String, maxEntryChars: Int = 200_000): List<Pair<String?, String>> {
        val text = content.replace("\r\n", "\n").trim()
        if (text.isEmpty()) return emptyList()
        // Front-matter-only separators at the very top are not split points.
        val body = if (text.startsWith("---")) {
            val end = text.indexOf("\n---", 3)
            if (end > 0) text.substring(end + 4).trim() else text
        } else text
        val parts = body.split(separator).map { it.trim() }.filter { it.isNotEmpty() }
        val baseTitle = fileName.substringBeforeLast('.').replace('_', ' ').replace('-', ' ').trim().takeIf { it.isNotEmpty() }
        val list = if (parts.size > 1) parts else listOf(body)
        return list.map { p ->
            val clipped = if (p.length > maxEntryChars) p.take(maxEntryChars) else p
            val title = if (list.size == 1) baseTitle?.let { TextNormalizer.titleCase(it) } else null
            title to clipped
        }
    }
}

/** Renderers for the user-facing export formats. All are pure functions of the stored data. */
object ExportRenderer {
    private fun catName(e: PortableEntry, cats: Map<Long, PortableCategory>) =
        e.categoryId?.let { cats[it]?.name } ?: "Uncategorized"

    /** Restrict a vault to some entries, keeping only categories in use and links between kept entries. */
    fun subset(v: PortableVault, ids: Set<Long>): PortableVault {
        val es = v.entries.filter { it.id in ids }
        val used = es.flatMap { listOfNotNull(it.categoryId, it.subcategoryId) }.toSet()
        val keepCats = v.categories.filter { it.id in used || (it.parentId != null && it.parentId in used) }
        return v.copy(entries = es, categories = keepCats, links = v.links.filter { it.fromId in ids && it.toId in ids })
    }

    fun txt(v: PortableVault): String {
        val cats = v.categories.associateBy { it.id }
        return buildString {
            appendLine("ULTRON export - ${v.entries.size} entries - ${v.exportedAt}")
            v.entries.forEach { e ->
                appendLine(); appendLine("=".repeat(60))
                appendLine(e.title)
                appendLine("Category: ${catName(e, cats)}" + if (e.tags.isNotEmpty()) "   Tags: ${e.tags.joinToString(", ")}" else "")
                appendLine("Created: ${Instant.ofEpochMilli(e.createdAt)}   Modified: ${Instant.ofEpochMilli(e.updatedAt)}")
                appendLine("-".repeat(60))
                if (e.summary.isNotBlank()) { appendLine(e.summary); appendLine() }
                appendLine(e.originalText.trim())
            }
        }
    }

    private val csvHeader = listOf("id", "title", "category", "tags", "type", "status", "favorite", "archived", "created", "modified", "summary", "organised_content", "original_text")

    /** RFC 4180 CSV. Cells that a spreadsheet could read as a formula are prefixed with an apostrophe. */
    fun csv(v: PortableVault): String {
        val cats = v.categories.associateBy { it.id }
        fun cell(raw: String): String {
            var t = raw
            if (t.isNotEmpty() && (t[0] in "=+@\t\r" || (t[0] == '-' && t.length > 1 && !t[1].isDigit()))) t = "'$t"
            return if (t.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + t.replace("\"", "\"\"") + "\"" else t
        }
        return buildString {
            append(csvHeader.joinToString(",")).append("\r\n")
            v.entries.forEach { e ->
                append(listOf(
                    e.id.toString(), e.title, catName(e, cats), e.tags.joinToString("; "), e.primaryType.lowercase(), e.status.lowercase(),
                    e.favorite.toString(), (e.archivedAt != null).toString(), Instant.ofEpochMilli(e.createdAt).toString(),
                    Instant.ofEpochMilli(e.updatedAt).toString(), e.summary, e.organizedContent, e.originalText,
                ).joinToString(",") { cell(it) }).append("\r\n")
            }
        }
    }

    fun markdown(v: PortableVault): String {
        val cats = v.categories.associateBy { it.id }
        val titles = v.entries.associate { it.id to it.title }
        val rel = v.links.groupBy { it.fromId }
        return v.entries.joinToString("\n\n---\n\n") { e ->
            MarkdownExporter.render(e, catName(e, cats), rel[e.id].orEmpty().mapNotNull { l -> titles[l.toId]?.let { l.toId to it } })
        }
    }

    fun manifest(v: PortableVault, scope: String): String {
        val cats = v.categories.associateBy { it.id }
        val per = v.entries.groupingBy { catName(it, cats) }.eachCount().toSortedMap()
        return VaultCodec.json.encodeToString(Manifest.serializer(), Manifest(scope = scope, exportedAt = v.exportedAt, entryCount = v.entries.size, perCategory = per))
    }

    @Serializable
    data class Manifest(val format: String = PortableVault.FORMAT, val version: Int = PortableVault.VERSION, val scope: String, val exportedAt: String, val entryCount: Int, val perCategory: Map<String, Int>)
}
