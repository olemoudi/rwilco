package dev.rwilco.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import dev.rwilco.model.Closeness
import dev.rwilco.model.ContactKind
import dev.rwilco.model.DayWindow
import dev.rwilco.model.Reminder
import dev.rwilco.model.ReminderCodec
import dev.rwilco.model.Trigger
import dev.rwilco.model.RuleMatch
import dev.rwilco.model.Status
import dev.rwilco.model.foldRepeats
import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * One row per reminder. Tags, triggers and actions are JSON text columns (see ReminderCodec):
 * nothing queries inside them, and a JSON column takes a new trigger kind without a migration.
 * Instants are epoch millis.
 *
 * Also the row of the encrypted backup (see `vault/`): the column names are the wire format there
 * too, which is why they are as frozen as the schema under `app/schemas` — and why the vault
 * inherits every lenient read the database already has.
 */
@Serializable
@Entity(tableName = "reminder", indices = [Index("status")])
data class ReminderEntity(
    @PrimaryKey val id: String,
    val text: String,
    val tags: String,
    /** The rules, as JSON. Named for what it held in v1 — a bare trigger list — which it still reads. */
    val triggers: String,
    val actions: String,
    val status: String,
    val createdAt: Long,
    val updatedAt: Long,
    val doneAt: Long?,
    val snoozedUntil: Long? = null,
    val lastFiredAt: Long? = null,
    val armedFor: Long? = null,
    /** ANY or ALL; an unknown value reads as ANY, which is the safe way round (it rings sooner). */
    val ruleMatch: String = "ANY",
    /** Which rule [armedFor] was for, so a slept-through firing is recorded against the right one. */
    val armedRule: Int? = null,
    /** ALL only: the rule indices already ticked off this round, comma-separated. */
    val firedRules: String = "",
    /** How it comes back after being dealt with, as JSON; unknown shapes read as "not at all". */
    val recurrence: String = NO_RECURRENCE,
    /** When a firing was last dealt with: what every recurrence counts from. */
    val lastDealtAt: Long? = null,
    /**
     * Once: whether this reminder in particular was watched by the safety net.
     *
     * Nothing writes anything but `false` any more and nothing reads it: the net holds for
     * every reminder now, because a switch about "which of these is going to be the one that
     * gets away" is a switch nobody can answer. The column stays where it is because it is also
     * the vault's wire format — the shape on disk is the one thing this app does not rewrite
     * under somebody's feet — and because a column is cheaper to leave than a backup format is
     * to version.
     */
    val safetyNet: Boolean = false,
    /** When that word was last said, so it is said once per firing and not once an hour. */
    val nudgedAt: Long? = null,
    /** The last moment dealt with before it could ring; every moment up to it is spent. */
    val dealtThrough: Long? = null,
    /** Which rule [lastFiredAt] rang for; null for a ring with no rule, and for every older row. */
    val lastFiredRule: Int? = null,
    /** The place a snooze waits at, as a trigger's JSON; null (every older row) is no such snooze. */
    val snoozedToPlace: String? = null,
    /** The set's deadline, as JSON (see `Deadline`); null (every older row) is none. */
    val deadline: String? = null,
    /** When the deadline on the round under way runs out; null (every older row) is no round under one. */
    val expiresAt: Long? = null,
    /** When a routine was last asked whether it had been done; null (every older row) is never. */
    val askedAt: Long? = null,
    /** When a pause was last lifted; null (every older row) is one nobody has paused. */
    val resumedAt: Long? = null,
    /** When the pause now standing began; null (every older row, and everything not paused) is none. */
    val pausedAt: Long? = null,
    /**
     * Which kind of contact this routine is, by name; null (every older row, and every ordinary
     * routine) is "not a contact". A name this build does not know reads as null for the same
     * reason an unknown trigger is skipped: a contact nobody can place is better read as the
     * routine it also is than refused.
     */
    val contactKind: String? = null,
    /** How close a contact is, by name; null (every older row, and every 0.117.0 contact) reads as close. */
    val contactCloseness: String? = null,
    /** Whether a contact's cadence was changed by hand; false (every older row) follows Settings. */
    val contactCadenceByHand: Boolean = false,
    /**
     * The days a contact is told on when changed by hand, as day names ("WEDNESDAY,FRIDAY"); null
     * (every older row) follows Settings. A name this build does not know is dropped, and nothing
     * left reads as following Settings rather than as a contact told on no day at all.
     */
    val contactDays: String? = null,
    /** The stretch of those days when changed by hand, as "09:00-12:00"; null, or unreadable, follows Settings. */
    val contactWindow: String? = null,
    /** Put off until its own rules ring it again; false (every older row) is no such snooze. */
    val snoozedToRules: Boolean = false,
    /** When a routine's owner said they would do it (0.222.0); null (every older row) is no plan. */
    val plannedAt: Long? = null,
    /** The day a pause lifts itself, as "2027-01-08"; null (every older row) is a pause with no end. */
    val pausedUntil: String? = null,
)

