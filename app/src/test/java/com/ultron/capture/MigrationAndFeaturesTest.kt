package com.ultron.capture

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ultron.capture.core.export.VaultArchive
import com.ultron.capture.data.CaptureResult
import com.ultron.capture.data.ExportFormat
import com.ultron.capture.data.ExportScope
import com.ultron.capture.data.db.UltronDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [34])
class MigrationAndFeaturesTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Application>()

    /** Builds a real v1 database from the committed schema export, so the migration runs on genuine v1 structure. */
    private fun createV1(name: String, data: (android.database.sqlite.SQLiteDatabase) -> Unit) {
        val schema = java.io.File("schemas/com.ultron.capture.data.db.UltronDatabase/1.json").readText()
        val db = org.json.JSONObject(schema).getJSONObject("database")
        val file = ctx.getDatabasePath(name).also { it.parentFile?.mkdirs(); it.delete() }
        val sql = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null)
        sql.execSQL("PRAGMA foreign_keys = OFF")
        val entities = db.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            val table = e.getString("tableName")
            sql.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
            e.optJSONArray("indices")?.let { ix -> for (j in 0 until ix.length()) sql.execSQL(ix.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table)) }
            e.optJSONArray("contentSyncTriggers")?.let { t -> for (j in 0 until t.length()) sql.execSQL(t.getString(j)) }
        }
        db.getJSONArray("setupQueries").let { q -> for (i in 0 until q.length()) sql.execSQL(q.getString(i)) }
        data(sql)
        sql.version = 1
        sql.close()
    }

    @Test fun migration1To2KeepsDataAndAddsColumns() = runBlocking<Unit> {
        createV1("mig.db") { v1 ->
            v1.execSQL("INSERT INTO categories (id, name, parentId, sortOrder, isSystem, createdAt) VALUES (1, 'Random Knowledge', NULL, 0, 1, 1)")
            v1.execSQL("INSERT INTO categories (id, name, parentId, sortOrder, isSystem, createdAt) VALUES (2, 'Mine', NULL, 1, 0, 1)")
            v1.execSQL(
                "INSERT INTO entries (id, title, titleManual, originalText, summary, keyPoints, categoryId, subcategoryId, primaryType, types, tagsText, status, source, aiState, aiAttempts, importance, favorite, createdAt, updatedAt, viewCount, citationCount, contentHash, captureSource) " +
                    "VALUES (7, 'Old note', 0, 'original words stay', '', '[]', 1, NULL, 'NOTE', '[]', '', 'ORGANIZED', 'LOCAL', 'NONE', 0, 1, 1, 100, 100, 0, 0, 'h', 'APP')",
            )
        }
        // Room validates the migrated structure against the v2 schema when it opens the file.
        val db = androidx.room.Room.databaseBuilder(ctx, UltronDatabase::class.java, "mig.db").addMigrations(UltronDatabase.MIGRATION_1_2).allowMainThreadQueries().build()
        try {
            val e = db.entries().get(7)!!
            assertEquals("original words stay", e.originalText); assertEquals("", e.organizedContent); assertEquals(emptyList<String>(), e.urls)
            assertNull(e.archivedAt); assertTrue(e.favorite)
            assertEquals(listOf("General Knowledge", "Mine"), db.categories().all().map { it.name }.sorted())
            db.activity().insert(com.ultron.capture.data.db.ActivityEntity(at = 1, kind = "CAPTURED", entryId = 7, title = "t"))
            assertEquals(1, db.activity().count())
        } finally { db.close() }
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
