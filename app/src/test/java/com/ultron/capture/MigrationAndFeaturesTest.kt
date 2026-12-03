package com.ultron.capture

import android.app.Application
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ultron.capture.core.export.VaultArchive
import com.ultron.capture.data.CaptureResult
import com.ultron.capture.data.ExportFormat
import com.ultron.capture.data.ExportScope
import com.ultron.capture.data.db.UltronDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [34])
class MigrationAndFeaturesTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Application>()

    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), UltronDatabase::class.java, emptyList(), FrameworkSQLiteOpenHelperFactory())

    @Test fun migration1To2KeepsDataAndAddsColumns() {
        val v1 = helper.createDatabase("mig.db", 1)
        v1.execSQL("INSERT INTO categories (id, name, parentId, sortOrder, isSystem, createdAt) VALUES (1, 'Random Knowledge', NULL, 0, 1, 1)")
        v1.execSQL("INSERT INTO categories (id, name, parentId, sortOrder, isSystem, createdAt) VALUES (2, 'Mine', NULL, 1, 0, 1)")
        v1.execSQL(
            "INSERT INTO entries (id, title, titleManual, originalText, summary, keyPoints, categoryId, subcategoryId, primaryType, types, tagsText, status, source, aiState, aiAttempts, importance, favorite, createdAt, updatedAt, viewCount, citationCount, contentHash, captureSource) " +
                "VALUES (7, 'Old note', 0, 'original words stay', '', '[]', 1, NULL, 'NOTE', '[]', '', 'ORGANIZED', 'LOCAL', 'NONE', 0, 1, 1, 100, 100, 0, 0, 'h', 'APP')",
        )
        v1.close()
        val v2 = helper.runMigrationsAndValidate("mig.db", 2, true, UltronDatabase.MIGRATION_1_2)
        v2.query("SELECT originalText, organizedContent, urls, archivedAt, favorite FROM entries WHERE id = 7").use {
            assertTrue(it.moveToFirst())
            assertEquals("original words stay", it.getString(0)); assertEquals("", it.getString(1)); assertEquals("[]", it.getString(2))
            assertTrue(it.isNull(3)); assertEquals(1, it.getInt(4))
        }
        v2.query("SELECT name FROM categories ORDER BY id").use { it.moveToFirst(); assertEquals("General Knowledge", it.getString(0)); it.moveToNext(); assertEquals("Mine", it.getString(0)) }
        v2.execSQL("INSERT INTO activity_log (at, kind, entryId, title, detail) VALUES (1, 'CAPTURED', 7, 't', 'd')")
    }

    @Test fun archiveBulkDuplicateActivityAndOrganisedContent() = runBlocking<Unit> {
        val env = TestEnv(ctx)
        val a = (env.repo.capture("Project plan\n• design the schema\n• write the migration\nDeadline 2026-12-20") as CaptureResult.Saved).id
        val b = (env.repo.capture("Reading list https://example.com/a and https://example.com/b") as CaptureResult.Saved).id
        val c = (env.repo.capture("Grocery run: milk, eggs, bread and coffee beans for the week") as CaptureResult.Saved).id
        env.awaitSnapshot { it.entries.size == 3 }
        val first = env.repo.snapshot.value.byId.getValue(a).entry
        assertTrue(first.organizedContent, first.organizedContent.contains("- design the schema"))
        assertEquals(listOf("https://example.com/a", "https://example.com/b"), env.repo.snapshot.value.byId.getValue(b).entry.urls)

        env.repo.archive(a, true)
        env.awaitSnapshot { it.entries.size == 2 && it.archived.size == 1 }
        assertEquals(a, env.repo.snapshot.value.archived.single().id)
        assertEquals("original text of an archived entry is untouched", first.originalText, env.repo.snapshot.value.byId.getValue(a).entry.originalText)
        env.repo.archive(a, false)
        env.awaitSnapshot { it.entries.size == 3 }

        val copy = env.repo.duplicateEntry(c).getOrThrow()
        env.awaitSnapshot { it.entries.size == 4 }
        val copyE = env.repo.snapshot.value.byId.getValue(copy).entry
        assertEquals(env.repo.snapshot.value.byId.getValue(c).entry.originalText, copyE.originalText)
        assertTrue(copyE.title.startsWith("Copy of "))

        assertEquals(2, env.repo.softDeleteMany(listOf(b, copy)))
        env.awaitSnapshot { it.entries.size == 2 }
        assertEquals(2, env.repo.restoreMany(listOf(b, copy)))
        env.awaitSnapshot { it.entries.size == 4 }

        val kinds = env.container.database.activity().observeRecent().first().map { it.kind }
        assertTrue(kinds.toString(), kinds.containsAll(listOf("CAPTURED", "ORGANISED", "ARCHIVED", "UNARCHIVED", "DUPLICATED", "DELETED", "RESTORED")))
    }

    @Test fun exportsAreVerifiedFilesInEveryFormat() = runBlocking<Unit> {
        val env = TestEnv(ctx)
        val ids = listOf("Kotlin coroutines cheat sheet with structured concurrency notes", "Ideas for a garden irrigation controller", "Quarterly budget review next Friday")
            .map { (env.repo.capture(it) as CaptureResult.Saved).id }
        env.awaitSnapshot { it.entries.size == 3 }
        val ex = env.container.exporter
        ExportFormat.entries.forEach { f ->
            val r = ex.build(ExportScope.Everything, f).getOrThrow()
            assertTrue(f.name, r.file.exists() && r.file.length() > 0); assertEquals(3, r.entryCount); assertTrue(r.displayName.endsWith("." + f.extension))
        }
        val single = ex.build(ExportScope.Single(ids[1]), ExportFormat.MARKDOWN).getOrThrow()
        assertEquals(1, single.entryCount); assertTrue(single.file.readText().contains("garden irrigation"))
        val sel = ex.build(ExportScope.Selected(setOf(ids[0], ids[2])), ExportFormat.ZIP).getOrThrow()
        assertEquals(2, sel.file.inputStream().use { VaultArchive.readVault(it) }.entries.size)
        val cat = env.repo.snapshot.value.byId.getValue(ids[0]).category!!.id
        assertTrue(ex.build(ExportScope.Category(cat), ExportFormat.CSV).getOrThrow().entryCount >= 1)
        assertTrue("empty selection must fail, not claim success", ex.build(ExportScope.Selected(emptySet()), ExportFormat.JSON).isFailure)
        env.repo.softDelete(ids[0]); env.awaitSnapshot { it.entries.size == 2 }
        assertEquals("trash is never exported", 2, ex.build(ExportScope.Everything, ExportFormat.JSON).getOrThrow().entryCount)
    }

    @Test fun lowConfidenceCapturesWaitForReview() = runBlocking<Unit> {
        val env = TestEnv(ctx)
        val id = (env.repo.capture("hmm") as CaptureResult.Saved).id
        env.awaitSnapshot { it.entries.size == 1 }
        val e = env.repo.snapshot.value.byId.getValue(id)
        assertEquals("Uncategorized", e.categoryName)
        assertEquals(com.ultron.capture.data.db.EntryStatus.INBOX, e.entry.status)
    }
}
