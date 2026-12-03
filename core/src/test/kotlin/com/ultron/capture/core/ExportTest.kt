package com.ultron.capture.core

import com.ultron.capture.core.export.ImportSplitter
import com.ultron.capture.core.export.MarkdownExporter
import com.ultron.capture.core.export.PortableCategory
import com.ultron.capture.core.export.PortableEntry
import com.ultron.capture.core.export.PortableLink
import com.ultron.capture.core.export.PortableTask
import com.ultron.capture.core.export.PortableVault
import com.ultron.capture.core.export.VaultArchive
import com.ultron.capture.core.export.VaultCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

class ExportTest {
    private val vault = PortableVault(
        exportedAt = "2026-12-03T00:00:00Z",
        categories = listOf(PortableCategory(1, "Technology"), PortableCategory(2, "Hardware", 1)),
        entries = listOf(
            PortableEntry(10, "GPU \"notes\"", "RTX 2050 has 4GB VRAM", "Laptop GPU", listOf("4GB VRAM"), 1, 2, tags = listOf("gpu"),
                tasks = listOf(PortableTask("Update driver", "2026-12-10")), createdAt = 1_700_000_000_000, updatedAt = 1_700_000_000_000),
            PortableEntry(11, "Other", "text", createdAt = 1, updatedAt = 1, deletedAt = 5),
        ),
        links = listOf(PortableLink(10, 11, 0.5, "RELATED", "Shared tags")),
    )

    @Test fun jsonRoundTrip() {
        assertEquals(vault, VaultCodec.decode(VaultCodec.encode(vault)))
    }

    @Test fun rejectsForeignJson() {
        try { VaultCodec.decode("""{"format":"other","version":1,"exportedAt":"x","categories":[],"entries":[],"links":[]}"""); fail() } catch (_: IllegalArgumentException) {}
    }

    @Test fun zipContainsJsonMarkdownAndDb() {
        val out = ByteArrayOutputStream()
        VaultArchive.write(out, vault, databaseFile = "ultron.db" to ByteArrayInputStream(byteArrayOf(1, 2, 3)))
        val names = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { z -> while (true) { names += (z.nextEntry ?: break).name } }
        assertTrue(names.contains("vault.json"))
        assertTrue(names.contains("database/ultron.db"))
        assertTrue(names.any { it.startsWith("markdown/Technology/Hardware/gpu-notes-10.md") })
        assertTrue(names.none { it.contains("other-11") }) // deleted entries are not exported as markdown
        assertEquals(vault, VaultArchive.readVault(ByteArrayInputStream(out.toByteArray())))
    }

    @Test fun markdownHasFrontMatterAndOriginal() {
        val md = MarkdownExporter.render(vault.entries[0], "Technology / Hardware", listOf(11L to "Other"))
        assertTrue(md.startsWith("---\nid: 10\ntitle: \"GPU \\\"notes\\\"\""))
        assertTrue(md.contains("- [ ] Update driver (due 2026-12-10)"))
        assertTrue(md.contains("[[other-11|Other]]"))
        assertTrue(md.trimEnd().endsWith("RTX 2050 has 4GB VRAM"))
    }

    @Test fun importSplitter() {
        assertEquals(listOf("My Notes" to "hello"), ImportSplitter.split("my_notes.txt", "hello"))
        val parts = ImportSplitter.split("a.md", "one\n---\ntwo\n\n===\nthree")
        assertEquals(listOf("one", "two", "three"), parts.map { it.second })
        val fm = ImportSplitter.split("n.md", "---\ntitle: x\n---\nBody here")
        assertEquals("Body here", fm.single().second)
        assertTrue(ImportSplitter.split("e.txt", "   ").isEmpty())
    }
}
