package com.ultron.capture

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ultron.capture.data.db.EntryStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Drives the real MainActivity UI against an in-memory vault. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h3000dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CaptureFlowUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var env: TestEnv
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before fun setUp() {
        val app = ApplicationProvider.getApplicationContext<UltronApp>()
        env = TestEnv(app)
        app.replaceContainer(env.container)
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After fun tearDown() { scenario?.close(); env.close() }

    private fun waitForText(text: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test fun captureFromHomeAppearsInHistoryAndCanBeApproved() {
        val note = "My laptop has an RTX 2050 graphics card with 4GB VRAM"
        compose.onNodeWithTag("capture_text").performTextInput(note)
        compose.onNodeWithTag("capture_submit").performClick()
        compose.waitUntil(10_000) { env.repo.snapshot.value.entries.size == 1 }
        val entry = env.repo.snapshot.value.entries.single()
        assertEquals(note, entry.entry.originalText)
        waitForText(entry.entry.title)

        // open the inbox and approve
        compose.onNodeWithTag("open_settings").assertIsDisplayed()
        compose.onNodeWithText("awaiting your review", substring = true).performClick()
        compose.onNodeWithTag("approve_${entry.id}").performClick()
        compose.waitUntil(10_000) { env.repo.snapshot.value.entries.single().entry.status == EntryStatus.ORGANIZED }
    }

    @Test fun quickCaptureSheetAndSemanticSearch() {
        compose.onNodeWithTag("fab_capture").performClick()
        compose.onNodeWithTag("quick_capture_text").performTextInput("Upgraded the laptop GPU drivers for the RTX 2050")
        compose.onNodeWithTag("quick_capture_submit").performClick()
        compose.waitUntil(10_000) { env.repo.snapshot.value.entries.size == 1 }
        val id = env.repo.snapshot.value.entries.single().id
        compose.onNodeWithTag("entry_title").assertIsDisplayed()
        compose.onNodeWithTag("original_text").assertIsDisplayed()

        compose.runOnUiThread { scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() } }
        compose.onNodeWithTag("tab_search").performClick()
        compose.onNodeWithTag("search_field").performTextInput("graphics card")
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("result_$id").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun allTabsRender() {
        listOf("vault" to "Knowledge Vault", "connections" to "Connections", "assistant" to "Assistant", "search" to "Search", "home" to "ULTRON").forEach { (tab, title) ->
            compose.onNodeWithTag("tab_$tab").performClick()
            waitForText(title)
        }
    }
}