/** The stored form of no recurrence, and what every row written before v5 gets. */
const val NO_RECURRENCE = "{\"type\":\"none\"}"

/**
 * The row as the app understands it today.
 *
 * [foldRepeats] is the one thing here that is not a straight decode: a repeating time used to be
 * a *trigger* and is a calendar in "Vuelve" now, so every row still holding the old shape is
 * read as the new one. In the read path rather than in a Room migration on purpose — that is
 * where this repo has always put a shape that changed (the bare trigger list v0.1.0 wrote is
 * still read here too) — and the row itself is rewritten the next time anything saves it. The
 * zone is only ever used to give a legacy weekly the day it was written on.
 */
fun ReminderEntity.toDomain(zone: ZoneId = ZoneId.systemDefault()): Reminder = Reminder(
    id = id,
    text = text,
    tags = ReminderCodec.decodeTags(tags),
    rules = ReminderCodec.decodeRules(triggers),
    actions = ReminderCodec.decodeActions(actions),
    // A status this build does not know is treated as active: showing a reminder that a newer
    // build filed somewhere else beats hiding it.
    status = Status.entries.firstOrNull { it.name == status } ?: Status.ACTIVE,
    createdAt = Instant.ofEpochMilli(createdAt),
    updatedAt = Instant.ofEpochMilli(updatedAt),
    doneAt = doneAt?.let(Instant::ofEpochMilli),
    snoozedUntil = snoozedUntil?.let(Instant::ofEpochMilli),
    lastFiredAt = lastFiredAt?.let(Instant::ofEpochMilli),
    armedFor = armedFor?.let(Instant::ofEpochMilli),
    ruleMatch = RuleMatch.entries.firstOrNull { it.name == ruleMatch } ?: RuleMatch.ANY,
    armedRule = armedRule,
    firedRules = decodeIndices(firedRules),
    recurrence = ReminderCodec.decodeRecurrence(recurrence),
    lastDealtAt = lastDealtAt?.let(Instant::ofEpochMilli),
    nudgedAt = nudgedAt?.let(Instant::ofEpochMilli),
    dealtThrough = dealtThrough?.let(Instant::ofEpochMilli),
    lastFiredRule = lastFiredRule,
    // Anything but a place reads as no snooze: a shape this build cannot read must not hold a
    // reminder silent for ever, and erring towards ringing is the house rule.
    snoozedToPlace = ReminderCodec.decodeTrigger(snoozedToPlace) as? Trigger.Location,
    // A deadline this build cannot read is none: the set waits as it always did, and a slot
    // with no deadline behind it means nothing (see Reminder.hasDeadline).
    deadline = ReminderCodec.decodeDeadline(deadline),
    expiresAt = expiresAt?.let(Instant::ofEpochMilli),
    askedAt = askedAt?.let(Instant::ofEpochMilli),
    resumedAt = resumedAt?.let(Instant::ofEpochMilli),
    pausedAt = pausedAt?.let(Instant::ofEpochMilli),
    contactKind = contactKind?.let { name -> ContactKind.entries.firstOrNull { it.name == name } },
    contactCloseness = contactCloseness?.let { name -> Closeness.entries.firstOrNull { it.name == name } },
    contactCadenceByHand = contactCadenceByHand,
    contactDays = decodeDays(contactDays),
    contactWindow = decodeWindow(contactWindow),
    snoozedToRules = snoozedToRules,
    plannedAt = plannedAt?.let(Instant::ofEpochMilli),
    // A day nobody can read is a pause with no day on it: still paused, still said on its card.
    pausedUntil = pausedUntil?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
).foldRepeats(zone)

