package com.ultron.capture

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ultron.capture.core.ai.AiException
import com.ultron.capture.core.search.SearchFilters
import com.ultron.capture.core.taxonomy.DefaultTaxonomy
import com.ultron.capture.data.CaptureResult
import com.ultron.capture.data.VaultRepository
import com.ultron.capture.data.db.AiState
import com.ultron.capture.data.db.EntryStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [34])
class RepositoryTest {
    private lateinit var env: TestEnv
    private val ctx get() = ApplicationProvider.getApplicationContext<Application>()

    @Before fun setUp() { env = TestEnv(ctx) }
    @After fun tearDown() = env.close()

    private fun capture(text: String, title: String? = null): Long = runBlocking {
        val r = env.repo.capture(text, title)
        assertTrue("capture rejected: $r", r is CaptureResult.Saved)
        (r as CaptureResult.Saved).id
    }

    @Test fun seedsDefaultTaxonomyOnce() = runBlocking<Unit> {
        env.repo.ensureSeeded()
        val snap = env.awaitSnapshot { it.categories.isNotEmpty() }
        val tops = snap.topCategories.map { it.name }
        DefaultTaxonomy.names.forEach { assertTrue("missing $it", it in tops) }
        assertEquals(tops.size, tops.distinct().size)
    }

    @Test fun captureKeepsOriginalAndOrganisesOffline() {
        env.container.settings.setAutoOrganize(false)
        val text = "Remember to renew the car insurance by 2026-12-20.\nThe current policy costs 640 per year and I think the excess is too high."
        val id = capture(text)
        val snap = env.awaitSnapshot { it.byId[id] != null }
        val e = snap.byId.getValue(id)
        assertEquals(text, e.entry.originalText)
        assertTrue(e.entry.title.isNotBlank())
        assertNotNull(e.category)
        assertEquals(EntryStatus.INBOX, e.entry.status)
        assertEquals(AiState.NONE, e.entry.aiState) // no AI configured
        assertTrue(env.scheduler.enqueued.isEmpty())
        val task = snap.tasks.single { it.entryId == id }
        assertEquals("2026-12-20", task.dueDate)
    }

    @Test fun rejectsBlankAndOversizedCaptures() = runBlocking<Unit> {
        assertTrue(env.repo.capture("   \n ") is CaptureResult.Rejected)
        assertTrue(env.repo.capture("x".repeat(1_000_001)) is CaptureResult.Rejected)
    }

    @Test fun manualTitleIsKept() {
        val id = capture("Some notes about sourdough hydration ratios and timing.", "Bread notes")
        assertEquals("Bread notes", env.awaitSnapshot { it.byId[id] != null }.byId.getValue(id).entry.title)
    }

    @Test fun autoOrganiseSkipsInbox() {
        env.container.settings.setAutoOrganize(true)
        val id = capture("Kotlin coroutines use structured concurrency to scope background work.")
        assertEquals(EntryStatus.ORGANIZED, env.awaitSnapshot { it.byId[id] != null }.byId.getValue(id).entry.status)
    }

    @Test fun detectsDuplicates() = runBlocking<Unit> {
        val text = "The office Wi-Fi password rotates on the first Monday of every month; ask IT for the new one."
        val first = capture(text)
        env.awaitSnapshot { it.byId[first] != null }
        val second = env.repo.capture(text) as CaptureResult.Saved
        assertEquals(first, second.duplicateOf)
    }

    @Test fun keywordAndSemanticSearch() = runBlocking<Unit> {
        val gpu = capture("My laptop has an RTX 2050 with 4GB VRAM, so only small models fit.")
        capture("Recipe: roast vegetables at 200C for 35 minutes with olive oil.")
        env.awaitSnapshot { it.entries.size == 2 }
        assertEquals(gpu, env.repo.search("RTX").first().doc.id)
        val semantic = env.repo.search("my laptop graphics card")
        assertEquals(gpu, semantic.first().doc.id)
        // prefix match through FTS
        assertTrue(env.repo.search("vegeta").isNotEmpty())
        // filters
        val gpuCat = env.repo.snapshot.value.byId.getValue(gpu).categoryName
        assertTrue(env.repo.search("", SearchFilters(categories = setOf(gpuCat))).all { it.doc.category == gpuCat })
    }

