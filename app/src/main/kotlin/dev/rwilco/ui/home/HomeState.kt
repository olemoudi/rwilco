package dev.rwilco.ui.home

import dev.rwilco.model.DayShape
import dev.rwilco.model.Action
import dev.rwilco.model.Condition
import dev.rwilco.model.DEFAULT_DAY_START
import dev.rwilco.model.NextFire
import dev.rwilco.model.Recurrence
import dev.rwilco.model.ContactKind
import dev.rwilco.model.overdueContacts
import dev.rwilco.model.Reminder
import dev.rwilco.model.RuleMatch
import dev.rwilco.model.RuleStanding
import dev.rwilco.model.watchedCircles
import dev.rwilco.model.watchingRule
import dev.rwilco.model.ruleStandings
import dev.rwilco.model.SearchHit
import dev.rwilco.model.Section
import dev.rwilco.model.Status
import dev.rwilco.model.unsnoozeLeavesNothing
import dev.rwilco.model.Trigger
import dev.rwilco.model.TriggerFamily
import dev.rwilco.model.family
import dev.rwilco.model.groupForHome
import dev.rwilco.model.isAnchored
import dev.rwilco.model.nextFireOfRule
import dev.rwilco.model.restUntil
import dev.rwilco.model.ruleInSet
import dev.rwilco.model.rulesLookFrom
import dev.rwilco.model.search
import dev.rwilco.model.TagFilter
import dev.rwilco.model.TagPref
import dev.rwilco.model.tagFilters
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import dev.rwilco.model.awaitingAnswer
import dev.rwilco.model.answersOwed
import dev.rwilco.model.owedSince
import dev.rwilco.model.momentDealtWith
import dev.rwilco.model.Deadline
import dev.rwilco.model.hasDeadline
import dev.rwilco.model.isRoutine
import dev.rwilco.model.overdueRoutines
import dev.rwilco.model.doneOnTimeAt
import dev.rwilco.model.routineAnchor
import dev.rwilco.model.routineDeadline
import dev.rwilco.model.nextDueRoutine
import dev.rwilco.model.SnoozePlace
import dev.rwilco.model.nextTime
import dev.rwilco.model.nextTimeOffer

/**
 * What Home says about the routines: how many there are, and the ones whose span is up,
 * longest-waiting first. See `Routines.kt` — the routines themselves live on their own screen,
 * and this is the door to it: a row when nothing is owed, and one row per overdue routine when
 * something is (`RoutinesLine.kt`).
 */
data class RoutinesLineUi(
    val total: Int = 0,
    /** Every routine owed, longest-waiting first; the screen shows [HOME_ROUTINE_ROWS] and counts the rest. */
    val overdue: List<RoutineNameUi> = emptyList(),
    /** The one whose plazo runs out soonest, for the door to name when nothing is owed. */
    val nextDue: RoutineDueUi? = null,
    /**
     * The contacts told about and left unanswered, longest-rung first. **Not the ones whose
     * cadence has run out** — one waiting its turn in the queue is being paced, not neglected,
     * and Home would be handing back the pile the budget exists to spread out (`Contacts.kt`).
     */
    val contacts: List<ContactNameUi> = emptyList(),
)

/** A contact whose turn came and went unanswered; [since] is the last time you spoke. */
data class ContactNameUi(val id: String, val text: String, val kind: ContactKind, val since: Instant)

/**
 * One thing waiting for an answer, as the card at the top of Home says it: its own words, how
 * long it has been waiting, and whether it is a routine — which decides the ink, the way it
 * does everywhere else. See `Waiting.kt` for what "waiting" is, and `WaitingCard.kt` for the
 * card. The tap is the alert screen, which is the only door that can actually answer it.
 */
data class WaitingUi(val id: String, val text: String, val since: Instant, val routine: Boolean)

