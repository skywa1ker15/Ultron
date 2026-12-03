package com.ultron.capture

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ultron.capture.core.export.VaultArchive
import com.ultron.capture.core.export.VaultCodec
import com.ultron.capture.data.CaptureResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [34])
class BackupTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Application>()

    @Test fun backupZipRoundTripRestoresEverything() = runBlocking<Unit> {
        val source = TestEnv(ctx)
        val texts = listOf(
            "Need to file the tax return by 2027-01-31. Accountant is Jane.",
            "Llama 3.1 8B runs at 20 tokens/s on my RTX 2050 laptop.",
            "Idea: a browser extension that saves highlights straight into Ultron.",
        )
        val ids = texts.map { (source.repo.capture(it) as CaptureResult.Saved).id }
        source.awaitSnapshot { it.entries.size == 3 }
        source.repo.setFavorite(ids[1], true)
        source.repo.addManualLink(ids[1], ids[2])
        val custom = source.repo.createCategory("Side Projects", null).getOrThrow()
        source.repo.moveEntry(ids[2], custom, null)
        source.awaitSnapshot { s -> s.byId[ids[2]]?.category?.id == custom && s.byId[ids[1]]?.entry?.favorite == true }

        val zip = ByteArrayOutputStream().also { source.container.backup.writeBackupZip(it, includeDatabase = false) }.toByteArray()
        val names = ZipInputStream(ByteArrayInputStream(zip)).use { z -> generateSequence { z.nextEntry }.map { it.name }.toList() }
        assertTrue("vault.json" in names)
        assertTrue(names.any { it.endsWith(".md") })

        val vault = VaultArchive.readVault(ByteArrayInputStream(zip))
        val target = TestEnv(ctx)
        target.container.backup.restore(vault)
        val snap = target.awaitSnapshot { s ->
            s.entries.size == 3 && s.links.isNotEmpty() && s.entries.all { it.entry.categoryId == null || it.category != null }
        }
        assertEquals(texts.toSet(), snap.entries.map { it.entry.originalText }.toSet())
        assertTrue(snap.entries.single { it.entry.originalText == texts[1] }.entry.favorite)
        assertEquals("Side Projects", snap.entries.single { it.entry.originalText == texts[2] }.categoryName)
        assertTrue(snap.links.any { it.kind == "MANUAL" })
        source.close(); target.close()
    }

    @Test fun jsonExportNeverContainsApiKeys() = runBlocking<Unit> {
        val env = TestEnv(ctx)
        env.enableAi()
        env.repo.capture("A note that should be exported.")
        env.awaitSnapshot { it.entries.size == 1 }
        val json = ByteArrayOutputStream().also { env.container.backup.writeJson(it) }.toString(Charsets.UTF_8.name())
        assertTrue(json.contains("A note that should be exported."))
        assertTrue(!json.contains("test-key"))
        assertEquals(1, VaultCodec.decode(json).entries.size)
        env.close()
    }
}
