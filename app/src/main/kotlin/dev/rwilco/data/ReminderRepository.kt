package dev.rwilco.data

import dev.rwilco.alarm.TestAlert
import dev.rwilco.model.FiringEvent
import dev.rwilco.model.FiringKind
import dev.rwilco.model.Reminder
import dev.rwilco.model.Status
import dev.rwilco.model.routineAnchorAfterPause
import dev.rwilco.model.recurrenceAfterPause
import dev.rwilco.model.isRoutine
import dev.rwilco.model.expiredDone
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Clock
import dev.rwilco.model.Trigger
import dev.rwilco.model.ReminderCodec
import java.time.Instant
import java.time.LocalDate

/**
 * The domain's view of persistence. Reactive for the screens, suspend for one-shot writes; Room
 * already runs both off the main thread.
 */
class ReminderRepository(
    private val dao: ReminderDao,
    private val clock: Clock,
    private val events: FiringEventDao,
) {

    val open: Flow<List<Reminder>> = dao.observeOpen().map { rows -> rows.map(ReminderEntity::toDomain) }

    val done: Flow<List<Reminder>> = dao.observeDone().map { rows -> rows.map(ReminderEntity::toDomain) }

    fun observe(id: String): Flow<Reminder?> = dao.observe(id).map { it?.toDomain() }

    suspend fun get(id: String): Reminder? = dao.get(id)?.toDomain()

    /** Everything that is not done, right now — what the scheduler arms alarms from. */
    suspend fun openNow(): List<Reminder> = dao.getOpen().map(ReminderEntity::toDomain)

    /** Everything, done included — the raw material for suggesting text somebody has used before. */
    suspend fun allNow(): List<Reminder> = dao.getAll().map(ReminderEntity::toDomain)

    /** The rows themselves, as stored: what the backup copies, byte for byte. */
    suspend fun allRows(): List<ReminderEntity> = dao.getAll()

    /** The rows, reactive, so the backup hears about a change without polling. */
    val rows: Flow<List<ReminderEntity>> = dao.observeAll()

    /** Every line of history, in the order written: what the backup copies with the rows. */
    suspend fun allEvents(): List<FiringEventEntity> = events.all()

    /** A restore: the table becomes [rows], with the lines of [history] that belong to them, in one transaction. */
    suspend fun replaceAll(rows: List<ReminderEntity>, history: List<FiringEventEntity> = emptyList()) = dao.replaceAll(rows, history)

    /** Put off until [until] or until [place] — one or the other; both null takes a snooze back. */
    suspend fun snooze(id: String, until: Instant?, place: Trigger.Location? = null, toRules: Boolean = false) =
        dao.setSnooze(id, until?.toEpochMilli(), place?.let(ReminderCodec::encodeTrigger), toRules)

    suspend fun markFired(id: String, at: Instant, ruleIndex: Int?) = dao.markFired(id, at.toEpochMilli(), ruleIndex)

    suspend fun setNudgedAt(id: String, at: Instant) = dao.setNudgedAt(id, at.toEpochMilli())

    suspend fun setAskedAt(id: String, at: Instant) = dao.setAskedAt(id, at.toEpochMilli())

    suspend fun setLastDealtAt(id: String, at: Instant?) = dao.setLastDealtAt(id, at?.toEpochMilli())

    suspend fun setArmedFor(id: String, at: Instant?, ruleIndex: Int?) =
        dao.setArmedFor(id, at?.toEpochMilli(), ruleIndex)

    /** Which rules of an ALL reminder have happened so far; empty starts the round again. */
    suspend fun setFiredRules(id: String, indices: Set<Int>) = dao.setFiredRules(id, encodeIndices(indices))

    /** When the deadline on the round under way runs out; null takes it away. */
    suspend fun setExpiresAt(id: String, at: Instant?) = dao.setExpiresAt(id, at?.toEpochMilli())

    /** Contacts whose cadence follows Settings, carried into step with them: see [ReminderDao.setFollowedCadence]. */
    suspend fun followSettingsCadence(contacts: List<Reminder>) {
        for (contact in contacts) dao.setFollowedCadence(contact.id, ReminderCodec.encodeRecurrence(contact.recurrence))
    }

    /**
     * The row exactly as stored — the snapshot a "hecho" can be undone by.
     *
     * A "hecho" writes nine columns in one statement ([ReminderDao.dealtWith]) and the count's
     * anchor is one of them, so nothing short of the whole row puts it back; this is what the
     * alert and the shade carry in their "deshacer".
     */
    suspend fun rowOf(id: String): ReminderEntity? = dao.get(id)

    /** That snapshot put back, column for column. */
    suspend fun restoreRow(row: ReminderEntity) = dao.upsert(row)

    /** Upsert as given; the caller decides `updatedAt`. */
    suspend fun save(reminder: Reminder) = dao.upsert(reminder.toEntity())

    /** A curation touching several rows at once: renaming a tag, rewording a phrase. */
    suspend fun saveAll(reminders: List<Reminder>) {
        if (reminders.isEmpty()) return
        dao.upsertAll(reminders.map { it.toEntity() })
    }

    /**
     * A firing dealt with at [at]: see `ReminderDao.dealtWith`. [through] is the moment that was
     * coming and has been dealt with before it could ring, or null when the thing dealt with was
     * a firing that had already happened.
     */
    suspend fun setPlannedAt(id: String, at: Instant?) = dao.setPlannedAt(id, at?.toEpochMilli())

    suspend fun dealtWith(id: String, at: Instant, status: Status, through: Instant?, expiresAt: Instant?) {
        val millis = at.toEpochMilli()
        dao.dealtWith(id, millis, status.name, if (status == Status.DONE) millis else null, through?.toEpochMilli(), expiresAt?.toEpochMilli())
    }

    suspend fun setStatus(
        id: String,
        status: Status,
        /** The day a pause being written lifts itself; see [pauseUntil]. */
        pausedUntil: LocalDate? = null,
        /** When it happened: now, or the moment a pause with a day on it ended, however late it is lifted. */
        now: Instant = clock.instant(),
        /**
         * The round a lifted pause comes back into ([dev.rwilco.model.roundOnResume]), worked out
         * by a caller that has the settings: written before the status, so nothing ever arms the
         * lapse of a round that ran out while the reminder was paused.
         */
        roundOnResume: (Reminder) -> Reminder? = { null },
    ) {
        if (status == Status.ACTIVE) {
            val resuming = get(id)?.takeIf { it.status != Status.ACTIVE }
            resuming?.let(roundOnResume)?.let { round ->
                dao.setFiredRules(id, encodeIndices(round.firedRules))
                dao.setExpiresAt(id, round.expiresAt?.toEpochMilli())
            }
            // A moment armed before the pause and gone during it is not owed: the pause was
            // asked for, and the catch-up would ring it as "no sonó a tiempo" (2026-11-04 review).
            if (resuming != null && resuming.armedFor?.let { it <= now } == true) dao.setArmedFor(id, null, null)
        }
        // A routine's pause freezes its count, and lifting it moves the count on by the time it
        // rested: see [Reminder.routineAnchorAfterPause] and [ReminderDao.resumeRoutine]. Any
        // other reminder, and a routine nothing froze (paused before the column existed), keeps
        // the plain write.
        if (status == Status.ACTIVE) {
            val current = get(id)
            if (current != null && current.isRoutine && current.pausedAt != null) {
                // Which slot the rest moves depends on what the routine counts from. Done at
                // least once, that is `lastDealtAt`; never done, it is the routine's own start,
                // and writing the anchor into `lastDealtAt` there was a "hecho" nobody gave.
                if (current.lastDealtAt != null) {
                    dao.resumeRoutine(id, now.toEpochMilli(), current.routineAnchorAfterPause(now).toEpochMilli())
                } else {
                    dao.resumeRoutineStart(id, now.toEpochMilli(), ReminderCodec.encodeRecurrence(current.recurrenceAfterPause(now)))
                }
                return
            }
        }
        val at = now.toEpochMilli()
        // Stamped only on the way back to ACTIVE: see [ReminderDao.setStatus].
        dao.setStatus(id, status.name, at, if (status == Status.DONE) at else null, at.takeIf { status == Status.ACTIVE }, at.takeIf { status == Status.PAUSED }, pausedUntil?.toString()?.takeIf { status == Status.PAUSED })
    }

    /**
     * Paused until [day], or with no day at all. On a reminder already paused only the day moves:
     * writing the pause again would start it now, and a routine's count is frozen where the first
     * one began.
     */
    suspend fun pauseUntil(id: String, day: LocalDate?) {
        if (get(id)?.status == Status.PAUSED) dao.setPausedUntil(id, day?.toString())
        else setStatus(id, Status.PAUSED, pausedUntil = day)
    }

    suspend fun delete(id: String) = dao.delete(id)

    /** Undo of a delete: the reminder goes back exactly as it was. */
    /**
     * The row as it was — and, after a delete, [history] with it: the cascade took every line of
     * it, and a snackbar's undo that brings the reminder back without its fortnight of "sonó
     * ayer" is not an undo. [history] is taken as written ([historyAsWritten]) and inserted in
     * that order, so the new ids keep the order the rounds are read in.
     */
    suspend fun restore(reminder: Reminder, history: List<FiringEvent> = emptyList()) {
        dao.upsert(reminder.toEntity())
        if (history.isEmpty()) return
        runCatching {
            events.insertAll(
                history.map {
                    FiringEventEntity(reminderId = reminder.id, at = it.at.toEpochMilli(), kind = it.kind.name, ruleIndex = it.ruleIndex, detail = it.detail)
                },
            )
        }
    }

    suspend fun purgeDone() = dao.purgeDone()

    /**
     * The history, trimmed to the three months it is kept for ([DONE_KEPT_MONTHS]); the number
     * of rows that went.
     *
     * The rule lives in [expiredDone] and the deletion is by id rather than by a WHERE clause
     * saying the same thing in SQL: one place to read it, one place to test it, and no chance of
     * the two drifting into disagreeing about what "three months" means.
     */
    suspend fun sweepOldDone(): Int {
        val stale = expiredDone(allNow(), clock.instant(), clock.zone)
        if (stale.isNotEmpty()) dao.deleteAll(stale)
        return stale.size
    }

    suspend fun deleteAll() = dao.deleteAll()

    /**
     * One thing that happened to a reminder, written down. Capped at [HISTORY_KEEP] per
     * reminder on the way in; a row that is gone by the time this runs (a notification's
     * button outliving its reminder) is nothing to write about, not a failure.
     */
    suspend fun record(reminderId: String, kind: FiringKind, at: Instant = clock.instant(), ruleIndex: Int? = null, detail: String? = null): Long? =
        runCatching {
            val line = events.insert(FiringEventEntity(reminderId = reminderId, at = at.toEpochMilli(), kind = kind.name, ruleIndex = ruleIndex, detail = detail))
            events.trim(reminderId, HISTORY_KEEP)
            line
        }.getOrNull()

    /**
     * The line [record] wrote for an answer now being taken back — that one and no other. A
     * snooze's line stays if the reminder has rung since ([FiringEventDao.deleteLineUnlessRangSince]).
     * Never fatal, like [forgetNewest].
     */
    suspend fun forgetLine(reminderId: String, line: Long, keepIfRangSince: Boolean = false) {
        runCatching {
            if (keepIfRangSince) events.deleteLineUnlessRangSince(reminderId, line) else events.deleteLine(reminderId, line)
        }
    }

    /**
     * The newest line of one of [kinds] since [after], forgotten: the half of an undo the row
     * cannot hold (see [FiringEventDao.deleteNewest]). Never fatal — a history line that will
     * not go is a count one too high, not a lost undo.
     */
    suspend fun forgetNewest(reminderId: String, kinds: List<FiringKind>, after: Instant?) {
        runCatching { events.deleteNewest(reminderId, kinds.map { it.name }, after?.toEpochMilli() ?: 0L) }
    }

    /**
     * Whether anything has counted [reminderId] as done since history line [line] was written: a
     * "hecho" by hand, or another place. A read that fails answers yes — this is asked before an
     * undo, and an undo that cannot tell is safer refused than rolling a count back past
     * somebody's own word.
     */
    suspend fun doneSince(reminderId: String, line: Long): Boolean =
        runCatching { events.countAfter(reminderId, line, listOf(FiringKind.DEALT.name, FiringKind.RESET.name)) > 0 }.getOrDefault(true)

    /** What happened to one reminder, newest first. */
    suspend fun history(reminderId: String, limit: Int = HISTORY_KEEP): List<FiringEvent> =
        events.history(reminderId, limit).mapNotNull(FiringEventEntity::toDomain)

    /**
     * What happened to one reminder in the order it was written: what its statistics are read
     * from, and what a delete carries so its undo can put the lines back in the same order.
     */
    suspend fun historyAsWritten(reminderId: String): List<FiringEvent> =
        events.written(reminderId).mapNotNull(FiringEventEntity::toDomain)

    /**
     * Every reminder's history, each in the order written, keyed by reminder: what the statistics
     * over everything are read from. A rehearsal's ("probar una alerta") is left out — it is not
     * something anybody did.
     */
    val allHistory: Flow<Map<String, List<FiringEvent>>> = events.observeAll().map(::byReminder)

    /** The same, once: for the reads that are not a screen (Home's line, the encouragement worker). */
    suspend fun allHistoryNow(): Map<String, List<FiringEvent>> = byReminder(events.all())

    private fun byReminder(rows: List<FiringEventEntity>): Map<String, List<FiringEvent>> =
        rows.asSequence()
            .filterNot { TestAlert.isTest(it.reminderId) }
            .mapNotNull { row -> row.toDomain()?.let { row.reminderId to it } }
            .groupBy({ it.first }, { it.second })

    /** The newest [perReminder] happenings of every reminder, for the diagnostics report. */
    suspend fun recentHistory(perReminder: Int): Map<String, List<FiringEvent>> =
        events.newest(DIAG_HISTORY_LINES)
            .groupBy { it.reminderId }
            .mapValues { (_, rows) -> rows.take(perReminder).mapNotNull(FiringEventEntity::toDomain) }
}
