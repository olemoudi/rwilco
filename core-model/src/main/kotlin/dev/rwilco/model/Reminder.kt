package dev.rwilco.model

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

data class Reminder(
    val id: String,
    val text: String,
    val tags: List<String> = emptyList(),
    /** How [ruleMatch] combines them; a rule's own conditions always all have to hold (ANDed). */
    val rules: List<TriggerRule> = emptyList(),
    /**
     * Whether dealing with a firing leaves it waiting for the next one, and when that is.
     *
     * [Recurrence.None] by default, and the default is the whole point: "hecho" means finished.
     * A place, a repeating time and a random window can all technically come round again, and
     * treating "can" as "should" is how a reminder somebody has dealt with rings again the same
     * afternoon. Recurrence is a thing you ask for.
     */
    val recurrence: Recurrence = Recurrence.None,
    /** Whether any one rule is enough, or every one of them has to have happened. */
    val ruleMatch: RuleMatch = RuleMatch.ANY,
    val actions: Set<Action> = DEFAULT_ACTIONS,
    val status: Status = Status.ACTIVE,
    val createdAt: Instant,
    val updatedAt: Instant,
    val doneAt: Instant? = null,
    /** While this is in the future the reminder rings then, instead of at its trigger's moment. */
    val snoozedUntil: Instant? = null,
    /**
     * Put off until the phone crosses this line — "cuando llegue a casa", "al salir de aquí" —
     * with no clock at all: the circle is the alarm. Outranks every rule the way [snoozedUntil]
     * does, and the two are never set together; whichever is written clears the other. Always a
     * doorway (`onCrossing`), because "when I get there" is said from somewhere else.
     */
    val snoozedToPlace: Trigger.Location? = null,
    /**
     * Put off until its own rules ring it again — "la próxima vez que llegue a Mercadona" (see
     * [SnoozePlace.NextTime]). Unlike the two above it outranks nothing: it only says the ring
     * has been answered, so nothing is owed and the rules go on deciding, with their hours, their
     * days and their fences, exactly as they would have. Never set beside them; the next ring, a
     * "hecho" and any other snooze clear it.
     */
    val snoozedToRules: Boolean = false,
    /** When it last actually rang. Paired with [armedFor] it is how a missed firing is spotted. */
    val lastFiredAt: Instant? = null,
    /**
     * When a firing was last dealt with. The anchor every recurrence counts from — "six hours
     * after the last one" is six hours after this — and null until it has happened once, when
     * the reminder's own beginning stands in for it.
     */
    val lastDealtAt: Instant? = null,
    /**
     * The moment the scheduler last set an alarm for. Persisted because it is the only way to
     * tell "the phone was off when this should have rung" from "it rang and I ignored it":
     * an [armedFor] in the past with no [lastFiredAt] to match is a firing the device slept
     * through.
     */
    val armedFor: Instant? = null,
    /**
     * Which rule [armedFor] belongs to. Without it a firing the phone slept through could be
     * recorded against the wrong rule, which under [RuleMatch.ALL] is the difference between
     * ringing and waiting for something that already happened.
     */
    val armedRule: Int? = null,
    /**
     * Under [RuleMatch.ALL]: the rules whose event has already happened in this round, by
     * index. Cleared when the person deals with the firing, which is what starts the next
     * round — "llamar a Marta cuando llegue a casa y sean más de las nueve" is a thing that can
     * happen again next week, and half of it having happened last week is not a head start.
     */
    val firedRules: Set<Int> = emptySet(),
    /**
     * The last moment that has been **dealt with without ringing** — every moment up to and
     * including it is spent.
     *
     * "Hecho" on a reminder that is not waiting for an answer is not a note about the past: it
     * is somebody saying they have done the next one. A daily at two o'clock, ticked off this
     * morning, means tomorrow's two o'clock is dealt with and the day after is what is coming —
     * and ticking it off again sends it on another day. Kept apart from [lastFiredAt] because
     * that one means "it rang", which is what tells a firing the phone slept through from one
     * that was answered, and a moment that never rang has no business in it.
     */
    val dealtThrough: Instant? = null,
    /**
     * When the net last said something. Paired with [lastFiredAt] it is what makes the word
     * once per firing: nudged at or after the ring it is about, there is nothing left owed.
     */
    val nudgedAt: Instant? = null,
    /**
     * When a routine was last **asked** whether it had been done — the question a rule under
     * [Recurrence.Since] puts instead of ringing (see `Routines.kt`) — or last *tried* and
     * dropped at its own fence, which moves the next question on the same way (see
     * `ReminderFiring.ask`). One slot, not one per rule: two questions within minutes of each
     * other are the same question. Null for everything that is not a routine, and for every
     * row written before the column existed.
     */
    val askedAt: Instant? = null,
    /**
     * When a pause was last lifted, and null for a reminder nobody has ever paused.
     *
     * **Bringing something back is asking for it again.** A place read as a state keeps quiet
     * once it has rung and until it is dealt with ([presenceAlreadyRang]) — otherwise "mientras
     * esté en casa" would ring all evening — and a ring left unanswered three days ago was
     * silencing it for good. Pausing and resuming is the one gesture that says "start again"
     * without saying "done": it answers nothing, moves no anchor and finishes no round, and
     * from here on the old ring is not the reason anything stays quiet.
     */
    val resumedAt: Instant? = null,
    /**
     * When the pause now standing began, and null while nothing is paused.
     *
     * A routine's count is frozen by it (see `Routines.kt`): the time paused is not time that
     * passed, so "mover el coche" paused for the month the car was in the shop owes on resume
     * exactly what it owed when it was paused, and rings then — not the second the pause is
     * lifted. Written on pause, cleared on resume, and the resume moves the anchor by the
     * difference ([routineAnchorAfterPause]). Nothing else reads it.
     */
    val pausedAt: Instant? = null,
    /**
     * The day the pause now standing lifts itself, or null for one that stands until somebody
     * lifts it. A date and not an instant: "hasta el viernes" is Friday wherever the phone is.
     * See [pauseEndsAt].
     */
    val pausedUntil: LocalDate? = null,
    /**
     * «¿Cuándo lo haces?» (D2, 0.222.0): the moment a routine's owner said they would do it, before
     * its deadline. Until then its questions keep quiet; at it, one question is put ("dijiste
     * que ahora"); and if the deadline still rings, it says what was promised. Cleared by every
     * "hecho" (`dealtWith`, [doneEarlier]); spent, not cleared, by the question at it — the ring
     * still wants to say it ([Reminder.planAsked]).
     */
    val plannedAt: Instant? = null,
    /**
     * Which rule [lastFiredAt] rang for; null when the ring had no rule behind it (a snooze, a
     * recurrence's own moment) — and for every row written before the column existed.
     *
     * What lets a place read as a *state* know whether the ring it is being held to was its
     * own ([presenceAlreadyRang]). Under "cualquiera" a clock rule ringing at nine and going
     * unanswered used to count as the place having had its say, and the arrival at six was
     * dropped for a ring that belonged to a different rule.
     */
    val lastFiredRule: Int? = null,
    /**
     * How long the set has to complete before the reminder gives up on the round — see
     * [Deadline] and [hasDeadline]. Null (every row written before the column) is no deadline.
     */
    val deadline: Deadline? = null,
    /**
     * When the deadline runs out on the round under way, or null while none is running: a
     * window's close on the round's day, written wherever a round starts; a timer's end, written
     * when its first moment happens. Cleared by the ring — a set that rang is not given up on —
     * and consumed by [lapsed]. The one slot the whole thing needs: "expire now" is this being
     * behind the clock, and the window's fence reads its day off it ([deadlineFence]).
     */
    val expiresAt: Instant? = null,
    /**
     * Which half of a life this belongs to, when it is a **contact** rather than an ordinary
     * routine (see `Contacts.kt`). Null for everything else, which is what every reminder ever
     * written is: a contact is a routine wearing this, and nothing else about the shape changes.
     */
    val contactKind: ContactKind? = null,
    /**
     * How close this contact is (see `Contacts.kt`). Null on everything that is not one — and on
     * a contact written before the question existed, which reads as close ([closeness]).
     */
    val contactCloseness: Closeness? = null,
    /**
     * Whether this contact's cadence was changed by hand. False follows Settings: a change to the
     * months there rewrites it ([withCadenceFrom]); true keeps the one somebody chose.
     */
    val contactCadenceByHand: Boolean = false,
    /** The days this contact is told on, when changed by hand; null follows its kind's in Settings. */
    val contactDays: Set<DayOfWeek>? = null,
    /** And the stretch of those days, the same way. */
    val contactWindow: DayWindow? = null,
)

