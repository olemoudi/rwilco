package dev.rwilco.model

/*
 * How far each thing that marks a routine done has earned its trust (E3, 0.223.0).
 *
 * Read off the history, as written: a RESET is a time it counted the routine (by itself, or with
 * a «sí»), an UNRESET takes the latest RESET before it back — the same pairing the statistics use
 * (`Rounds.kt`) — an ASKED line carrying its detail is a time it asked first, and a DECLINED one a
 * «no». From those, two suggestions, each only when the numbers say it plainly: one that counts
 * by itself and is often taken back should ask first; one that asks and is always answered «sí»
 * can stop asking.
 */

/** What one voucher has done: times it counted the routine, of those taken back, times it asked, «no»s. */
data class VoucherRecord(val counted: Int = 0, val undone: Int = 0, val asked: Int = 0, val declined: Int = 0)

/** What the numbers suggest about a voucher's trust, if anything. */
enum class TrustAdvice { ASK_FIRST, COUNT_ALONE }

/** The key a voucher's lines are filed under: an evidence's id, or a place rule's index and doorway. */
fun voucherKey(ruleIndex: Int?, detail: String?): String? =
    evidenceWordOf(detail)?.let { "ev:${it.id}" } ?: ruleIndex?.let { index -> detail?.let { "rule:$index:$it" } }

/** The key for [voucher] on [reminder] as it stands now, or null for one it no longer has. */
fun Reminder.voucherKeyOf(voucher: Voucher): String? = when (voucher) {
    is Voucher.Source -> "ev:${voucher.evidenceId}"
    is Voucher.Place -> voucherDetail(voucher)?.let { "rule:${voucher.ruleIndex}:$it" }
}

/** Every voucher's record, by [voucherKey], from [history] **in the order it was written**. */
fun voucherRecords(history: List<FiringEvent>): Map<String, VoucherRecord> {
    val records = mutableMapOf<String, VoucherRecord>()
    val resets = ArrayDeque<String?>()
    fun change(key: String?, how: (VoucherRecord) -> VoucherRecord) {
        if (key != null) records[key] = how(records[key] ?: VoucherRecord())
    }
    for (line in history) {
        when (line.kind) {
            FiringKind.RESET -> {
                val key = voucherKey(line.ruleIndex, line.detail)
                resets.addLast(key)
                change(key) { it.copy(counted = it.counted + 1) }
            }
            FiringKind.UNRESET -> resets.removeLastOrNull()?.let { key -> change(key) { it.copy(undone = it.undone + 1) } }
            FiringKind.ASKED -> if (line.detail != null) change(voucherKey(line.ruleIndex, line.detail)) { it.copy(asked = it.asked + 1) }
            FiringKind.DECLINED -> change(voucherKey(line.ruleIndex, line.detail)) { it.copy(declined = it.declined + 1) }
            else -> Unit
        }
    }
    return records
}

/** Taken back this often, a voucher that counts by itself should ask first. */
const val ADVICE_MIN_UNDONE = 2

/** Answered «sí» this many times and never «no», a voucher that asks can count by itself. */
const val ADVICE_MIN_YES = 3

/**
 * What [record] suggests for a voucher that currently asks first ([confirm]) or not: asking first
 * when at least [ADVICE_MIN_UNDONE] of its counts — and a third of them — were taken back;
 * counting alone when it asked at least [ADVICE_MIN_YES] times, was never told «no», and every
 * «sí» stood.
 */
fun trustAdvice(record: VoucherRecord, confirm: Boolean): TrustAdvice? = when {
    !confirm && record.undone >= ADVICE_MIN_UNDONE && record.undone * 3 >= record.counted -> TrustAdvice.ASK_FIRST
    confirm && record.asked >= ADVICE_MIN_YES && record.declined == 0 && record.undone == 0 && record.counted >= ADVICE_MIN_YES -> TrustAdvice.COUNT_ALONE
    else -> null
}
