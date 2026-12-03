package com.ultron.capture.core

import com.ultron.capture.core.analysis.DateExtractor
import com.ultron.capture.core.analysis.KnowledgeType
import com.ultron.capture.core.analysis.LocalAnalyzer
import com.ultron.capture.core.analysis.TaskExtractor
import com.ultron.capture.core.taxonomy.CategoryRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DateExtractorTest {
    private val today = LocalDate.of(2026, 12, 3) // Thursday
    private val ex = DateExtractor()

    private fun dates(s: String) = ex.extract(s, today).map { it.date }

    @Test fun isoAndNumericDayFirst() {
        assertEquals(listOf("2026-12-24"), dates("Party on 2026-12-24"))
        assertEquals(listOf("2027-01-05"), dates("Renew on 5/1/2027"))
        assertEquals(listOf("2027-01-25"), dates("Renew on 1/25/2027")) // month-first when day > 12
    }

    @Test fun monthNames() {
        assertEquals(listOf("2026-12-15"), dates("Submit report by 15th December"))
        assertEquals(listOf("2027-03-02"), dates("Conference on March 2, 2027"))
        assertEquals(listOf("2027-01-10"), dates("Dentist Jan 10")) // past-without-year rolls to next year
    }

    @Test fun mayAsVerbIsIgnored() {
        assertTrue(dates("This may be useful later").isEmpty())
        assertEquals(listOf("2027-05-04"), dates("Exam on May 4"))
    }

    @Test fun relativeDates() {
        assertEquals(listOf("2026-12-04"), dates("call mum tomorrow"))
        assertEquals(listOf("2026-12-05"), dates("on Saturday"))
        assertEquals(listOf("2026-12-11"), dates("next Friday")) // Friday this week is tomorrow -> next week's Friday
        assertEquals(listOf("2026-12-17"), dates("in 2 weeks"))
        assertEquals(listOf("2027-01-01"), dates("next month"))
        assertEquals(listOf("2026-12-31"), dates("by end of month"))
    }

    @Test fun deadlineDetectionAndSourcePhrase() {
        val d = ex.extract("The assignment is due by Friday.", today).single()
        assertTrue(d.isDeadline)
        assertEquals("2026-12-04", d.date)
        assertTrue(d.sourceText.contains("Friday"))
        assertFalse(ex.extract("We met on Monday", today).single().isDeadline)
    }

    @Test fun invalidDatesRejected() {
        assertTrue(dates("version 31/31/2026").isEmpty())
        assertTrue(dates("score was 3.5.20").isEmpty() || dates("score was 3.5.20").all { it.startsWith("2020") })
    }
}

class TaskExtractorTest {
    private val today = LocalDate.of(2026, 12, 3)
    private val tx = TaskExtractor()

    @Test fun checkboxesLabelsAndPhrases() {
        val tasks = tx.extract(
            """
            Weekend plan
            - [ ] Buy new SSD
            - [x] Already done thing
            TODO: email Sarah about the invoice by Friday
            I need to renew my passport next month.
            Remember to back up the NAS
            """.trimIndent(), today,
        )
        val texts = tasks.map { it.text }
        assertTrue(texts.contains("Buy new SSD"))
        assertFalse(texts.any { it.contains("Already done") })
        assertTrue(texts.any { it.startsWith("Email Sarah") })
        assertEquals("2026-12-04", tasks.first { it.text.startsWith("Email Sarah") }.dueDate)
        assertTrue(texts.any { it.startsWith("Renew my passport") })
        assertTrue(texts.any { it.startsWith("Back up the NAS") })
    }

    @Test fun plainFactsAreNotTasks() {
        assertTrue(tx.extract("The RTX 2050 has 4GB of VRAM and is a mobile GPU.", today).isEmpty())
    }

    @Test fun imperativeBullets() {
        val tasks = tx.extract("Release checklist:\n- Update changelog\n- Deploy to staging\n- Coffee was good", today)
        assertEquals(listOf("Update changelog", "Deploy to staging"), tasks.map { it.text })
    }
}

