package dev.rwilco.model

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * "Pausar hasta el viernes" (0.228.0): a pause with a day on it ([Reminder.pausedUntil]), lifted by
 * the app when that day comes. **The day named is the first day it rings again**, whole: a daily
 * at seven paused until Friday rings on Friday at seven.
 */

/**
 * When a pause until [day] is over: the first instant of that day — except for what would ring
 * *because* it was lifted then. A place read as a state ("mientras esté en casa") holds at
 * midnight with somebody asleep in it, and a bare span ("cada 8 h") counts its next round from
 * the resume; a routine's frozen count goes on from it too. Those come back at the hour somebody
 * is up on that day.
 */
fun Reminder.pauseEndsOn(day: LocalDate, zone: ZoneId, shape: DayShape = DayShape.DEFAULT): Instant {
    val heldState = rules.any { rule -> (rule.trigger as? Trigger.Location)?.onCrossing == false }
    val bareSpan = recurrence.isAnchored && !recurrence.isCalendar && rules.all { it.trigger.isOneShot }
    return if (isRoutine || heldState || bareSpan) shape.awakeOn(day).from.atZone(zone).toInstant()
    else day.atStartOfDay(zone).toInstant()
}

/** When the pause now standing lifts itself; null for one with no day on it, and for anything not paused. */
fun Reminder.pauseEndsAt(zone: ZoneId, shape: DayShape = DayShape.DEFAULT): Instant? =
    pausedUntil?.takeIf { status == Status.PAUSED }?.let { pauseEndsOn(it, zone, shape) }

/**
 * Whether a pause until [day] swallows the last thing this reminder had to ring for: "el 28 a las
 * nueve", paused until January. Not refused — it may be exactly what is wanted — but said while
 * the day is being picked, because the failure nobody notices is the ring that never comes.
 */
fun Reminder.pauseLeavesNothing(
    day: LocalDate,
    now: Instant,
    zone: ZoneId,
    defaultTime: LocalTime,
    dayStart: LocalTime = DEFAULT_DAY_START,
    shape: DayShape = DayShape.DEFAULT,
): Boolean {
    if (isRoutine) return false
    val running = copy(status = Status.ACTIVE, pausedAt = null, pausedUntil = null)
    if (nextFire(running, now, zone, defaultTime, dayStart, shape) == null) return false
    val end = pauseEndsOn(day, zone, shape)
    return nextFire(running.copy(resumedAt = end), end.minusMillis(1), zone, defaultTime, dayStart, shape) == null
}