/**
 * [since] is the moment the count runs from — the last "hecho", or the day it was written.
 * [snoozeOffered] and [onTimeAt] are for the menu a held row opens (0.157.0): whether "posponer"
 * is an answer (its deadline rang and is waiting), and where "lo hice a su hora" would land.
 */
data class RoutineNameUi(
    val id: String,
    val text: String,
    val since: Instant,
    val snoozeOffered: Boolean = false,
    val onTimeAt: Instant? = null,
)

/** A routine still inside its plazo, and when it runs out. */
data class RoutineDueUi(val id: String, val text: String, val at: Instant)

/** How many overdue routines Home lists as rows before it counts the rest in one. */
const val HOME_ROUTINE_ROWS = 3

/** And how many contacts. Four a week can arrive at most, so three rows and a count is plenty. */
const val HOME_CONTACT_ROWS = 3

data class HomeUiState(
    val loaded: Boolean = false,
    /**
     * What is waiting for an answer, longest first: the card above everything else, including
     * the readiness strip — a ring nobody answered outranks a permission that might one day
     * stop one. Taken out of the rows they used to sit in, so Home says each of them once.
     */
    val waiting: List<WaitingUi> = emptyList(),
    val hero: HeroUi? = null,
    val sections: List<SectionUi> = emptyList(),
    val tags: List<TagFilter> = emptyList(),
    val selectedTag: TagFilter? = null,
    /** The routines, in one line; from the whole list, because a tag filter must not hide the door. */
    val routines: RoutinesLineUi = RoutinesLineUi(),
    /** When date-only reminders ring; the cards say so under the date. */
    val defaultTime: LocalTime = LocalTime.of(9, 0),
    /** The hours somebody is up; carried so a preset written in one tap is judged by them too. */
    val dayShape: DayShape = DayShape.DEFAULT,
    /**
     * Reminders, but none for today and none missed: the verdict Home never gave (0.68.0). A
     * phone with five reminders next month showed a list and no answer to "am I free today?",
     * while the widget beside it said "0 hoy".
     */
    val quietToday: Boolean = false,
    /**
     * Every open reminder's card, by id, **whatever the chip says** and whether or not it is
     * lifted onto the waiting card: what a search result opens into (0.146.0). The same cards
     * the sections hold where they hold one — the missed hour and the rest come from the same
     * grouping — so a result opens into exactly the card Home would show. Routines have none:
     * they are a line on Home, not a card.
     */
    val cards: Map<String, ReminderCardUi> = emptyMap(),
    /** The store could not be read: an error to say, not a loading state to sit in for ever. */
    val failed: Boolean = false,
) {
    /**
     * Nothing open at all (as opposed to a filter that matched nothing). A reminder waiting for
     * an answer counts: it is lifted out of the sections, and without this the one reminder on
     * the phone ringing unanswered drew the "write your first one" invitation under it.
     */
    val empty: Boolean get() = loaded && !failed && hero == null && sections.isEmpty() && waiting.isEmpty() && selectedTag == null
}

/**
 * Where a reminder's card sits in Home's list, or null when it has no row to go to — a filter is
 * hiding it, or the save has not reached the screen yet.
 *
 * The hero counts: it is lifted out of its *section* but it is still a row in the same column,
 * and a list scrolled well down is a list with the hero off the top of it — which is exactly
 * where a reminder goes when an edit gives it the soonest moment on the phone.
 *
 * It exists because "take me to the card I just saved" needs an *index* and a `LazyColumn` only
 * ever knows about the keys it has composed. So this is a **mirror of the order that column is
 * built in**, and the two have to be changed together — which is why it is here, pure, and
 * pinned by a test, rather than counted out at the call site where nothing would ever notice it
 * drifting.
 *
 * [strip], [pinned], [undoRow] and [tagsRow] are the items above the list that come and go;
 * searching and the loading placeholder are not asked about, because neither is on screen when
 * somebody arrives back from a save. [tagsRow] defaults to what the chips alone would decide,
 * but the screen also draws it for tags with nothing open to filter (the door to the panel),
 * and says so.
 */
