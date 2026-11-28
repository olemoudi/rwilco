package dev.rwilco.model

import dev.rwilco.model.Fixtures.now
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Duration

/** How far each thing that marks a routine done has earned its trust (E3). */
class VoucherRecordsTest {

    private val garage = Trigger.Location(40.4, -3.7, 150, Presence.OUTSIDE, "Garaje", onCrossing = true)
    private val car = Evidence.Bluetooth("bt", "AA", "Coche")
    private var t = 0L
    private fun line(kind: FiringKind, rule: Int? = null, detail: String? = null) = FiringEvent(kind, now + Duration.ofHours(t++), rule, detail)

    @Test
    fun `counts, undos, questions and noes are filed under their voucher`() {
        val door = garage.doorDetail()
        val history = listOf(
            line(FiringKind.RESET, 0, door),
            line(FiringKind.UNRESET),
            line(FiringKind.RESET, null, car.detail()),
            line(FiringKind.RESET, 0, door),
            line(FiringKind.DEALT), // by hand: nobody's
            line(FiringKind.RESET, 0, door),
            line(FiringKind.UNRESET), // takes the garage's latest back
            line(FiringKind.ASKED, null, car.detail()),
            line(FiringKind.DECLINED, null, car.detail()),
            line(FiringKind.ASKED, 1), // a rule's question: no detail, nobody's
        )
        val records = voucherRecords(history)
        assertEquals(VoucherRecord(counted = 3, undone = 2), records["rule:0:$door"])
        assertEquals(VoucherRecord(counted = 1, asked = 1, declined = 1), records["ev:bt"])
        assertEquals(2, records.size)
        // The keys the editor asks with are the same ones.
        val routine = Reminder(
            id = "r",
            text = "Mover el coche",
            rules = listOf(TriggerRule(garage, resets = true)),
            recurrence = Recurrence.Since(3, RecurrenceUnit.WEEKS, evidence = listOf(car)),
            createdAt = now,
            updatedAt = now,
        )
        assertEquals("rule:0:$door", routine.voucherKeyOf(Voucher.Place(0)))
        assertEquals("ev:bt", routine.voucherKeyOf(Voucher.Source("bt")))
        assertNull(routine.voucherKeyOf(Voucher.Place(3)))
    }

    @Test
    fun `the advice is given only when the numbers say it plainly`() {
        assertEquals(TrustAdvice.ASK_FIRST, trustAdvice(VoucherRecord(counted = 6, undone = 2), confirm = false))
        assertNull(trustAdvice(VoucherRecord(counted = 7, undone = 2), confirm = false), "two of seven is not often")
        assertNull(trustAdvice(VoucherRecord(counted = 2, undone = 1), confirm = false), "one undo is a slip")
        assertNull(trustAdvice(VoucherRecord(counted = 6, undone = 2), confirm = true), "it already asks")
        assertEquals(TrustAdvice.COUNT_ALONE, trustAdvice(VoucherRecord(counted = 3, asked = 3), confirm = true))
        assertNull(trustAdvice(VoucherRecord(counted = 3, asked = 4, declined = 1), confirm = true))
        assertNull(trustAdvice(VoucherRecord(counted = 2, asked = 2), confirm = true))
        assertNull(trustAdvice(VoucherRecord(counted = 3, asked = 3), confirm = false))
    }
}