/**
 * What a list of rules means together.
 *
 * ANY is the everyday one and the default: "a las nueve, o al llegar a casa" — either does it.
 * ALL is the accumulating reading: every one of them has to have happened, in any order and
 * however far apart, and the *last* of them rings. Which is why the ones that already happened
 * are remembered: see [Reminder.firedRules].
 *
 * TOGETHER is the third: every rule true **at the same moment**, ringing on the instant the
 * last of them becomes true. That needs each rule read as a state rather than an event
 * ([Trigger.asState]) — a place is "being inside it", a window is "being in it", and everything
 * else is a moment, true at an instant and false either side. So a set with two moments in it
 * never rings (two instants do not coincide) and a set with no moment and no window has nothing
 * to start it; [warnings] says so rather than letting anybody find out in a week.
 *
 * It is the same conjunction a rule's own conditions have always been, reached the other way
 * round: whoever writes three triggers and means "all at once" should not have to know that.
 */
enum class RuleMatch { ANY, ALL, TOGETHER }

/** What happens when a reminder fires. Stored by name; unknown names are dropped on read. */
/**
 * What happens when a reminder fires.
 *
 * [SOUND] and [SOUND_UNTIL_ANSWERED] are the same sound asked for in two different ways — once,
 * or again every few minutes until somebody deals with it — so they are two tiles rather than a
 * tile and a switch, and the editor treats them as one choice: picking either puts the other
 * away. Stored by name; unknown names are dropped on read, which is why adding one here costs
 * nothing to anybody's saved reminders.
 */