/** Nothing waiting for an answer: the question `calmForCheer` asks of the rows, asked of what Home already built. */
val HomeUiState.calm: Boolean get() = waiting.isEmpty()

fun homeCardIndex(
    state: HomeUiState,
    id: String,
    strip: Boolean,
    pinned: Boolean,
    undoRow: Boolean = false,
    tagsRow: Boolean = state.tags.isNotEmpty(),
    /**
     * How many routine rows sit under the rows above and over the hero: one door when nothing
     * is owed, one row per overdue routine when something is. Not drawn while searching.
     */
    routinesRows: Int = 0,
    /** And how many contact rows under those. **Keep in step with the list in HomeScreen.** */
    contactsRows: Int = 0,
    /** The "esperando respuesta" card, above everything: one row whatever is on it. */
    waitingRow: Boolean = state.waiting.isNotEmpty(),
    /** The line of encouragement under the hero (0.151.0), when there is one to say. */
    cheerRow: Boolean = false,
): Int? {
    var index = 0
    if (waitingRow) index++
    if (strip) index++
    if (pinned) index++
    if (tagsRow) index++
    if (undoRow) index++
    index += routinesRows
    index += contactsRows
    if (state.hero != null) {
        if (state.hero.card.id == id) return index
        index++
    }
    if (cheerRow) index++
    if (state.quietToday) index++
    for (section in state.sections) {
        index++ // the section's own heading
        val at = section.cards.indexOfFirst { it.id == id }
        if (at >= 0) return index + at
        index += section.cards.size
    }
    return null
}

/**
 * The flipped set with [id] shown *open*, whatever the mode is — what a save asks for, so the
 * words are there to read back and the pencil is one tap away.
 *
 * The flipped set holds the exceptions to the mode ([dev.rwilco.ui.home.HomeViewModel.flippedCards]),
 * so "open" is which side of it the card belongs on: an exception while the list is folded away,
 * and no exception while it is not. Pure, because it is the one bit of that state with a rule
 * in it rather than a toggle.
 */
fun shownOpen(flipped: Set<String>, id: String, compact: Boolean): Set<String> =
    if (compact) flipped + id else flipped - id

/**
 * The one card that glows. [snoozed] when the moment shown is a "remind me later" rather than
 * the reminder's own: without it a postponed reminder comes back as "next up" with a countdown
 * and no hint that it is there because somebody pushed it away.
 */
/**
 * [atEarliest] is a moment the reminder cannot ring *before* rather than one it will ring at:
 * a place with hours on it, whose window opens then. The card says so instead of promising.
 */
data class HeroUi(
    val card: ReminderCardUi,
    val at: Instant,
    val snoozed: Boolean = false,
    val atEarliest: Boolean = false,
)

data class SectionUi(val section: Section, val cards: List<ReminderCardUi>)

