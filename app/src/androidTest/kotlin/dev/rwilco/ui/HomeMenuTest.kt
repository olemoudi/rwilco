package dev.rwilco.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import dev.rwilco.BuildConfig
import dev.rwilco.MainActivity
import dev.rwilco.R
import dev.rwilco.RwilcoApplication
import dev.rwilco.model.Action
import dev.rwilco.model.Recurrence
import dev.rwilco.model.RecurrenceUnit
import dev.rwilco.model.Reminder
import dev.rwilco.model.Presence
import dev.rwilco.model.SavedPlace
import dev.rwilco.model.Status
import dev.rwilco.model.ThemeMode
import dev.rwilco.model.Trigger
import dev.rwilco.model.TriggerRule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.util.UUID

/**
 * A held card offers more than a clone: a reminder that rang and was never answered can be put
 * off from Home, a put-off one can be let back to its own moment, and any of them can be kept
 * as a preset with its words as the name.
 *
 * A device test because the menu, the snackbar and the editor it opens are all real screens,
 * and because "posponer" goes through the same door the notification uses.
 */
@RunWith(AndroidJUnit4::class)
class HomeMenuTest {

    @get:Rule(order = 0)
    val notifications: GrantPermissionRule = GrantPermissionRule.grant(
        android.Manifest.permission.POST_NOTIFICATIONS,
        // The place answers are only offered on a phone that could keep one.
        android.Manifest.permission.ACCESS_FINE_LOCATION,
        android.Manifest.permission.ACCESS_COARSE_LOCATION,
        android.Manifest.permission.ACCESS_BACKGROUND_LOCATION,
    )

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<MainActivity>()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val app get() = context.applicationContext as RwilcoApplication

    private fun s(id: Int): String = rule.activity.getString(id)

    private val words = "Sacar la basura"
    private val id = UUID.randomUUID().toString()

    @Before
    fun oneOverdueReminder() = runBlocking {
        app.repository.replaceAll(emptyList())
        // No presets: the last test asserts none was written, and PresetFlowTest leaves its own behind.
        app.settingsStore.update { it.copy(lastSeenVersionCode = BuildConfig.VERSION_CODE, theme = ThemeMode.DARK, presets = emptyList()) }
        val now = app.clock.instant()
        val zone = app.clock.zone
        val anHourAgo = now.minusSeconds(3_600)
        // Rang an hour ago and nobody answered: the one shape "posponer" is an answer to.
        //
        // **And it asked for no card**, which is what keeps it a card on the list (0.141.0): a
        // ring somebody was actually told about is on the "esperando respuesta" card at the top
        // now, and the answers to *that* are on the alert screen, not in this menu. The menu is
        // still about a reminder that rang and was let go, which this one is.
        app.repository.save(
            Reminder(
                id = id,
                text = words,
                rules = listOf(TriggerRule(Trigger.AtDateTime(LocalDateTime.ofInstant(anHourAgo, zone)))),
                actions = emptySet(),
                createdAt = anHourAgo,
                updatedAt = anHourAgo,
                lastFiredAt = anHourAgo,
                armedFor = anHourAgo,
            ),
        )
    }

    private fun holdTheCard() {
        rule.waitUntilShown(words)
        rule.onAllNodesWithText(words, useUnmergedTree = true)[0].performTouchInput { longClick() }
    }

