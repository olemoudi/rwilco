package dev.rwilco.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.net.toUri
import dev.rwilco.MainActivity
import dev.rwilco.data.ReminderRepository
import dev.rwilco.data.SettingsStore
import dev.rwilco.diag.Diag
import dev.rwilco.model.DayShape
import dev.rwilco.model.Deadline
import dev.rwilco.model.SafetyNetSettings
import dev.rwilco.model.Trigger
import dev.rwilco.model.dayShape
import dev.rwilco.model.Recurrence
import dev.rwilco.model.AppSettings
import dev.rwilco.model.Closeness
import dev.rwilco.model.ContactKind
import dev.rwilco.model.ContactSchedule
import dev.rwilco.model.DayWindow
import dev.rwilco.model.contactQueue
import dev.rwilco.model.contactScheduleOf
import dev.rwilco.model.isContact
import dev.rwilco.model.Reminder
import dev.rwilco.model.RuleMatch
import dev.rwilco.model.Status
import dev.rwilco.model.TriggerRule
import dev.rwilco.model.Wake
import dev.rwilco.model.lapseAt
import dev.rwilco.model.missedFire
import dev.rwilco.model.netAlarmAt
import dev.rwilco.model.nudgeAt
import dev.rwilco.model.pauseEndsAt
import dev.rwilco.model.roundOnResume
import dev.rwilco.model.nextPrompt
import dev.rwilco.model.nextWake
import dev.rwilco.model.hushedByTheHour
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps one alarm armed per reminder: the next moment it has to ring.
 *
 * One alarm each, rather than a single alarm for whichever is soonest, because they are then
 * independent — a reminder that fails to re-arm cannot take the rest of the list down with it —
 * and because cancelling one is just cancelling one.
 *
 * The armed moment is written back to the row ([Reminder.armedFor]). That is what makes a
 * firing the phone slept through detectable at all: an armed moment in the past with no ring
 * to match it.
 */