data class ReminderCardUi(
    val id: String,
    val text: String,
    val tags: List<String>,
    val triggers: List<TriggerRowUi>,
    val actions: Set<Action>,
    val paused: Boolean,
    /** The day a pause lifts itself; null for one with no day on it, and for anything not paused. */
    val pausedUntil: LocalDate? = null,
    /**
     * How this card's rules are read together, or null when there is only one of them and
     * there is no set to read.
     *
     * The reading itself rather than a word for it: the card draws the set as a tree
     * ([RuleTree]) whose trunk and glyph both come from this, and a string resource could only
     * ever have said one of the two.
     */
    val match: RuleMatch? = null,
    /**
     * When somebody pushed it away to, while that moment is still ahead.
     *
     * It is on the card and not only on the hero because a snooze is the whole answer to "when
     * does this ring next", and the rows underneath cannot say it: they go on describing the
     * rule, so a fortnightly reminder put off for two hours read as a fortnight away — the one
     * card on Home that was telling somebody the opposite of what would happen. The hero says
     * it in its own words (it is what fires next); every other card says it here.
     */
    val snoozedUntil: Instant? = null,
    /** Or the place it was pushed away to: "cuando llegue a casa". The two are never both set. */
    val snoozedToPlace: Trigger.Location? = null,
    /**
     * Or left to its own rules: "la próxima vez que llegue a Mercadona", with the door when one
     * can be named ([dev.rwilco.model.nextTime]). Never beside the two above.
     */
    val snoozedToRules: SnoozePlace.NextTime? = null,
    /** Taking the snooze off would leave nothing of its own to ring ([dev.rwilco.model.unsnoozeLeavesNothing]). */
    val unsnoozeLeavesNothing: Boolean = false,
    /**
     * "La próxima vez…" as an answer to the ring this card is about, for its menu: null while no
     * ring is owed one, or when nothing of its own would ring it again ([nextTimeOffer]).
     */
    val nextTime: SnoozePlace.NextTime? = null,
    /**
     * For a card under "Vencidos", the moment that got away ([dev.rwilco.model.HomeEntry.missedAt]),
     * so the card can say "debía sonar hace 3 h". The rows under it go on describing the rule
     * ("09:00 · lunes") exactly as a future card's do, which is why the section heading was the
     * only thing telling the two apart.
     */
    val missedAt: Instant? = null,
    /**
     * It can never ring ([dev.rwilco.model.HomeEntry.cannotRing]) — the one card under
     * "Vencidos" with no [missedAt] to show, because it never had a moment to miss. The row it
     * gets says the same sentence the editor said over "Guardar", which is the only other place
     * the app ever mentions it.
     */
    val cannotRing: Boolean = false,
    /**
     * The tag whose colour runs down the card's edge, or null for a reminder with no tags.
     *
     * It was the family of whatever fires next, which was the honest reading and the wrong one
     * to look at: on a real list nearly everything next is a clock, so nearly every card came
     * out the same blue and the rhythm the band exists for never appeared. A tag is what
     * actually varies between one card and the next — and it is the person's own word for the
     * thing, which is a better reason to give something a colour than the shape of its trigger.
     * The first tag, the one the footer reads first; nothing for an untagged reminder, which is
     * a state Home already has a chip for.
     */
    val railTag: String? = null,
    /**
     * The recurrence, when it works out its own moments — and only then.
     *
     * It gets a row of its own because it is a "when" like any other and the triggers cannot
     * speak for it: a reminder whose only arrangement is "cada 6 h" or "cada lunes" has no
     * trigger at all, and without this its card said nothing whatsoever about when it rings.
     * `ByTrigger` is left out on purpose: the random window already on the card IS that answer,
     * and saying it twice is noise.
     */
    val recurrence: Recurrence? = null,
    /**
     * The deadline on the set, where it means anything, and when the round under way runs
     * out — null while none is running (a timer waiting for its first moment, a round that
     * rang). The card says both, because neither is visible anywhere else.
     */
    val deadline: Deadline? = null,
    val expiresAt: Instant? = null,
    /**
     * The moment "saltar la próxima" would let pass, or null where there is nothing to skip.
     *
     * The act itself is not new: a "hecho" given to a recurring reminder that is not waiting
     * for an answer already spends its next round ([momentDealtWith]). What was missing was
     * the name — the only way to miss one round of "cada día" was to pause it and remember to
     * come back. Only a reminder that comes back has a next one to skip; one that is ringing
     * has an answer owed first, and that answer is "hecho".
     */
    val skipsMoment: Instant? = null,
    /**
     * When it comes back, while a recurrence is holding its rules quiet — and null the rest of
     * the time, when the rules on the card speak for themselves.
     *
     * The same complaint the snooze row answers, one round further out: a card whose rules say
     * "los lunes" says exactly that on the Thursday it was dealt with, and the Monday it means
     * is the one it will *not* ring on. Nothing else on a plain card could say so — the hero
     * says its moment in its own words, but past a week ([dev.rwilco.model.HERO_HORIZON]) a
     * reminder is not the hero, and a weekly one dealt with today is always past it. So the
     * recurrence row, which is the row about coming back, says when.
     */
    val returnsAt: Instant? = null,
    /**
     * Whether "posponer" is an answer this card can give from Home.
     *
     * Only where it *is* an answer: the reminder rang and nobody has dealt with it since
     * ([awaitingAnswer]), or it is already put off and the question is "until when, then". A
     * card whose moment is still ahead gets no offer — a snooze outranks every rule and is spent
     * on its own, so putting a future reminder off to before its moment rings it twice; moving
     * a moment that has not come is editing, and the card opens the editor.
     */
    val snoozeOffered: Boolean = false,
)