    /**
     * The same menu through the door with a name (0.94.0): the held press was the only way in,
     * and the one place it was taught was the empty screen.
     */
    @Test
    fun theMoreButtonOpensTheSameMenuTheHoldDoes() {
        rule.waitUntilShown(words)
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.card_more, words)).performClick()
        rule.waitUntilShown(s(R.string.home_snooze))
        rule.onNodeWithText(s(R.string.home_menu_done), useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.home_keep_preset), useUnmergedTree = true).assertIsDisplayed()
    }

    /**
     * The words are good for something (0.135.0): a number in them is a row that rings it, a
     * link a row that opens it, and any words at all can be copied — and a card with neither
     * number nor link offers only the copy, because a row for nothing is a row that lies.
     */
    @Test
    fun theMenuOffersWhatTheWordsCanDo() {
        val callThem = "Llamar al dentista 912 345 678 o mirar www.example.com"
        runBlocking {
            val now = app.clock.instant()
            app.repository.save(
                Reminder(id = UUID.randomUUID().toString(), text = callThem, actions = setOf(Action.NOTIFICATION), createdAt = now, updatedAt = now),
            )
        }
        rule.waitUntilShown(callThem)
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.card_more, callThem)).performClick()
        rule.waitUntilShown(s(R.string.menu_copy_text))
        rule.onNodeWithText(rule.activity.getString(R.string.menu_call, "912 345 678"), useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText(rule.activity.getString(R.string.menu_open_link, "example.com"), useUnmergedTree = true).assertIsDisplayed()
        shot("home-menu-words")
        // Taking the copy closes the menu, like every other answer on it.
        rule.onNodeWithText(s(R.string.menu_copy_text), useUnmergedTree = true).performClick()
        rule.waitUntilGone(s(R.string.menu_copy_text))

        // "Sacar la basura" has nothing to ring and nothing to open.
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.card_more, words)).performClick()
        rule.waitUntilShown(s(R.string.menu_copy_text))
        // The rows by their whole label, never by a piece of it: the other card's own words
        // begin "Llamar al…", and it may well be composed behind this menu.
        check(rule.onAllNodesWithText(rule.activity.getString(R.string.menu_call, "912 345 678"), useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) {
            "no number in the words, no row to ring one"
        }
        check(rule.onAllNodesWithText(rule.activity.getString(R.string.menu_open_link, "example.com"), useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) {
            "and no link, no row to open one"
        }
    }

    @Test
    fun aHeldCardCanBePutOffLetBackAndKeptAsAPreset() {
        // Put off: the offer is there because the reminder rang and was let go.
        holdTheCard()
        rule.waitUntilShown(s(R.string.home_snooze))
        rule.onNodeWithText(s(R.string.home_menu_done), useUnmergedTree = true).assertIsDisplayed()
        // "Pausar" is on the card's own pill too; the menu adds a second one.
        check(rule.onAllNodesWithText(s(R.string.card_pause), useUnmergedTree = true).fetchSemanticsNodes().size >= 2) { "the menu should offer pause" }
        shot("home-menu")
        rule.onNodeWithText(s(R.string.home_snooze), useUnmergedTree = true).performClick()
        rule.waitUntilShown(s(R.string.snooze_ten_minutes))
        shot("home-menu-snooze")
        rule.onNodeWithText(s(R.string.snooze_ten_minutes), useUnmergedTree = true).performClick()
        rule.waitUntil(timeoutMillis = 10_000) { runBlocking { app.repository.get(id)?.snoozedUntil != null } }
        rule.waitUntilShown(s(R.string.home_snoozed_until).substringBefore(" %"))

        // Let back: the same card, now put off, offers to cancel it.
        holdTheCard()
        rule.waitUntilShown(s(R.string.home_cancel_snooze))
        rule.onNodeWithText(s(R.string.home_cancel_snooze), useUnmergedTree = true).performClick()
        rule.waitUntil(timeoutMillis = 10_000) { runBlocking { app.repository.get(id)?.snoozedUntil == null } }
        rule.waitUntilShown(s(R.string.home_snooze_cancelled))

        // Kept as a preset: the preset form, with the words as the name and nothing written.
        holdTheCard()
        rule.waitUntilShown(s(R.string.home_keep_preset))
        rule.onNodeWithText(s(R.string.home_keep_preset), useUnmergedTree = true).performClick()
        rule.waitUntilShown(s(R.string.editor_title_new_preset))
        // Twice: as the preset's name and as the wording a reminder made from it starts with.
        check(rule.onAllNodesWithText(words, useUnmergedTree = true).fetchSemanticsNodes().size == 2) { "the words should be the name and the wording" }
        shot("home-keep-preset")
        runBlocking {
            check(app.settingsStore.settings.first().presets.isEmpty()) { "keeping as a preset must not write until Guardar" }
        }
    }

    /**
     * The same card, put off until a place: "al llegar a Casa" is offered beside the clock
     * answers because a place is saved and the phone may keep one, the card then says where
     * it waits, and "quitar el posponer" takes it back like any snooze.
     */
    @Test
    fun aHeldCardCanBePutOffUntilAPlace() {
        runBlocking { app.settingsStore.update { it.copy(savedPlaces = listOf(SavedPlace("Casa", 40.4169, -3.7035, 200))) } }
        holdTheCard()
        rule.waitUntilShown(s(R.string.home_snooze))
        rule.onNodeWithText(s(R.string.home_snooze), useUnmergedTree = true).performClick()
        val arrive = rule.activity.getString(R.string.snooze_arrive_at, "Casa")
        rule.waitUntilShown(arrive)
        // By its opening words: the offer carries the radius it would draw (0.79.0), which is
        // the fix's to know, so the raw template is not what the chip says.
        rule.onNodeWithText(s(R.string.snooze_leave_here).substringBefore(" ("), substring = true, useUnmergedTree = true).assertIsDisplayed()
        shot("home-menu-snooze-place")
        rule.onNodeWithText(arrive, useUnmergedTree = true).performClick()
        rule.waitUntil(timeoutMillis = 10_000) { runBlocking { app.repository.get(id)?.snoozedToPlace != null } }
        // The snackbar says where, and so does the card.
        rule.waitUntilShown(rule.activity.getString(R.string.snooze_until_arrive, "Casa"))
        rule.waitUntilShown(rule.activity.getString(R.string.trigger_arrive_at, "Casa"))

        holdTheCard()
        rule.waitUntilShown(s(R.string.home_cancel_snooze))
        rule.onNodeWithText(s(R.string.home_cancel_snooze), useUnmergedTree = true).performClick()
        rule.waitUntil(timeoutMillis = 10_000) { runBlocking { app.repository.get(id)?.snoozedToPlace == null } }
        runBlocking { app.settingsStore.update { it.copy(savedPlaces = emptyList()) } }
    }

    /**
     * Rung at its own doorway, a held card offers "la próxima vez que llegue a Mercadona": the
     * answer is written and nothing else, the card and the snackbar say it, and "quitar el
     * posponer" takes it back like any snooze.
     */
    @Test
    fun aHeldCardRungAtItsDoorCanBeLeftToTheNextArrival() {
        runBlocking {
            app.settingsStore.update { it.copy(savedPlaces = listOf(SavedPlace("Casa", 40.4169, -3.7035, 200))) }
            val door = Trigger.Location(40.4300, -3.7000, 120, Presence.INSIDE, "Mercadona", onCrossing = true)
            app.repository.save(app.repository.get(id)!!.copy(rules = listOf(TriggerRule(door)), lastFiredRule = 0, armedFor = null))
        }
        holdTheCard()
        rule.waitUntilShown(s(R.string.home_snooze))
        rule.onNodeWithText(s(R.string.home_snooze), useUnmergedTree = true).performClick()
        val next = rule.activity.getString(R.string.snooze_next_arrive, "Mercadona")
        rule.waitUntilShown(next)
        shot("home-menu-snooze-next-time")
        rule.onNodeWithText(next, useUnmergedTree = true).performClick()
        rule.waitUntil(timeoutMillis = 10_000) { runBlocking { app.repository.get(id)?.snoozedToRules == true } }
        assertEquals(null, runBlocking { app.repository.get(id)!!.snoozedToPlace })
        // The snackbar says until when, and the card wears the answer it got.
        rule.waitUntilShown(rule.activity.getString(R.string.snooze_until_next_arrive, "Mercadona"))
        rule.waitUntilShown(next)

        holdTheCard()
        rule.waitUntilShown(s(R.string.home_cancel_snooze))
        rule.onNodeWithText(s(R.string.home_cancel_snooze), useUnmergedTree = true).performClick()
        rule.waitUntil(timeoutMillis = 10_000) { runBlocking { app.repository.get(id)?.snoozedToRules == false } }
        runBlocking { app.settingsStore.update { it.copy(savedPlaces = emptyList()) } }
    }

    /**
     * A reminder that comes back, held before it rings, offers to let one round pass — and the
     * next round is the one after. The card stays: nothing was finished, one Tuesday was skipped.
     */
    @Test
    fun aRecurringCardOffersToSkipItsNextRound() {
        val daily = "Regar las plantas"
        val dailyId = UUID.randomUUID().toString()
        runBlocking {
            val now = app.clock.instant()
            val zone = app.clock.zone
            val tonight = LocalDateTime.ofInstant(now, zone).toLocalDate().atTime(23, 59)
            app.repository.save(
                Reminder(
                    id = dailyId,
                    text = daily,
                    rules = listOf(TriggerRule(Trigger.AtDateTime(tonight))),
                    recurrence = Recurrence.After(1, RecurrenceUnit.DAYS),
                    actions = setOf(Action.NOTIFICATION),
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        }
        rule.waitUntilShown(daily)
        rule.onAllNodesWithText(daily, useUnmergedTree = true)[0].performTouchInput { longClick() }
        rule.waitUntilShown(s(R.string.home_skip))
        shot("home-menu-skip")
        rule.onNodeWithText(s(R.string.home_skip), useUnmergedTree = true).performClick()
        // Dealt with ahead of the ring: the anchor moves, the row stays active.
        rule.waitUntil(timeoutMillis = 10_000) { runBlocking { app.repository.get(dailyId)?.lastDealtAt != null } }
        rule.waitUntilShown(s(R.string.home_skipped))
        check(runBlocking { app.repository.get(dailyId)?.status } == Status.ACTIVE) { "skipping a round must not finish the reminder" }
        // The overdue one from the fixture rang and is owed an answer: no skip for it.
        holdTheCard()
        rule.waitUntilShown(s(R.string.home_snooze))
        check(rule.onAllNodesWithText(s(R.string.home_skip), useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) { "a ring waiting for an answer is answered, not skipped" }
    }

    /**
     * "Pausar hasta un día…" (0.228.0): the calendar opens on tomorrow, the card says until when,
     * the same row then changes the day, and "reanudar" takes the pause and its day away.
     */
    @Test
    fun aHeldCardCanBePausedUntilADay() {
        val tomorrow = app.clock.instant().atZone(app.clock.zone).toLocalDate().plusDays(1)
        holdTheCard()
        rule.waitUntilShown(s(R.string.menu_pause_until))
        shot("home-menu-pause-until")
        rule.onNodeWithText(s(R.string.menu_pause_until), useUnmergedTree = true).performClick()
        rule.waitUntilShown(s(R.string.pause_until_title))
        shot("pause-until-sheet")
        // The card's own pill says "Pause" too; the sheet's button is the last one composed.
        val pause = rule.onAllNodesWithText(s(R.string.card_pause), useUnmergedTree = true)
        pause[pause.fetchSemanticsNodes().size - 1].performClick()
        rule.waitUntil(timeoutMillis = 10_000) { runBlocking { app.repository.get(id)?.pausedUntil == tomorrow } }
        assertEquals(Status.PAUSED, runBlocking { app.repository.get(id)!!.status })
        rule.waitUntilShown(rule.activity.getString(R.string.home_paused_until, s(R.string.relative_tomorrow)))
        shot("home-paused-until")

        holdTheCard()
        rule.waitUntilShown(s(R.string.menu_resume_on))
        // The card's own pill says it too; the menu's is the last one composed.
        val resume = rule.onAllNodesWithText(s(R.string.card_resume), useUnmergedTree = true)
        resume[resume.fetchSemanticsNodes().size - 1].performClick()
        rule.waitUntil(timeoutMillis = 10_000) { runBlocking { app.repository.get(id)?.status == Status.ACTIVE } }
        assertEquals(null, runBlocking { app.repository.get(id)!!.pausedUntil })
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        Thread.sleep(1_000)
        val dir = java.io.File(context.filesDir, "screenshots").apply { mkdirs() }
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        java.io.File(dir, "$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.waitUntilShown(text: String) {
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.waitUntilGone(text: String) {
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
    }
}
