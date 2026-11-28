@file:UseSerializers(InstantSerializer::class, DayOfWeekSerializer::class, LocalTimeSerializer::class)

package dev.rwilco.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/**
 * When a reminder comes back after it has been dealt with.
 *
 * The triggers say when it rings the first time; this says whether there is a next time, and
 * when. They are different questions, and the answer to the second is usually anchored on the
 * person rather than the calendar: pills are "six hours after the last one", not "at 06:00,
 * 12:00, 18:00 and 00:00 whatever happened". So most of these count from the moment the
 * reminder was dealt with — which is the only moment that knows anything.
 */
@Serializable
sealed interface Recurrence {

    /** Done is done. The default, and the only one that needs no explaining. */
    @Serializable
    @SerialName("none")
    data object None : Recurrence

    /**
     * The triggers decide again. Only a random window says this now — "tres veces al día" is
     * its own answer to "when does it come back" and the tile that writes it is the only one
     * left that names dates of its own. It still decodes for the reminders written when a
     * repeating time was a trigger too; those are folded into [Calendar] on the way in
     * (`foldRepeats`).
     */
    @Serializable
    @SerialName("by_trigger")
    data object ByTrigger : Recurrence

    /**
     * A calendar: the dates a series names and the hour inside them, with the fences it has to
     * clear.
     *
     * This is what used to be a *trigger* — the "una hora que se repite" tile — and being two
     * things was the whole problem: "cada semana" was a trigger on one screen and a recurrence
     * on another, and nothing said which of the two a reminder had. A repeat is not a way of
     * starting; it is the answer to "¿y vuelve?", so it lives here with the rest of that
     * answer.
     *
     * [repeat] is the shape itself, unchanged and still [Trigger.Repeat]: it is the form every
     * phone already has on disk, its `@SerialName`s are frozen, and a second copy of the same
     * seven fields is a second place for the arithmetic to disagree. [conditions] are the
     * fences the rule it used to be could carry ("y sólo si estoy en casa") — the one thing
     * that would have been lost in the move, and the reason they are here.
     */
    @Serializable
    @SerialName("calendar")
    data class Calendar(
        val repeat: Trigger.Repeat,
        val conditions: List<Condition> = emptyList(),
    ) : Recurrence

    /**
     * A span after [from]. Hours are exact — "cada 6 h" means six hours — while days, weeks,
     * months and years land on an hour of the day rather than on whatever minute the last one
     * happened to be answered at: [hour] says which, and "al día siguiente" means a morning
     * unless somebody says otherwise.
     */
    @Serializable
    @SerialName("after")
    data class After(
        val amount: Int,
        val unit: RecurrenceUnit,
        val from: RecurrenceFrom = RecurrenceFrom.DEALT,
        /**
         * Which hour a span of days or more lands on. Ignored by [RecurrenceUnit.HOURS], which
         * is exact by definition, and last in the list because the order of a data class's
         * parameters is its `copy` and everything that already builds one predates it.
         */
        val hour: RecurrenceHour = RecurrenceHour.DayStart,
        /**
         * Which day the span lands on when the rules only allow some days of the week. See
         * [SpanLanding]; last in the list for the same reason [hour] is.
         */
        val landing: SpanLanding = SpanLanding.NEXT,
    ) : Recurrence