/** One trigger row: the strings are formatted in the composable, which has the locale. */
data class TriggerRowUi(
    val trigger: Trigger,
    /** What has to hold for the moment to count; empty for most rules. */
    val conditions: List<Condition>,
    val family: TriggerFamily,
    /** The definite moment, when there is one. */
    val nextAt: Instant?,
    /** A random trigger's window for the day of its next draw. */
    val window: Pair<Instant, Instant>?,
    /**
     * Where this rule stands in its set right now — ticked off under "todos", true or not under
     * "a la vez". Null for a lone rule and for "cualquiera", where a rule has no standing.
     */
    val standing: RuleStanding? = null,
    /**
     * The doubt this phone's positions come back with, when it is wider than this rule's circle;
     * null when the circle is comfortably inside it, and null while the watch has not looked
     * enough times to have an opinion.
     *
     * **It is a "how often", not a "whether"** — the number is the *middle* of the recent looks
     * ([dev.rwilco.model.WatchLog.typicalAccuracyM]), so a circle under it is one more than half
     * of them cannot settle, and arriving takes a fix at least as tight as the circle
     * (`insideAfter`'s `false` branch). The same fifty-metre circle is entered perfectly well
     * off the ±15 m the sky gives in the street and not at all off the ±70 m of a wifi position
     * indoors: what somebody sees is a reminder that works when they walk home and does not
     * when they are already in. Saying "this phone cannot measure it" was the first wording and
     * it was wrong — the owner said so, having watched these reminders work for months.
     *
     * The editor says it while a radius is being chosen (0.77.0), which reaches the next place
     * somebody writes and none of the ones already written months ago — and those are the
     * reminders that are quietly unreliable. So the card says it too, on the rule it is about.
     */
    val doubtM: Int? = null,
    /**
     * Whether the place watch is spending anything on this rule's circle right now.
     *
     * Always true for everything that is not a place: nothing else costs a radio. A circle
     * whose gate is shut ("en la oficina, a la vez que de 17 a 19", at three in the morning)
     * is judged for free on the positions other reminders pay for and asks for none of its
     * own, and the mark says so — the shape is the battery, the colour is the answer.
     */
    val watched: Boolean = true,
)

/**
 * A tag as the panel behind the row's "+" shows it: its name, and whether it leads the row.
 *
 * Not part of [HomeUiState]: the panel is a door off Home rather than a part of it, and every
 * card on the screen would be rebuilt for a tag being renamed inside a dialog.
 */
data class TagRow(
    val name: String,
    val pinned: Boolean,
    /**
     * Whether any *open* reminder carries it, which is whether Home gives it a chip.
     *
     * A tag left only on finished reminders still exists and is still offered by the editor, so
     * it belongs in this list — but pinning it moves nothing and it will not be found in the row,
     * and a panel that did not say so is a panel where half the rows are quietly inert.
     */
    val onHome: Boolean = true,
)

