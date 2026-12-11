package dev.rwilco.ui

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.rwilco.R
import dev.rwilco.model.Presence
import dev.rwilco.model.Trigger
import dev.rwilco.model.TriggerFamily
import dev.rwilco.ui.alert.AlertContent
import dev.rwilco.ui.alert.AlertScreen
import dev.rwilco.ui.alert.VEIL_TAG
import dev.rwilco.ui.theme.RwilcoTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.LocalTime

/**
 * The privacy guard (0.226.0): a full-screen reminder that comes up covered shows nothing of its
 * words — not the sentence, not its tags, not the number in it — and takes no answer until the
 * words are tapped open; Silence works from the start. Then it is the ordinary alert.
 */
@RunWith(AndroidJUnit4::class)
class AlertVeilTest {

    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val words = "Llamar al urólogo 912 345 678"
    private val content = AlertContent(
        text = words,
        tags = listOf("salud"),
        trigger = Trigger.Location(40.42, -3.70, 150, Presence.INSIDE, "Clínica Norte"),
        family = TriggerFamily.PLACE,
        today = LocalDate.of(2026, 12, 10),
        defaultTime = LocalTime.of(9, 0),
    )

    @Test
    fun coveredWordsAreReadBeforeAnythingAnswers() {
        var veiled by mutableStateOf(true)
        var done = false
        rule.setContent {
            RwilcoTheme(darkTheme = true) {
                AlertScreen(
                    content = content,
                    preview = false,
                    onDone = { done = true },
                    onSnooze = {},
                    onView = {},
                    onAct = {},
                    veiled = veiled,
                    onUnveil = { veiled = false },
                )
            }
        }
        val doneLabel = context.getString(R.string.alert_done)
        // Well past the countdown: what still keeps "Hecho" asleep is the cover, not the second.
        rule.mainClock.advanceTimeBy(3_000)
        rule.waitForIdle()
        assertFalse("the words are not on the screen", rule.onAllNodesWithText(words, substring = true).fetchSemanticsNodes().isNotEmpty())
        assertFalse("nor the tag under them", rule.onAllNodesWithText("salud").fetchSemanticsNodes().isNotEmpty())
        assertFalse("nor the number in them, as a row to call", rule.onAllNodesWithText("912", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertFalse("nor the place that rang it", rule.onAllNodesWithText("Clínica", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertFalse(
            "and nothing answers while they are covered",
            rule.onAllNodes(hasText(doneLabel) and hasClickAction()).fetchSemanticsNodes().isNotEmpty(),
        )
        shot("alert-veiled")

        rule.onNodeWithTag(VEIL_TAG).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(words).assertExists()
        shot("alert-unveiled")
        rule.holdToAnswer(doneLabel)
        rule.waitForIdle()
        assertTrue("uncovered, it is the ordinary alert", done)
    }

    /** 0.227.0: no need to aim at the words — and a button pressed through the cover only uncovers. */
    @Test
    fun aTapAnywhereUncoversAndAnswersNothing() {
        var veiled by mutableStateOf(true)
        var viewed = false
        rule.setContent {
            RwilcoTheme(darkTheme = true) {
                AlertScreen(
                    content = content,
                    preview = false,
                    onDone = {},
                    onSnooze = {},
                    onView = { viewed = true },
                    veiled = veiled,
                    onUnveil = { veiled = false },
                )
            }
        }
        rule.mainClock.advanceTimeBy(3_000)
        rule.waitForIdle()
        rule.onNodeWithText(context.getString(R.string.alert_view)).performTouchInput { click() }
        rule.waitForIdle()
        rule.onNodeWithText(words).assertExists()
        assertFalse("the tap went to the cover, not to the button under it", viewed)
    }

    @Test
    fun silenceDoesNotWaitForTheWords() {
        var silenced = false
        var uncovered = false
        rule.setContent {
            RwilcoTheme(darkTheme = true) {
                AlertScreen(
                    content = content,
                    preview = false,
                    onDone = {},
                    onSnooze = {},
                    onView = {},
                    ringing = true,
                    onSilence = { silenced = true },
                    veiled = true,
                    onUnveil = { uncovered = true },
                )
            }
        }
        rule.onNodeWithText(context.getString(R.string.alert_silence)).performTouchInput { click() }
        rule.waitForIdle()
        assertTrue("the noise is answered with the words still covered", silenced)
        assertFalse("and Silence is the one tap that does not uncover them", uncovered)
    }

    private fun shot(name: String) {
        val dir = File(context.filesDir, "screenshots").apply { mkdirs() }
        val bitmap: Bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