    /**
     * A span since the last time it was done — what makes a reminder a **routine**.
     *
     * "Mover el coche cada 21 días" is not an appointment and not a series: it is a count of
     * time since the last time the car moved, and the only thing that resets the count is doing
     * it. So the span is always the ring, counted from the last "hecho" (or from the day the
     * routine was written, until it has been done once), and the "hecho" is always *now* —
     * never "the one that was coming" the way [After] reads it ([Reminder.momentDealtWith]).
     *
     * Everything else about a routine follows from that one reading, and none of it is a
     * field here: its rules never ring — they *ask* whether it has been done, or, for a place
     * that can vouch for the deed, count as having done it ([TriggerRule.resets]) — and they
     * never rest, because a question is worth asking every time. See `Routines.kt`.
     *
     * [hour] is the same question [After] asks and the same default: a span in days lands at the
     * hour the day starts, unless somebody says otherwise. Hours are exact.
     */
    @Serializable
    @SerialName("since")
    data class Since(
        val amount: Int,
        val unit: RecurrenceUnit,
        val hour: RecurrenceHour = RecurrenceHour.DayStart,
        /**
         * When the count starts, for a routine that does not start today: "empezando el 1 de
         * octubre, y cada 21 días desde entonces". Null is the count that starts the day it was
         * written, which is what every routine did and still does ([Reminder.routineAnchor]).
         *
         * A moment and not a date, because it is an anchor and every other anchor here is one.
         * Never written when it is not asked for, so no routine already on a phone changes
         * shape on disk over a field it does not use — the same reason [Trigger.Location]
         * carries its rate that way.
         */
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        val startsAt: Instant? = null,
        /**
         * When the places that count as done ([TriggerRule.resets]) only count **together**: every
         * one of them crossed inside this many minutes, and the last of them is the "hecho"
         * (0.216.0, `AllPlaces.kt`). Null is each place counting on its own, which is what every
         * routine did. Never written when it is not asked for, for the same reason as [startsAt].
         */
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        val allPlacesWithinMinutes: Int? = null,
        /**
         * What else can vouch for the deed besides a place (0.217.0, `Evidence.kt`): another
         * routine, a device, an app. Read element by element, so a kind a build has no word for
         * is dropped rather than the span. Never written while empty, for the same reason as
         * [startsAt]. Since 0.217.0 [allPlacesWithinMinutes] bounds these too: "todas" is every
         * place that counts as done *and* every piece of evidence.
         */
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        @Serializable(with = TolerantEvidence::class)
        val evidence: List<Evidence> = emptyList(),
        /**
         * "Cada 2–3 semanas" (D4, 0.221.0): the span is the limit, and this — in the same unit,
         * below [amount] — is the ideal. The questions open once the ideal has passed, instead of
         * in the last quarter ([promptOpensAt]); the deadline still rings at the limit. Null is
         * the fixed span every routine had. Never written when it is not asked for.
         */
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        val idealAmount: Int? = null,
    ) : Recurrence {
        /** The ideal, when it means anything: at least one, and short of the limit. */
        val ideal: Int? get() = idealAmount?.takeIf { it in 1 until amount }
    }

    /**
     * The [ordinal]th [day] of each month; [LAST_ORDINAL] for the last one.
     *
     * Nothing writes one of these any more — it is a [Calendar] of a month with a
     * [MonthlyOn.Nth] in it, said twice — but it stays because it is what somebody's phone and
     * somebody's saved presets are full of, and it still means exactly what it meant. Opening
     * one in "Vuelve" rewrites it as the calendar it always was.
     */
    @Serializable
    @SerialName("monthly_weekday")
    data class MonthlyWeekday(val ordinal: Int, val day: DayOfWeek) : Recurrence
}

enum class RecurrenceUnit { HOURS, DAYS, WEEKS, MONTHS, YEARS }

/**
 * Where a span lands when the rules only allow some days of the week — the one question "los
 * viernes a las 14:00, y vuelve cada 30 días" leaves open, and that the app used to answer on
 * its own without saying so.
 *
 * Thirty days after a Friday is a Sunday, and there are three honest readings of what should
 * happen then. All three are somebody's, which is exactly why it is asked:
 *
 * - [NEXT] — the first Friday **on or after** the span is up. What the app has always done, so
 *   it stays the default and nothing already written changes. It is also the one that drifts:
 *   thirty days becomes thirty-five, every time.
 * - [NEAREST] — the Friday **closest to** the thirty days, before it or after it. "Cada mes,
 *   más o menos, en viernes" — the series keeps its length and only the weekday is honoured.
 * - [EXACT] — thirty days means thirty days. The span's own moment rings and the rules' days
 *   stop deciding, which also means a place among them stops being watched: it is the one
 *   answer that takes the rules out of the loop, and it is offered only where the rules name
 *   days at all.
 *
 * A tie under [NEAREST] goes to the later day: a reminder that comes back a shade late is a
 * smaller lie about "cada 30 días" than a series that quietly walks backwards.
 */
enum class SpanLanding { NEXT, NEAREST, EXACT }

/** Whether the span itself is the ring, with the rules' days no longer deciding. See [SpanLanding.EXACT]. */
val Recurrence.landsExactly: Boolean
    get() = this is Recurrence.After && landing == SpanLanding.EXACT