    @Test fun aiProcessingAppliesValidatedResult() = runBlocking<Unit> {
        env.enableAi()
        val id = capture("Compared Qwen 2.5 7B and Llama 3.1 8B in Ollama. Need to write up results by 2026-12-04.")
        assertEquals(listOf(id), env.scheduler.enqueued)
        assertEquals(AiState.QUEUED, env.awaitSnapshot { it.byId[id] != null }.byId.getValue(id).entry.aiState)
        env.provider.replies = listOf(
            """{"title":"Qwen vs Llama local test","summary":"Compared two local models in Ollama.","category":"Artificial Intelligence",
               "subcategory":"Local LLMs","tags":["ollama","qwen"],"primary_type":"research","key_points":["Qwen 2.5 7B vs Llama 3.1 8B"],
               "tasks":[{"text":"Write up results","due_date":"2026-12-04"}],"dates":[{"date":"2026-12-04","source_text":"2026-12-04","is_deadline":true}],
               "related":[{"id":999,"reason":"invented"}],"importance":2,"confidence":0.9}""",
        )
        val outcome = env.repo.processWithAi(id)
        assertEquals(VaultRepository.AiOutcome.Success, outcome)
        val e = env.awaitSnapshot { it.byId[id]?.entry?.aiState == AiState.DONE }.byId.getValue(id)
        assertEquals("Qwen vs Llama local test", e.entry.title)
        assertEquals("Artificial Intelligence", e.categoryName)
        assertEquals("Local LLMs", e.subcategory?.name)
        assertEquals("AI", e.entry.source)
        assertTrue("ollama" in e.tags)
        assertEquals(e.entry.originalText, "Compared Qwen 2.5 7B and Llama 3.1 8B in Ollama. Need to write up results by 2026-12-04.")
        // the AI request carried the capture and was recorded in the usage log
        assertTrue(env.provider.requests.single().messages.last().content.contains("Qwen 2.5 7B"))
        assertTrue(env.container.database.usage().recentList(10).any { it.operation == "ANALYZE" && it.success })
    }

    @Test fun aiFailureKeepsOfflineResult() = runBlocking<Unit> {
        env.enableAi()
        val id = capture("Python list comprehensions are faster than map with lambda in most cases.")
        val before = env.awaitSnapshot { it.byId[id] != null }.byId.getValue(id)
        env.provider.error = AiException(AiException.Kind.RATE_LIMIT, "Too many requests", 429)
        val retry = env.repo.processWithAi(id, attempt = 0, maxAttempts = 3) as VaultRepository.AiOutcome.Failed
        assertTrue(retry.willRetry)
        assertEquals(AiState.QUEUED, env.awaitSnapshot { it.byId[id]?.entry?.aiState == AiState.QUEUED }.byId.getValue(id).entry.aiState)
        val final = env.repo.processWithAi(id, attempt = 2, maxAttempts = 3) as VaultRepository.AiOutcome.Failed
        assertFalse(final.willRetry)
        val after = env.awaitSnapshot { it.byId[id]?.entry?.aiState == AiState.FAILED }.byId.getValue(id)
        assertEquals(before.entry.title, after.entry.title)
        assertEquals(before.categoryName, after.categoryName)
        assertNotNull(after.entry.aiError)
        assertFalse(after.entry.aiError!!.contains("test-key"))
    }

    @Test fun garbageAiResponseFailsSafely() = runBlocking<Unit> {
        env.enableAi()
        val id = capture("Meeting notes: budget review moved to Thursday.")
        env.provider.replies = listOf("Sorry, I can't do that.")
        assertTrue(env.repo.processWithAi(id) is VaultRepository.AiOutcome.Failed)
        val e = env.awaitSnapshot { it.byId[id]?.entry?.aiState == AiState.FAILED }.byId.getValue(id)
        assertEquals("Meeting notes: budget review moved to Thursday.", e.entry.originalText)
    }

    @Test fun editMoveFavouriteApprove() = runBlocking<Unit> {
        val id = capture("Interest rates on savings accounts went up this quarter.")
        val snap = env.awaitSnapshot { it.byId[id] != null }
        val work = snap.topCategories.first { it.name == "Work" }
        env.repo.updateEntry(id, "Savings rates", "Rates rose.", work.id, null, listOf("money", "#Savings")).getOrThrow()
        env.repo.setFavorite(id, true)
        env.repo.approve(id)
        val e = env.awaitSnapshot { it.byId[id]?.entry?.favorite == true && it.byId[id]?.entry?.status == EntryStatus.ORGANIZED }.byId.getValue(id)
        assertEquals("Savings rates", e.entry.title)
        assertEquals("Work", e.categoryName)
        assertEquals(setOf("money", "savings"), e.tags.toSet())
        assertEquals("MANUAL", e.entry.source)
    }

    @Test fun mergeEntriesKeepsAllOriginals() = runBlocking<Unit> {
        val a = capture("Idea: a habit tracker that uses NFC tags on objects.")
        val b = capture("Habit tracker idea follow-up: NFC stickers cost about 30p each.")
        env.awaitSnapshot { it.entries.size == 2 }
        env.repo.mergeEntries(a, listOf(b)).getOrThrow()
        val snap = env.awaitSnapshot { it.byId[b] == null }
        val merged = snap.byId.getValue(a).entry.originalText
        assertTrue(merged.contains("NFC tags on objects"))
        assertTrue(merged.contains("30p each"))
        assertEquals(a, env.container.database.entries().get(b)!!.mergedIntoId)
    }