/** Everything Home shows, from the open reminders. Pure and JVM-tested. */
fun buildHomeState(
    reminders: List<Reminder>,
    defaultTime: LocalTime,
    now: Instant,
    zone: ZoneId,
    selectedTag: TagFilter?,
    dayStart: LocalTime = DEFAULT_DAY_START,
    /** The hours somebody is up, which is where a moment "at random during the day" comes from. */
    shape: DayShape = DayShape.DEFAULT,
    /**
     * What this phone's positions usually come back at ([dev.rwilco.model.WatchLog.typicalAccuracyM]),
     * or null while the watch has not looked enough times to have an opinion: the one number
     * that says whether a circle can be judged at all. See [TriggerRowUi.doubtM].
     */
    fixAccuracyM: Int? = null,
    /** Is the phone inside this rule's circle? Only the place watch knows; null when nothing does. */
    inside: (String, Int) -> Boolean? = { _, _ -> null },
    /** What the person has said about their own tags; here, only which ones lead the row. */
    tagPrefs: List<TagPref> = emptyList(),
    /**
     * Whether one of our cards about this reminder is still in the shade — the second witness
     * to "waiting for an answer"; see `Waiting.kt`. Only Android can answer it, so it arrives
     * as a question, and a caller with no way to ask (every test that is not about this) says
     * no and gets the row's own word.
     */
    cardOpen: (String) -> Boolean = { false },
): HomeUiState {
    val tags = tagFilters(reminders, tagPrefs)
    // A filter on something that is no longer offered is no filter: the last reminder carrying
    // that tag was deleted, the last untagged one was named, the last paused one resumed.
    // Case-insensitively, and by the spelling on offer: the chip reads whichever spelling
    // came first, and a filter set on "Compra" must not clear because that reminder went and
    // "compra" is what is left.
    val filter = selectedTag?.let { chosen ->
        if (chosen !is TagFilter.Named) chosen.takeIf { it in tags }
        else tags.firstOrNull { it is TagFilter.Named && it.tag.equals(chosen.tag, ignoreCase = true) }
    }
    // **From the whole list, before the filter**: an answer owed is not somebody's filing, and a
    // chip must not hide one — the same reason the routines line is built from everything.
    val waiting = answersOwed(reminders, now, cardOpen)
    val lifted = waiting.map { it.id }.toSet()
    val groups = groupForHome(reminders, now, zone, defaultTime, filter, dayStart, shape, lifted)
    fun card(reminder: Reminder, missedAt: Instant? = null, next: NextFire? = null, cannotRing: Boolean = false): ReminderCardUi {
        val standings = reminder.ruleStandings(now, zone, dayStart, shape) { index -> inside(reminder.id, index) }
        val circles = reminder.watchedCircles(now, zone, defaultTime, shape, dayStart)
        // **Asked from where the reminder itself looks**, not from now ([rulesLookFrom]): a
        // moment already spent is spent, and rules resting between two rounds of a recurrence
        // are not about to produce the moment they would have produced yesterday.
        val rest = reminder.restUntil(zone, dayStart, shape)?.takeIf { it > now }
        val from = reminder.rulesLookFrom(now, rest)
        val rows = reminder.rules.mapIndexed { index, rule ->
            // Under "a la vez" the row says when the folded rule next holds, which is what
            // will ring; a fold of two moments never does, and the row says nothing.
            val next = reminder.ruleInSet(index, shape, zone)?.let { nextFireOfRule(it, reminder.id, from, zone, defaultTime, shape) }
            TriggerRowUi(
                trigger = rule.trigger,
                conditions = rule.conditions,
                family = rule.trigger.family,
                nextAt = (next as? NextFire.Scheduled)?.at,
                window = (next as? NextFire.Sometime)?.let { it.windowStart to it.windowEnd },
                standing = standings.getOrNull(index),
                doubtM = fixAccuracyM?.takeIf { doubt -> (rule.trigger as? Trigger.Location)?.let { it.radiusM < doubt } == true },
                watched = rule.trigger !is Trigger.Location || circles.watchingRule(index),
            )
        }
        return ReminderCardUi(
            id = reminder.id,
            text = reminder.text,
            tags = reminder.tags,
            triggers = rows,
            actions = reminder.actions,
            railTag = reminder.tags.firstOrNull(),
            paused = reminder.status == Status.PAUSED,
            pausedUntil = reminder.pausedUntil?.takeIf { reminder.status == Status.PAUSED },
            // A paused reminder rings at no moment at all, so a snooze on it is not news.
            snoozedUntil = reminder.snoozedUntil?.takeIf { it > now && reminder.status == Status.ACTIVE },
            snoozedToPlace = reminder.snoozedToPlace?.takeIf { reminder.status == Status.ACTIVE },
            // With nothing left to name — the rules edited since — it still says it was put off.
            snoozedToRules = if (reminder.snoozedToRules && reminder.status == Status.ACTIVE) {
                reminder.nextTime(now, zone, defaultTime, dayStart, shape) ?: SnoozePlace.NextTime(null)
            } else {
                null
            },
            nextTime = reminder.nextTimeOffer(now, zone, defaultTime, dayStart, shape),
            unsnoozeLeavesNothing = reminder.status == Status.ACTIVE && reminder.unsnoozeLeavesNothing(now, zone, defaultTime, dayStart, shape),
            missedAt = missedAt,
            cannotRing = cannotRing,
            // Only while it rests: with the rules speaking again they say it themselves.
            returnsAt = rest?.let { (next as? NextFire.Scheduled)?.at },
            match = reminder.ruleMatch.takeIf { reminder.rules.size > 1 },
            recurrence = reminder.recurrence.takeIf { it.isAnchored },
            deadline = reminder.deadline.takeIf { reminder.hasDeadline },
            expiresAt = reminder.expiresAt.takeIf { reminder.hasDeadline && reminder.status == Status.ACTIVE },
            snoozeOffered = reminder.awaitingAnswer(now) ||
                (reminder.status == Status.ACTIVE && (reminder.snoozedUntil?.let { it > now } == true || reminder.snoozedToPlace != null || reminder.snoozedToRules)),
            skipsMoment = if (reminder.status == Status.ACTIVE && reminder.recurrence != Recurrence.None) {
                reminder.momentDealtWith(now, zone, defaultTime, dayStart, shape)
            } else {
                null
            },
        )
    }
    val heroCard = groups.hero?.let { card(it.entry.reminder, next = it.entry.next) }
    val sections = groups.sections.map { (section, entries) -> SectionUi(section, entries.map { card(it.reminder, it.missedAt, it.next, it.cannotRing) }) }
    // Unfiltered for the search's sake: under a chip, the grouping is asked again without it.
    // Without one the cards above are already all of them, and none is built twice.
    val shown = if (filter == null) {
        (listOfNotNull(heroCard) + sections.flatMap { it.cards }).associateBy { it.id }
    } else {
        groupForHome(reminders, now, zone, defaultTime, null, dayStart, shape, lifted).let { all ->
            (listOfNotNull(all.hero?.let { card(it.entry.reminder, next = it.entry.next) }) +
                all.sections.values.flatten().map { card(it.reminder, it.missedAt, it.next, it.cannotRing) }).associateBy { it.id }
        }
    }
    val cards = reminders
        .filter { it.status != Status.DONE && !it.isRoutine }
        .associate { reminder -> reminder.id to (shown[reminder.id] ?: card(reminder)) }
    val today = now.atZone(zone).toLocalDate()
    val heroToday = groups.hero?.entry?.wake?.at?.atZone(zone)?.toLocalDate() == today
    val busySections = groups.sections.keys.any { it == Section.TODAY || it == Section.OVERDUE }
    return HomeUiState(
        loaded = true,
        waiting = waiting.map { WaitingUi(it.id, it.text, it.owedSince(), it.isRoutine) },
        // "Nada para hoy" over a card saying something rang and nobody answered is Home
        // contradicting itself in two rows.
        quietToday = (groups.hero != null || groups.sections.isNotEmpty()) && waiting.isEmpty() &&
            !heroToday && !busySections && filter == null,
        hero = groups.hero?.let { hero ->
            HeroUi(
                // The hero says its moment in its own words, so it needs no [returnsAt] — but
                // it is carried all the same, the way the snooze is, and HeroCard leaves it out.
                card = heroCard!!,
                at = hero.entry.wake!!.at,
                snoozed = (hero.entry.next as? NextFire.Scheduled)?.snoozed == true,
                atEarliest = hero.atEarliest,
            )
        },
        sections = sections,
        cards = cards,
        tags = tags,
        selectedTag = filter,
        routines = RoutinesLineUi(
            total = reminders.count { it.isRoutine && it.status != Status.DONE },
            // Lifted out of here too, for the same reason they are lifted out of the sections:
            // a routine whose question is open is on the card above, where it can be answered.
            overdue = overdueRoutines(reminders, now, zone, dayStart)
                .filter { it.id !in lifted }
                .map { RoutineNameUi(it.id, it.text, it.routineAnchor(), it.awaitingAnswer(now), it.doneOnTimeAt(now, zone, dayStart)) },
            nextDue = nextDueRoutine(reminders, now, zone, dayStart)?.let { RoutineDueUi(it.id, it.text, it.routineDeadline(zone, dayStart)!!) },
            // No queue is needed here: "its turn came and nobody answered" is written in the row
            // itself, which is the whole reason contactOwed reads awaitingAnswer. Nothing is
            // lifted out of this one: a contact is never on the card above ([answerOwed]).
            contacts = overdueContacts(reminders, now).map { ContactNameUi(it.id, it.text, it.contactKind!!, it.routineAnchor()) },
        ),
        defaultTime = defaultTime,
        dayShape = shape,
    )
}