/** Which day a span lands on, or [SpanLanding.NEXT] for everything that is not a span. */
val Recurrence.landing: SpanLanding
    get() = (this as? Recurrence.After)?.landing ?: SpanLanding.NEXT

/**
 * The day in [days] nearest to [target] — [target] itself when it is one of them, and otherwise
 * the closest either side, ties going forward. Empty [days] is every day, so [target] stands.
 */
fun nearestAllowedDay(target: java.time.LocalDate, days: Set<DayOfWeek>): java.time.LocalDate {
    if (days.isEmpty() || target.dayOfWeek in days) return target
    for (apart in 1L..7L) {
        val after = target.plusDays(apart)
        if (after.dayOfWeek in days) return after
        val before = target.minusDays(apart)
        if (before.dayOfWeek in days) return before
    }
    return target
}

/**
 * What hour a span measured in days or more comes back at — the question "cada día" leaves open
 * and the app used to answer on its own.
 *
 * [DayStart] is that old answer and stays the default, so every reminder already written means
 * exactly what it meant: "al día siguiente" is a morning, not one minute past whenever you
 * happened to tick the last one off at. But it is not always the right one — a reminder dealt
 * with at bedtime every night wants to come back at bedtime, not at nine — so [Same] keeps the
 * hour of whatever moment the span is counted from (the ring or the "hecho", see
 * [RecurrenceFrom]), and [At] pins one outright.
 *
 * Only ever read where the recurrence's own moment is the ring: with rules that name an hour of
 * their own the span says which *day* it comes back on and they say when in it (see
 * `Reminder.restUntil`), which is the same division of labour it has always had.
 */
@Serializable
sealed interface RecurrenceHour {
    /** The hour the day starts at (`AppSettings.dayStart`); what every span meant before this existed. */
    @Serializable
    @SerialName("day_start")
    data object DayStart : RecurrenceHour

    /** The same hour as the moment it is counted from. */
    @Serializable
    @SerialName("same")
    data object Same : RecurrenceHour

    /** This hour, whatever the last one happened at. */
    @Serializable
    @SerialName("at")
    data class At(val time: LocalTime) : RecurrenceHour
}

/** The hour a span will actually land on, given the moment it is counted from. */
fun RecurrenceHour.of(anchor: LocalTime, dayStart: LocalTime): LocalTime = when (this) {
    RecurrenceHour.DayStart -> dayStart
    // To the minute: an alarm on the second is a thing no other moment in this app is.
    RecurrenceHour.Same -> anchor.truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
    is RecurrenceHour.At -> time
}

/**
 * Which moment a span is counted from — the one thing about "cada 6 h" that two people mean
 * differently, and that the app used to decide for them.
 *
 * [DEALT] is "six hours between doses": take it late and the next one moves with you. [RANG] is
 * "six hours apart, on the hour": answer it late and the rhythm does not drift, which is what
 * anybody who set 08:00, 14:00, 20:00 meant and what the app could not say until now. Both are
 * right for somebody, which is exactly why it is asked rather than assumed.
 *
 * A consequence worth knowing: under [RANG] a reminder that is ignored still has an anchor that
 * moves, so it comes back on its rhythm rather than waiting to be acknowledged. Under [DEALT]
 * the anchor only moves when somebody deals with it, which is what stops it ringing for ever.
 */
enum class RecurrenceFrom { DEALT, RANG }

/** Whether the span is counted from the firing rather than from dealing with it. */
val Recurrence.countsFromRinging: Boolean
    get() = this is Recurrence.After && from == RecurrenceFrom.RANG

/**
 * The same span, whatever moment it counts from.
 *
 * The anchor is a separate answer to a separate question — "cada 6 h" and "al sonar" are two
 * halves of one sentence — so a button that says "cada 6 h" stays lit when the anchor changes
 * under it, and picking it again does not undo the anchor.
 */
fun Recurrence.sameSpanAs(other: Recurrence): Boolean {
    val mine = spanOf() ?: return this == other
    val theirs = other.spanOf() ?: return this == other
    return mine == theirs
}

/** The span a recurrence is, whatever it counts from; null for the shapes that are not one. */
private fun Recurrence.spanOf(): Pair<Int, RecurrenceUnit>? = when (this) {
    is Recurrence.After -> amount to unit
    is Recurrence.Since -> amount to unit
    else -> null
}