    @Test fun trashRestoreAndPurge() = runBlocking<Unit> {
        val id = capture("Temporary note to delete.")
        env.awaitSnapshot { it.byId[id] != null }
        env.repo.softDelete(id)
        env.awaitSnapshot { it.byId[id] == null }
        env.repo.restore(id)
        env.awaitSnapshot { it.byId[id] != null }
        env.repo.softDelete(id)
        env.repo.purge(id)
        assertNull(env.container.database.entries().get(id))
    }

    @Test fun categoryManagement() = runBlocking<Unit> {
        val id = capture("Kubernetes pods restart when liveness probes fail.")
        env.awaitSnapshot { it.byId[id] != null }
        val newId = env.repo.createCategory("Homelab", null).getOrThrow()
        assertTrue(env.repo.createCategory("homelab", null).isFailure) // duplicate names rejected
        val subId = env.repo.createCategory("Servers", newId).getOrThrow()
        env.repo.renameCategory(newId, "Home Lab").getOrThrow()
        val homelab = env.awaitSnapshot { s -> s.category(newId)?.name == "Home Lab" }.category(newId)!!
        env.repo.moveEntry(id, homelab.id, subId)
        env.awaitSnapshot { it.byId[id]?.subcategory?.id == subId }

        val target = env.repo.snapshot.value.topCategories.first { it.name == "Technology" }
        env.repo.mergeCategories(newId, target.id).getOrThrow()
        val afterMerge = env.awaitSnapshot { it.category(newId) == null }
        assertEquals("Technology", afterMerge.byId.getValue(id).categoryName)

        val tech = afterMerge.topCategories.first { it.name == "Technology" }
        env.repo.deleteCategory(tech.id).getOrThrow()
        val afterDelete = env.awaitSnapshot { it.category(tech.id) == null }
        assertNotNull("entries survive category deletion", afterDelete.byId[id])
        assertEquals(DefaultTaxonomy.UNCATEGORIZED, afterDelete.byId.getValue(id).categoryName)
        // Uncategorized itself cannot be deleted
        val unc = afterDelete.topCategories.first { it.name == DefaultTaxonomy.UNCATEGORIZED }
        assertTrue(env.repo.deleteCategory(unc.id).isFailure)
    }

    @Test fun tasksAndLinks() = runBlocking<Unit> {
        val a = capture("Plan the garden layout for spring.")
        val b = capture("Order seeds for tomatoes and basil.")
        env.awaitSnapshot { it.entries.size == 2 }
        env.repo.addTask(a, "Measure the beds", "2026-12-10").getOrThrow()
        assertTrue(env.repo.addTask(a, "Bad date", "10/12/2026").isFailure)
        env.repo.addManualLink(a, b)
        val snap = env.awaitSnapshot { s -> s.tasks.any { it.text == "Measure the beds" } && s.links.any { it.kind == "MANUAL" } }
        val t = snap.tasks.first { it.text == "Measure the beds" }
        env.repo.setTaskDone(t, true)
        env.awaitSnapshot { s -> s.tasks.first { it.id == t.id }.done }
        env.repo.removeLink(a, b)
        env.awaitSnapshot { s -> s.links.none { it.kind == "MANUAL" } }
    }

    @Test fun offlineAssistantCitesVault() = runBlocking<Unit> {
        val id = capture("My laptop has an RTX 2050 GPU with 4GB of VRAM.")
        env.awaitSnapshot { it.byId[id] != null }
        val answer = env.repo.ask("What graphics card does my laptop have?")
        assertEquals("ASSISTANT", answer.role)
        assertFalse(answer.usedAi)
        assertTrue(id in answer.citedIds)
        val empty = env.repo.ask("What is the capital of Peru?")
        assertTrue(empty.citedIds.isEmpty() || empty.content.isNotBlank())
    }

    @Test fun aiAssistantDropsInventedCitations() = runBlocking<Unit> {
        val id = capture("Project Falcon: rewrite the billing service in Kotlin by March.")
        env.awaitSnapshot { it.byId[id] != null }
        env.enableAi()
        env.provider.replies = listOf("You are working on Project Falcon [#$id], and also Project Zeus [#99999].")
        val answer = env.repo.ask("What projects am I working on?")
        assertTrue(answer.usedAi)
        assertEquals(listOf(id), answer.citedIds)
        assertFalse(answer.content.contains("99999"))
    }

    @Test fun statsAreComputedFromData() {
        env.container.settings.setAutoOrganize(false)
        capture("Need to call the dentist tomorrow.")
        capture("Rust ownership prevents data races at compile time.")
        val snap = env.awaitSnapshot { it.entries.size == 2 }
        val s = env.repo.stats(snap)
        assertEquals(2, s.total)
        assertEquals(2, s.inbox)
        assertEquals(snap.tasks.count { !it.done }, s.tasksOpen)
        assertEquals(snap.entries.sumOf { it.entry.originalText.length.toLong() }, s.totalCharacters)
    }
}
