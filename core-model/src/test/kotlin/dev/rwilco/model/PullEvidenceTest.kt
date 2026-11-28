package dev.rwilco.model

import dev.rwilco.model.Fixtures.now
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration

/** An app's time on screen and the call log, read after the fact (A3, B4, B5). */
class PullEvidenceTest {

    private fun min(n: Long) = Duration.ofMinutes(n)
    private fun at(minutes: Long) = now + min(minutes)

    @Test
    fun `the marks become stretches on screen, open ones running to now and orphans dropped`() {
        val marks = listOf(
            UsageMark(at(-5), resumed = false), // the log started mid-session
            UsageMark(at(0), resumed = true),
            UsageMark(at(1), resumed = true), // a second activity of the same app
            UsageMark(at(4), resumed = false),
            UsageMark(at(10), resumed = true),
        )
        assertEquals(listOf(ScreenSpan(at(0), at(4)), ScreenSpan(at(10), at(12))), foregroundSpans(marks, until = at(12)))
    }

    @Test
    fun `time on screen adds up from the last hecho, and is dated to when it got there`() {
        val spans = listOf(ScreenSpan(at(0), at(4)), ScreenSpan(at(10), at(20)))
        assertEquals(at(16), usageReachedAt(spans, from = at(-60), min = min(10)))
        // Counted only from the last hecho: two minutes of the first stretch, then eight more.
        assertEquals(at(18), usageReachedAt(spans, from = at(2), min = min(10)))
        assertNull(usageReachedAt(spans, from = at(0), min = min(15)))
        // Zero is opening it at all.
        assertEquals(at(10), usageReachedAt(spans, from = at(5), min = Duration.ZERO))
        assertNull(usageReachedAt(spans, from = at(30), min = Duration.ZERO))
        // A session already open at the last hecho is not a new opening.
        assertNull(usageReachedAt(listOf(ScreenSpan(at(0), at(40))), from = at(30), min = Duration.ZERO))
    }

    @Test
    fun `a number is the same line however it was typed`() {
        assertTrue(sameNumber("+34 600 11 22 33", "600112233"))
        assertTrue(sameNumber("0034600112233", "600-11-22-33"))
        assertFalse(sameNumber("600112233", "600112234"))
        assertFalse(sameNumber("112", "112"))
    }

    @Test
    fun `the first call long enough with one of the numbers, ended`() {
        val calls = listOf(
            CallMark("600112233", at(-10), 300), // before the last hecho
            CallMark("+34600112233", at(5), 20), // too short
            CallMark("611000000", at(6), 600), // somebody else
            CallMark("600 112 233", at(30), 90),
            CallMark("600112233", at(60), 120),
        )
        assertEquals(at(30).plusSeconds(90), callReachedAt(calls, listOf("+34 600 11 22 33"), from = at(0), minSeconds = 60))
        assertNull(callReachedAt(calls, listOf("699999999"), from = at(0), minSeconds = 60))
    }

    @Test
    fun `pulled evidence and where it is read from`() {
        val app = Evidence.AppUse("a", "com.duolingo", "Duolingo", minMinutes = 10)
        val call = Evidence.Call("c", listOf("600112233"), "Ana")
        val car = Evidence.Bluetooth("b", "AA", "Coche")
        val routine = Reminder(
            id = "r",
            text = "Inglés",
            recurrence = Recurrence.Since(1, RecurrenceUnit.DAYS, evidence = listOf(app, call, car)),
            createdAt = now,
            updatedAt = now,
        )
        assertEquals(listOf(app, call), routine.pulledEvidence)
        assertEquals(now, routine.pullFrom())
        assertEquals(at(30), routine.copy(lastDealtAt = at(30)).pullFrom())
    }

    @Test
    fun `apps and calls survive the column, with only what was asked for written`() {
        val since = Recurrence.Since(
            1,
            RecurrenceUnit.DAYS,
            evidence = listOf(Evidence.AppUse("a", "com.duolingo", "Duolingo", confirm = true), Evidence.Call("c", listOf("600112233"), "Ana")),
        )
        val written = ReminderCodec.encodeRecurrence(since)
        assertEquals(since, ReminderCodec.decodeRecurrence(written))
        assertFalse("minMinutes" in written || "minSeconds" in written, written)
        assertEquals(Evidence.KIND_APP, evidenceWordOf(Evidence.AppUse("a", "p", "Duolingo").detail())?.kind)
        assertTrue(Evidence.Call("c", emptyList(), "Ana").withConfirm(true).confirm)
        assertTrue(Evidence.AppUse("a", "p", "D").withConfirm(true).confirm)
    }
}