/** Whether this span lands on an hour of the day at all: everything but the exact ones. */
val Recurrence.landsOnAnHour: Boolean
    get() = when (this) {
        is Recurrence.After -> unit != RecurrenceUnit.HOURS
        is Recurrence.Since -> unit != RecurrenceUnit.HOURS
        else -> false
    }

/**
 * The ideal carried across a change of span: kept while it still sits below the new limit in the
 * same unit — "cada 2–3 semanas" made "cada 2–4 semanas" keeps its two — and dropped otherwise,
 * because two weeks under a limit of ten days is not an ideal, it is a mistake.
 */
private fun Recurrence.Since.idealKeptFor(amount: Int, unit: RecurrenceUnit): Int? =
    ideal?.takeIf { unit == this.unit && it < amount }

/**
 * [other]'s span, kept counting from wherever this one was counting from — and a routine stays
 * a routine: "cada semana" picked on one means a week since the last time, not a reminder that
 * comes back a week after it rings. A routine's start ([Recurrence.Since.startsAt]) is the
 * other half of "from wherever": changing how long the span is says nothing about when it
 * begins.
 */
fun Recurrence.withSpanOf(other: Recurrence): Recurrence = when {
    this is Recurrence.After && other is Recurrence.After -> other.copy(from = from, hour = hour, landing = landing)
    this is Recurrence.Since && other is Recurrence.After -> Recurrence.Since(other.amount, other.unit, hour, startsAt, allPlacesWithinMinutes, evidence, idealKeptFor(other.amount, other.unit))
    this is Recurrence.Since && other is Recurrence.Since -> other.copy(hour = hour, startsAt = startsAt, allPlacesWithinMinutes = allPlacesWithinMinutes, evidence = evidence, idealAmount = idealKeptFor(other.amount, other.unit))
    else -> other
}

/**
 * The span with the hour its rules name, when they can only name it once (2026-11-04).
 *
 * "El 26 a las 20:00, y vuelve cada mes": the date rings the first time and has nothing more to
 * say, so from the second month the span's own hour is the ring — the day's start by default,
 * which was nine in the morning for an evening appointment. Picking the span takes the rules'
 * hour instead, when every rule is a moment that comes once and they agree on one hour. Only
 * while the hour is still the default: one somebody chose is theirs.
 */
fun Recurrence.adoptingHourOf(rules: List<TriggerRule>): Recurrence {
    if (this !is Recurrence.After || unit == RecurrenceUnit.HOURS || hour != RecurrenceHour.DayStart) return this
    if (rules.isEmpty() || !rules.all { it.trigger.isOneShot }) return this
    val hour = rules.mapNotNull { it.trigger.hourNamed }.distinct().singleOrNull() ?: return this
    return copy(hour = RecurrenceHour.At(hour))
}

/** "The last Sunday of the month" rather than a numbered one. */
const val LAST_ORDINAL = 5

const val MIN_RECURRENCE_AMOUNT = 1
const val MAX_RECURRENCE_AMOUNT = 99

/** Whether the recurrence works out its own moments, rather than handing the job to the triggers. */
val Recurrence.isAnchored: Boolean
    get() = this is Recurrence.After || this is Recurrence.Since || this is Recurrence.MonthlyWeekday || this is Recurrence.Calendar

/**
 * Whether it names dates of its own rather than counting a span from something that happened.
 *
 * The difference that matters everywhere a moment is worked out: a calendar knows its next date
 * without being told when the last one was dealt with, and a span knows nothing else. It is also
 * the difference between a recurrence that can *end* ([RepeatEnd]) and one that cannot.
 */
val Recurrence.isCalendar: Boolean get() = this is Recurrence.Calendar

/** The fences on the recurrence's own moment; empty for everything that is not a calendar. */
val Recurrence.conditions: List<Condition>
    get() = (this as? Recurrence.Calendar)?.conditions.orEmpty()

/** The same calendar with its fences replaced; anything else is left exactly as it is. */
fun Recurrence.withConditions(conditions: List<Condition>): Recurrence =
    if (this is Recurrence.Calendar) copy(conditions = conditions) else this

/**
 * The calendar behind a recurrence, for the sheet that edits one: what is set if it is already a
 * calendar, the same shape a legacy [Recurrence.MonthlyWeekday] always was, and null otherwise.
 */
