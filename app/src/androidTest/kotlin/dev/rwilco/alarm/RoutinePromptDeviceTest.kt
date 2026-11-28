package dev.rwilco.alarm

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import dev.rwilco.RwilcoApplication
import dev.rwilco.geo.PlaceWatchStore
import dev.rwilco.R
import dev.rwilco.model.Crossing
import dev.rwilco.model.Evidence
import dev.rwilco.model.detail
import dev.rwilco.model.FiringKind
import dev.rwilco.model.GeofenceIds
import dev.rwilco.model.PlaceWatchState
import dev.rwilco.model.Presence
import dev.rwilco.model.Recurrence
import dev.rwilco.model.RecurrenceUnit
import dev.rwilco.model.Reminder
import dev.rwilco.model.Transition
import dev.rwilco.model.Trigger
import dev.rwilco.model.TriggerRule
import dev.rwilco.model.routineDone
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration
import java.time.LocalTime
import java.util.UUID

/**
 * A routine's question and a place's reset, through the app's own doors on a real phone: the
 * asking posts a card with its two answers, a doorway that counts as done moves the count and
 * posts the mute word with "deshacer", and the watch reports that doorway as [Crossing.RESETS]
 * — the three halves only a device can answer (see Prompt.kt).
 */
@RunWith(AndroidJUnit4::class)
class RoutinePromptDeviceTest {

    @get:Rule
    val notifications: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = context.applicationContext as RwilcoApplication
    private val manager get() = context.getSystemService(NotificationManager::class.java)

    private val garage = Trigger.Location(40.4169, -3.7035, 200, Presence.OUTSIDE, "Garaje", onCrossing = true)
    private val nine = Trigger.TimeOfDay(LocalTime.of(9, 0))
    private val id = UUID.randomUUID().toString()

    @Before
    fun oneRoutine() = runBlocking {
        // The watch only spends anything with "allow all the time"; handed over, as the watch test does.
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        for (permission in listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
            runCatching { ui.grantRuntimePermission(context.packageName, permission) }
        }
        manager.cancelAll()
        app.repository.replaceAll(emptyList())
        val now = app.clock.instant()
        // Ten days in, so the quiet after the day it was written is long over.
        app.repository.save(
            Reminder(
                id = id,
                text = "Mover el coche",
                tags = listOf("coche"),
                rules = listOf(TriggerRule(garage, resets = true), TriggerRule(nine)),
                recurrence = Recurrence.Since(21, RecurrenceUnit.DAYS),
                // Seventeen days in: the last quarter of its span, the stretch it asks in (0.198.0).
                createdAt = now.minus(Duration.ofDays(17)),
                updatedAt = now.minus(Duration.ofDays(17)),
            ),
        )
        app.placeWatcher.sync()
    }

    @After
    fun tidy() = runBlocking {
        manager.cancelAll()
        app.repository.replaceAll(emptyList())
    }

    private fun posted(titleContains: String): Notification? {
        var found: Notification? = null
        val deadline = System.currentTimeMillis() + 5_000
        while (found == null && System.currentTimeMillis() < deadline) {
            found = manager.activeNotifications
                .firstOrNull { it.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.contains(titleContains) == true }
                ?.notification
            if (found == null) Thread.sleep(50)
        }
        return found
    }