/** What the magnifier shows: the query as typed, and what it found. */
data class SearchUiState(
    val open: Boolean = false,
    val query: String = "",
    val hits: List<SearchHitUi> = emptyList(),
) {
    /** Typed something, found nothing — as opposed to an empty field, which found nothing yet. */
    val nothingFound: Boolean get() = open && query.isNotBlank() && hits.isEmpty()
}

/** One result. The two kinds are separate types because tapping them does different things. */
sealed interface SearchHitUi {
    /** Stable across queries so the list animates rows instead of rebuilding them. */
    val key: String

    /**
     * Only ever an open one: what was done is searched on the Hechos screen (0.146.0).
     * [source] is the reminder itself, for the one line only a composition can word — *when* it
     * rings (0.134.0): a search for "casa" that finds a reminder by its place has to show the
     * place, and two reminders with the same words are told apart by their hour and nothing else.
     */
    data class OfReminder(
        val id: String,
        val text: String,
        val tags: List<String>,
        val routine: Boolean = false,
        val source: Reminder? = null,
    ) : SearchHitUi {
        override val key: String get() = "reminder-$id"
    }

    /** [count] open reminders carry it; tapping filters Home by it. */
    data class OfTag(val tag: String, val count: Int) : SearchHitUi {
        override val key: String get() = "tag-$tag"
    }
}

/** The search results for [query] over the open reminders. Pure and JVM-tested. */
fun buildSearchState(reminders: List<Reminder>, query: String, open: Boolean): SearchUiState = SearchUiState(
    open = open,
    query = query,
    hits = if (!open) emptyList() else search(reminders, query).map { hit ->
        when (hit) {
            is SearchHit.OfReminder -> SearchHitUi.OfReminder(
                hit.reminder.id, hit.reminder.text, hit.reminder.tags,
                routine = hit.reminder.isRoutine, source = hit.reminder,
            )
            is SearchHit.OfTag -> SearchHitUi.OfTag(hit.tag, hit.count)
        }
    },
)
