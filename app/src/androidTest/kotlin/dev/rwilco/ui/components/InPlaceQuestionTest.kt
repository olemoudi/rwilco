package dev.rwilco.ui.components

import android.accessibilityservice.AccessibilityService
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.rwilco.R
import dev.rwilco.ui.home.HomeViewModel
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

    @Test
    fun aNewTagIsWrittenInsideThePanel() {
        val created = mutableListOf<String>()
        var closed = 0
        rule.setContent {
            RwilcoTheme(haptics = false) {
                TagsPanel(
                    tags = listOf(TagRow("casa", pinned = false, onHome = true)),
                    onTogglePin = {}, onRename = { _, _ -> }, onDelete = {}, onCreate = { created += it }, onDismiss = { closed++ },
                )
            }
        }
        val title = s(R.string.curate_tags_title)
        rule.onNodeWithText(s(R.string.editor_new_tag)).performClick()
        rule.onNodeWithTag(TAG_NAME_FIELD_TAG).performTextInput("cas")
        // The step stands where the list was: one window, and "casa" offered as already there.
        rule.onNodeWithText(title).assertDoesNotExist()
        rule.onNodeWithText("casa").assertIsDisplayed()
        shot("tags-new")
        rule.onNodeWithText(s(R.string.sheet_cancel)).performClick()
        rule.onNodeWithText(title).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.editor_new_tag)).performClick()
        rule.onNodeWithTag(TAG_NAME_FIELD_TAG).performTextInput("jardín")
        rule.onNodeWithText(s(R.string.sheet_add)).performClick()
        rule.onNodeWithText(title).assertIsDisplayed()
        assertEquals(listOf("jardín"), created)
        // Back with a name half written: the first closes the keyboard at most, none closes the panel.
        rule.onNodeWithText(s(R.string.editor_new_tag)).performClick()
        back()
        if (rule.onAllNodesWithText(title).fetchSemanticsNodes().isEmpty()) back()
        rule.onNodeWithText(title).assertIsDisplayed()
        assertEquals(0, closed)
    }

    @Test
    fun aMergeIsAskedInTheRowEvenAtTheEndOfALongList() {
        val names = (1..20).map { "tag$it" }
        var ask by mutableStateOf<HomeViewModel.TagMergeAsk?>(null)
        var merged = 0
        var closed = 0
        rule.setContent {
            RwilcoTheme(haptics = false) {
                TagsPanel(
                    tags = names.map { TagRow(it, pinned = false, onHome = true) },
                    onTogglePin = {}, onRename = { _, _ -> }, onDelete = {}, onCreate = {}, onDismiss = { closed++ },
                    merging = ask, onMergeConfirm = { merged++ }, onMergeCancel = { ask = null },
                )
            }
        }
        rule.onNodeWithText("tag20").performScrollTo()
        ask = HomeViewModel.TagMergeAsk("tag20", "tag1", 3)
        rule.waitForIdle()
        shot("tags-merge")
        rule.onNodeWithText(s(R.string.curate_tag_merge_title, "tag20", "tag1")).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.curate_tag_merge_confirm)).assertIsDisplayed().performClick()
        assertEquals(1, merged)
        // Back takes the question back and leaves the panel open.
        back()
        assertEquals(null, ask)
        assertEquals(0, closed)
    }

    private fun back() {
        rule.waitForIdle()
        InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        // The key goes round by the system, which Compose's idling knows nothing about.
        Thread.sleep(700)
        // Said at once: with no activity there are no frames, and a waitUntil never times out.
        check(!rule.activity.isFinishing) { "Back closed the screen under the panel" }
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