fun Recurrence.asRepeat(): Trigger.Repeat? = when (this) {
    is Recurrence.Calendar -> repeat
    is Recurrence.MonthlyWeekday -> Trigger.Repeat(
        startsOn = java.time.LocalDate.EPOCH,
        unit = RepeatUnit.MONTH,
        monthly = MonthlyOn.Nth(if (ordinal >= LAST_ORDINAL) -1 else ordinal, day),
    )
    else -> null
}

/** Whether dealing with a firing leaves anything behind at all. */
val Recurrence.repeats: Boolean get() = this != Recurrence.None

/**
 * Whether this recurrence measures its span in whole days or more, which is what makes it a
 * thing that lands on a *day* rather than at an instant. See `Reminder.restUntil`.
 */
val Recurrence.countsInDays: Boolean
    get() = when (this) {
        Recurrence.None, Recurrence.ByTrigger -> false
        is Recurrence.After -> unit != RecurrenceUnit.HOURS
        is Recurrence.Since -> unit != RecurrenceUnit.HOURS
        // A calendar names days and nothing shorter, whatever hour it puts inside one.
        is Recurrence.MonthlyWeekday, is Recurrence.Calendar -> true
    }

/**
 * The next moment a *span* produces, counted from [anchor] — when the reminder was last dealt
 * with, or when it was written if it never has been.
 *
 * [dayStart] is what "the next day" means to this person (09:00 by default): a span measured in
 * days, weeks or months lands there rather than at whatever hour the last one happened to be
 * dealt with, and never before the span itself is up. Hours are left exact, because somebody
 * who says "every six hours" means six hours.
 *
 * A calendar is deliberately not one of them and answers null here: its moments come from the
 * dates it names rather than from anything that happened, and working one out needs the reminder
 * they belong to — the hour nobody chose is drawn by (reminder, day). `Reminder.calendarMoment`
 * is the question for a calendar, and every caller here asks it first.
 */
fun nextRecurrence(
    recurrence: Recurrence,
    anchor: Instant,
    zone: ZoneId,
    dayStart: LocalTime,
): Instant? = when (recurrence) {
    Recurrence.None, Recurrence.ByTrigger, is Recurrence.Calendar -> null
    is Recurrence.After -> spanAfter(anchor, recurrence.amount, recurrence.unit, recurrence.hour, zone, dayStart)
    // The same arithmetic: a routine's span is a span, whatever it is counted from.
    is Recurrence.Since -> spanAfter(anchor, recurrence.amount, recurrence.unit, recurrence.hour, zone, dayStart)
    is Recurrence.MonthlyWeekday -> nextMonthlyWeekday(recurrence, anchor, zone, dayStart)
}

/** [amount] [unit]s after [anchor], landing on [hour] when the unit is a day or more. */
private fun spanAfter(
    anchor: Instant,
    amount: Int,
    unit: RecurrenceUnit,
    hour: RecurrenceHour,
    zone: ZoneId,
    dayStart: LocalTime,
): Instant = when (unit) {
    RecurrenceUnit.HOURS -> anchor.plusSeconds(amount * 3_600L)
    RecurrenceUnit.DAYS -> anchor.landingAt(zone, hour, dayStart) { it.plusDays(amount.toLong()) }
    RecurrenceUnit.WEEKS -> anchor.landingAt(zone, hour, dayStart) { it.plusWeeks(amount.toLong()) }
    RecurrenceUnit.MONTHS -> anchor.landingAt(zone, hour, dayStart) { it.plusMonths(amount.toLong()) }
    // The 29th of February lands on the 28th rather than skipping three years in four,
    // which is what plusYears does and what anybody with that birthday expects.
    RecurrenceUnit.YEARS -> anchor.landingAt(zone, hour, dayStart) { it.plusYears(amount.toLong()) }
}

/**
 * Move the anchor's date by [step], then take the hour [hour] asks for. If that lands on or
 * before the anchor — dealing with something at 23:00 and asking for "tomorrow at 09:00" cannot
 * mean this morning — the next day is taken instead.
 *
 * The landing is a local time in [zone] as it is *now*: an hour inside a spring-forward gap
 * resolves an hour on (as `AtDateTime` does, see `NextFire.kt`), and a phone that changes zone
 * re-lands every span in the new one — "las nueve" stays nine o'clock wherever the phone is,
 * which for a routine can move its deadline by hours across a flight and flip a row from "Sí" to
 * "No" mid-air. Both are the honest reading; neither is silent any more.
 */
