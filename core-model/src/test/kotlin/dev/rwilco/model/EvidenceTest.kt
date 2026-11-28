package dev.rwilco.model

import dev.rwilco.model.Fixtures.now
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration

/** «Se marca sola cuando…»: evidence beside a routine's places (0.217.0). */
class EvidenceTest {

    private val garage = Trigger.Location(40.40, -3.70, 80, Presence.OUTSIDE, "Garaje", onCrossing = true)
    private val wash = Evidence.OtherRoutine(id = "e1", routineId = "wash", text = "Lavar el coche")

    private fun car(
        evidence: List<Evidence> = listOf(wash),
        rules: List<TriggerRule> = listOf(TriggerRule(garage, resets = true)),
        within: Int? = null,
    ) = Reminder(
        id = "car",
        text = "Mover el coche",
        rules = rules,
        recurrence = Recurrence.Since(3, RecurrenceUnit.WEEKS, allPlacesWithinMinutes = within, evidence = evidence),
        createdAt = now.minus(Duration.ofDays(30)),
        updatedAt = now.minus(Duration.ofDays(30)),
    )

    @Test
    fun `evidence survives the column and is not written while empty`() {
        val written = ReminderCodec.encodeRecurrence(car().recurrence)
        assertEquals(car().recurrence, ReminderCodec.decodeRecurrence(written))
        assertTrue("\"type\":\"routine\"" in written, written)
        // Asking first is the rare answer and the only one written.
        assertFalse("confirm" in written, written)
        val asking = car(evidence = listOf(wash.copy(confirm = true))).recurrence
        assertEquals(asking, ReminderCodec.decodeRecurrence(ReminderCodec.encodeRecurrence(asking)))
        val none = ReminderCodec.encodeRecurrence(Recurrence.Since(3, RecurrenceUnit.WEEKS))
        assertFalse("evidence" in none, none)
    }

    @Test
    fun `a kind this build has no word for is dropped, not the routine`() {
        val raw = """{"type":"since","amount":3,"unit":"WEEKS","evidence":[{"type":"telepathy","id":"x"},{"type":"routine","id":"e1","routineId":"wash","text":"Lavar el coche"}]}"""
        val read = ReminderCodec.decodeRecurrence(raw) as Recurrence.Since
        assertEquals(listOf<Evidence>(wash), read.evidence)
        assertEquals(3, read.amount)
    }

    @Test
    fun `a rule's asking first is read back, and an old rule counts by itself`() {
        val rules = listOf(TriggerRule(garage, resets = true, confirm = true), TriggerRule(garage, resets = true))
        val read = ReminderCodec.decodeRules(ReminderCodec.json.encodeToString(kotlinx.serialization.builtins.ListSerializer(TriggerRule.serializer()), rules))
        assertEquals(rules, read)
        val old = """[{"trigger":{"type":"location","lat":40.4,"lng":-3.7,"radiusM":80,"transition":"EXIT","label":"Garaje"},"resets":true}]"""
        assertFalse(ReminderCodec.decodeRules(old).single().confirm)
    }

    @Test
    fun `a change of span keeps the evidence`() {
        val since = car().recurrence as Recurrence.Since
        assertEquals(listOf<Evidence>(wash), (since.withSpanOf(Recurrence.Since(1, RecurrenceUnit.MONTHS)) as Recurrence.Since).evidence)
        assertEquals(listOf<Evidence>(wash), (since.withSpanOf(Recurrence.After(2, RecurrenceUnit.WEEKS)) as Recurrence.Since).evidence)
    }

    @Test
    fun `only a routine has evidence`() {
        assertEquals(listOf<Evidence>(wash), car().evidence)
        // A recurrence that is not a span since the last time has none, whatever it carried.
        assertEquals(emptyList<Evidence>(), car().copy(recurrence = Recurrence.After(3, RecurrenceUnit.WEEKS)).evidence)
    }

    @Test
    fun `the history word carries the id, the kind and the words, colons and all`() {
        val odd = wash.copy(text = "Revisar: aceite y agua")
        assertEquals(EvidenceWord("e1", Evidence.KIND_ROUTINE, "Revisar: aceite y agua"), evidenceWordOf(odd.detail()))
        assertNull(evidenceWordOf(garage.doorDetail()))
        assertNull(evidenceWordOf(null))
        assertNull(evidenceWordOf("ev:"))
    }

    @Test
    fun `a done routine is passed on to the active routines that name it, never to itself`() {
        val dependent = car()
        val paused = car().copy(id = "paused", status = Status.PAUSED)
        val unrelated = car(evidence = listOf(wash.copy(routineId = "other")))
        val self = car(evidence = listOf(wash.copy(routineId = "car")))
        val found = listOf(dependent, paused, unrelated, self).vouchedBy("wash")
        assertEquals(listOf(dependent to wash), found)
        assertEquals(emptyList<Pair<Reminder, Evidence.OtherRoutine>>(), listOf(self).vouchedBy("car"))
    }

    @Test
    fun `a round can be places and evidence together`() {
        val both = car(within = 120)
        assertEquals(listOf(Voucher.Place(0), Voucher.Source("e1")), both.vouchers)
        assertEquals(Duration.ofHours(2), both.allPlacesWindow)
        val washed = FiringEvent(FiringKind.VISITED, now.minus(Duration.ofMinutes(30)), null, wash.detail())
        // The garage alone does not complete it; the wash an hour and a half before it does.
        assertFalse(both.completesRound(Voucher.Place(0), emptyList(), now))
        assertTrue(both.completesRound(Voucher.Place(0), listOf(washed), now))
        assertEquals(setOf<Voucher>(Voucher.Source("e1")), both.vouchersVisited(listOf(washed), now))
        // Outside the window, the visit no longer counts.
        assertFalse(both.completesRound(Voucher.Place(0), listOf(washed), now.plus(Duration.ofHours(2))))
    }

    @Test
    fun `a visit by evidence that has since been removed counts for nothing`() {
        val both = car(within = 120)
        val stranger = FiringEvent(FiringKind.VISITED, now.minus(Duration.ofMinutes(10)), null, wash.copy(id = "gone").detail())
        assertEquals(emptySet<Voucher>(), both.vouchersVisited(listOf(stranger), now))
    }

    @Test
    fun `one piece of evidence alone is a round of one`() {
        val alone = car(rules = emptyList(), within = 120)
        assertNull(alone.allPlacesWindow)
        assertTrue(alone.completesRound(Voucher.Source("e1"), emptyList(), now))
    }

    @Test
    fun `a declined line is not a round's deed`() {
        val declined = FiringEvent(FiringKind.DECLINED, now.minus(Duration.ofHours(1)), null, wash.detail())
        val stats = reminderStats(listOf(declined), RoundShape.ROUTINE)
        assertEquals(0, stats.done)
    }
}