enum class Action { FULL_SCREEN, NOTIFICATION, SOUND, SOUND_UNTIL_ANSWERED, VIBRATE }

/** The two ways of asking for the same sound. Choosing one is choosing not the other. */
val SOUND_ACTIONS: Set<Action> = setOf(Action.SOUND, Action.SOUND_UNTIL_ANSWERED)

/**
 * One action on or off — except that the two sound tiles are one choice.
 *
 * Asking for a sound once and also for it until somebody answers is asking for two
 * contradictory things, so turning on either puts the other away rather than leaving the
 * reminder to be interpreted later. Here rather than in each screen that offers the tiles:
 * the editor, the default set in Settings and the preset dialog all have to agree, and three
 * copies of a rule is two too many.
 */
fun Set<Action>.toggling(action: Action): Set<Action> = when {
    action in this -> this - action
    action in SOUND_ACTIONS -> this - SOUND_ACTIONS + action
    else -> this + action
}

enum class Status { ACTIVE, PAUSED, DONE }

/**
 * What a reminder written from nothing does when it fires.
 *
 * **A sound is in it** (0.109.0). It was a card and a buzz, which on a phone in a pocket is a
 * reminder that did not happen — and "no sonó" is exactly what somebody says about it, without
 * ever thinking to look in "Qué pasa" for a tile that was never ticked. An app whose whole job
 * is arriving should arrive audibly until it is told otherwise; the tile is one tap away either
 * direction, and Settings answers it once and for all.
 *
 * Only ever a *default*: a reminder carries its own set in its own column, so nothing already
 * written changes. What reaches a phone that already has settings on disk is the one-off in
 * `SettingsStore.decode` — the blob is written with every field, so a change here alone would
 * only ever have reached a fresh install.
 */
val DEFAULT_ACTIONS: Set<Action> = setOf(Action.NOTIFICATION, Action.SOUND, Action.VIBRATE)

/** The events, without their conditions — for anything that only cares what kind they are. */
val Reminder.triggers: List<Trigger> get() = rules.map { it.trigger }

/** Whether the rules actually combine: one rule is one rule, whatever the toggle says. */
val Reminder.rulesCombine: Boolean get() = rules.size > 1

/**
 * The rules still waiting to happen: all of them under ANY (any one still rings it) and under
 * TOGETHER (nothing accumulates — a rule that was true an hour ago says nothing about now), and
 * the ones not yet ticked off under ALL. Indices that no longer exist are ignored, so editing a
 * reminder down to fewer rules cannot leave it waiting for a rule that is gone.
 */
fun Reminder.pendingRules(): List<Int> = when {
    ruleMatch != RuleMatch.ALL || !rulesCombine -> rules.indices.toList()
    else -> rules.indices.filter { it !in firedRules }
}

/**
 * One rule as its own set makes it: under TOGETHER, every other rule folded into it as a
 * condition; everywhere else, itself.
 *
 * The folding is the whole of how "a la vez" works, and why it needed almost no new machinery:
 * asking "did rule 2 just happen, and is everything else true right now?" is asking whether rule
 * 2's conditions hold, once the others have been read as states. A sibling with no state reading
 * — another moment — folds to nothing and takes the set with it, which is what
 * [momentsCannotCoincide] exists to say before anybody waits for it.
 *
 * It used to rewrite the rule's own *trigger* too, because a day with no hour meant one drawn
 * minute alone and its window's opening in company. It means the opening either way now
 * ([openingOf]), so there is one reading of a rule and this only has to add the company's.
 */
