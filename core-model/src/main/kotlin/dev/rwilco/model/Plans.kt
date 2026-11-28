package dev.rwilco.model

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/*
 * «¿Cuándo lo haces?» (D2, 0.222.0): answering a routine's question with a moment rather than a
 * "sí" or a "todavía no" — an implementation intention, which is what gets procrastinated things
 * done. The moment is kept ([Reminder.plannedAt]); the questions keep quiet until it; at it one
 * question is put ("dijiste que ahora"); and if the deadline still comes, the ring says what was
 * promised. A moment past the deadline is not a plan but a put-off, and is filed as a snooze.
 */

/** What a slot is called: the part of which day. */
enum class PlanSlot { THIS_AFTERNOON, TONIGHT, TOMORROW_MORNING, TOMORROW_AFTERNOON, SATURDAY_MORNING, SUNDAY_MORNING }

/** A slot and the moment it stands for. */
data class PlanChoice(val slot: PlanSlot, val at: Instant)

/**
 * The slots a plan offers at [now], in the person's own hours ([parts]): only those still ahead,
 * and the weekend ones only when they are not already tomorrow (which says it better). Every one
 * of them before [deadline] when there is one — past it, the answer is "posponer", which has its
 * own sheet.
 */
fun planChoices(now: Instant, zone: ZoneId, parts: DayParts, deadline: Instant?): List<PlanChoice> {
    val today = now.atZone(zone).toLocalDate()
    val tomorrow = today.plusDays(1)
    fun at(day: LocalDate, time: LocalTime) = day.atTime(time).atZone(zone).toInstant()
    fun next(day: DayOfWeek) = today.with(TemporalAdjusters.next(day))
    val saturday = next(DayOfWeek.SATURDAY)
    val sunday = next(DayOfWeek.SUNDAY)
    return listOfNotNull(
        PlanChoice(PlanSlot.THIS_AFTERNOON, at(today, parts.afternoon)),
        PlanChoice(PlanSlot.TONIGHT, at(today, parts.evening)),
        PlanChoice(PlanSlot.TOMORROW_MORNING, at(tomorrow, parts.morning)),
        PlanChoice(PlanSlot.TOMORROW_AFTERNOON, at(tomorrow, parts.afternoon)),
        PlanChoice(PlanSlot.SATURDAY_MORNING, at(saturday, parts.morning)).takeIf { saturday != tomorrow },
        PlanChoice(PlanSlot.SUNDAY_MORNING, at(sunday, parts.morning)).takeIf { sunday != tomorrow },
    ).filter { it.at > now && (deadline == null || it.at < deadline) }
}

/** Whether [at] is a plan for [reminder] — a moment ahead and before its deadline — rather than a put-off. */
fun Reminder.isPlan(at: Instant, now: Instant, zone: ZoneId, dayStart: LocalTime = DEFAULT_DAY_START): Boolean {
    if (!isRoutine || at <= now) return false
    val deadline = routineDeadline(zone, dayStart) ?: return true
    return at < deadline
}