class LocalAnalyzerTest {
    private val today = LocalDate.of(2026, 12, 3)
    private val analyzer = LocalAnalyzer()

    @Test fun localLlmNoteGoesToAiLocalLlms() {
        val a = analyzer.analyze(
            "Running Llama 3.1 8B locally with Ollama on my laptop. The Q4 quantized GGUF fits in 4GB VRAM of the RTX 2050 but context is limited.",
            today,
        )
        assertEquals("Artificial Intelligence", a.category)
        assertEquals("Local LLMs", a.subcategory)
        assertTrue(a.tags.isNotEmpty())
        assertTrue(a.title.isNotBlank())
    }

    @Test fun pythonTutorialGoesToProgramming() {
        val a = analyzer.analyze(
            "Python tip: use a venv for every project. Create it with python -m venv .venv then pip install requirements. List comprehensions are faster than loops for simple maps.",
            today,
        )
        assertEquals("Programming", a.category)
        assertEquals("Python", a.subcategory)
    }

    @Test fun taskListGoesToTasks() {
        val a = analyzer.analyze("- [ ] Pay electricity bill by Friday\n- [ ] Buy groceries\n- [ ] Call the bank", today)
        assertEquals("Tasks", a.category)
        assertEquals(3, a.tasks.size)
        assertEquals(KnowledgeType.TASK, a.primaryType)
        assertTrue(a.importance >= 2) // deadline raises importance
    }

    @Test fun ideaDetection() {
        val a = analyzer.analyze("Idea: what if I build an app that turns voice memos into organised notes automatically?", today)
        assertEquals("Ideas", a.category)
        assertTrue(KnowledgeType.IDEA in a.types)
    }

    @Test fun opinionAndQuestionTypes() {
        val types = analyzer.classifyTypes("I think Kotlin is better than Java for Android. Why do people still use Java?", emptyList())
        assertTrue(KnowledgeType.OPINION in types)
        assertTrue(KnowledgeType.QUESTION in types)
    }

    @Test fun speculationFlaggedAsCaveat() {
        val a = analyzer.analyze("Apparently the next GPU generation might double VRAM. NVIDIA announced the RTX 5090 in January.", today)
        assertTrue(a.caveats.any { it.contains("might") })
        assertFalse(a.caveats.any { it.startsWith("NVIDIA announced") })
    }

    @Test fun headingBecomesTitle() {
        assertEquals("Home Network Setup", analyzer.generateTitle("# Home Network Setup\nRouter is a TP-Link AX55 with mesh."))
    }

    @Test fun manualTitleWins() {
        assertEquals("Mine", analyzer.analyze("Some text about anything at all", today, manualTitle = "Mine").title)
    }

    @Test fun userCategoryMatches() {
        val a = analyzer.analyze("The sourdough starter needs feeding twice a day and the crumb improves with a longer ferment", today, listOf(CategoryRef("Gardening"), CategoryRef("Sourdough")))
        assertEquals("Sourdough", a.category)
    }

    @Test fun ambiguousCaptureIsNotGuessed() {
        val a = analyzer.analyze("Fed the sourdough starter and the garden tomatoes need watering", today, listOf(CategoryRef("Gardening"), CategoryRef("Sourdough")))
        assertEquals("Uncategorized", a.category)
    }

    @Test fun gibberishIsUncategorized() {
        val a = analyzer.analyze("zxqv plorb", today)
        assertEquals("Uncategorized", a.category)
        assertNull(a.subcategory)
    }

    @Test fun projectDetection() {
        assertEquals("Jarvis", analyzer.detectProject("Notes for Project: Jarvis. Need a wake word engine."))
    }

    @Test fun longTextSummaryIsBounded() {
        val text = (1..40).joinToString(" ") { "Sentence number $it talks about Kotlin coroutines and structured concurrency." }
        val a = analyzer.analyze(text, today)
        assertTrue(a.summary.length <= 400)
        assertEquals("Programming", a.category)
    }
}
