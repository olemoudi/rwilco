package dev.rwilco.model

import java.time.Duration
import java.time.Instant

/*
 * Evidence read after the fact (A3, B4, B5; 0.219.0): an app's time on screen and the call log.
 *
 * Neither tells an app anything as it happens; both can be asked what happened since a moment.
 * So they are asked **before the app bothers anybody** — before a routine's question is put,
 * before its deadline rings, before a contact's turn is told — and on a slow round in between
 * (`EvidenceWorker`) so the routines list does not say "No" about a thing already done. What is
 * found is dated to when it happened, not to when it was read.
 *
 * Read from the last "hecho" ([pullFrom]): a deed before it was the last round's.
 */

/** Evidence the phone can only be asked about afterwards. */
val Evidence.pulled: Boolean get() = this is Evidence.AppUse || this is Evidence.Call

/** The routine's evidence of that kind. */
val Reminder.pulledEvidence: List<Evidence> get() = evidence.filter { it.pulled }

/** From when a routine's pulled evidence is read: where its count runs from ([routineAnchor]). */
fun Reminder.pullFrom(): Instant = routineAnchor()

/** An app coming to the screen ([resumed]) or leaving it, as the phone's usage log says. */
data class UsageMark(val at: Instant, val resumed: Boolean)

/** A stretch an app spent on screen. */
data class ScreenSpan(val from: Instant, val to: Instant)

/**
 * The marks as stretches on screen: each resume to the next pause. A resume with no pause after
 * it is still on screen at [until]; a pause with no resume before it (the log starts mid-session)
 * is dropped, since its start is not known.
 */
fun foregroundSpans(marks: List<UsageMark>, until: Instant): List<ScreenSpan> {
    val spans = mutableListOf<ScreenSpan>()
    var open: Instant? = null
    for (mark in marks.sortedBy { it.at }) {
        if (mark.resumed) {
            if (open == null) open = mark.at
        } else {
            open?.let { spans += ScreenSpan(it, mark.at) }
            open = null
        }
    }
    open?.let { spans += ScreenSpan(it, until) }
    return spans
}

/**
 * When the time on screen since [from], added up, reached [min] — or null if it has not. A
 * [min] of zero is the first time the app was **opened** after [from]: a session already open at
 * [from] is the one that counted last time, not a new opening (0.224.0, the review).
 */
fun usageReachedAt(spans: List<ScreenSpan>, from: Instant, min: Duration): Instant? {
    var total = Duration.ZERO
    for (span in spans.sortedBy { it.from }) {
        val start = maxOf(span.from, from)
        if (span.to <= start) continue
        if (min.isZero) {
            if (span.from > from) return span.from
            continue
        }
        val length = Duration.between(start, span.to)
        if (total + length >= min) return start + (min - total)
        total += length
    }
    return null
}

/** A call in the log: the other number, when it started, and how long it lasted. */
data class CallMark(val number: String, val start: Instant, val seconds: Long)

/**
 * Whether two numbers are the same line: the digits alone, compared on their last nine — the
 * length of a Spanish number, and enough to tell lines apart while ignoring "+34", "0034" and
 * the spaces somebody typed.
 */
fun sameNumber(a: String, b: String): Boolean {
    val x = a.filter(Char::isDigit)
    val y = b.filter(Char::isDigit)
    if (x.length < MIN_NUMBER_DIGITS || y.length < MIN_NUMBER_DIGITS) return false
    return x.takeLast(NUMBER_DIGITS) == y.takeLast(NUMBER_DIGITS)
}

/** When the first call with one of [numbers] after [from] lasting [minSeconds] ended, or null. */
fun callReachedAt(calls: List<CallMark>, numbers: List<String>, from: Instant, minSeconds: Int): Instant? =
    calls.filter { call -> call.start >= from && call.seconds >= minSeconds && numbers.any { sameNumber(it, call.number) } }
        .minByOrNull { it.start }
        ?.let { it.start.plusSeconds(it.seconds) }

private const val NUMBER_DIGITS = 9
private const val MIN_NUMBER_DIGITS = 6
