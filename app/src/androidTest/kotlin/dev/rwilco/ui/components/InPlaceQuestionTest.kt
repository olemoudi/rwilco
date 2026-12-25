package dev.rwilco.ui.components

import android.accessibilityservice.AccessibilityService
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.rwilco.R
import dev.rwilco.ui.home.TagRow
import dev.rwilco.ui.home.TagsPanel
import dev.rwilco.ui.theme.RwilcoTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The two questions that used to be a dialog over a dialog (0.229.0), asked where they belong. */
@RunWith(AndroidJUnit4::class)
class InPlaceQuestionTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun s(id: Int, vararg args: Any): String = rule.activity.getString(id, *args)

    @Test
    fun aSheetWithWorkInItAsksAtItsFootAndKeepsTheFormInSight() {
        var dismissed = 0
        rule.setContent {
            RwilcoTheme(haptics = false) {
                SheetScaffold(title = "Sheet", onDismiss = { dismissed++ }, onConfirm = {}, dirty = true) { Text("The form") }
            }
        }
        rule.waitForIdle()
        back()
        shot("sheet-discard")
        rule.onNodeWithText(s(R.string.editor_discard_title)).assertIsDisplayed()
        rule.onNodeWithText("The form").assertIsDisplayed()
        assertEquals(0, dismissed)
        // Back again takes the question back, and so does its button; neither throws anything away.
        back()
        rule.onNodeWithText(s(R.string.sheet_done)).assertIsDisplayed()
        back()
        rule.onNodeWithText(s(R.string.editor_discard_keep)).performClick()
        rule.onNodeWithText(s(R.string.sheet_done)).assertIsDisplayed()
        assertEquals(0, dismissed)
        back()
        rule.onNodeWithText(s(R.string.editor_discard_confirm)).performClick()
        rule.waitUntil(5_000) { dismissed == 1 }
    }

    @Test
    fun removingATagIsAskedInItsOwnRow() {
        val removed = mutableListOf<String>()
        var closed = 0
        rule.setContent {
            RwilcoTheme(haptics = false) {
                TagsPanel(
                    tags = listOf(TagRow("casa", pinned = false, onHome = true), TagRow("coche", pinned = false, onHome = true)),
                    onTogglePin = {}, onRename = { _, _ -> }, onDelete = { removed += it }, onCreate = {}, onDismiss = { closed++ },
                )
            }
        }
        val bin = s(R.string.curate_tag_remove)
        rule.onAllNodesWithContentDescription(bin)[0].performClick()
        rule.onNodeWithText(s(R.string.curate_tag_remove_title, "casa")).assertIsDisplayed()
        rule.onNodeWithText("coche").assertIsDisplayed()
        shot("tags-remove")
        // Back answers the question, not the panel.
        back()
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription(bin).fetchSemanticsNodes().size == 2 }
        assertEquals(0, closed)
        rule.onAllNodesWithContentDescription(bin)[0].performClick()
        rule.onNodeWithText(s(R.string.curate_remove_confirm)).performClick()
        assertEquals(listOf("casa"), removed)
    }

    private fun back() {
        rule.waitForIdle()
        InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        // The key goes round by the system, which Compose's idling knows nothing about.
        Thread.sleep(700)
        rule.waitForIdle()
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        Thread.sleep(500)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val dir = java.io.File(instrumentation.targetContext.filesDir, "screenshots").apply { mkdirs() }
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        java.io.File(dir, "$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}
