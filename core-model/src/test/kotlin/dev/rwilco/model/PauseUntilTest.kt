package dev.rwilco.model

import dev.rwilco.model.Fixtures.defaultTime
import dev.rwilco.model.Fixtures.local
import dev.rwilco.model.Fixtures.zone
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * "Pausar hasta el viernes" (0.228.0): when the pause ends, and what it leaves to ring.
 *
 * Calendar: 2026-11-03 is a Tuesday, 2026-11-06 a Friday.
 */
class PauseUntilTest {

    private val now = local(2026, 11, 3, 12, 0)
    private val friday = LocalDate.of(2026, 11, 6)
    private val midnight = local(2026, 11, 6, 0, 0)
    private val waking = local(2026, 11, 6, 8, 0)

    private fun row(vararg triggers: Trigger, recurrence: Recurrence = Recurrence.None) = Reminder(
        id = "pause", text = "x", rules = triggers.map { TriggerRule(it) }, recurrence = recurrence,
        createdAt = local(2026, 11, 1, 12, 0), updatedAt = local(2026, 11, 1, 12, 0),
    )

    private fun at(day: Int, hour: Int) = Trigger.AtDateTime(LocalDateTime.of(2026, 11, day, hour, 0))
    private fun home(onCrossing: Boolean) = Trigger.Location(40.4, -3.7, 200, Presence.INSIDE, "Casa", onCrossing = onCrossing)
    private val every8h = Recurrence.After(8, RecurrenceUnit.HOURS)

    @Test
    fun `what rings at its own hour comes back with the whole day named`() {
        assertEquals(midnight, row(at(9, 7)).pauseEndsOn(friday, zone))
        assertEquals(midnight, row(home(onCrossing = true)).pauseEndsOn(friday, zone))
    }

    @Test
    fun `what would ring because it was lifted waits for the hour somebody is up`() {
        assertEquals(waking, row(home(onCrossing = false)).pauseEndsOn(friday, zone))
        assertEquals(waking, row(recurrence = every8h).pauseEndsOn(friday, zone))
        assertEquals(waking, row(at(2, 9), recurrence = every8h).pauseEndsOn(friday, zone))
        assertEquals(waking, row(recurrence = Recurrence.Since(21, RecurrenceUnit.DAYS)).pauseEndsOn(friday, zone))
    }

    @Test
    fun `only a pause standing with a day on it ends by itself`() {
        val paused = row(at(9, 7)).copy(status = Status.PAUSED, pausedAt = now, pausedUntil = friday)
        assertEquals(midnight, paused.pauseEndsAt(zone))
        assertNull(paused.copy(pausedUntil = null).pauseEndsAt(zone))
        assertNull(paused.copy(status = Status.ACTIVE).pauseEndsAt(zone))
        assertNull(paused.copy(status = Status.DONE).pauseEndsAt(zone))
    }

    @Test
    fun `a moment on the day itself is still ahead, midnight included`() {
        assertFalse(row(at(6, 7)).pauseLeavesNothing(friday, now, zone, defaultTime))
        assertFalse(row(at(6, 0)).pauseLeavesNothing(friday, now, zone, defaultTime))
    }

    @Test
    fun `a date that falls inside the pause is said to be lost, and so is a snooze to one`() {
        assertTrue(row(at(5, 9)).pauseLeavesNothing(friday, now, zone, defaultTime))
        val snoozed = row(at(2, 9)).copy(lastFiredAt = local(2026, 11, 2, 9, 0), snoozedUntil = local(2026, 11, 4, 9, 0))
        assertTrue(snoozed.pauseLeavesNothing(friday, now, zone, defaultTime))
    }

    @Test
    fun `nothing is said of what comes back, waits at a place, or had nothing left anyway`() {
        assertFalse(row(recurrence = every8h).pauseLeavesNothing(friday, now, zone, defaultTime))
        assertFalse(row(at(5, 9), home(onCrossing = true)).pauseLeavesNothing(friday, now, zone, defaultTime))
        assertFalse(row(at(2, 9)).pauseLeavesNothing(friday, now, zone, defaultTime))
        assertFalse(row(recurrence = Recurrence.Since(1, RecurrenceUnit.DAYS)).pauseLeavesNothing(friday, now, zone, defaultTime))
    }

    @Test
    fun `lifted late, the first ring owed is the one after the pause ended`() {
        val lifted = row(at(6, 9)).copy(resumedAt = midnight)
        assertEquals(local(2026, 11, 6, 9, 0), nextWake(lifted, midnight.minusMillis(1), zone, defaultTime)?.at)
    }

    @Test
    fun `a bare span lifted at the waking hour counts from it`() {
        val lifted = row(recurrence = every8h).copy(resumedAt = waking)
        assertEquals(local(2026, 11, 6, 16, 0), nextWake(lifted, waking.minusMillis(1), zone, defaultTime)?.at)
    }

    @Test
    fun `the waking hour is the person's own`() {
        val shape = DayShape(AwakeHours(wake = LocalTime.of(6, 30)))
        assertEquals(local(2026, 11, 6, 6, 30), row(recurrence = every8h).pauseEndsOn(friday, zone, shape))
    }
}
