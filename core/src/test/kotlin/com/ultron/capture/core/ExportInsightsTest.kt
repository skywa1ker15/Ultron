package com.ultron.capture.core

import com.ultron.capture.core.export.*
import com.ultron.capture.core.stats.InsightEntry
import com.ultron.capture.core.stats.Insights
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneOffset

class ExportInsightsTest {
    private val cats = listOf(PortableCategory(1, "Technology"), PortableCategory(2, "Ideas"))
    private fun e(id: Long, title: String, text: String, cat: Long = 1, tags: List<String> = emptyList(), archived: Long? = null) =
        PortableEntry(id, title, text, categoryId = cat, tags = tags, createdAt = 1_700_000_000_000 + id, updatedAt = 1_700_000_000_000 + id,
            organizedContent = "- $text", urls = listOf("https://x.dev"), archivedAt = archived)
    private val vault = PortableVault(exportedAt = "2026-12-03T00:00:00Z", categories = cats,
        entries = listOf(e(1, "Alpha, \"quoted\"", "line1\nline2", tags = listOf("a", "b")), e(2, "=SUM(A1)", "-cmd", cat = 2), e(3, "Third", "x", archived = 5)),
        links = listOf(PortableLink(1, 2, 0.5, "SIMILAR", "r"), PortableLink(1, 3, 0.4, "SIMILAR", "r")))

    @Test fun v2RoundTripKeepsNewFields() {
        val back = VaultCodec.decode(VaultCodec.encode(vault))
        assertEquals(2, back.version)
        assertEquals("- line1\nline2", back.entries[0].organizedContent)
        assertEquals(5L, back.entries[2].archivedAt)
        assertEquals(listOf("https://x.dev"), back.entries[0].urls)
    }

    @Test fun v1ExportsStillImport() {
        val old = """{"format":"ultron-capture-vault","version":1,"exportedAt":"x","categories":[],"entries":[{"id":1,"title":"t","originalText":"o","createdAt":1,"updatedAt":1}],"links":[]}"""
        val v = VaultCodec.decode(old)
        assertEquals("", v.entries[0].organizedContent); assertNull(v.entries[0].archivedAt)
    }

    @Test fun csvQuotesAndNeutralisesFormulas() {
        val csv = ExportRenderer.csv(vault)
        val lines = csv.split("\r\n")
        assertTrue(lines[0].startsWith("id,title,category"))
        assertTrue(csv, csv.contains("\"Alpha, \"\"quoted\"\"\""))
        assertTrue(csv, csv.contains("'=SUM(A1)"))
        assertTrue(csv, csv.contains("'-cmd"))
        assertTrue(csv.contains("\"line1\nline2\""))
    }

    @Test fun txtAndMarkdownIncludeEveryEntry() {
        val t = ExportRenderer.txt(vault); val m = ExportRenderer.markdown(vault)
        vault.entries.forEach { assertTrue(t.contains(it.title)); assertTrue(m.contains(it.title)) }
        assertTrue(m.contains("## Organised")); assertTrue(m.contains("archived: true"))
    }

    @Test fun subsetKeepsOnlyRelevantRowsAndLinks() {
        val s = ExportRenderer.subset(vault, setOf(1, 2))
        assertEquals(2, s.entries.size); assertEquals(1, s.links.size); assertEquals(2, s.categories.size)
        assertEquals(1, ExportRenderer.subset(vault, setOf(2)).categories.size)
    }

    @Test fun zipHasStructureManifestAndRestores() {
        val out = ByteArrayOutputStream(); VaultArchive.write(out, vault, scope = "category:Technology")
        val names = java.util.zip.ZipInputStream(ByteArrayInputStream(out.toByteArray())).let { z -> generateSequence { z.nextEntry }.map { it.name }.toList() }
        assertTrue(names.toString(), names.containsAll(listOf("vault.json", "README.txt", "manifest.json")))
        assertTrue(names.any { it.startsWith("markdown/Technology/") }); assertTrue(names.any { it.startsWith("markdown/Ideas/") })
        assertEquals(3, VaultArchive.readVault(ByteArrayInputStream(out.toByteArray())).entries.size)
    }

    private fun ie(id: Long, day: LocalDate, cat: String, vararg tags: String) =
        InsightEntry(id, "t$id", cat, tags.toList(), day.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() + 3600_000)

    @Test fun insightsAreDerivedFromData() {
        val today = LocalDate.of(2026, 12, 3)
        val es = listOf(ie(1, today, "Tech", "kotlin", "android"), ie(2, today, "Tech", "kotlin"), ie(3, today.minusDays(2), "Ideas", "android"), ie(4, today.minusDays(40), "Ideas"))
        assertEquals(listOf("Ideas" to 2, "Tech" to 2), Insights.categoryCounts(es))
        assertEquals("android" to 2, Insights.tagCounts(es)[0])
        val d = Insights.daily(es, today, 7, ZoneOffset.UTC)
        assertEquals(7, d.size); assertEquals(2, d.last().count); assertEquals(1, d[4].count); assertEquals(0, d[0].count)
        assertEquals(4, Insights.cumulative(es, today, 7, ZoneOffset.UTC).last().count)
        assertEquals(3, Insights.addedWithin(es, today, 7, ZoneOffset.UTC))
        assertEquals(1, Insights.tagPairs(es).single().weight)
        assertEquals("Ideas", Insights.categoryRelations(es).single().a); assertEquals(1, Insights.categoryRelations(es).single().shared)
        assertEquals("2026-12", Insights.timeline(es, ZoneOffset.UTC).first().first)
        assertNull(Insights.growthPercent(emptyList(), today, 7, ZoneOffset.UTC))
    }
}