private inline fun Instant.landingAt(
    zone: ZoneId,
    hour: RecurrenceHour,
    dayStart: LocalTime,
    step: (java.time.LocalDate) -> java.time.LocalDate,
): Instant {
    val here = atZone(zone)
    val at = hour.of(here.toLocalTime(), dayStart)
    var candidate = step(here.toLocalDate()).atTime(at).atZone(zone).toInstant()
    while (candidate <= this) candidate = candidate.atZone(zone).toLocalDate().plusDays(1).atTime(at).atZone(zone).toInstant()
    return candidate
}

/** The first (or second, or last) such weekday in a month, from the month the anchor is in. */
private fun nextMonthlyWeekday(
    recurrence: Recurrence.MonthlyWeekday,
    anchor: Instant,
    zone: ZoneId,
    dayStart: LocalTime,
): Instant {
    val here = anchor.atZone(zone)
    var month = here.toLocalDate().withDayOfMonth(1)
    repeat(MONTHS_TO_TRY) {
        val adjuster = if (recurrence.ordinal >= LAST_ORDINAL) {
            TemporalAdjusters.lastInMonth(recurrence.day)
        } else {
            TemporalAdjusters.dayOfWeekInMonth(recurrence.ordinal, recurrence.day)
        }
        val candidate = month.with(adjuster).atTime(dayStart).atZone(zone).toInstant()
        if (candidate > anchor) return candidate
        month = month.plusMonths(1)
    }
    // Unreachable for any real ordinal, but a loop that cannot end is worse than a late answer.
    return month.with(TemporalAdjusters.firstInMonth(recurrence.day)).atTime(dayStart).atZone(zone).toInstant()
}

private const val MONTHS_TO_TRY = 3

/**
 * A recurrence kept under a name, so the same answer is one tap away next time. [name] empty
 * means the shape speaks for itself ("cada 6 h") — that is what the built-in ones are.
 */
@Serializable
data class RecurrencePreset(
    val id: String,
    // Kept in the settings, where one unreadable shape would cost every setting there is.
    @Serializable(with = TolerantRecurrence::class)
    val recurrence: Recurrence,
    val name: String = "",
    val uses: Int = 0,
    val lastUsedAt: Instant? = null,
)

/**
 * [preset] written into this list: **in its own place** when it is already there, at the end when
 * it is new.
 *
 * In place is the whole point. The order of the list is the last tie-break the sort below falls
 * back on, and the four built-in recurrences are tied on everything else — no uses, never used —
 * so one rebuilt at the end of the list drops behind the rest and off the row of buttons, which
 * only has room for three. Editing "al día siguiente" to give it a name made it vanish from the
 * card, which reads as losing it rather than renaming it.
 */
fun List<RecurrencePreset>.keeping(preset: RecurrencePreset): List<RecurrencePreset> =
    if (none { it.id == preset.id }) this + preset
    else map { if (it.id == preset.id) preset else it }

/** Most used first, then the most recently used, then the order they were given in. */
fun recurrencePresetsByPopularity(presets: List<RecurrencePreset>): List<RecurrencePreset> =
    presets.sortedWith(compareByDescending<RecurrencePreset> { it.uses }.thenByDescending { it.lastUsedAt ?: Instant.EPOCH })

fun RecurrencePreset.used(now: Instant): RecurrencePreset = copy(uses = uses + 1, lastUsedAt = now)

/**
 * What everybody needs before they have needed anything else: the day after, the week after,
 * the month after, and the six hours that medicine is measured in. Unnamed, because their own
 * shape says what they are.
 */
fun defaultRecurrencePresets(): List<RecurrencePreset> = listOf(
    RecurrencePreset(id = "builtin-day", recurrence = Recurrence.After(1, RecurrenceUnit.DAYS)),
    RecurrencePreset(id = "builtin-6h", recurrence = Recurrence.After(6, RecurrenceUnit.HOURS)),
    RecurrencePreset(id = "builtin-week", recurrence = Recurrence.After(1, RecurrenceUnit.WEEKS)),
    RecurrencePreset(id = "builtin-month", recurrence = Recurrence.After(1, RecurrenceUnit.MONTHS)),
)