    @Test
    fun theQuestionIsACardWithItsTwoAnswers() = runBlocking {
        app.firing.ask(id, ruleIndex = 1, viaPlace = false)
        val card = posted("Mover el coche")
        assertNotNull("the question was not posted", card)
        // The card asks in the second person; the routines list says it in the first.
        assertEquals(context.getString(R.string.notif_routine_question, "Mover el coche"), card!!.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals(
            listOf(context.getString(R.string.notif_ask_yes), context.getString(R.string.notif_ask_later), context.getString(R.string.notif_ask_when)),
            card.actions.map { it.title.toString() },
        )
        assertNotNull("the question is written down", app.repository.get(id)!!.askedAt)
        // "Sí, ahora" is the same door "hecho" goes through: the count starts again, the card goes.
        app.firing.dismiss(id)
        val after = app.repository.get(id)!!
        assertNotNull(after.lastDealtAt)
        assertTrue(after.routineDone(app.clock.instant(), app.clock.zone))
        assertNull(posted("Mover el coche"))
    }

    @Test
    fun aDoorwayThatCountsAsDoneMovesTheCountAndSaysSoWithAWayBack() = runBlocking {
        val key = GeofenceIds.encode(id, 0, garage)
        // The watch has seen the phone inside the garage; leaving is the crossing the rule waits for.
        app.placeWatcher.remember(key, Transition.ENTER)
        assertEquals(Crossing.RESETS, app.placeWatcher.accept(key, Transition.EXIT))
        app.firing.resetBy(id, ruleIndex = 0)
        val after = app.repository.get(id)!!
        assertNotNull("leaving the garage is the car moving", after.lastDealtAt)
        val notice = posted(context.getString(R.string.notif_reset_title, "Mover el coche"))
        assertNotNull("the mute word about it was not posted", notice)
        // Agreeing is a button of its own, first; the undo beside it.
        assertEquals(listOf(context.getString(R.string.notif_reset_confirm), context.getString(R.string.common_undo)), notice!!.actions.map { it.title.toString() })
        // Deshacer: the count goes back to where it ran from, which was the day it was written.
        app.firing.undoReset(id, previous = null)
        assertNull(app.repository.get(id)!!.lastDealtAt)
        // Done again, and out again a moment later: the second leaving is inside the quiet
        // after the first and says nothing new.
        app.firing.resetBy(id, ruleIndex = 0)
        val first = app.repository.get(id)!!.lastDealtAt
        assertNotNull(first)
        app.firing.resetBy(id, ruleIndex = 0)
        assertEquals(first, app.repository.get(id)!!.lastDealtAt)
    }

    /**
     * «Hacer otra rutina cuenta también» (0.217.0): a "hecho" on «Lavar el coche» counts «Mover el
     * coche» done by itself, with the mute word — and goes no further than that one hop. A routine
     * that asks first gets the question, and its «sí» is the reset, dated to when it was seen; a
     * «no» writes only that it was declined.
     */
    @Test
    fun aHechoOnAnotherRoutineCountsByItselfOrAsksFirst() = runBlocking {
        val now = app.clock.instant()
        fun routine(rid: String, text: String, evidence: List<Evidence> = emptyList()) = Reminder(
            id = rid,
            text = text,
            recurrence = Recurrence.Since(21, RecurrenceUnit.DAYS, evidence = evidence),
            createdAt = now.minus(Duration.ofDays(17)),
            updatedAt = now.minus(Duration.ofDays(17)),
        )
        val wash = UUID.randomUUID().toString()
        val tyres = UUID.randomUUID().toString()
        val beyond = UUID.randomUUID().toString()
        app.repository.save(routine(wash, "Lavar el coche"))
        val car = app.repository.get(id)!!
        app.repository.save(car.copy(recurrence = Recurrence.Since(21, RecurrenceUnit.DAYS, evidence = listOf(Evidence.OtherRoutine("e1", wash, "Lavar el coche")))))
        val asks = Evidence.OtherRoutine("e2", wash, "Lavar el coche", confirm = true)
        app.repository.save(routine(tyres, "Mirar las ruedas", listOf(asks)))
        // Named after the car, which is itself only counted by another routine: one hop, no more.
        app.repository.save(routine(beyond, "Limpiar el garaje", listOf(Evidence.OtherRoutine("e3", id, "Mover el coche"))))

        app.firing.dismiss(wash)
        assertNotNull("doing the wash moves the car", app.repository.get(id)!!.lastDealtAt)
        assertEquals(FiringKind.RESET, app.repository.historyAsWritten(id).last().kind)
        val notice = posted(context.getString(R.string.notif_reset_title, "Mover el coche"))
        assertNotNull("the mute word about it was not posted", notice)
        assertEquals(context.getString(R.string.notif_reset_routine, "Lavar el coche"), notice!!.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertNull("one hop: the garage is not counted by the car being counted", app.repository.get(beyond)!!.lastDealtAt)

        // Asking first: nothing written, a card with two answers.
        assertNull(app.repository.get(tyres)!!.lastDealtAt)
        val question = posted(context.getString(R.string.notif_vouch_title, "Mirar las ruedas"))
        assertNotNull("the «¿lo cuento?» card was not posted", question)
        assertEquals(listOf(context.getString(R.string.notif_vouch_yes), context.getString(R.string.notif_vouch_no)), question!!.actions.map { it.title.toString() })
        val seenAt = app.clock.instant().minus(Duration.ofMinutes(5)).truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
        app.firing.confirmVouch(tyres, asks.detail(), ruleIndex = null, at = seenAt)
        assertEquals(seenAt, app.repository.get(tyres)!!.lastDealtAt)
        assertEquals(FiringKind.RESET, app.repository.historyAsWritten(tyres).last().kind)
        // A second yes to the same card is refused: done since.
        app.firing.confirmVouch(tyres, asks.detail(), ruleIndex = null, at = seenAt.minus(Duration.ofMinutes(1)))
        assertEquals(seenAt, app.repository.get(tyres)!!.lastDealtAt)
        // And a no is a line, nothing more.
        app.firing.declineVouch(tyres, asks.detail(), ruleIndex = null)
        assertEquals(FiringKind.DECLINED, app.repository.historyAsWritten(tyres).last().kind)
        assertEquals(seenAt, app.repository.get(tyres)!!.lastDealtAt)
    }

    /**
     * The car's Bluetooth (B2, 0.218.0): what the link receiver hands the firing — a vouch dated
     * to the disconnect — counts the routine done at that moment, with the device named in the
     * mute word; and a vouch older than the last "hecho" is refused.
     */
    @Test
    fun aDeviceThatVouchesDatesTheHechoToTheLink() = runBlocking {
        val car = app.repository.get(id)!!
        val device = Evidence.Bluetooth("bt", "AA:BB:CC:DD:EE:FF", "Mi coche", minMinutes = 10)
        app.repository.save(car.copy(recurrence = Recurrence.Since(21, RecurrenceUnit.DAYS, evidence = listOf(device))))
        // Seen a month ago, on a span of three weeks: dated there it would be owed again at once.
        app.firing.vouchBy(id, "bt", app.clock.instant().minus(Duration.ofDays(30)))
        assertNull("too old to answer anything", app.repository.get(id)!!.lastDealtAt)
        val at = app.clock.instant().minus(Duration.ofMinutes(3)).truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
        app.firing.vouchBy(id, "bt", at)
        assertEquals(at, app.repository.get(id)!!.lastDealtAt)
        val notice = posted(context.getString(R.string.notif_reset_title, "Mover el coche"))
        assertEquals(context.getString(R.string.notif_reset_bluetooth, "Mi coche"), notice!!.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        app.firing.vouchBy(id, "bt", at.minus(Duration.ofMinutes(30)))
        assertEquals(at, app.repository.get(id)!!.lastDealtAt)
    }

    /**
     * "Mirar antes de molestar" (A3, B5; 0.219.0): a call in the phone's own log, after the count
     * began, with the routine's number and long enough, counts it done — dated to when the call
     * ended — on the hourly read and before a question is put; the question then is not put.
     */
    @Test
    fun aCallInTheLogCountsTheRoutineBeforeItAsks() = runBlocking {
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        ui.grantRuntimePermission(context.packageName, Manifest.permission.READ_CALL_LOG)
        val car = app.repository.get(id)!!
        // A number of this run's own: the emulator's log outlives a run, and the shell cannot be
        // counted on to clear it from here.
        val number = "6" + (10_000_000 + kotlin.random.Random.nextInt(89_999_999)).toString()
        val call = Evidence.Call("call", listOf("+34 $number"), "Ana", minSeconds = 60)
        app.repository.save(car.copy(recurrence = Recurrence.Since(21, RecurrenceUnit.DAYS, evidence = listOf(call))))
        // The shell may write the call log; the app only reads it. Two minutes, ended ten minutes ago.
        val start = app.clock.instant().minus(Duration.ofMinutes(12)).truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
        // The emulator's log outlives a run: what an earlier one wrote goes first (a test device's log).
        // Read to the end, so the insert has finished before the app reads the log.
        fun shell(command: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command)).use { it.readBytes() }
        shell(
            "content insert --uri content://call_log/calls --bind number:s:$number --bind duration:i:120 --bind type:i:2 --bind date:l:${start.toEpochMilli()} --bind new:i:0",
        )
        // A question about to be put finds it first: no card, and the count runs from the call.
        app.firing.ask(id, ruleIndex = 1, viaPlace = false)
        assertEquals(start.plusSeconds(120), app.repository.get(id)!!.lastDealtAt)
        assertNull("no question about a thing already done", posted(context.getString(R.string.notif_routine_question, "Mover el coche")))
        assertEquals(context.getString(R.string.notif_reset_call, "Ana"), posted(context.getString(R.string.notif_reset_title, "Mover el coche"))!!.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        // Read again on the hourly round: the same call is the round already counted.
        app.firing.lookForEvidence()
        assertEquals(1, app.repository.historyAsWritten(id).count { it.kind == FiringKind.RESET })
    }

    /**
     * «¿Cuándo lo haces?» (D2, 0.222.0): a moment before the deadline is kept and quiets the
     * rules' questions; at it, one question worded as the promise is put and the plan is spent; a
     * moment past the deadline is a put-off instead.
     */
    @Test
    fun aPlanQuietsTheQuestionsAndIsAskedOnceAtIt() = runBlocking {
        val soon = app.clock.instant().plus(Duration.ofHours(2))
        assertEquals(ReminderFiring.Planned.PLANNED, app.firing.plan(id, soon))
        val planned = app.repository.get(id)!!
        assertEquals(soon.truncatedTo(java.time.temporal.ChronoUnit.MILLIS), planned.plannedAt)
        assertEquals(FiringKind.PLANNED, app.repository.historyAsWritten(id).last().kind)
        // The rule's question before it: dropped.
        app.firing.ask(id, ruleIndex = 1, viaPlace = false)
        assertNull(posted(context.getString(R.string.notif_routine_question, "Mover el coche")))
        // At it (brought forward here): the promise is the question, with «¿Cuándo?» beside it.
        app.repository.setPlannedAt(id, app.clock.instant().minusSeconds(5))
        app.firing.ask(id, ruleIndex = null, viaPlace = false)
        val card = posted(context.getString(R.string.notif_plan_question, "Mover el coche"))
        assertNotNull("the plan's question was not posted", card)
        assertEquals(context.getString(R.string.notif_ask_when), card!!.actions.last().title.toString())
        assertNotNull(app.repository.get(id)!!.askedAt)
        // Past the deadline it is not a plan: put off instead.
        val late = app.clock.instant().plus(Duration.ofDays(30))
        assertEquals(ReminderFiring.Planned.PUT_OFF, app.firing.plan(id, late))
        assertEquals(late.truncatedTo(java.time.temporal.ChronoUnit.MILLIS), app.repository.get(id)!!.snoozedUntil)
        // And a "hecho" takes the plan with it.
        app.firing.dismiss(id)
        assertNull(app.repository.get(id)!!.plannedAt)
    }

    /**
     * The battery audit (0.224.0): the Bluetooth link receiver is off until some active routine
     * names a device, and off again when none does — enabled, it wakes the app for every earbud.
     */
    @Test
    fun theLinkReceiverIsOnOnlyWhileARoutineNamesADevice() = runBlocking {
        val component = android.content.ComponentName(context, dev.rwilco.evidence.BluetoothLinkReceiver::class.java)
        fun state() = context.packageManager.getComponentEnabledSetting(component)
        fun waitFor(wanted: Int) {
            val deadline = System.currentTimeMillis() + 5_000
            while (state() != wanted && System.currentTimeMillis() < deadline) Thread.sleep(100)
        }
        waitFor(android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
        assertEquals("no routine names a device", android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED, state())
        val car = app.repository.get(id)!!
        app.repository.save(car.copy(recurrence = Recurrence.Since(21, RecurrenceUnit.DAYS, evidence = listOf(Evidence.Bluetooth("bt", "AA:BB:CC:DD:EE:FF", "Coche")))))
        waitFor(android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
        assertEquals(android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED, state())
        app.repository.save(car)
        waitFor(android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
        assertEquals(android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED, state())
    }

    /**
     * "La compra": two places that only count together (0.216.0). The first one crossed is a line
     * in the history and nothing else — no count moved, nothing in the shade — the same crossing
     * reported twice is still one, and the second place completes the round: the count starts
     * again and the mute word names both.
     */
    @Test
    fun twoPlacesThatCountTogetherAreOneHechoWhenTheSecondIsCrossed() = runBlocking {
        val shop = UUID.randomUUID().toString()
        val greengrocer = Trigger.Location(40.4170, -3.7036, 80, Presence.INSIDE, "Frutería", onCrossing = true)
        val bakery = Trigger.Location(40.4180, -3.7046, 80, Presence.OUTSIDE, "Panadería", onCrossing = true)
        val now = app.clock.instant()
        app.repository.save(
            Reminder(
                id = shop,
                text = "La compra",
                rules = listOf(TriggerRule(greengrocer, resets = true), TriggerRule(nine), TriggerRule(bakery, resets = true)),
                recurrence = Recurrence.Since(7, RecurrenceUnit.DAYS, allPlacesWithinMinutes = 120),
                createdAt = now.minus(Duration.ofDays(6)),
                updatedAt = now.minus(Duration.ofDays(6)),
            ),
        )
        app.firing.resetBy(shop, ruleIndex = 0)
        assertNull("one shop of two is not the deed", app.repository.get(shop)!!.lastDealtAt)
        assertEquals(listOf(FiringKind.VISITED), app.repository.historyAsWritten(shop).map { it.kind })
        assertNull("nothing in the shade for a visit", posted(context.getString(R.string.notif_reset_title, "La compra")))
        // The fence and the watch report the same arrival minutes apart: one line, not two.
        app.firing.resetBy(shop, ruleIndex = 0)
        assertEquals(1, app.repository.historyAsWritten(shop).count { it.kind == FiringKind.VISITED })

        app.firing.resetBy(shop, ruleIndex = 2)
        val after = app.repository.get(shop)!!
        assertNotNull("both shops are the deed", after.lastDealtAt)
        assertEquals(listOf(FiringKind.VISITED, FiringKind.RESET), app.repository.historyAsWritten(shop).map { it.kind })
        val notice = posted(context.getString(R.string.notif_reset_title, "La compra"))
        assertNotNull("the mute word about it was not posted", notice)
        assertEquals(
            context.getString(R.string.notif_reset_all, "Frutería, Panadería"),
            notice!!.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
        )
    }

    /**
     * The reset's undo does not roll the count back past a "hecho" given by hand after it
     * (0.156.0). It used to: the guard compared the moment the count ran from before the reset
     * with the count as it stood, and the first is always the older, so nothing was ever refused.
     */
    @Test
    fun aResetUndoneAfterAHechoByHandLeavesTheHechoStanding() = runBlocking {
        val key = GeofenceIds.encode(id, 0, garage)
        app.placeWatcher.remember(key, Transition.ENTER)
        assertEquals(Crossing.RESETS, app.placeWatcher.accept(key, Transition.EXIT))
        val line = app.firing.resetBy(id, ruleIndex = 0)
        assertNotNull("the reset wrote its line", line)
        // Done by hand a moment later, before the card was tapped.
        app.firing.dismiss(id)
        val byHand = app.repository.get(id)!!.lastDealtAt
        assertNotNull(byHand)
        app.firing.undoReset(id, previous = null, line = line)
        assertEquals("the undo took back a hecho given by hand", byHand, app.repository.get(id)!!.lastDealtAt)
        // The watch's memory is reset for the next test.
        PlaceWatchStore(context).write(PlaceWatchState())
    }

    @Test
    fun aDoorwayThatAsksIsReportedAsAQuestionByTheWatch() = runBlocking {
        val asks = app.repository.get(id)!!.let { it.copy(rules = listOf(TriggerRule(garage), it.rules[1])) }
        app.repository.save(asks)
        app.placeWatcher.sync()
        val key = GeofenceIds.encode(id, 0, garage)
        app.placeWatcher.remember(key, Transition.ENTER)
        assertEquals(Crossing.ASKS, app.placeWatcher.accept(key, Transition.EXIT))
        app.firing.ask(id, ruleIndex = 0, viaPlace = true)
        assertNotNull(posted("Mover el coche"))
        // And the same doorway a minute later is the same question, not a second one.
        val askedAt = app.repository.get(id)!!.askedAt
        app.firing.ask(id, ruleIndex = 0, viaPlace = true)
        assertEquals(askedAt, app.repository.get(id)!!.askedAt)
        // The watch's memory is reset for the next test.
        PlaceWatchStore(context).write(PlaceWatchState())
    }
}
