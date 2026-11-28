package dev.rwilco.model

import dev.rwilco.model.Fixtures.local
import dev.rwilco.model.Fixtures.zone
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.LocalTime

/** «¿Cuándo lo haces?»: the slots, the plan's quiet, and its one question (D2). */
class PlansTest {

    private val parts = DayParts(LocalTime.of(9, 0), LocalTime.of(17, 0), LocalTime.of(20, 0))

    @Test
    fun `the slots still ahead, the weekend only when it is not tomorrow, and none past the deadline`() {
        // Thursday 27 August 2026 at 18:00: the afternoon has gone.
        val thursday = local(2026, 8, 27, 18, 0)
        val slots = planChoices(thursday, zone, parts, deadline = null)
        assertEquals(
            listOf(PlanSlot.TONIGHT, PlanSlot.TOMORROW_MORNING, PlanSlot.TOMORROW_AFTERNOON, PlanSlot.SATURDAY_MORNING, PlanSlot.SUNDAY_MORNING),
            slots.map { it.slot },
        )
        assertEquals(local(2026, 8, 29, 9, 0), slots.first { it.slot == PlanSlot.SATURDAY_MORNING }.at)
        // On a Friday, Saturday morning is "mañana por la mañana".
        val friday = planChoices(local(2026, 8, 28, 10, 0), zone, parts, deadline = null).map { it.slot }
        assertFalse(PlanSlot.SATURDAY_MORNING in friday)
        // Due Friday at nine: only tonight is a plan.
        assertEquals(listOf(PlanSlot.TONIGHT), planChoices(thursday, zone, parts, deadline = local(2026, 8, 28, 9, 0)).map { it.slot })
    }

    private val nine = Trigger.TimeOfDay(LocalTime.of(9, 0))
    private val now = local(2026, 9, 14, 12, 0)

    private fun routine(plannedAt: java.time.Instant? = null, askedAt: java.time.Instant? = null) = Reminder(
        id = "r",
        text = "Cortar el pelo",
        rules = listOf(TriggerRule(nine)),
        recurrence = Recurrence.Since(21, RecurrenceUnit.DAYS),
        createdAt = local(2026, 8, 27, 15, 0),
        updatedAt = local(2026, 8, 27, 15, 0),
        lastDealtAt = local(2026, 8, 27, 15, 0),
        plannedAt = plannedAt,
        askedAt = askedAt,
    )

    @Test
    fun `a plan quiets the questions until it, is asked once at it, and then the rules ask again`() {
        val plan = local(2026, 9, 15, 20, 0)
        val planned = routine(plannedAt = plan)
        assertEquals(Wake(plan, null), planned.nextPrompt(now, zone, LocalTime.of(9, 0), LocalTime.of(9, 0)))
        assertFalse(planned.promptsAllowed(now))
        // Asked at it: spent, and the next question is the rule's next nine after the echo.
        val asked = routine(plannedAt = plan, askedAt = plan.plusSeconds(10))
        assertTrue(asked.planAsked)
        assertNull(asked.planOwed(now))
        assertEquals(local(2026, 9, 16, 9, 0), asked.nextPrompt(plan.plusSeconds(60), zone, LocalTime.of(9, 0), LocalTime.of(9, 0))?.at)
        // A hecho takes the plan with it.
        assertNull(planned.doneEarlier(now.minus(Duration.ofHours(1)), now).plannedAt)
    }

    @Test
    fun `a moment before the deadline is a plan, and one after it is a put-off`() {
        val r = routine()
        val deadline = r.routineDeadline(zone, LocalTime.of(9, 0))!!
        assertTrue(r.isPlan(deadline.minusSeconds(60), now, zone, LocalTime.of(9, 0)))
        assertFalse(r.isPlan(deadline.plusSeconds(60), now, zone, LocalTime.of(9, 0)))
        assertFalse(r.isPlan(now.minusSeconds(60), now, zone, LocalTime.of(9, 0)))
        assertFalse(r.copy(recurrence = Recurrence.After(1, RecurrenceUnit.DAYS)).isPlan(deadline.minusSeconds(60), now, zone))
    }
}
