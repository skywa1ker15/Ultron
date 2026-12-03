package com.ultron.capture

import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ultron.capture.data.InMemorySecretStore
import com.ultron.capture.data.WorkScheduler
import com.ultron.capture.data.db.UltronDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** End-to-end capture → search on a real device/emulator, using an isolated in-memory vault. */
@RunWith(AndroidJUnit4::class)
class CaptureInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var container: AppContainer
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before fun setUp() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as UltronApp
        container = AppContainer(
            app,
            database = UltronDatabase.build(app, inMemory = true),
            secretStore = lazy { InMemorySecretStore() },
            scheduler = object : WorkScheduler {
                override fun enqueueProcessing(entryId: Long) {}
                override fun scheduleDigest(enabled: Boolean) {}
            },
        )
        runBlocking { container.repository.ensureSeeded() }
        app.replaceContainer(container)
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After fun tearDown() { scenario?.close(); container.database.close() }

    @Test fun captureThenFindByMeaning() {
        val note = "My laptop has an RTX 2050 with 4GB of VRAM"
        compose.onNodeWithTag("capture_text").performTextInput(note)
        compose.onNodeWithTag("capture_submit").performClick()
        compose.waitUntil(15_000) { container.repository.snapshot.value.entries.size == 1 }
        val entry = container.repository.snapshot.value.entries.single()
        assertEquals(note, entry.entry.originalText)

        compose.onNodeWithTag("tab_knowledge").performClick()
        compose.onNodeWithTag("search_field").performTextInput("laptop graphics card")
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("result_${entry.id}").fetchSemanticsNodes().isNotEmpty() }
    }
}
