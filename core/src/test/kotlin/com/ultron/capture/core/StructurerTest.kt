package com.ultron.capture.core

import com.ultron.capture.core.analysis.LocalAnalyzer
import com.ultron.capture.core.text.ContentStructurer
import com.ultron.capture.core.text.Coverage
import com.ultron.capture.core.text.UrlExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class StructurerTest {
    @Test fun normalisesBulletsNumbersAndHeadings() {
        val raw = "SHOPPING LIST\n• milk\n• eggs\n\nSteps:\n1) mix\n2) bake\n\nNotes\n=====\nSome text   \n\n\n\nmore"
        val md = ContentStructurer.structure(raw)
        assertTrue(md, md.contains("## Shopping List"))
        assertTrue(md, md.contains("- milk\n- eggs"))
        assertTrue(md, md.contains("### Steps"))
        assertTrue(md, md.contains("1. mix\n2. bake"))
        assertTrue(md, md.contains("# Notes"))
        assertFalse(md.contains("\n\n\n"))
    }

    @Test fun neverDropsWordsOrNumbers() {
        val raw = "Server specs\nHost: alpha-01\nCPU: 16 cores\nRAM: 64 GB\nDisk: 2 TB\n\nCall 555-0142 before 2026-12-20 and email ops@example.com or see https://example.com/runbook."
        val md = ContentStructurer.structure(raw)
        assertTrue(Coverage.missing(raw, md).isEmpty())
        assertTrue(md, md.contains("- **CPU:** 16 cores"))
        raw.split(Regex("\\s+")).filter { it.any(Char::isLetterOrDigit) }.forEach { w ->
            assertTrue("lost word '$w' in:\n$md", md.contains(w.trim('.', ',', ':', '(', ')')))
        }
    }

    @Test fun codeIsFenced() {
        val raw = "Run this:\n\n    val x = 1\n    println(x)\n\nthen continue"
        val md = ContentStructurer.structure(raw)
        assertTrue(md, md.contains("```\nval x = 1\nprintln(x)\n```"))
    }

    @Test fun existingFencesAreUntouched() {
        val raw = "Intro\n```kotlin\n  weird   spacing  \n• not a bullet\n```\nOutro"
        val md = ContentStructurer.structure(raw)
        assertTrue(md.contains("  weird   spacing  ") || md.contains("  weird   spacing"))
        assertTrue(md.contains("• not a bullet"))
    }

    @Test fun urlsAreExtractedSafely() {
        val urls = UrlExtractor.extract("See https://a.dev/x?y=1, www.b.org/page. and javascript:alert(1) plus http://c.net)")
        assertEquals(listOf("https://a.dev/x?y=1", "https://www.b.org/page", "http://c.net"), urls)
        assertEquals("a.dev", UrlExtractor.host(urls[0]))
        assertTrue(UrlExtractor.linkShare("https://a.dev/x") > 0.9)
        assertTrue(UrlExtractor.linkShare("hello world") == 0.0)
    }

    @Test fun faithfulnessRejectsLossyOrInventedRewrites() {
        val original = "Order 14 units at 29.99 each by 2026-12-04 from https://shop.example/p/77"
        assertTrue(Coverage.isFaithful(original, "- Order **14** units at 29.99 each\n- Deadline 2026-12-04\n- https://shop.example/p/77"))
        assertFalse(Coverage.isFaithful(original, "Order some units soon."))
        assertFalse(Coverage.isFaithful(original, "Order 14 units at 29.99 each by 2026-12-04")) // link dropped
        val long = "word ".repeat(300) + "42"
        assertFalse(Coverage.isFaithful(long, "A short summary 42")) // over-summarised
    }

    @Test fun linkOnlyCaptureBecomesReference() {
        val a = LocalAnalyzer().analyze("https://developer.android.com/jetpack/compose", LocalDate.of(2026, 12, 3))
        assertEquals("References", a.category)
        assertTrue(a.title, a.title.startsWith("Link: developer.android.com"))
        assertEquals(listOf("https://developer.android.com/jetpack/compose"), a.urls)
        assertTrue(a.organizedContent.isNotBlank())
    }

    @Test fun analysisCarriesStructuredContent() {
        val a = LocalAnalyzer().analyze("Project plan\n• design the schema\n• write the migration\nDeadline 2026-12-20", LocalDate.of(2026, 12, 3))
        assertTrue(a.organizedContent, a.organizedContent.contains("- design the schema"))
    }
}