fun Reminder.toEntity(): ReminderEntity = ReminderEntity(
    id = id,
    text = text,
    tags = ReminderCodec.encodeTags(tags),
    triggers = ReminderCodec.encodeRules(rules),
    actions = ReminderCodec.encodeActions(actions),
    status = status.name,
    createdAt = createdAt.toEpochMilli(),
    updatedAt = updatedAt.toEpochMilli(),
    doneAt = doneAt?.toEpochMilli(),
    snoozedUntil = snoozedUntil?.toEpochMilli(),
    lastFiredAt = lastFiredAt?.toEpochMilli(),
    armedFor = armedFor?.toEpochMilli(),
    ruleMatch = ruleMatch.name,
    armedRule = armedRule,
    firedRules = encodeIndices(firedRules),
    recurrence = ReminderCodec.encodeRecurrence(recurrence),
    lastDealtAt = lastDealtAt?.toEpochMilli(),
    nudgedAt = nudgedAt?.toEpochMilli(),
    dealtThrough = dealtThrough?.toEpochMilli(),
    lastFiredRule = lastFiredRule,
    snoozedToPlace = snoozedToPlace?.let(ReminderCodec::encodeTrigger),
    deadline = deadline?.let(ReminderCodec::encodeDeadline),
    expiresAt = expiresAt?.toEpochMilli(),
    askedAt = askedAt?.toEpochMilli(),
    resumedAt = resumedAt?.toEpochMilli(),
    pausedAt = pausedAt?.toEpochMilli(),
    contactKind = contactKind?.name,
    contactCloseness = contactCloseness?.name,
    contactCadenceByHand = contactCadenceByHand,
    contactDays = contactDays?.let(::encodeDays),
    contactWindow = contactWindow?.let(::encodeWindow),
    snoozedToRules = snoozedToRules,
    plannedAt = plannedAt?.toEpochMilli(),
    pausedUntil = pausedUntil?.toString(),
)

/** Day names, "WEDNESDAY,FRIDAY": plain text for the same reason [encodeIndices] is. */
fun encodeDays(days: Set<DayOfWeek>): String = days.sorted().joinToString(",") { it.name }

/** Null for none — or for nothing this build can read, which is a contact following Settings. */
fun decodeDays(raw: String?): Set<DayOfWeek>? =
    raw?.split(',')
        ?.mapNotNullTo(LinkedHashSet()) { name -> DayOfWeek.entries.firstOrNull { it.name == name.trim() } }
        ?.takeIf { it.isNotEmpty() }

/** "09:00-12:00". */
fun encodeWindow(window: DayWindow): String = "${window.from}-${window.to}"

/** Null for none, and for anything unreadable: a window nobody can read is Settings' window. */
fun decodeWindow(raw: String?): DayWindow? = raw?.let {
    runCatching {
        val (from, to) = it.split('-')
        DayWindow(LocalTime.parse(from), LocalTime.parse(to))
    }.getOrNull()
}

/**
 * A handful of small non-negative integers: "0,2". Plain text rather than JSON because that is
 * all it will ever be, and a column somebody reads in a SQLite browser should be readable.
 */
fun encodeIndices(indices: Set<Int>): String = indices.sorted().joinToString(",")

fun decodeIndices(raw: String): Set<Int> =
    raw.split(',').mapNotNullTo(LinkedHashSet()) { it.trim().toIntOrNull()?.takeIf { index -> index >= 0 } }
