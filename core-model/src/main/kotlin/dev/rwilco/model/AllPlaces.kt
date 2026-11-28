package dev.rwilco.model

import java.time.Duration
import java.time.Instant

/*
 * "Hecha cuando pase por todos": a routine done by a round of places, not by one (0.216.0).
 *
 * A place that counts as done ([TriggerRule.resets]) used to count on its own: leaving the garage
 * is the car moving. Some deeds are a round, though — "la compra" is the greengrocer, the butcher
 * and the bakery; "recados" is the post office and the bank — and any one of them alone is not
 * the deed. So a routine with two or more places that count as done can ask for **all of them**,
 * each crossed the way its own rule says (arriving or leaving), **inside one stretch of time**
 * ([Recurrence.Since.allPlacesWithinMinutes]). The last one to complete the set is the "hecho";
 * the ones before it are only written down ([FiringKind.VISITED]).
 *
 * **The round is read off the history**, not kept on the row: a visit is a line, so it survives
 * the process dying between the bakery and the bank, the vault carries it, and the editor's
 * history card shows it. A line counts for a rule when:
 * - it is that rule's (its index) *and* that rule's doorway as the rule stands now (the side and
 *   the place's name) — an edit that moved, removed or replaced the place is not the place that
 *   was visited;
 * - it is inside the stretch, counted back from the crossing that would complete the set
 *   ([now] − the window): a **sliding** window, so the bakery visited twice counts its later visit;
 * - and it is after everything that ended the last round: the last "hecho" ([Reminder.lastDealtAt]),
 *   and the last place reset or its undo — undone, a reset was not a deed, and the visits that
 *   led to it must not complete the next one on their own.
 */

/** The rules that count as done, by index: places only ([TriggerRule.resetsRoutine]). */
val Reminder.vouchingRules: List<Int> get() = rules.indices.filter { rules[it].resetsRoutine }

/**
 * One thing that counts a routine as done (0.217.0): a place rule, by index, or a piece of
 * [Evidence], by id. The name the round, the firing and the history share for both.
 */
sealed interface Voucher {
    data class Place(val ruleIndex: Int) : Voucher

    data class Source(val evidenceId: String) : Voucher
}

/** Everything that counts this routine as done: its places, then its evidence. */
val Reminder.vouchers: List<Voucher>
    get() = vouchingRules.map { Voucher.Place(it) } + evidence.map { Voucher.Source(it.id) }

/**
 * How long the round has to take, or null when each voucher counts on its own: not a routine, no
 * window asked for, or fewer than two things that count as done — one is a round of one, and the
 * window has nothing to bound. Since 0.217.0 the round is places *and* evidence.
 */
val Reminder.allPlacesWindow: Duration?
    get() {
        val minutes = (recurrence as? Recurrence.Since)?.allPlacesWithinMinutes ?: return null
        if (minutes <= 0 || vouchers.size < 2) return null
        return Duration.ofMinutes(minutes.toLong())
    }

/** The history's word for a doorway: the side and the place's name. The same shape a snooze to a place keeps. */
fun Trigger.Location.doorDetail(): String = snoozeDetail()

/** The history's word for [voucher] as the routine stands now, or null for one that is no longer there. */
fun Reminder.voucherDetail(voucher: Voucher): String? = when (voucher) {
    is Voucher.Place -> (rules.getOrNull(voucher.ruleIndex)?.takeIf { it.resetsRoutine }?.trigger as? Trigger.Location)?.doorDetail()
    is Voucher.Source -> evidence.firstOrNull { it.id == voucher.evidenceId }?.detail()
}

/** Which voucher a history line is about, or null for a line that names none this routine still has. */
private fun Reminder.voucherOf(line: FiringEvent): Voucher? {
    val index = line.ruleIndex
    val voucher = if (index != null) Voucher.Place(index) else evidenceWordOf(line.detail)?.let { Voucher.Source(it.id) } ?: return null
    // A place line counts only while that rule is still that doorway (an edit that replaced the
    // place is not the place visited); an evidence line while that evidence is still there.
    val now = voucherDetail(voucher) ?: return null
    return voucher.takeIf { voucher is Voucher.Source || now == line.detail }
}

/**
 * Which vouchers of the round stand visited at [now], read off [history] (any order). Empty when
 * each counts on its own ([allPlacesWindow] null). See the file's note.
 */
fun Reminder.vouchersVisited(history: List<FiringEvent>, now: Instant): Set<Voucher> {
    val window = allPlacesWindow ?: return emptySet()
    val roundEnded = history.filter { it.kind == FiringKind.RESET || it.kind == FiringKind.UNRESET }.maxOfOrNull { it.at }
    val from = listOfNotNull(now.minus(window), lastDealtAt, roundEnded).max()
    return history
        .filter { it.kind == FiringKind.VISITED && it.at > from && it.at <= now }
        .mapNotNull { voucherOf(it) }
        .toSet()
}

/** [vouchersVisited], by the places' rule indices alone. */
fun Reminder.placesVisited(history: List<FiringEvent>, now: Instant): Set<Int> =
    vouchersVisited(history, now).filterIsInstance<Voucher.Place>().mapTo(LinkedHashSet()) { it.ruleIndex }

/**
 * Whether [voucher], seen at [now], completes the round — every voucher visited inside the
 * window, this one included. True for one that counts on its own, which is what every place did
 * before the window existed.
 */
fun Reminder.completesRound(voucher: Voucher, history: List<FiringEvent>, now: Instant): Boolean {
    if (allPlacesWindow == null) return true
    return (vouchersVisited(history, now) + voucher).containsAll(vouchers)
}

/** [completesRound] for the place of rule [ruleIndex]. */
fun Reminder.completesPlaces(ruleIndex: Int, history: List<FiringEvent>, now: Instant): Boolean =
    completesRound(Voucher.Place(ruleIndex), history, now)