class ReminderScheduler(
    private val context: Context,
    private val repository: ReminderRepository,
    private val settingsStore: SettingsStore,
    private val clock: Clock,
    /** The net's words held back while a card about them is showing; see [NetHolds]. */
    private val netHolds: NetHolds? = null,
) {

    private val alarms = context.getSystemService(AlarmManager::class.java)

    /** Ids this process has armed, so a reminder that leaves the list gets its alarm cancelled. */
    private val armed = Collections.synchronizedSet(mutableSetOf<String>())

    /** The same, for the safety net's own alarm — a second one, on its own PendingIntent. */
    private val nudging = Collections.synchronizedSet(mutableSetOf<String>())

    /** The ids whose net alarm this process holds; for a test to see the net survive a pass. */
    internal val nudgingNow: Set<String> get() = nudging.toSet()

    /** And for the set's deadline — a third PendingIntent, for the same reason the net has one. */
    private val lapsing = Collections.synchronizedSet(mutableSetOf<String>())

    /** And for a routine's question ("¿lo has hecho?") — a fourth, beside its deadline's. See Prompt.kt. */
    private val asking = Collections.synchronizedSet(mutableSetOf<String>())

    /** And for a pause that lifts itself on its day — a fifth. See [liftEndedPauses]. */
    private val unpausing = Collections.synchronizedSet(mutableSetOf<String>())

    /**
     * One pass at a time. A pass is a read of every row, a decision each, and a write of the
     * armed moment plus the alarm itself — and passes come from six doors (the launch, the
     * collector on every save, the settings, the editor, the safety net, a grant changing).
     * Two side by side could read the row before an edit and after it, and the one that read
     * it before could write last: the row and the alarm then named a moment somebody had just
     * edited away, and the moment they meant waited for the next pass. Never called back from
     * anything that holds another lock, so there is no order to get wrong.
     */
    private val lock = Mutex()

    /**
     * Re-arms everything and returns the reminders whose moment came and went unheard, for the
     * caller to deal with (only boot and the safety-net worker do; a plain edit does not).
     *
     * **A missed moment is held, not moved on.** [nextWake] only ever answers with a moment still
     * ahead, so a pass that wrote it back over a moment that had come and not yet rung was
     * spending that moment: two reminders due at nine, the first one's ring re-arming the
     * second while its broadcast was on its way, and the second arriving to a row that said
     * "nothing armed" and being dropped as a stray — a day skipped in silence, or a one-shot
     * that never rang. Passes come from six doors and a delivery is in flight for seconds, so
     * the race was ordinary. The row and its alarm are left exactly as they are: the delivery
     * rings it, or the next catch-up does ([missedFire]). What spends a moment is the ring, a
     * judgement that dropped it (`ReminderFiring.fire`), a "hecho", a "posponer" or an edit —
     * never a pass that merely looked.
     */
    suspend fun rearmAll(): List<Reminder> = lock.withLock {
        // The defaults are a fine way to arm; an exception here was the one thing that could
        // stop every reminder being armed at once (see RwilcoApplication.appScope).
        val settings = runCatching { settingsStore.settings.first() }.getOrElse {
            Log.e(TAG, "settings would not read; arming with the defaults", it)
            AppSettings()
        }
        val defaultTime = settings.defaultTime
        val dayStart = settings.dayStart
        val now = clock.instant()
        val zone = clock.zone
        val open = runCatching { repository.openNow().let { if (liftEndedPauses(it, settings, now, zone)) repository.openNow() else it } }.getOrElse {
            Log.e(TAG, "could not read the reminders to arm", it)
            // Said out loud in the report, not only in logcat. A pass that cannot read the rows
            // arms nothing, cancels nothing and hands back no missed reminders — the whole pass
            // is simply gone — and the one place that is ever read back from the phone showed
            // an unbroken run of "armed=n" with a hole in it that nothing named.
            Diag.note("arm", "the pass could not read the reminders: ${it::class.simpleName}")
            return@withLock emptyList()
        }
        // **The one list-level answer in the whole scheduler.** A contact's moment is the draw
        // the whole set decides between them, so it is worked out once here and read per row —
        // `nextWake` answers null for one on purpose (`Contacts.kt`, NextFire).
        val turns = contactQueue(open, now, zone, settings::contactScheduleOf, dayStart)
        val missed = ArrayList<Reminder>()
        val seen = HashSet<String>(open.size)
        // What a locked boot can arm (LockedBoot.kt): the next moment of every reminder, and
        // whether it would make a sound — never the words.
        val mirrored = ArrayList<LockedWake>()
        for (reminder in open) {
            seen += reminder.id
            armUnpause(reminder, reminder.pauseEndsAt(zone, settings.dayShape))
            // The safety net keeps an alarm of its own, and deliberately does not touch
            // [Reminder.armedFor]: that column means "a firing is owed at this moment", and a
            // net's moment recorded there would have the catch-up RING the reminder rather than
            // whisper about it (missedFire), and spend the moment while it was at it.
            // At its word's moment — or, while that word waits for a card about the same reminder
            // to leave the shade, at the next look ([netAlarmAt], NetHolds). No word, no hold.
            val due = reminder.nudgeAt(now, zone, defaultTime, settings.safetyNet, dayStart, settings.dayShape)
            if (due == null) netHolds?.clear(reminder.id)
            armNudge(reminder, netAlarmAt(due, netHolds?.until(reminder.id)))
            armLapse(reminder, now)
            // A routine's next question, on its own alarm and deliberately off [Reminder.armedFor]
            // for the same reason the net's is: a question is not a firing owed.
            armAsk(reminder, reminder.nextPrompt(now, zone, defaultTime, dayStart, settings.dayShape))
            if (missedFire(reminder, now) != null) {
                // Owed and unanswered: held as it stands, alarm included (see the class doc).
                missed += reminder
                continue
            }
            val wake = if (reminder.isContact) turns[reminder.id]?.let { Wake(it, null) }
            else nextWake(reminder, now, zone, defaultTime, dayStart, settings.dayShape)
            if (wake == null) {
                // The ring alone. A reminder with nothing left to ring is exactly the one the
                // net has a word for — it rang and was let go, or its moment came while a fence
                // was shut — and cancelling both here threw that word away the line after it
                // was armed. The net's alarm answers to nudgeAt and to nothing else.
                cancelRing(reminder.id)
                if (reminder.armedFor != null) repository.setArmedFor(reminder.id, null, null)
            } else {
                // The row first, the alarm second: an alarm for a moment already past arrives at
                // once, and a firing that read the row before this write found "nothing armed"
                // and dropped the ring.
                //
                // And **no alarm at all when the row would not take the moment.** An alarm the
                // row does not back is the worst of both ways of failing: the delivery arrives,
                // `ReminderFiring.fire` reads a column that says nothing is armed and drops it
                // as a stray, and `missedFire` cannot see it either — seeing it is exactly what
                // the unwritten column was for. So the moment goes quiet with a name in the
                // report instead of quiet with a wasted wake-up, and the next pass (a save, a
                // settings change, the six-hourly worker) writes it again. Whatever the row
                // still holds stays armed-for as far as the catch-up is concerned: late, not
                // never, which is the way round this app fails everywhere else.
                val wrote = if (reminder.armedFor != wake.at || reminder.armedRule != wake.ruleIndex) {
                    runCatching { repository.setArmedFor(reminder.id, wake.at, wake.ruleIndex) }
                        .onFailure {
                            Log.e(TAG, "could not write the armed moment of ${reminder.id}", it)
                            Diag.note("arm", "r=${reminder.id.take(8)} NOT armed: the row would not take ${wake.at} (${it::class.simpleName})")
                        }
                        .isSuccess
                } else {
                    true
                }
                if (wrote) arm(reminder.id, wake, quiet = reminder.isContact) else cancelRing(reminder.id)
                if (wrote && !reminder.isContact) {
                    val loud = soundsWhileLocked(reminder.actions) && !hushedByTheHour(wake.at, wake.at, zone, settings.dayShape)
                    mirrored += LockedWake(reminder.id, wake.at.toEpochMilli(), wake.ruleIndex, loud)
                }
            }
        }
        // Whatever was armed and is no longer open (done, deleted) loses its alarm. A process
        // restart empties this set, so a stale alarm can still be delivered once; what stops it
        // ringing is the armed-moment check in ReminderFiring.fire, not this list.
        for (id in armed.toList() - seen) cancelRing(id)
        for (id in nudging.toList() - seen) cancelNudge(id)
        // A held word about a reminder no longer in the list (deleted, finished) holds nothing.
        netHolds?.keepOnly(seen)
        for (id in lapsing.toList() - seen) cancelLapse(id)
        for (id in asking.toList() - seen) cancelAsk(id)
        for (id in unpausing.toList() - seen) cancelUnpause(id)
        LockedMirror.update(context) { it.copy(wakes = mirrored) }
        Log.i(TAG, "armed ${seen.size} reminders, ${missed.size} missed")
        Diag.note("arm", "armed=${seen.size} missed=${missed.size} exact=${if (canScheduleExact()) "y" else "n"}")
        for (reminder in missed) Diag.note("arm", "r=${reminder.id.take(8)} missed its moment ${reminder.armedFor} (rule ${reminder.armedRule})")
        missed
    }

    /**
     * Every pause whose day has come ("pausar hasta el viernes"), lifted; whether any was.
     *
     * Here and not only at its own alarm, so that every door that re-arms — the boot, the launch,
     * the six-hourly worker, a change of zone — lifts one whose alarm never arrived. And **as of
     * the moment the pause ended**, not of now: a phone off until ten on that Friday owes the ring
     * at nine, so a moment already gone is written as armed and its alarm set in the past, which
     * is delivered at once, or caught up like any other missed one.
     */
    private suspend fun liftEndedPauses(open: List<Reminder>, settings: AppSettings, now: Instant, zone: ZoneId): Boolean {
        var lifted = false
        for (listed in open) {
            val end = listed.pauseEndsAt(zone, settings.dayShape)?.takeIf { it <= now } ?: continue
            runCatching {
                // Read again: it may have been resumed, or given another day, since the list was.
                val reminder = repository.get(listed.id)?.takeIf { it.status == Status.PAUSED && it.pausedUntil == listed.pausedUntil } ?: return@runCatching
                val at = maxOf(end, reminder.pausedAt ?: end)
                repository.setStatus(
                    reminder.id,
                    Status.ACTIVE,
                    roundOnResume = { it.roundOnResume(at, zone, settings.defaultTime, settings.dayStart, settings.dayShape) },
                    now = at,
                )
                lifted = true
                Diag.note("arm", "r=${reminder.id.take(8)} its pause until ${reminder.pausedUntil} is over: resumed as of $at")
                val back = repository.get(reminder.id) ?: return@runCatching
                // A breath before: the rules answer with moments strictly after the one they are given.
                val owed = nextWake(back, at.minusMillis(1), zone, settings.defaultTime, settings.dayStart, settings.dayShape)?.takeIf { it.at <= now }
                if (owed != null) {
                    repository.setArmedFor(back.id, owed.at, owed.ruleIndex)
                    arm(back.id, owed)
                }
            }.onFailure {
                Log.e(TAG, "could not lift the pause of ${listed.id}", it)
                Diag.note("arm", "r=${listed.id.take(8)} its pause could NOT be lifted (${it::class.simpleName})")
            }
        }
        return lifted
    }

    /** The end of a pause with a day on it, or nothing. Inexact, like the net's: what it lifts is lifted as of its own moment. */
    private fun armUnpause(reminder: Reminder, at: Instant?) {
        if (at == null) {
            if (reminder.id in unpausing) cancelUnpause(reminder.id)
            return
        }
        runCatching {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), unpauseIntent(reminder.id))
            unpausing += reminder.id
        }.onFailure { Log.e(TAG, "could not arm the end of the pause of ${reminder.id}", it) }
    }

    private fun cancelUnpause(id: String) {
        runCatching { alarms.cancel(unpauseIntent(id)) }
        unpausing -= id
    }

    private fun cancelRing(id: String) {
        runCatching { alarms.cancel(alarmIntent(id)) }
        armed -= id
    }

    private fun cancelNudge(id: String) {
        runCatching { alarms.cancel(nudgeIntent(id)) }
        nudging -= id
    }

    private fun cancelAsk(id: String) {
        runCatching { alarms.cancel(askIntent(id)) }
        asking -= id
    }

    /**
     * A routine's next question, at [wake] or nothing. Inexact like the net's — a question a
     * few minutes late is the same question, and `ReminderFiring.ask` re-judges the rule's
     * hours when it arrives — and the rule it is for rides as an extra, the way the ring's does.
     */
    private fun armAsk(reminder: Reminder, wake: Wake?) {
        // A question retried inside its window outranks the next one (`armAskRetry`), for as
        // long as the retry is still ahead: a re-arm in between — a save, a sync — must not
        // put tomorrow's question in its place.
        val retry = askRetries[reminder.id]?.takeIf { it.at > clock.instant() }
        val soonest = when {
            retry == null -> wake
            wake == null || retry.at < wake.at -> retry
            else -> wake
        }
        if (soonest == null) {
            cancelAsk(reminder.id)
            return
        }
        runCatching {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, soonest.at.toEpochMilli(), askIntent(reminder.id, soonest.ruleIndex))
            asking += reminder.id
        }.onFailure { Log.e(TAG, "could not arm the question of ${reminder.id}", it) }
    }

    /**
     * A question tried and dropped at a fence that could not be judged in advance ("y sólo si
     * estoy en casa"), while its window is still open: asked again at [at], rather than lost
     * for the day. Kept here so the next re-arm keeps it (see [armAsk]); a process death loses
     * it, which is the day's question lost the way it always was, and no worse.
     */
    fun armAskRetry(id: String, ruleIndex: Int, at: Instant) {
        askRetries[id] = Wake(at, ruleIndex)
        runCatching {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), askIntent(id, ruleIndex))
            asking += id
        }.onFailure { Log.e(TAG, "could not arm the retry of $id", it) }
    }

    /** The retry has been put, or given up on: the next question is the next one. */
    fun clearAskRetry(id: String) {
        askRetries.remove(id)
    }

    /**
     * Read inside [lock] (from [armAsk]) and written from `ReminderFiring.ask`, which holds a
     * lock of its own and runs on another dispatcher — two locks are no lock at all, so the map
     * has to be one that does not mind. The cost of getting it wrong is a routine's question
     * lost for the day, which is the one thing the retry exists to prevent.
     */
    private val askRetries = ConcurrentHashMap<String, Wake>()

    private fun cancelLapse(id: String) {
        runCatching { alarms.cancel(lapseIntent(id)) }
        lapsing -= id
    }

    /**
     * The deadline's own alarm, at the moment the round runs out, or nothing.
     *
     * Inexact like the net's, and for the same reason: the quietest thing the app does has no
     * business in the system's "next alarm". A few minutes late costs nothing — a window's fence
     * refuses a late event on its own — and one already past is delivered at once, which is how
     * a deadline the phone slept through is applied on the next pass. Not for a round that has
     * rung: the ring clears the moment, so there is simply nothing here to arm.
     *
     * Whether there is anything to arm is [Reminder.lapseAt], which is where the fourth reason
     * lives: a firing the phone slept through outranks the deadline, and arming one that is going
     * to stand down bought an immediate wake-up on every pass and made re-arming unsafe.
     */
    private fun armLapse(reminder: Reminder, now: Instant) {
        val at = reminder.lapseAt(now)
        if (at == null) {
            cancelLapse(reminder.id)
            return
        }
        runCatching {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), lapseIntent(reminder.id))
            lapsing += reminder.id
        }.onFailure { Log.e(TAG, "could not arm the deadline of ${reminder.id}", it) }
    }

    /**
     * The safety net's own alarm, [at] or nothing.
     *
     * **Inexact on purpose** (`setAndAllowWhileIdle`): a word said a quarter of an hour late is
     * the same word, and the exact kind is `setAlarmClock`, which puts an alarm icon in the
     * status bar and a time in the system's "next alarm" — announcing, in the loudest surface
     * the phone has, the quietest thing this app does.
     */
    private fun armNudge(reminder: Reminder, at: Instant?) {
        if (at == null) {
            cancelNudge(reminder.id)
            return
        }
        runCatching {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), nudgeIntent(reminder.id))
            nudging += reminder.id
        }.onFailure { Log.e(TAG, "could not arm the safety net of ${reminder.id}", it) }
    }

    /**
     * A firing that outlasted its broadcast ([AlarmReceiver]) asked again at [at], under the same
     * alarm it came by. Its moment stays armed on the row, so a re-arm pass holds it as missed and
     * leaves this alarm where it is; a firing that did finish re-arms over it; and one arriving
     * after that finds nothing armed for now and is dropped as a stray (`ReminderFiring.fire`).
     */
    fun armRetry(id: String, ruleIndex: Int?, at: Instant) = arm(id, Wake(at, ruleIndex))

    private fun arm(id: String, wake: Wake, quiet: Boolean = false) {
        val at = wake.at
        val operation = alarmIntent(id, wake.ruleIndex)
        runCatching {
            if (quiet) {
                // A contact is the quietest thing this app does, and setAlarmClock would announce
                // it in the loudest place the phone has — the system's "next alarm", on the lock
                // screen. Inexact, like the net's and the question's, and for the same reason.
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), operation)
            } else if (canScheduleExact()) {
                // setAlarmClock, not setExactAndAllowWhileIdle: it is the only kind of alarm Doze
                // never defers and the rate limiter never holds back, and the system's "next
                // alarm" then tells the truth about what this phone is going to do next.
                //
                // And when it refuses — the grant taken away between the check above and this
                // call is a real window on Android 12/13 — the inexact kind goes in instead of
                // nothing: armedFor is already written, and an alarm that arrives late is a
                // missed moment the catch-up can see, while one never set is silence until
                // another door happens to open.
                runCatching {
                    alarms.setAlarmClock(AlarmManager.AlarmClockInfo(at.toEpochMilli(), showIntent()), operation)
                }.getOrElse {
                    Log.w(TAG, "exact refused for $id; arming inexactly", it)
                    Diag.note("arm", "r=${id.take(8)} exact refused (${it::class.simpleName}); armed inexactly")
                    alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), operation)
                }
            } else {
                // Exact alarms refused: late is better than never, and the Settings card says so.
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), operation)
            }
            armed += id
        }.onFailure {
            Log.e(TAG, "could not arm $id", it)
            Diag.note("arm", "r=${id.take(8)} could NOT be armed (${it::class.simpleName})")
        }
    }

    private fun canScheduleExact(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

    /** Where the system's alarm-clock surface sends you when you tap it. */
    private fun showIntent(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /**
     * One PendingIntent per reminder, told apart by the data URI — extras are not part of what
     * makes two intents the same, so without it every reminder would share (and overwrite) one
     * alarm.
     *
     * Which rule the moment belongs to therefore travels as an extra, not in the URI: that keeps
     * the identity stable (so [cancel] still matches what [arm] set) while FLAG_UPDATE_CURRENT
     * refreshes the extra on every re-arm.
     */
    private fun alarmIntent(id: String, ruleIndex: Int? = null): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).setData(reminderUri(id))
        if (ruleIndex != null) intent.putExtra(EXTRA_RULE, ruleIndex)
        return PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * The net's own, told apart by its own URI so the two can be armed at once: a reminder that
     * rang and was ignored is often waiting for both — the next ring, and the word about the
     * one that went unanswered.
     */
    private fun nudgeIntent(id: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, AlarmReceiver::class.java).setData(nudgeUri(id)),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** A routine's question, told apart the same way; which rule asks travels as an extra, as the ring's does. */
    private fun askIntent(id: String, ruleIndex: Int? = null): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).setData(askUri(id))
        if (ruleIndex != null) intent.putExtra(EXTRA_RULE, ruleIndex)
        return PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** The deadline's own, told apart the same way. */
    private fun lapseIntent(id: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, AlarmReceiver::class.java).setData(lapseUri(id)),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** The end of a pause, told apart the same way. */
    private fun unpauseIntent(id: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, AlarmReceiver::class.java).setData(unpauseUri(id)),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        private const val TAG = "RwilcoAlarms"

        /** Which rule the alarm was armed for; absent means "the moment is the ring itself". */
        const val EXTRA_RULE = "rule"

        fun reminderUri(id: String) = "rwilco://reminder/$id".toUri()

        /** The safety net's own alarm, so it never replaces the one that actually rings. */
        fun nudgeUri(id: String) = "rwilco://nudge/$id".toUri()

        fun reminderIdOf(intent: Intent): String? = intent.data?.lastPathSegment

        /** Whether this alarm is the net's quiet word rather than the reminder's own moment. */
        fun isNudge(intent: Intent): Boolean = intent.data?.host == "nudge"

        /**
         * The shade's bundle, tapped while collapsed: every ring under it on the alert screen at
         * once (`AlertNotifications.bundleTaps`). No path, so [reminderIdOf] answers null for it.
         */
        fun bundleUri() = "rwilco://bundle".toUri()

        fun isBundle(intent: Intent): Boolean = intent.data?.host == "bundle"

        /** The set's deadline running out, under its own URI for the same reason the net has one. */
        fun lapseUri(id: String) = "rwilco://lapse/$id".toUri()

        fun isLapse(intent: Intent): Boolean = intent.data?.host == "lapse"

        /** A routine's question ("¿lo has hecho?"), under its own URI for the same reason the net has one. */
        fun askUri(id: String) = "rwilco://ask/$id".toUri()

        fun isAsk(intent: Intent): Boolean = intent.data?.host == "ask"

        /** A pause's day arriving, under its own URI for the same reason the net has one. */
        fun unpauseUri(id: String) = "rwilco://unpause/$id".toUri()

        fun isUnpause(intent: Intent): Boolean = intent.data?.host == "unpause"

        fun ruleIndexOf(intent: Intent): Int? = intent.getIntExtra(EXTRA_RULE, -1).takeIf { it >= 0 }

        /**
         * Show this reminder on the alert screen even though it is not awaiting an answer.
         *
         * The screen's rule is that a reminder stays on it only while it is owed an answer
         * ([Reminder.awaitingAnswer]) — that is what takes it down when "hecho" comes from the
         * shade. The safety net's notes are about reminders that are not owed one: one that
         * never rang at all, and one waiting at a place. Opening the screen for those without
         * this would be a tap that flashed and did nothing, so the note says out loud that it
         * knows, and the screen holds the reminder until it is answered here.
         */
        const val EXTRA_ANYWAY = "anyway"

        fun anywayIn(intent: Intent): Boolean = intent.getBooleanExtra(EXTRA_ANYWAY, false)

        /**
         * This start is a card being tapped, not a moment arriving: show the reminder, make no
         * noise.
         *
         * The alert screen builds its own plan from the row, so without this a card read half an
         * hour later started the whole alarm again — and the sound had already been made once
         * when it rang, by that screen or by the notification's own channel. A second one is the
         * app shouting at somebody who is already looking at it.
         *
         * It rides on the card's content intent and nothing else. The full-screen intent IS the
         * moment arriving — the system bringing the screen up on a phone that is asleep or
         * locked — so it carries none of this and rings, which is why the two are separate
         * PendingIntents now (see AlertNotifications.activityIntent).
         */
        const val EXTRA_TAPPED = "tapped"

        fun tappedIn(intent: Intent): Boolean = intent.getBooleanExtra(EXTRA_TAPPED, false)

        /**
         * The one tap that is not quiet: the card of an insistent full-screen ring, which opens
         * the alarm — its tones, and "Silenciar" first — rather than a look at it
         * ([dev.rwilco.model.tapRings], 0.162.0). It rides beside [EXTRA_TAPPED] rather than
         * instead of it, so the screen can still tell a tap from the moment arriving, and the
         * report says which it was.
         */
        const val EXTRA_TAP_RINGS = "tap_rings"

        fun tapRingsIn(intent: Intent): Boolean = intent.getBooleanExtra(EXTRA_TAP_RINGS, false)

        /**
         * The ring was set off by a place ([dev.rwilco.model.ringsByPlace]), which the hours
         * somebody is asleep do not hush (owner, 2026-11-18). Carried to every door that builds
         * its own noise from the row — the alert screen and the repeats of "hasta que reciba
         * caso" — because the row cannot say it: a «posponer hasta llegar a…» rings with no rule.
         */
        const val EXTRA_BY_PLACE = "by_place"

        fun byPlaceIn(intent: Intent): Boolean = intent.getBooleanExtra(EXTRA_BY_PLACE, false)

        /**
         * What the scheduling of a list depends on in the settings; anything else changing must
         * not re-arm it. The net's numbers are here because the nudge is an alarm ([armNudge]):
         * "avísame 36 h después" moved to 12 used to leave every net armed on the old numbers
         * until something else re-armed.
         */
        fun settingsKey(settings: AppSettings): SettingsKey =
            SettingsKey(
                settings.defaultTime, settings.dayStart, settings.dayShape, settings.safetyNet,
                // Move a contact window in Settings and every turn moves with it. Without this
                // they would stay armed in the old windows until something else re-armed them.
                settings.workContacts, settings.personalContacts,
            )

        /** What the scheduling of a list depends on; anything else changing must not re-arm it. */
        fun schedulingKey(reminder: Reminder): SchedulingKey = SchedulingKey(
            reminder.id,
            reminder.status,
            reminder.rules,
            reminder.ruleMatch,
            reminder.firedRules,
            reminder.snoozedUntil,
            reminder.recurrence,
            reminder.lastDealtAt,
            reminder.snoozedToPlace,
            reminder.deadline,
            reminder.expiresAt,
            // Put off to its own rules arms nothing new, but it answers the ring, and the net's
            // word about a ring let go is an alarm too ([armNudge]).
            reminder.snoozedToRules,
            // Making a routine into a contact changes what is armed, and nothing else in here —
            // nor does how close it is, or the days and window set on it by hand, which decide
            // where its turn falls and who it goes before.
            reminder.contactKind,
            reminder.contactCloseness,
            reminder.contactDays,
            reminder.contactWindow,
            // Another day on a pause already standing changes nothing else in here.
            reminder.pausedUntil,
        )
    }

    /** See [settingsKey]. */
    data class SettingsKey(
        val defaultTime: LocalTime,
        val dayStart: LocalTime,
        val dayShape: DayShape,
        val safetyNet: SafetyNetSettings,
        val workContacts: ContactSchedule,
        val personalContacts: ContactSchedule,
    )

    data class SchedulingKey(
        val id: String,
        val status: Status,
        val rules: List<TriggerRule>,
        val ruleMatch: RuleMatch,
        /** Ticking a rule off moves the armed moment on to the next one, so it belongs here. */
        val firedRules: Set<Int>,
        val snoozedUntil: Instant?,
        /**
         * A reminder with no trigger at all rings by its recurrence and by nothing else, so
         * asking for one has to re-arm — and it is the only edit that changes nothing else.
         */
        val recurrence: Recurrence,
        /**
         * And the moment that recurrence counts from. Dealing with a firing re-arms on its own
         * way out, but undoing one does not: it puts the whole row back as it was, and on a
         * reminder that stayed ACTIVE either side of the "hecho" nothing else in this key
         * moves — so the alarm would still be set for the round that was just taken back.
         */
        val lastDealtAt: Instant?,
        /**
         * The place a snooze waits at. Arming nothing on the clock is only half of it: the
         * fences and the watch re-read the open list on this key, and that circle has to reach
         * them the moment it is written.
         */
        val snoozedToPlace: Trigger.Location? = null,
        /** The set's deadline and the moment the round under way runs out: the third alarm. */
        val deadline: Deadline? = null,
        val expiresAt: Instant? = null,
        val snoozedToRules: Boolean = false,
        val contactKind: ContactKind? = null,
        val contactCloseness: Closeness? = null,
        val contactDays: Set<java.time.DayOfWeek>? = null,
        val contactWindow: DayWindow? = null,
        val pausedUntil: LocalDate? = null,
    )
}