fun Reminder.ruleInSet(index: Int, shape: DayShape = DayShape.DEFAULT, zone: ZoneId): TriggerRule? {
    val rule = rules.getOrNull(index) ?: return null
    if (!rulesCombine || ruleMatch == RuleMatch.ANY) return rule
    // The set's deadline, when it is a window, is one more fence on every rule of the round:
    // its hours on the round's day (see [deadlineFence]). Under ALL that is the whole of what a
    // set does to a rule; under TOGETHER it goes in after the siblings, in the order [warnings]
    // folds too.
    val plazo = listOfNotNull(deadlineFence(zone))
    if (ruleMatch == RuleMatch.ALL) return if (plazo.isEmpty()) rule else rule.copy(conditions = rule.conditions + plazo)
    val others = rules.filterIndexed { at, _ -> at != index }
    // A sibling that is only ever true at an instant cannot be true at *this* instant, so the
    // set cannot hold and this rule must not ring. Folding it to nothing and carrying on would
    // ring a set that [momentsCannotCoincide] has already called impossible — which is the one
    // way this could have quietly done the wrong thing.
    if (others.any { it.trigger.isMoment }) return null
    return rule.copy(conditions = rule.conditions + others.flatMap { it.conditions } + others.mapNotNull { it.trigger.asState(shape) } + plazo)
}

/**
 * Whether a TOGETHER set asks for two instants to be the same instant, which they are not.
 *
 * The only thing about a set of rules that cannot be seen by folding it together: everything
 * else that can go wrong — circles that do not touch, a moment outside every window — is the
 * ordinary business of [TriggerRule.placesConflict] and [nextFireOfRule] once it is folded.
 * There is no set that nothing can start: a moment arrives, a window opens, a line is crossed.
 */
/**
 * When a rule's circle is worth watching at all, and when it next will be.
 *
 * A place under "a la vez" can only ring while the rest of the set is true, and the part of
 * "the rest" that a clock can settle on its own is its windows. "En la oficina, entre las cinco
 * y las siete" cannot ring at three in the morning, so the watch has no business spending a fix
 * on it until five — which for the phone in a pocket all night is the difference between a
 * dozen reads and none.
 *
 * Only windows gate. A sibling *place* cannot gate another place: answering it would need the
 * very fix this exists to avoid spending.
 *
 * Returns the moment the gate is open from — [now] when it already is, and null when these
 * windows never all hold at once, which is a circle to leave alone entirely.
 */
fun List<Condition.TimeWindow>.openFrom(now: Instant, zone: ZoneId): Instant? {
    if (isEmpty() || allHoldAt(now, zone)) return now
    // A conjunction of windows can only begin where one of them begins, so those are the only
    // candidates worth trying — and one that does not satisfy the others is not the beginning.
    // Not only the NEXT opening of each: with days on the windows the first opening the
    // conjunction has can be nobody's next one ("los lunes de 10 a 11" and "de 10:30 a 12"
    // meet on Monday at half past ten, which is the second window's opening on a Monday, and
    // its next opening is tomorrow), and a null here is a circle never watched at all.
    var best: Instant? = null
    for (window in this) {
        var cursor = now
        var left = OPENINGS_PROBED
        while (left-- > 0) {
            val at = window.opensAfter(cursor, zone) ?: break
            if (allHoldAt(at, zone)) {
                best = best?.let { minOf(it, at) } ?: at
                break
            }
            cursor = at
        }
    }
    return best
}

/** A fortnight of a daily window's openings: enough to meet any set of days a week names. */
private const val OPENINGS_PROBED = 16

/**
 * When this window next opens, or null when it never will again.
 *
 * A window with a date of its own opens on that date and on no other, and once that date has
 * gone it has no opening left — which is what makes a circle beside it worth nothing at all
 * rather than worth a position every evening for ever.
 */
private fun Condition.TimeWindow.opensAfter(now: Instant, zone: ZoneId): Instant? {
    val only = date
    if (only != null) return only.atTime(from).atZone(zone).toInstant().takeIf { it > now }
    return (nextFireOf(Trigger.Interval(from, to, days), "", now, zone, LocalTime.MIDNIGHT) as? NextFire.Scheduled)?.at
}

/**
 * When these windows, all holding at [now], stop holding: the earliest close among them, on
 * the day it falls (a window past midnight closes tomorrow). Null when they do not all hold now,
 * or there are none — nothing is "inside" a window that is not there. What bounds a routine's
 * question retried inside its window (`ReminderFiring.ask`).
 */
fun List<Condition.TimeWindow>.closesFrom(now: Instant, zone: ZoneId): Instant? {
    if (isEmpty() || !allHoldAt(now, zone)) return null
    return minOf { window ->
        val here = now.atZone(zone)
        val close = here.toLocalDate().atTime(window.to).atZone(zone)
        (if (close.isAfter(here)) close else close.plusDays(1)).toInstant()
    }
}

/** The windows on a rule, wherever they came from: its own conditions or a folded-in sibling. */
fun TriggerRule.windows(): List<Condition.TimeWindow> = conditions.filterIsInstance<Condition.TimeWindow>()

fun Reminder.momentsCannotCoincide(): Boolean =
    ruleMatch == RuleMatch.TOGETHER && rulesCombine && rules.count { it.trigger.isMoment } > 1
