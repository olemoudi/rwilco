package dev.rwilco.alarm

import android.content.Context
import android.util.Log
import dev.rwilco.R
import dev.rwilco.evidence.PhoneRecords
import dev.rwilco.model.FiringKind
import dev.rwilco.data.ReminderEntity
import dev.rwilco.data.ReminderRepository
import dev.rwilco.data.toDomain
import dev.rwilco.diag.Diag
import dev.rwilco.data.SettingsStore
import dev.rwilco.model.dayShape
import dev.rwilco.model.hushedByTheHour
import dev.rwilco.model.ringsByPlace
import dev.rwilco.model.hushed
import dev.rwilco.model.AppSettings
import dev.rwilco.model.FiringOutcome
import dev.rwilco.model.FiringPlan
import dev.rwilco.model.Recurrence
import dev.rwilco.model.NET_GAIN
import dev.rwilco.model.netSpeaksAloud
import dev.rwilco.notify.AlertAudio
import dev.rwilco.notify.Sounds
import dev.rwilco.model.RuleMatch
import dev.rwilco.model.spanHasTakenOver
import dev.rwilco.model.Snooze
import dev.rwilco.model.SnoozeOffer
import dev.rwilco.model.Status
import dev.rwilco.model.Trigger
import dev.rwilco.geo.PlaceWatchStore
import dev.rwilco.model.Condition
import dev.rwilco.model.PlaceWatchPolicy
import dev.rwilco.model.awaitingAnswer
import dev.rwilco.model.deadlineOutranked
import dev.rwilco.model.expiryDue
import dev.rwilco.model.lapsed
import dev.rwilco.model.roundExpiry
import dev.rwilco.model.timerExpiry
import dev.rwilco.model.CONTACT_PLAN
import dev.rwilco.model.contactPutOffUntil
import dev.rwilco.model.isContact
import dev.rwilco.model.routineAnchor
import dev.rwilco.model.Reminder
import dev.rwilco.model.ruleInSet
import dev.rwilco.model.knownInAdvance
import dev.rwilco.model.lateForPresentation
import dev.rwilco.model.nextSoundIn
import dev.rwilco.model.soundFor
import dev.rwilco.model.firingPlan
import dev.rwilco.model.isPlaceEcho
import dev.rwilco.model.missedFire
import dev.rwilco.model.netDue
import dev.rwilco.diag.diagLine
import dev.rwilco.model.PlaceWatchState
import dev.rwilco.model.momentDealtWith
import dev.rwilco.model.momentRungFor
import dev.rwilco.model.ruleRungBy
import dev.rwilco.model.ticksOnRing
import dev.rwilco.model.expiryAfterRing
import dev.rwilco.model.roundRestartedOnComeBack
import dev.rwilco.model.outcomeOfFiring
import dev.rwilco.model.owedUnderAll
import dev.rwilco.model.holdsAt
import dev.rwilco.model.sideOf
import dev.rwilco.model.speaksFor
import dev.rwilco.model.speedUnvouched
import dev.rwilco.model.presenceAlreadyRang
import dev.rwilco.model.stretchOwed
import dev.rwilco.model.rulesCombine
import dev.rwilco.model.statusAfterDismissal
import dev.rwilco.notify.AlertNotifications
import dev.rwilco.notify.AlertPresenter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import dev.rwilco.model.notificationOffers
import dev.rwilco.model.Fix
import dev.rwilco.model.GeofenceIds
import dev.rwilco.model.Transition
import dev.rwilco.model.distanceMeters
import dev.rwilco.model.snoozeDetail
import dev.rwilco.model.nextTimeDetail
import dev.rwilco.model.snoozeOfferOf
import dev.rwilco.model.snoozeTerms
import dev.rwilco.model.until
import dev.rwilco.model.PLACE_ECHO
import dev.rwilco.model.allPlacesWindow
import dev.rwilco.model.doorDetail
import dev.rwilco.model.vouchedBy
import dev.rwilco.model.isPlan
import dev.rwilco.model.planOwed
import dev.rwilco.model.pullFrom
import dev.rwilco.model.pulledEvidence
import dev.rwilco.model.evidenceWordOf
import dev.rwilco.model.detail
import dev.rwilco.model.Evidence
import dev.rwilco.model.evidence
import dev.rwilco.model.completesRound
import dev.rwilco.model.vouchersVisited
import dev.rwilco.model.vouchers
import dev.rwilco.model.Voucher
import dev.rwilco.model.asks
import dev.rwilco.model.awakeAt
import dev.rwilco.model.isRoutine
import dev.rwilco.model.withSnoozeUsed
import dev.rwilco.model.doneEarlier
import dev.rwilco.model.doneEarlierRefusal
import dev.rwilco.model.doneOnTimeAt
import dev.rwilco.model.ON_TIME_DETAIL
import dev.rwilco.model.closesFrom
import dev.rwilco.model.windows
import dev.rwilco.model.promptLookFrom
import dev.rwilco.model.promptQuietUntil
import dev.rwilco.model.promptsAllowed
import dev.rwilco.model.resetsRoutine
import dev.rwilco.model.routineAnchor
import dev.rwilco.model.routineDeadline

/**
 * What happens when a reminder rings, and what the two answers to it do. One place, so the
 * alarm, the notification buttons and the alert screen cannot drift apart.
 */
class ReminderFiring(
    private val context: Context,
    private val repository: ReminderRepository,
    private val settingsStore: SettingsStore,
    private val scheduler: ReminderScheduler,
    /** Where the phone was last seen, for the "y sólo si estoy en X" conditions. */
    private val placeWatch: PlaceWatchStore,
    private val clock: Clock,
    /** The net's words held back while a card about them is showing; see [NetHolds]. */
    private val netHolds: NetHolds? = null,
) {

    private val repeater = SoundRepeater(context)

    /** What the phone can say after the fact: an app's time on screen, the call log (A3). */
    private val records = PhoneRecords(context)

    /**
     * One decision at a time. A firing is a read, a decision and a write, and two of them for
     * the same reminder can arrive within the same second through different doors: the alarm
     * a re-arm set for a moment already in the past arrives at once, while the catch-up that
     * found that same moment is on its way to ring it; the geofence and the place watch both
     * see one arrival. Run side by side, both read a row that says "not rung yet" and both
     * ring. Run one after the other, the second reads what the first wrote and stands down.
     */
    private val lock = Mutex()

    /**
     * The moment arrived. [late] is when it should have arrived, if the phone slept through it;
     * [ruleIndex] says which rule rang, which is what lets a place be judged against the
     * conditions on it ("al llegar a casa, y sólo si es por la tarde"). An alarm needs no such
     * check: the moment it was armed for already satisfied them.
     *
     * [viaCondition] is the watch finding the phone where an open stretch's "y sólo si…" asks it to
     * be ("de 18 a 20, y sólo si estoy en casa", home at half past six): rule [ruleIndex] rung by
     * its place condition's circle, an event like a place's own, while the stretch is open and owed
     * its ring ([stretchOwed], 2026-11-04).
     */
    suspend fun fire(
        id: String,
        late: Instant? = null,
        ruleIndex: Int? = null,
        viaSnoozePlace: Boolean = false,
        announced: Boolean = false,
        viaCondition: Boolean = false,
    ) = lock.withLock {
        val reminder = repository.get(id) ?: return@withLock Diag.note(TAG_DIAG, "r=${short(id)} gone")
        if (reminder.status != Status.ACTIVE) return@withLock Diag.note(TAG_DIAG, "r=${short(id)} not active (${reminder.status})")
        // The crossing a "cuando llegue a…" waits for. A fence outlives the snooze it was set
        // for by as long as a sync takes, so a crossing for a snooze no longer waiting is nothing.
        if (viaSnoozePlace && reminder.snoozedToPlace == null) return@withLock Diag.note(TAG_DIAG, "r=${short(id)} dropped: a place crossing for a snooze no longer waiting")
        val now = clock.instant()
        // A catch-up is decided from a row read before the re-arm; by the time it gets here the
        // moment it is about may have rung on its own — the alarm for a past moment arrives at
        // once — and ringing it again is exactly the double the lock above exists to stop.
        val fired = reminder.lastFiredAt
        if (late != null && fired != null && !fired.isBefore(late)) {
            Log.i(TAG, "$id already rang for the moment the catch-up is about")
            Diag.note(TAG_DIAG, "r=${short(id)} catch-up dropped: already rang $fired for $late")
            return@withLock
        }
        // A place is judged when it happens; a moment was judged when it was armed. Judging an
        // alarm again here would silence a firing the phone slept through — the catch-up runs
        // long after the window it was armed inside.
        val rule = ruleIndex?.let { reminder.rules.getOrNull(it) }
        // Everything the showing needs is read BEFORE the moment is spent. A settings read
        // that failed between markFired and the notification spent a moment nothing ever
        // showed — and missedFire could never tell, because the row said it had rung. Read
        // this early because the fold below needs the shape of the day too.
        val settings = settings()
        // Under "a la vez" the rule is judged with every other one folded into it as a state:
        // the moment this one happened is only a firing if all of them are true then. A null
        // is a set that cannot hold at all — two instants asked to coincide.
        val judged = ruleIndex?.let { reminder.ruleInSet(it, settings.dayShape, clock.zone) }
        // Every way of NOT ringing below re-arms before it leaves. The alarm that brought us
        // here is spent, and a drop that left nothing behind was a reminder silent until the
        // six-hourly net came round — or for ever, if the process died first.
        //
        // Spent HERE, in so many words: a re-arm pass holds a moment that is armed and has not
        // been answered (ReminderScheduler.rearmAll), so a moment judged and found wanting has
        // to be written off before the pass, or it would be held — and re-judged, and dropped —
        // for ever, with the next one never armed. Only the moment this delivery is about, and
        // never for a place: a place has no armed moment of its own, and the one on the row
        // belongs to whatever else the reminder is waiting for.
        val eventDriven = rule?.trigger is Trigger.Location || viaSnoozePlace || viaCondition
        suspend fun spendArmed() {
            val armedNow = reminder.armedFor ?: return
            if (!eventDriven && armedNow <= now.plusSeconds(EARLY_GRACE_SECONDS)) repository.setArmedFor(id, null, null)
        }
        if (ruleIndex != null && judged == null) {
            Log.i(TAG, "$id asks for two moments at once, which never happens")
            Diag.note(TAG_DIAG, "r=${short(id)} dropped: two moments at once (rule $ruleIndex)")
            spendArmed()
            scheduler.rearmAll()
            return@withLock
        }
        // "Justo el plazo" has taken the rules out of the loop: the reminder rings on the span's
        // own moment now and nothing of theirs decides anything. A clock rule cannot reach here
        // (nothing arms it any more), but a place has no armed moment by design — so a circle
        // still registered with the system would go on ringing, once a round, for ever. The
        // watch and the fences drop it too; this is the door they all come through. See
        // [Reminder.spanHasTakenOver].
        if (ruleIndex != null && reminder.spanHasTakenOver) {
            Log.i(TAG, "$id comes back on its span now; rule $ruleIndex no longer decides")
            Diag.note(TAG_DIAG, "r=${short(id)} dropped: the span has taken over (rule $ruleIndex)")
            spendArmed()
            scheduler.rearmAll()
            return@withLock
        }
        // A stretch's place rings once, while the stretch is open: past it, rung or dealt with
        // since it opened, the watch's word is about a round that has had its say.
        if (viaCondition && (ruleIndex == null || reminder.stretchOwed(ruleIndex, now, clock.zone, settings.defaultTime, settings.dayShape) == null)) {
            Diag.note(TAG_DIAG, "r=${short(id)} dropped: rule $ruleIndex's stretch is shut or has had its say")
            scheduler.rearmAll()
            return@withLock
        }
        val failed = judged?.let { firstFailing(it.conditions, askAll = it.trigger is Trigger.Location || viaCondition, now, moment = late ?: now) }
        if (failed != null) {
            Log.i(TAG, "$id came round outside what its rule asks for")
            // **Which** condition, not just that one of them said no (0.78.0). "conditions of
            // rule 1 do not hold" is the same line whether the hour was wrong, the day was
            // wrong or the phone was somewhere else — three completely different bugs — and
            // the one that turned up in anger took a watch log and an afternoon to tell apart.
            Diag.note(TAG_DIAG, "r=${short(id)} dropped: rule $ruleIndex wants ${failed.said(placeWatch.read())}")
            spendArmed()
            scheduler.rearmAll()
            return@withLock
        }
        // A calendar's own "y sólo si" ("todos los lunes a las 9, y sólo si estoy en casa") is
        // a moment with no rule behind it, and its place fences — the ones nothing could ask
        // in advance — were asked by nobody: the calendar rang wherever the phone was. A snooze
        // has no rule behind it either, and is not asked: it is the person's own "not now,
        // then" about a ring that already happened.
        val calendarFences = (reminder.recurrence as? Recurrence.Calendar)?.conditions.orEmpty()
            .takeIf { ruleIndex == null && reminder.snoozedUntil == null && !viaSnoozePlace }.orEmpty()
        val calendarFailed = firstFailing(calendarFences, askAll = false, now, moment = late ?: now)
        if (calendarFences.isNotEmpty() && calendarFailed != null) {
            Log.i(TAG, "$id came round outside what its calendar asks for")
            Diag.note(TAG_DIAG, "r=${short(id)} dropped: the calendar wants ${calendarFailed.said(placeWatch.read())}")
            spendArmed()
            scheduler.rearmAll()
            return@withLock
        }
        // Nothing rings for a moment that is not armed.
        //
        // A place happens when it happens and has no armed moment to check; everything else has
        // one, and once it has rung the scheduler clears it. Without this, any stray delivery
        // rings again — a stale alarm from a process that has since restarted, the same
        // broadcast twice — and a timer somebody has not got round to dealing with sits there
        // going off. A catch-up says [late] and is the app itself asking on purpose.
        val armed = reminder.armedFor
        if (!eventDriven && late == null && (armed == null || armed > now.plusSeconds(EARLY_GRACE_SECONDS))) {
            Log.i(TAG, "$id has nothing armed for now (armed=$armed); ignoring a stray firing")
            Diag.note(TAG_DIAG, "r=${short(id)} dropped: nothing armed (armed=$armed now=$now rule=$ruleIndex)")
            // A clock set back past the grace lands here too: the moment is still ahead by the
            // new clock, and re-arming is what rings it when it comes.
            scheduler.rearmAll()
            return@withLock
        }
        // Two eyes on every place — the phone's geofence and the app's own watch — and one
        // arrival. Whichever sees it second is telling us what we already rang about. But only
        // an echo of THIS circle's ring, or of a ring with no rule behind it (the reminder
        // itself: a snooze's crossing, a recurrence): a sibling rule's nine o'clock must not
        // silence a genuine arrival three minutes later. See isPlaceEcho (core-model).
        val lastFired = reminder.lastFiredAt
        val place = rule?.trigger as? Trigger.Location
        if (place != null && isPlaceEcho(lastFired, reminder.lastFiredRule, ruleIndex, now)) {
            Log.i(TAG, "$id already rang for this place ${Duration.between(lastFired, now).seconds}s ago")
            Diag.note(TAG_DIAG, "r=${short(id)} dropped: place echo ${Duration.between(lastFired, now).seconds}s after the last ring (rule ${reminder.lastFiredRule})")
            scheduler.rearmAll()
            return@withLock
        }
        // A state rings once a round; a crossing rings for every doorway. See presenceAlreadyRang.
        if (place != null && ruleIndex != null && reminder.presenceAlreadyRang(place, ruleIndex, now, clock.zone, settings.dayStart, settings.dayShape)) {
            Log.i(TAG, "$id already rang for being there; waiting for the round to start again")
            Diag.note(TAG_DIAG, "r=${short(id)} dropped: state place already rang at $lastFired")
            scheduler.rearmAll()
            return@withLock
        }
        // A snooze set after the alarm was armed (from the notification, a moment ago) wins.
        // With the same few seconds of slack the armed-moment check above gives: the snooze's
        // own alarm arriving a second early is not a snooze still ahead.
        val snoozed = reminder.snoozedUntil
        if (snoozed != null && snoozed > now.plusSeconds(EARLY_GRACE_SECONDS)) {
            Diag.note(TAG_DIAG, "r=${short(id)} dropped: snoozed until $snoozed")
            scheduler.rearmAll()
            return@withLock
        }
        // Waiting at a place outranks every rule the same way: nothing but that crossing rings
        // it. Nothing on the clock is armed while it waits, so this is a stray delivery.
        if (!viaSnoozePlace && reminder.snoozedToPlace != null) {
            Diag.note(TAG_DIAG, "r=${short(id)} dropped: waiting at a place")
            scheduler.rearmAll()
            return@withLock
        }
        // The set's deadline passed before the moment this firing is about: the round is over
        // and what just happened belongs to no round. Asked of the moment and not of the clock,
        // so a moment the phone slept through before the deadline is still noted or rung for
        // what it was; and only of a rule's own moment — a snooze's ring has no rule behind it,
        // is the person's, and outranks the deadline like everything else they did. A window's
        // fence has usually refused a late event already (firstFailing); a timer has no fence,
        // and this is what shuts its door.
        if (ruleIndex != null && reminder.expiryDue(late ?: now)) {
            Log.i(TAG, "$id ran out of time before rule $ruleIndex happened")
            Diag.note(TAG_DIAG, "r=${short(id)} dropped: the deadline ${reminder.expiresAt} had passed (rule $ruleIndex)")
            lapse(reminder, now, settings)
            spendArmed()
            scheduler.rearmAll()
            return@withLock
        }
        // Recorded against the moment it rang FOR, not the millisecond the alarm arrived. See
        // momentRungFor: a place is the one firing that must not reach for the armed moment,
        // because that moment belongs to whatever else the reminder is still waiting for.
        val rangFor = momentRungFor(now, reminder.armedFor, late, eventDriven)
        // **One contact of each kind a day** (`Contacts.kt`). The draw never names two, but a
        // phone off across two turns wakes owing both, and the catch-up would put them in the
        // shade together. The second one waits: spent here, and the re-arm finds it its next turn.
        if (reminder.isContact && anotherContactToldThatDay(reminder, rangFor)) {
            Diag.note(TAG_DIAG, "r=${short(id)} dropped: a ${reminder.contactKind} contact was already told about that day")
            spendArmed()
            scheduler.rearmAll()
            return@withLock
        }
        // **Done already, by what the phone can tell afterwards** (A3, 0.219.0): an app's time
        // on screen, a call. A routine's deadline, or a contact's turn, does not ring for a thing
        // the phone can already vouch for; counted here, dated to when it happened, and the
        // re-arm finds the next deadline. Evidence that asks first puts its card up and lets the
        // ring go on: the deadline is the louder of the two, and the card answers it.
        if (reminder.isRoutine && ruleIndex == null && pullLocked(reminder, now, settings) == Pulled.COUNTED) {
            Diag.note(TAG_DIAG, "r=${short(id)} not rung: done already, by its evidence")
            spendArmed()
            scheduler.rearmAll()
            return@withLock
        }
        // The come-back of an unanswered round under "todos" starts the round again instead of
        // ringing alone: every rule is asked afresh (roundRestartedOnComeBack).
        if (ruleIndex == null && !viaSnoozePlace) {
            val restarted = reminder.roundRestartedOnComeBack(now, clock.zone, settings.defaultTime, settings.dayStart, settings.dayShape)
            if (restarted != null) {
                Diag.note(TAG_DIAG, "r=${short(id)} unanswered round over: every rule is asked again")
                repository.setFiredRules(id, restarted.firedRules)
                spendArmed()
                scheduler.rearmAll()
                return@withLock
            }
        }
        // Under ALL a moment is first of all something that happened: only the one that
        // completes the set rings, and the rest are written down and waited on.
        when (val outcome = outcomeOfFiring(reminder, ruleIndex, late ?: now, clock.zone, settings.dayShape)) {
            is FiringOutcome.Wait -> {
                Log.i(TAG, "$id noted rule $ruleIndex; still waiting for the rest")
                Diag.note(TAG_DIAG, "r=${short(id)} rule $ruleIndex happened; waiting for ${outcome.fired}")
                // The note first, the spend second: a process dying between the two leaves a
                // moment still owed, which the catch-up notes again (harmless) — the other
                // order left one spent and never noted, a set waiting for a moment gone by.
                repository.setFiredRules(id, outcome.fired)
                // A timer starts with the first moment of the round; a state starts nothing.
                // See Reminder.timerExpiry. Written after the note for the same reason: a
                // clock running on a moment nobody wrote down is a deadline on nothing.
                ruleIndex?.let { reminder.timerExpiry(it, rangFor) }?.let { until ->
                    Diag.note(TAG_DIAG, "r=${short(id)} the clock is running: until $until")
                    repository.setExpiresAt(id, until)
                }
                spendArmed()
                scheduler.rearmAll()
                return@withLock
            }
            FiringOutcome.Ring -> Unit
        }
        Log.i(TAG, "firing $id${if (late != null) " (late)" else ""}")
        // **The hours somebody is asleep take the noise out of everything**, whatever its tiles
        // say, and they do it by the moment the firing is *for* as well as by the hour it
        // arrives — see [hushedByTheHour]. The rehearsal is the one exemption there can be:
        // somebody pressing "probar una alerta" is asking whether the noise works, and the one
        // answer that must never be silence is that one. **And a place is the other** (owner,
        // 2026-11-18): "cuando salga de casa" at four in the morning rings — see [ringsByPlace].
        val byPlace = settings.placesRingAtNight && reminder.ringsByPlace(ruleIndex, viaSnoozePlace)
        val night = hushedByTheHour(rangFor, now, clock.zone, settings.dayShape)
        val asleep = !TestAlert.isTest(id) && !byPlace && night
        // **A contact is told about quietly, whatever its row says.** The plan is fixed here
        // rather than read from the actions on purpose: a row restored from a vault, or one that
        // carried FULL_SCREEN before it became a contact, must not be able to take the screen or
        // make a sound. Same shape as the net's word (see [nudge]).
        // [announced]: this moment already rang, generically, before the phone's first unlock
        // (LockedBoot.kt). It is told now as the reminder it was — the card, not the "did not
        // ring on time" note — and quietly, without the screen: it has made its noise once.
        val plan = if (reminder.isContact) CONTACT_PLAN
        else firingPlan(reminder.actions).let { if (asleep) it.hushed() else it }.let { if (announced) it.hushed().copy(fullScreen = false) else it }
        Diag.note(TAG_DIAG, "r=${short(id)} RANG for $rangFor rule=$ruleIndex${if (late != null) " (late for $late)" else ""}${if (viaSnoozePlace) " (place snooze)" else ""}${if (viaCondition) " (its place, in the stretch)" else ""}${when { !night -> ""; byPlace -> " (a place: rings through the night)"; reminder.ringsByPlace(ruleIndex, viaSnoozePlace) -> " (a place, hushed: off in Settings)"; else -> "" }} plan=${plan.summary()}")
        // From the sello to the screen in one piece: the receiver runs this under a timeout, and
        // a cancellation landing between markFired and show spent a moment nothing ever showed
        // — one missedFire could never see again, because the row said it had rung.
        withContext(NonCancellable) {
            // A snooze's ring keeps the rule it put off (ruleRungBy), so a state beside it is not
            // read as having had its say.
            repository.markFired(id, rangFor, reminder.ruleRungBy(ruleIndex, viaSnoozePlace))
            // The set is complete — or, «desde que suena», over (ticksOnRing).
            reminder.ticksOnRing?.let { repository.setFiredRules(id, it) }
            // And, when the ring ended the round, the next round's window close (expiryAfterRing).
            reminder.expiryAfterRing(rangFor, clock.zone, settings.defaultTime, settings.dayStart, settings.dayShape)?.let { repository.setExpiresAt(id, it) }
            // A moment the phone slept through by a minute or two is still that moment, and
            // rings like it; only one it slept through by a good while arrives as the quiet
            // "did not ring on time" note (lateForPresentation).
            val presentedLate = if (announced) null else lateForPresentation(late, now)
            repository.record(id, if (presentedLate != null) FiringKind.MISSED else FiringKind.RANG, now, ruleIndex)
            try {
                // The row read above still carries the place this ring is the end of; shown as
                // is, the notification for the arrival read "pospuesto hasta llegar a casa".
                if (reminder.isContact) {
                    // Never the screen, never a sound: its own quiet card, and one answer.
                    AlertNotifications.contact(context, reminder, Duration.between(reminder.routineAnchor(), rangFor))
                } else {
                    AlertPresenter.show(context, if (viaSnoozePlace) reminder.copy(snoozedToPlace = null) else reminder, plan, presentedLate, settings.vibration, settings.soundFor(plan), ruleIndex = ruleIndex, defaultTime = settings.defaultTime, dayStart = settings.dayStart, snoozes = settings.notificationOffers, customMinutes = settings.snoozeCustomMinutes, byPlace = byPlace)
                }
                // "Hasta que reciba caso": the first play has gone out, so line up the second.
                if (plan.insistent) {
                    nextSoundIn(alerted = 1, rounds = settings.soundRounds, gapMinutes = settings.soundGapMinutes)
                        ?.let { gap -> repeater.schedule(id, played = 1, rangAt = rangFor, at = now + gap, ruleIndex = ruleIndex, byPlace = byPlace) }
                }
            } catch (t: Throwable) {
                // The moment is spent whatever happened on the way to the screen; what must not
                // be lost with it is the NEXT one, which the re-arm below is the only thing
                // that sets. Every other exit from here re-arms before it leaves.
                Log.e(TAG, "showing $id failed", t)
                Diag.note(TAG_DIAG, "r=${short(id)} show FAILED ${t::class.simpleName}")
            } finally {
                scheduler.rearmAll()
            }
        }
    }

    /**
     * The same sound again, a few minutes on, because nobody has dealt with the reminder yet.
     *
     * Everything that could have ended the round is asked here rather than remembered: gone,
     * paused, finished, snoozed, or dealt with since it rang. The notification is re-posted
     * rather than a fresh sound played — it re-alerts on its own channel, which is the sound,
     * and it puts the card back in front of somebody who has scrolled past it. Never the
     * full-screen takeover: once was the alarm, this is the reminder of the alarm.
     */
    suspend fun playAgain(id: String, played: Int, rangAt: Instant, ruleIndex: Int? = null, byPlace: Boolean = false) = lock.withLock {
        val reminder = repository.get(id) ?: return@withLock
        val now = clock.instant()
        if (reminder.status != Status.ACTIVE) return@withLock
        val dealt = reminder.lastDealtAt
        if (dealt != null && !dealt.isBefore(rangAt)) return@withLock
        val snoozed = reminder.snoozedUntil
        if (snoozed != null && snoozed > now) return@withLock
        if (reminder.snoozedToPlace != null) return@withLock
        val settings = settings()
        val plan = firingPlan(reminder.actions)
        if (!plan.insistent) return@withLock
        // A round of "hasta que reciba caso" started in the evening can still be going at two
        // in the morning, and the whole of a repeat is the sound: hushed, there is nothing left
        // for it to do. So the chain simply ends — the card the first firing left is still in
        // the tray, and the reminder is still owed an answer in the morning. Not a place's ring,
        // which the night does not hush ([ringsByPlace]): its repeats go on like its first play.
        if (!TestAlert.isTest(id) && !byPlace && hushedByTheHour(rangAt, now, clock.zone, settings.dayShape)) {
            Diag.note(TAG_DIAG, "r=${short(id)} repeat dropped (asleep)")
            return@withLock
        }
        Log.i(TAG, "$id has not been dealt with; alert ${played + 1} of ${settings.soundRounds}")
        AlertPresenter.show(context, reminder, plan, late = null, vibration = settings.vibration, sound = settings.soundFor(plan), repeat = true, ruleIndex = ruleIndex, defaultTime = settings.defaultTime, dayStart = settings.dayStart, snoozes = settings.notificationOffers, customMinutes = settings.snoozeCustomMinutes, byPlace = byPlace)
        nextSoundIn(played + 1, settings.soundRounds, settings.soundGapMinutes)
            ?.let { gap -> repeater.schedule(id, played + 1, rangAt, now + gap, ruleIndex, byPlace) }
    }

    /**
     * Whether a rule's conditions allow it to ring now — two questions, asked of different sets.
     *
     * A place trigger has no armed moment behind it: nothing has ever checked its time windows,
     * so all of them are checked here. Everything else was armed for a moment the scheduler
     * already found a window for, and asking again would silence a firing the phone slept
     * through — a catch-up runs long after the window it was armed inside.
     *
     * What is asked of every trigger is the *place* conditions, because they are the ones
     * nothing could ask in advance ([knownInAdvance]): the scheduler leaves them out and arms
     * the alarm, and this is where "y sólo si estoy en casa" actually gets answered. It is
     * answered from the place watch's last fix, and only while that fix still speaks for the
     * [moment] being asked about — past [PlaceWatchPolicy.SPEED_MEMORY] either side of it, it
     * is no fix at all, and no fix means the condition holds. Ringing once too often beats the
     * reminder that never arrives.
     *
     * [moment] is [now] for a live firing and the missed moment for a catch-up, and that is
     * the whole reason it is a parameter: "a las nueve, y sólo si estoy en casa", slept through
     * and caught up at noon from the office, is a question about nine o'clock, and a fix taken
     * at noon does not answer it. Asked of now, it said no, and a moment nobody could vouch for
     * was dropped for good.
     */
    /**
     * The condition, as the log should name it: what it asks for, in the diagnostics report's
     * own words ([diagLine]) — and for a place, what the watch believes on top of it, since
     * "you were not there" and "nothing could say where you were" are different answers.
     */
    private fun Condition.said(watch: PlaceWatchState): String = when (this) {
        is Condition.AtPlace -> diagLine() + " (watch says " +
            (watch.sideOf(lat, lng, radiusM, inside)?.let { if (it) "in" else "out" } ?: "nothing") + ")"
        else -> diagLine()
    }

    /**
     * This reminder's own gate: [firstFailing] with the clock and the watch this class holds.
     * Which condition says no is the whole difference between "you were somewhere else", "it was
     * the wrong hour" and "it was the wrong day", and the log used to say the same eleven words
     * for all three.
     */
    private suspend fun firstFailing(conditions: List<Condition>, askAll: Boolean, now: Instant, moment: Instant): Condition? =
        firstFailing(conditions, askAll, now, moment, clock.zone) { placeWatch.read() }

    /**
     * A rule of a "todos" set stops being met: the phone walked back into the place it had left.
     *
     * The other three readings of a list of rules have nothing like this, and neither did this
     * one until a place under "todos" was read for what it is — a *state*. "Cuando salga de la
     * oficina, y de 18:30 a 20:00" is met by being out of the office, and somebody who goes back
     * for their keys is not out of it any more; ticking that off for good and ringing at 18:30
     * would be answering a question nobody asked. So the tick comes back off, the set is waiting
     * on that rule again, and the alarms are re-armed around what is left.
     *
     * Nothing else here can come undone: a date that has passed has passed. Only a place, only
     * under "todos", and only from the crossing opposite the one the rule waits for — which is
     * what the watch hands over ([Crossing.TAKES_BACK]).
     */
    suspend fun untick(id: String, ruleIndex: Int) = lock.withLock {
        val reminder = repository.get(id) ?: return@withLock
        if (reminder.status != Status.ACTIVE) return@withLock
        if (reminder.ruleMatch != RuleMatch.ALL || !reminder.rulesCombine) return@withLock
        if (ruleIndex !in reminder.firedRules) return@withLock
        Diag.note(TAG_DIAG, "r=${short(id)} rule $ruleIndex is not met any more")
        Log.i(TAG, "$id rule $ruleIndex came undone")
        repository.setFiredRules(id, reminder.firedRules - ruleIndex)
        repository.record(id, FiringKind.UNTICKED, ruleIndex = ruleIndex)
        scheduler.rearmAll()
    }

    /**
     * "Hecho": finished if nothing can ring again, otherwise just this occurrence dealt with.
     *
     * The noise and the notification go first, and go whether or not the reminder still exists:
     * the buttons on a notification outlive the row they were posted for (the reminder was
     * deleted from Home with the card still in the shade), and "Hecho" on one of those has to
     * take it down rather than leave a button that does nothing.
     *
     * [skip] is Home's "Saltar la próxima", the one door that says so: it is the same dismissal
     * and only the word in the history differs.
     *
     * [via] is the door it came through, for the report alone (0.174.0): a "hecho" nobody
     * remembered giving could only be traced by a line missing from the alert screen's watch.
     *
     * Returns the id of the history line it wrote, for an undo to take back exactly that one;
     * null when it wrote none.
     */
    suspend fun dismiss(id: String, notice: Boolean = false, skip: Boolean = false, via: Door? = null): Long? = lock.withLock {
        Diag.note(TAG_DIAG, "r=${short(id)} dealt with${saidVia(via)}")
        repeater.cancel(id)
        AlertNotifications.cancel(context, id)
        // The row itself, not only what it says: with [notice] it is handed to the card that can
        // take this "hecho" back, and nothing short of the whole row puts one back (the write
        // below is nine columns). Read here, inside the lock, so what is offered back is what
        // this very "hecho" is about to replace.
        val row = repository.rowOf(id) ?: return@withLock null
        val reminder = row.toDomain()
        // A rehearsal ("probar una alerta") is not a thing that got done: it goes, rather than
        // landing in "Hechos" where the week is counted.
        if (TestAlert.isTest(id)) {
            repository.delete(id)
            scheduler.rearmAll()
            return@withLock null
        }
        val now = clock.instant()
        val settings = settings()
        // **A "hecho" deals with whatever is owed.** Usually that is the firing waiting for an
        // answer. When nothing is — the card says "mañana a las 14:00" and somebody ticks it off
        // this morning — what is being dealt with is that moment, so it is spent and the next
        // one is the day after. Ticking it off again sends it on another day, which is the whole
        // of what somebody means by doing it twice. Only when nothing is waiting: after it rings,
        // the ring IS what is being answered, and taking tomorrow's with it would skip a day.
        val consumed = reminder.momentDealtWith(now, clock.zone, settings.defaultTime, settings.dayStart, settings.dayShape)
        // Asked of the reminder as this "hecho" leaves it — the anchor stamped too, not only the
        // moment spent. Without the anchor a calendar in "Vuelve" beside a date already gone
        // had no rest to come back from (restUntil reads lastDealtAt), so "el 26 a las 20:00,
        // y vuelve cada mes" was finished by the first "hecho" it ever got. And the last date
        // of a series dealt with ahead of time still finishes it rather than waiting for a
        // moment nobody is going to be told about.
        val dealt = reminder.copy(lastDealtAt = now, dealtThrough = consumed ?: reminder.dealtThrough)
        val status = statusAfterDismissal(dealt, now, clock.zone, settings.defaultTime, settings.dayShape)
        // And the next round's deadline, when the set has a window: its close on the day the
        // round after the rest falls on. Read off the row as this "hecho" leaves it, for the
        // same reason the status is. A timer gets nothing here — its clock starts with the
        // round's first moment — and a reminder that is finished has no round to bound.
        val nextExpiry = dealt.copy(status = status, firedRules = emptySet(), snoozedUntil = null, snoozedToPlace = null, snoozedToRules = false, expiresAt = null)
            .roundExpiry(now, clock.zone, settings.defaultTime, settings.dayStart, settings.dayShape)
        // One write: the snooze goes, a round dealt with is a round over (what had already
        // happened stops counting), and the moment every recurrence counts from is stamped —
        // "six hours after the last one" is six hours after this, not after whenever the alarm
        // happened to go off. Four writes could be cut in two by a process dying, and a round
        // closed with its anchor unmoved is a reminder that never comes back.
        // A "hecho" that spends no moment (an answer to a ring) keeps what was dealt with ahead:
        // written as null it wiped the rounds already skipped, and they came back.
        repository.dealtWith(id, now, status, consumed ?: reminder.dealtThrough, nextExpiry)
        // The word for what this was: "hecho", unless the person said "saltar". It used to be
        // guessed from the moment spent — which also caught a "hecho" given to a snoozed round
        // (a snooze is an answer, so nothing is awaiting one) and a round done ahead of its
        // ring: both were filed as skipped, and the statistics (0.149.0) would have counted the
        // most ordinary "pospuesto, y luego hecho" as a round let pass.
        val line = repository.record(id, if (skip) FiringKind.SKIPPED else FiringKind.DEALT, now)
        // The way back, from the one door that has no snackbar to give one: the shade, for a
        // minute (0.129.0; the alert screen gave it up in 0.162.0). Home and the routines list
        // answer for themselves.
        if (notice) AlertNotifications.doneNotice(context, reminder, row)
        // A routine's "hecho" is evidence for the routines that name it (0.217.0, B6). A skip is not a deed.
        if (reminder.isRoutine && !skip) passOn(id, now, now, settings)
        scheduler.rearmAll()
        line
    }

    /**
     * "Lo hice otro día": a routine's "hecho" — or a contact's "hablado" — dated to [at] instead
     * of to this second (0.134.0). False when it was refused, which is asked again here rather
     * than trusted from the sheet: the row may have been answered from the shade in between.
     *
     * **A door of its own, not [dismiss] with a date on it.** `dealtWith` stamps the row as
     * written at the moment it is given, and a row that claimed to have been written last
     * Saturday is owed every question since ([promptLookFrom] reads `updatedAt`) and gets the
     * first of them the second this lands. And it writes nine columns of which none is the last
     * ring — which is exactly the one a dated "hecho" may have to let go of: see
     * [Reminder.doneEarlier]. So this writes the whole row, under the same lock as every other
     * answer, and the word in the history is the ordinary "hecho", on the day it was done.
     */
    suspend fun doneEarlier(id: String, at: Instant): DatedDone = lock.withLock {
        val reminder = repository.get(id) ?: return@withLock DatedDone(written = false)
        val now = clock.instant()
        val refusal = reminder.doneEarlierRefusal(at, now, clock.zone, settings().dayStart)
        if (reminder.status != Status.ACTIVE || refusal != null) {
            Diag.note(TAG_DIAG, "r=${short(id)} hecho dated back refused: ${refusal ?: reminder.status}")
            return@withLock DatedDone(written = false)
        }
        Diag.note(TAG_DIAG, "r=${short(id)} dealt with, dated back to $at")
        DatedDone(written = true, line = writeDated(reminder, at, now))
    }

    /**
     * "Lo hice a su hora": a routine's "hecho" dated to its own deadline (0.157.0) — the same
     * dated write as [doneEarlier], on the moment the row itself names, worked out here under the
     * lock rather than trusted from a card that may have sat in the shade since. Refused, and the
     * card left where it is, when that is no longer an answer ([doneOnTimeAt]): a whole span late,
     * paused, or answered from somewhere else in between.
     *
     * The history line is the ordinary "hecho" with [ON_TIME_DETAIL] on it, which is how the
     * statistics know it was done as the deadline rang rather than before it. With [notice] it
     * leaves the minute's undo card, as every "hecho" from the shade does.
     */
    suspend fun doneOnTime(id: String, notice: Boolean = false, via: Door? = null): DatedDone = lock.withLock {
        val row = repository.rowOf(id) ?: run {
            // A card that outlived its row: it goes, as "Hecho" on it would take it down.
            AlertNotifications.cancel(context, id)
            return@withLock DatedDone(written = false)
        }
        val reminder = row.toDomain()
        val now = clock.instant()
        val at = reminder.doneOnTimeAt(now, clock.zone, settings().dayStart) ?: run {
            Diag.note(TAG_DIAG, "r=${short(id)} hecho on time refused: ${reminder.status}, due ${reminder.routineDeadline(clock.zone, settings().dayStart)}")
            return@withLock DatedDone(written = false)
        }
        Diag.note(TAG_DIAG, "r=${short(id)} dealt with on time, dated to its deadline $at${saidVia(via)}")
        val line = writeDated(reminder, at, now, ON_TIME_DETAIL)
        if (notice) AlertNotifications.doneNotice(context, reminder, row)
        DatedDone(written = true, line = line)
    }

    /** The one write behind both dated doors: the whole row ([Reminder.doneEarlier]) and its "hecho" line. */
    private suspend fun writeDated(reminder: Reminder, at: Instant, now: Instant, detail: String? = null): Long? {
        repeater.cancel(reminder.id)
        AlertNotifications.cancel(context, reminder.id)
        repository.save(reminder.doneEarlier(at, now))
        val line = repository.record(reminder.id, FiringKind.DEALT, at, detail = detail)
        if (reminder.isRoutine) passOn(reminder.id, at, now, settings())
        scheduler.rearmAll()
        return line
    }

    /** What a dated "hecho" came to: whether it was taken, and the history line it wrote. */
    data class DatedDone(val written: Boolean, val line: Long? = null)

    /**
     * The set's deadline ran out: the round is let go, without a sound.
     *
     * The one thing in the app that finishes a reminder with nobody tapping "hecho", and it is
     * the same write ([Reminder.lapsed] through `dealtWith`): the round closes, the anchor moves
     * to the deadline, the status is what dealing with it would have made it. A firing the
     * phone slept through goes first — the catch-up decides about the moment it was for, and
     * every fire re-arms, so this alarm comes round again straight after. And anything the
     * person did stands in front of it ([Reminder.deadlineOutranked]): a ring waiting for an
     * answer or a snooze means the deadline is dropped, never applied.
     */
    suspend fun expire(id: String) = lock.withLock {
        val reminder = repository.get(id) ?: return@withLock Diag.note(TAG_DIAG, "r=${short(id)} gone")
        if (reminder.status != Status.ACTIVE) return@withLock Diag.note(TAG_DIAG, "r=${short(id)} lapse dropped: not active (${reminder.status})")
        val now = clock.instant()
        if (!reminder.expiryDue(now)) {
            Diag.note(TAG_DIAG, "r=${short(id)} lapse dropped: nothing due (expires=${reminder.expiresAt})")
            scheduler.rearmAll()
            return@withLock
        }
        if (missedFire(reminder, now) != null) {
            Diag.note(TAG_DIAG, "r=${short(id)} lapse held: a firing is still owed for ${reminder.armedFor}")
            // Re-armed on the way out like every other exit here. It used to be the one that was
            // not, and for a good reason at the time: the pass armed a deadline already behind
            // the clock, which arrived at once and stood down here, over and over. The pass does
            // not arm a held one any more ([Reminder.lapseAt]), so this leaves nothing behind to
            // ring — and the catch-up that resolves the owed firing re-arms the deadline with it.
            scheduler.rearmAll()
            return@withLock
        }
        lapse(reminder, now, settings())
        scheduler.rearmAll()
    }

    /** Under the lock: the round let go, or the deadline dropped for something the person did. */
    private suspend fun lapse(reminder: Reminder, now: Instant, settings: AppSettings) {
        val id = reminder.id
        val at = reminder.expiresAt ?: return
        if (reminder.deadlineOutranked(now)) {
            Diag.note(TAG_DIAG, "r=${short(id)} deadline dropped: answered or put off already")
            repository.setExpiresAt(id, null)
            return
        }
        val row = reminder.lapsed(at, clock.zone, settings.defaultTime, settings.dayStart, settings.dayShape)
        Log.i(TAG, "$id ran out of time; letting the round go (${row.status})")
        Diag.note(TAG_DIAG, "r=${short(id)} LAPSED at $at -> ${row.status}${row.expiresAt?.let { " next $it" } ?: ""}")
        withContext(NonCancellable) {
            repository.dealtWith(id, at, row.status, row.dealtThrough, row.expiresAt)
            // A moment armed past the deadline is not a firing owed: the re-arm pass holds
            // those exactly as they are, and this round has nothing left to be owed.
            repository.setArmedFor(id, null, null)
            repository.record(id, FiringKind.LAPSED, at)
        }
    }

    /**
     * The safety net's word: one quiet notification about a firing nobody ever answered.
     *
     * Everything is asked again here rather than trusted from when the alarm was armed, because
     * the net waits a long time by design — a day, on something that is not coming back — and
     * every answer there is happens inside that wait: dealt with, paused, put off, or rung
     * again, which starts a fresh net rather than this one. `nudgeAt` is the single place all
     * of that is decided, so the scheduler and this agree by construction.
     *
     * The row is written before the notification goes out, which is the same order every other
     * door here uses: a word said twice about one firing is the nagging this exists not to be,
     * and a word that failed to post is quieter than the app intended rather than louder.
     */
    suspend fun nudge(id: String) = lock.withLock {
        val reminder = repository.get(id) ?: return@withLock Diag.note(TAG_DIAG, "r=${short(id)} gone")
        val now = clock.instant()
        val settings = settings()
        val due = reminder.netDue(now, clock.zone, settings.defaultTime, settings.safetyNet, settings.dayStart, settings.dayShape)
        if (due == null || due.at > now.plusSeconds(EARLY_GRACE_SECONDS)) {
            Log.i(TAG, "$id: the safety net has nothing to say (due=${due?.at})")
            Diag.note(TAG_DIAG, "r=${short(id)} net dropped (due=${due?.at} now=$now)")
            scheduler.rearmAll()
            return@withLock
        }
        // Held back a moment ago and not due another look yet: an alarm armed before the hold.
        val heldUntil = netHolds?.until(id)
        if (heldUntil != null && heldUntil > now.plusSeconds(EARLY_GRACE_SECONDS)) {
            Diag.note(TAG_DIAG, "r=${short(id)} net still held until $heldUntil")
            scheduler.rearmAll()
            return@withLock
        }
        // **Not while a card about it is showing in the shade** (owner, 2026-11-18). The ring's own
        // card still there, a routine's question, an earlier word: any of them is this reminder
        // in front of somebody already, and an ICYMI beside it says the same thing twice. Showing
        // means in the drawer now — a card swiped away, or lost to a reboot, is not showing — so
        // the word is HELD, not spent: it looks again in [NET_RECHECK] and goes out at the first
        // look that finds the shade clear of it. When the system will not say what is showing,
        // the word goes out as it always did.
        if (AlertNotifications.cardOpen(AlertNotifications.openCards(context), id)) {
            val again = now.plus(NET_RECHECK)
            Log.i(TAG, "$id: the safety net holds its word while a card about it is showing")
            Diag.note(TAG_DIAG, "r=${short(id)} net held back (${due.word}): a card about it is showing; again at $again")
            netHolds?.hold(id, again)
            scheduler.rearmAll()
            return@withLock
        }
        netHolds?.clear(id)
        Log.i(TAG, "safety net for $id, about the moment at ${due.about} (${due.word})")
        Diag.note(TAG_DIAG, "r=${short(id)} NET said (${due.word}), about the moment at ${due.about}")
        repository.setNudgedAt(id, now)
        repository.record(id, FiringKind.NET, now, detail = due.word.name)
        // **A contact's word is its own card**, as mute as the telling it is about: the same
        // question under "ICYMI:", the same two answers, and no sound at any hour (`Contacts.kt`).
        if (reminder.isContact) {
            AlertNotifications.contact(context, reminder, Duration.between(reminder.routineAnchor(), due.about), nudge = true)
            scheduler.rearmAll()
            return@withLock
        }
        AlertNotifications.post(
            context = context,
            reminder = reminder,
            // Nothing it was asked to do when it rings applies here: this is not the ring.
            plan = FiringPlan(fullScreen = false, notification = true, sound = false, vibrate = false),
            late = null,
            fullScreen = false,
            // Which way it got away is the whole of what the word has to say, and the moment it
            // is about is what the clock on it counts up from.
            nudge = due.word,
            nudgeAbout = due.about,
            defaultTime = settings.defaultTime,
            dayStart = settings.dayStart,
            snoozes = settings.notificationOffers,
            customMinutes = settings.snoozeCustomMinutes,
        )
        // **And it says it out loud, quietly.** The card goes on the mutest channel there is
        // and the app makes the noise itself, because a channel's tone plays at whatever the
        // slider says and there is no such thing as half a notification. The ordinary,
        // non-insistent tone — this is not the insistent kind of thing — at half an alarm, and
        // only while somebody is up to hear it. See [netSpeaksAloud].
        if (netSpeaksAloud(now, clock.zone, settings.dayShape)) {
            Sounds.uri(context, settings.soundFor(insistent = false))?.let { tone ->
                AlertAudio.playOnce(context, tone, NET_GAIN, settings.alertToHeadphones)
            }
        }
        scheduler.rearmAll()
    }

    /**
     * A routine asks whether it has been done: "¿has movido el coche?" — a question in the
     * shade with "sí, ahora" and "todavía no", never a ring (see Prompt.kt).
     *
     * Reached from the asking alarm (a clock rule's moment, [viaPlace] false) and from a doorway
     * or a state the watch or the fences met ([viaPlace] true; the word rides into the diag line
     * so a dropped question says which door put it). Dropped, and nothing written, when the
     * question is not worth putting: the rule is gone or does not ask, the deadline has rung
     * and is asking louder, the routine is put off, or the moment is before the next question
     * is due ([Reminder.promptLookFrom]: the quiet after a "hecho", the echo of the last
     * question through either door, the start, the last edit). Dropped **and stamped** when the
     * rule's own fences do not hold now — asked in full, because the asking alarm is inexact
     * and may land after the window — because a question owed from the past is handed back by
     * the next look until something moves it on. Put, it writes [Reminder.askedAt] and the
     * history line.
     */
    suspend fun ask(id: String, ruleIndex: Int?, viaPlace: Boolean) = lock.withLock {
        val reminder = repository.get(id) ?: return@withLock Diag.note(TAG_DIAG, "r=${short(id)} gone")
        val now = clock.instant()
        val settings = settings()
        val rule = ruleIndex?.let { reminder.rules.getOrNull(it) }
        val door = if (viaPlace) "place" else "clock"
        var retry: Instant? = null
        fun dropped(why: String) {
            Log.i(TAG, "$id: question dropped: $why")
            Diag.note(TAG_DIAG, "r=${short(id)} question dropped: $why (rule $ruleIndex, $door)")
        }
        val plan = if (ruleIndex == null) reminder.planOwed(now) else null
        when {
            // The promised moment (D2): one question, worded as the promise, and the plan spent.
            plan != null && now.plusSeconds(EARLY_GRACE_SECONDS) >= plan -> when (pullLocked(reminder, now, settings)) {
                Pulled.COUNTED -> dropped("done already, by its evidence")
                else -> {
                    Diag.note(TAG_DIAG, "r=${short(id)} ASKED at the plan")
                    repository.setAskedAt(id, now)
                    repository.record(id, FiringKind.ASKED, now, detail = PLAN_DETAIL)
                    AlertNotifications.ask(
                        context = context,
                        reminder = reminder,
                        elapsed = Duration.between(reminder.routineAnchor(), now),
                        dueIn = reminder.routineDeadline(clock.zone, settings.dayStart)?.let { Duration.between(now, it) },
                        awake = settings.dayShape.awakeAt(now, clock.zone),
                        planned = true,
                    )
                }
            }
            !reminder.isRoutine || rule == null || !rule.asks -> dropped("nothing asks here")
            !reminder.promptsAllowed(now) -> dropped("not now: ringing, or put off")
            // The quiet, the echo of the last question (whichever door put it), the start, the
            // last edit: one line, because promptLookFrom is one answer (see Prompt.kt).
            now.plusSeconds(EARLY_GRACE_SECONDS) < reminder.promptLookFrom(now, clock.zone, settings.dayStart) ->
                dropped("not before ${reminder.promptLookFrom(now, clock.zone, settings.dayStart)}")
            else -> {
                val failed = firstFailing(rule.conditions, askAll = true, now, moment = now)
                if (failed != null) {
                    dropped("the rule wants ${failed.said(placeWatch.read())}")
                    // Tried, and stamped as tried: the next question is looked for past this
                    // moment (promptLookFrom), so it is the rule's *next* one. Without the
                    // stamp a question owed from the past would be handed back by the next
                    // re-arm, delivered at once, dropped at the same fence, and re-armed — an
                    // alarm in a tight loop. Not recorded as ASKED: nothing was.
                    repository.setAskedAt(id, now)
                    // A fence nobody could judge in advance ("y sólo si estoy en casa"), inside
                    // a window still open: a question is cheap to put again, and losing it for
                    // the day because the phone was at work at nine is the loss nobody sees.
                    // Every quarter of an hour until the window closes; a rule with no window
                    // has no end to try until, and gets tomorrow's question as before.
                    if (!failed.knownInAdvance) {
                        retry = rule.windows().closesFrom(now, clock.zone)?.let { close -> now.plus(ASK_RETRY).takeIf { it < close } }
                    }
                } else when (pullLocked(reminder, now, settings)) {
                    // Done already, by what the phone can tell afterwards (A3): no question.
                    Pulled.COUNTED -> dropped("done already, by its evidence")
                    // Its evidence asked «¿lo cuento?» instead, which is the better question. Stamped
                    // as asked, so the next one is the rule's next moment.
                    Pulled.ASKED -> {
                        dropped("its evidence asked instead")
                        repository.setAskedAt(id, now)
                    }
                    Pulled.NOTHING -> {
                    Log.i(TAG, "asking $id whether it has been done (rule $ruleIndex)")
                    Diag.note(TAG_DIAG, "r=${short(id)} ASKED (rule $ruleIndex)")
                    scheduler.clearAskRetry(id)
                    repository.setAskedAt(id, now)
                    repository.record(id, FiringKind.ASKED, now, ruleIndex)
                    AlertNotifications.ask(
                        context = context,
                        reminder = reminder,
                        elapsed = Duration.between(reminder.routineAnchor(), now),
                        dueIn = reminder.routineDeadline(clock.zone, settings.dayStart)?.let { Duration.between(now, it) },
                        awake = settings.dayShape.awakeAt(now, clock.zone),
                    )
                    }
                }
            }
        }
        scheduler.rearmAll()
        retry?.let { at ->
            Diag.note(TAG_DIAG, "r=${short(id)} question retried at $at (rule $ruleIndex)")
            scheduler.armAskRetry(id, ruleIndex!!, at)
        }
    }

    /**
     * A place that counts as having done it: leaving the garage *is* the car moving
     * ([TriggerRule.resets]). The same write "hecho" makes on a routine — the count starts
     * again from now — with a mute word in the shade that says so and offers to take it back,
     * because a thing the app did on its own has to be visible and reversible. Dropped inside
     * the quiet after a "hecho" (a second leaving twenty minutes after the first says nothing
     * new), a moment after another reset, and when the rule's own fences do not hold now.
     * What is not the place's own — the quiet, the round, asking first — is [vouchLocked]'s,
     * which every other kind of evidence goes through too (0.217.0).
     */
    suspend fun resetBy(id: String, ruleIndex: Int): Long? = lock.withLock {
        val reminder = repository.get(id) ?: return@withLock Diag.note(TAG_DIAG, "r=${short(id)} gone").let { null }
        val now = clock.instant()
        val settings = settings()
        val rule = reminder.rules.getOrNull(ruleIndex)
        val place = rule?.trigger as? Trigger.Location
        fun dropped(why: String): Long? {
            Log.i(TAG, "$id: reset dropped: $why")
            Diag.note(TAG_DIAG, "r=${short(id)} reset dropped: $why (rule $ruleIndex)")
            return null
        }
        val line = when {
            !reminder.isRoutine || rule == null || place == null || !rule.resetsRoutine -> dropped("this place does not count as done")
            // A speed nothing can vouch for stops a reset, where it would let a question
            // through: this is the app acting on its own, and a count restarted for nothing
            // says nothing for three weeks. See [Condition.Moving].
            rule.conditions.speedUnvouched(now, placeWatch.read().lastFix) -> dropped("nothing could vouch for the speed")
            else -> {
                val failed = firstFailing(rule.conditions, askAll = true, now, moment = now)
                if (failed != null) {
                    dropped("the rule wants ${failed.said(placeWatch.read())}")
                } else {
                    val seen = Seen(Voucher.Place(ruleIndex), place.doorDetail(), rule.confirm, AlertNotifications.placeWords(context, place))
                    vouchLocked(reminder, seen, at = now, now = now, settings = settings).line
                }
            }
        }
        scheduler.rearmAll()
        line
    }

    /**
     * A piece of evidence that is not a place saw the deed ([Evidence], 0.217.0): seen at [at],
     * which may be in the past — a source read after the fact dates the "hecho" to when it
     * happened, as "lo hice otro día" does.
     */
    suspend fun vouchBy(id: String, evidenceId: String, at: Instant): Long? = lock.withLock {
        val reminder = repository.get(id) ?: return@withLock null
        val evidence = reminder.evidence.firstOrNull { it.id == evidenceId } ?: run {
            Diag.note(TAG_DIAG, "r=${short(id)} vouch dropped: no evidence $evidenceId")
            return@withLock null
        }
        val now = clock.instant()
        val seen = Seen(Voucher.Source(evidence.id), evidence.detail(), evidence.confirm, AlertNotifications.evidenceWords(context, evidence))
        val line = vouchLocked(reminder, seen, at = minOf(at, now), now = now, settings = settings()).line
        scheduler.rearmAll()
        line
    }

    /** What [vouchLocked] did: the reset's history line, or whether it asked first instead. */
    private data class Vouched(val line: Long? = null, val asked: Boolean = false)

    /** What a voucher saw: which one, its history word, whether it asks first, and the shade's words for it. */
    private data class Seen(val voucher: Voucher, val detail: String, val confirm: Boolean, val said: String)

    /**
     * Under the lock: a routine counted as done by [seen] at [at], or asked about first, or — in a
     * round that only counts together — only written down. The gates every voucher shares:
     * active, not inside the quiet after a "hecho", not already done since, not an echo of the
     * same voucher a moment ago. Returns the history line of a reset it wrote.
     */
    private suspend fun vouchLocked(reminder: Reminder, seen: Seen, at: Instant, now: Instant, settings: AppSettings): Vouched {
        val id = reminder.id
        val tag = when (val voucher = seen.voucher) {
            is Voucher.Place -> "rule ${voucher.ruleIndex}"
            is Voucher.Source -> "evidence ${voucher.evidenceId}"
        }
        fun dropped(why: String): Vouched {
            Log.i(TAG, "$id: reset dropped: $why")
            Diag.note(TAG_DIAG, "r=${short(id)} reset dropped: $why ($tag)")
            return Vouched()
        }
        if (!reminder.isRoutine) return dropped("not a routine")
        if (reminder.status != Status.ACTIVE) return dropped("paused")
        if (reminder.promptQuietUntil(clock.zone, settings.dayStart)?.let { at < it } == true) return dropped("just done")
        if (reminder.lastDealtAt?.let { it >= at } == true) return dropped("done since")
        if (reminder.lastDealtAt?.let { Duration.between(it, at) < PLACE_ECHO } == true) return dropped("reset a moment ago")
        if (datedTooLate(reminder, at, now, settings)) return dropped("seen too long ago: it would be owed again at once")
        val ruleIndex = (seen.voucher as? Voucher.Place)?.ruleIndex
        // A round that only counts together (0.216.0, `AllPlaces.kt`): the history is what the
        // round is read from, so it is only read when there is one.
        val history = if (reminder.allPlacesWindow != null || seen.confirm) repository.history(id) else emptyList()
        if (history.any { it.kind == FiringKind.VISITED && it.ruleIndex == ruleIndex && it.detail == seen.detail && Duration.between(it.at, at) in Duration.ZERO..PLACE_ECHO }) {
            // The fence and the watch both report the same crossing, minutes apart.
            return dropped("visited a moment ago")
        }
        if (!reminder.completesRound(seen.voucher, history, at)) {
            // One piece of the round, and not the last: written down, and nothing else. The
            // routine is not done, so nothing in the shade says it is.
            val visited = reminder.vouchersVisited(history, at) + seen.voucher
            Log.i(TAG, "$id: visited, ${visited.size} of ${reminder.vouchers.size} ($tag)")
            Diag.note(TAG_DIAG, "r=${short(id)} VISITED ${visited.size}/${reminder.vouchers.size} ($tag)")
            repository.record(id, FiringKind.VISITED, at, ruleIndex, detail = seen.detail)
            return Vouched()
        }
        // The round's pieces by name, when it took more than one to count.
        val round = reminder.vouchers.takeIf { reminder.allPlacesWindow != null }?.mapNotNull { voucherName(reminder, it) }
        if (seen.confirm) {
            // Asked once about what was seen: evidence read after the fact is read again every
            // hour, and would put the same card up every hour. A "no" counts as asked.
            // Within the echo too: the fence and the watch report one crossing minutes apart, and
            // nothing was written by the first to stop the second (0.224.0, the review).
            if (history.any { (it.kind == FiringKind.ASKED || it.kind == FiringKind.DECLINED) && it.detail == seen.detail && it.at >= at.minus(PLACE_ECHO) }) {
                return dropped("already asked about it")
            }
            // Asks first (A2): nothing is written until somebody says yes, and then it is dated to
            // the moment it was seen ([confirmVouch]). The asking itself is a line, for the above.
            Diag.note(TAG_DIAG, "r=${short(id)} VOUCH asked ($tag)")
            repository.record(id, FiringKind.ASKED, now, ruleIndex, detail = seen.detail)
            AlertNotifications.confirmEvidence(
                context = context,
                reminder = reminder,
                said = if (round.isNullOrEmpty()) seen.said else context.getString(R.string.notif_reset_all, round.joinToString(", ")),
                detail = seen.detail,
                ruleIndex = ruleIndex,
                at = at,
                awake = settings.dayShape.awakeAt(now, clock.zone),
            )
            return Vouched(asked = true)
        }
        Log.i(TAG, "$id counted as done ($tag)")
        Diag.note(TAG_DIAG, "r=${short(id)} RESET ($tag)${if (at < now) " dated $at" else ""}")
        val previous = reminder.lastDealtAt
        val line = writeReset(reminder, at, now, ruleIndex, seen.detail)
        val said = if (round.isNullOrEmpty()) seen.said else context.getString(R.string.notif_reset_all, round.joinToString(", "))
        AlertNotifications.resetNotice(context, reminder, said, previous, line)
        if (seen.voucher.passesOn(reminder)) passOn(id, at, now, settings)
        return Vouched(line = line)
    }

    /**
     * Whether a "hecho" dated to [at] would leave the routine owed the moment it is written — the
     * fence "lo hice otro día" has ([doneEarlierRefusal]'s ALREADY_DUE), asked of evidence seen
     * long ago: a call from two weeks back on a weekly routine three weeks late (0.224.0, the
     * review). Not a contact, whose plazo is a turn.
     */
    private fun datedTooLate(reminder: Reminder, at: Instant, now: Instant, settings: AppSettings): Boolean {
        if (at >= now || reminder.isContact) return false
        val deadline = reminder.doneEarlier(at, now).routineDeadline(clock.zone, settings.dayStart) ?: return false
        return deadline <= now
    }

    /** The write a reset is: "hecho" at [at] (now, or dated back) and its RESET line. */
    private suspend fun writeReset(reminder: Reminder, at: Instant, now: Instant, ruleIndex: Int?, detail: String): Long? {
        repeater.cancel(reminder.id)
        AlertNotifications.cancel(context, reminder.id)
        // What dismiss writes for a routine: a routine is never finished by doing it, spends
        // nothing ahead, and has no round to bound. Dated back, the whole row, as "lo hice otro
        // día" writes it ([Reminder.doneEarlier]).
        if (at < now) repository.save(reminder.doneEarlier(at, now))
        else repository.dealtWith(reminder.id, now, Status.ACTIVE, reminder.dealtThrough, null)
        return repository.record(reminder.id, FiringKind.RESET, at, ruleIndex, detail = detail)
    }

    /** A voucher's name in a round's word: the place's, or the evidence's own words. */
    private fun voucherName(reminder: Reminder, voucher: Voucher): String? = when (voucher) {
        is Voucher.Place -> (reminder.rules.getOrNull(voucher.ruleIndex)?.trigger as? Trigger.Location)?.label
        is Voucher.Source -> reminder.evidence.firstOrNull { it.id == voucher.evidenceId }?.label
    }

    /**
     * A routine done is evidence for the routines that name it ([Evidence.OtherRoutine], B6) —
     * **one hop**: what another routine counted is not passed on again.
     */
    private fun Voucher.passesOn(reminder: Reminder): Boolean =
        this !is Voucher.Source || reminder.evidence.firstOrNull { it.id == evidenceId } !is Evidence.OtherRoutine

    /** Under the lock: [doneId]'s "hecho" at [at], handed to every routine whose evidence names it. */
    private suspend fun passOn(doneId: String, at: Instant, now: Instant, settings: AppSettings) {
        val dependents = repository.allNow().vouchedBy(doneId)
        for ((dependent, evidence) in dependents) {
            Diag.note(TAG_DIAG, "r=${short(dependent.id)} vouched by r=${short(doneId)}")
            val seen = Seen(Voucher.Source(evidence.id), evidence.detail(), evidence.confirm, AlertNotifications.evidenceWords(context, evidence))
            vouchLocked(dependent, seen, at, now, settings)
        }
    }

    /** The detail on the ASKED line of a plan's question, which tells it from a rule's. */
    private val PLAN_DETAIL = "plan"

    /** What reading the after-the-fact evidence came to: nothing, a card asking, or the routine counted. */
    private enum class Pulled { NOTHING, ASKED, COUNTED }

    /**
     * Under the lock: [reminder]'s evidence that the phone only knows afterwards (an app's time on
     * screen, the call log), read since its count began and handed to [vouchLocked] dated to when
     * it happened (A3, 0.219.0). Asked before a question is put and before a deadline rings, so
     * the app does not ask about, or ring for, a thing already done.
     */
    private suspend fun pullLocked(reminder: Reminder, now: Instant, settings: AppSettings): Pulled {
        val pulled = reminder.pulledEvidence
        if (pulled.isEmpty() || reminder.status != Status.ACTIVE) return Pulled.NOTHING
        // Read from where an answer could still count (0.224.0, the review): past the quiet that
        // follows a "hecho" — or the same session or call, refused as "just done", came back
        // every hour and hid every later one — and, for each piece, past the last time it asked
        // about something, so a «no» or an unanswered card does not freeze it on that moment.
        val anchor = listOfNotNull(reminder.pullFrom(), reminder.promptQuietUntil(clock.zone, settings.dayStart)).max()
        val history = repository.history(reminder.id)
        var result = Pulled.NOTHING
        for (evidence in pulled) {
            val detail = evidence.detail()
            val asked = history.filter { (it.kind == FiringKind.ASKED || it.kind == FiringKind.DECLINED) && it.detail == detail }.maxOfOrNull { it.at }
            val from = listOfNotNull(anchor, asked).max()
            if (from >= now) continue
            val at = records.reachedAt(evidence, from, now)?.coerceAtMost(now) ?: continue
            val seen = Seen(Voucher.Source(evidence.id), detail, evidence.confirm, AlertNotifications.evidenceWords(context, evidence))
            val vouched = vouchLocked(reminder, seen, at, now, settings)
            if (vouched.line != null) return Pulled.COUNTED
            if (vouched.asked) result = Pulled.ASKED
        }
        return result
    }

    /** The hourly round ([dev.rwilco.evidence.EvidenceWorker]): every routine with evidence read after the fact. */
    suspend fun lookForEvidence() = lock.withLock {
        val routines = repository.allNow().filter { it.isRoutine && it.pulledEvidence.isNotEmpty() }
        if (routines.isEmpty()) return@withLock
        val now = clock.instant()
        val settings = settings()
        var counted = false
        for (routine in routines) {
            // Read fresh: a routine counted by another's evidence a moment ago (passOn) is not
            // the row this list was read with.
            val row = repository.get(routine.id) ?: continue
            if (pullLocked(row, now, settings) == Pulled.COUNTED) counted = true
        }
        if (counted) scheduler.rearmAll()
    }

    /**
     * «Sí, cuéntalo» on a card that asked first: the reset, dated to the moment it was seen.
     * Refused when the routine was done since — by hand, or by something else that vouched.
     */
    suspend fun confirmVouch(id: String, detail: String, ruleIndex: Int?, at: Instant): Long? = lock.withLock {
        AlertNotifications.cancelEvidence(context, id)
        val reminder = repository.get(id) ?: return@withLock null
        val now = clock.instant()
        val settings = settings()
        when {
            !reminder.isRoutine || reminder.status != Status.ACTIVE -> {
                Diag.note(TAG_DIAG, "r=${short(id)} vouch yes dropped: ${reminder.status}")
                null
            }
            reminder.lastDealtAt?.let { it >= at } == true -> {
                Diag.note(TAG_DIAG, "r=${short(id)} vouch yes dropped: done since")
                null
            }
            datedTooLate(reminder, minOf(at, now), now, settings) -> {
                Diag.note(TAG_DIAG, "r=${short(id)} vouch yes dropped: it would be owed again at once")
                null
            }
            else -> {
                Diag.note(TAG_DIAG, "r=${short(id)} RESET confirmed${if (at < now) " dated $at" else ""}")
                val line = writeReset(reminder, minOf(at, now), now, ruleIndex, detail)
                // One hop, decided by what the line says it was: the evidence may be gone from the
                // routine by the time somebody says «sí».
                if (evidenceWordOf(detail)?.kind != Evidence.KIND_ROUTINE) passOn(id, minOf(at, now), now, settings)
                scheduler.rearmAll()
                line
            }
        }
    }

    /** «No» on a card that asked first: nothing changes, and the answer is written down (E3 reads it). */
    suspend fun declineVouch(id: String, detail: String, ruleIndex: Int?) = lock.withLock {
        AlertNotifications.cancelEvidence(context, id)
        if (repository.get(id) == null) return@withLock
        Diag.note(TAG_DIAG, "r=${short(id)} vouch declined")
        repository.record(id, FiringKind.DECLINED, clock.instant(), ruleIndex, detail = detail)
    }

    /**
     * "Deshacer" on a reset by a place: the count goes back to [previous], the moment it ran from.
     *
     * Not past anything that came after it: a "hecho" given by hand after the reset and before the
     * card was tapped is the person's own word, and an undo that rolled the count back past it
     * would be undoing the wrong thing. **Asked of the history, from the reset's own [line]**
     * (0.156.0): the old guard compared [previous] with the count as it stands, and [previous] is
     * always the older of the two, so it never refused anything — the routine went back to before
     * the hecho by hand while the history still counted it. A card posted by an older build
     * carries no line and keeps the old question. And written down — the history said the routine
     * was counted as done at the garage, and stopped there; a reset undone left a line that was
     * no longer true.
     */
    suspend fun undoReset(id: String, previous: Instant?, line: Long? = null) = lock.withLock {
        AlertNotifications.cancelReset(context, id)
        val reminder = repository.get(id) ?: return@withLock
        if (!reminder.isRoutine) return@withLock
        val standing = reminder.lastDealtAt
        val overtaken = if (line != null) repository.doneSince(id, line) else standing != null && previous != null && previous > standing
        if (overtaken) {
            Diag.note(TAG_DIAG, "r=${short(id)} reset undo refused: done again since")
            return@withLock
        }
        val now = clock.instant()
        Diag.note(TAG_DIAG, "r=${short(id)} reset undone: back to $previous")
        repository.setLastDealtAt(id, previous)
        repository.record(id, FiringKind.UNRESET, now)
        scheduler.rearmAll()
    }

    /**
     * "Deshacer" on a "hecho" given from the alert screen or from the shade: the row goes back
     * exactly as it stood a moment before, which is the only undo a nine-column write has.
     *
     * **Never from under a delete.** A card outlives the row it was posted for, and what the
     * button says is "take that back", not "bring it back".
     *
     * Nothing is written to the history, for the same reason Home's own undo writes nothing: the
     * row is as it was, and a line saying so would be a line about the app rather than about the
     * reminder. (Not [FiringKind.UNRESET] in particular — that word belongs to a place's own
     * "hecho", and the statistics (`rounds`) read it as cancelling the reset before it.)
     */
    suspend fun undoDismiss(id: String, row: ReminderEntity) = lock.withLock {
        AlertNotifications.cancelReset(context, id)
        if (repository.get(id) == null) {
            Diag.note(TAG_DIAG, "r=${short(id)} undo of a hecho refused: the reminder is gone")
            return@withLock
        }
        Diag.note(TAG_DIAG, "r=${short(id)} hecho undone")
        repository.restoreRow(row)
        // And the line that "hecho" wrote goes with it (0.139.0). The row is put back exactly as
        // it stood, so the history had to be too: a routine answered and unanswered twice read as
        // "hecha 3 veces" having been done once, because the summary counts DEALT lines. Bounded
        // by the moment the restored row was last dealt with, so it can only reach this one.
        repository.forgetNewest(id, listOf(FiringKind.DEALT, FiringKind.SKIPPED), row.lastDealtAt?.let(Instant::ofEpochMilli))
        scheduler.rearmAll()
    }


    /**
     * "Posponer": it rings again then, and not at its own moment until it has.
     *
     * **The row is written before the notification comes down.** The other way round, anything
     * that went wrong in between — a settings read that would not answer was the one that could
     * — left the alert gone from the shade and the snooze never written: the reminder went back
     * to counting down to its own next moment, a fortnight off, as if nobody had answered it at
     * all. An alert still in the shade is an answer somebody can give again; a silent reminder
     * that ignored the answer is not.
     */
    suspend fun snooze(id: String, offer: SnoozeOffer): Long? = snoozeBy(id, offer.key)

    /**
     * The same, by the key an offer travels as — which is all a notification's button has
     * ([snoozeOfferOf]): one of the app's names, or one of the person's own, which says what it is
     * and so still works after the snooze it named was deleted in Settings.
     *
     * **A button that was pressed always puts the reminder off.** A key nothing can read — a card
     * posted by a newer build — or a part of today that ran out while the screen was up ("esta
     * tarde", held at one minute past) gets the ten minutes an unknown name always got: the
     * alternative is an alert that was answered and rings on as if it had not been.
     */
    suspend fun snoozeBy(id: String, key: String?): Long? = lock.withLock {
        val now = clock.instant()
        val terms = settings().snoozeTerms
        val offer = key?.let(::snoozeOfferOf)
        val until = offer?.until(now, clock.zone, terms)
        if (offer != null && until != null) putOff(id, until, said = offer.key, counted = offer.key)
        else putOff(id, Snooze.TEN_MINUTES.until(now, clock.zone, terms), said = "$key, which is no answer now: ten minutes")
    }

    /**
     * «¿Cuándo lo haces?» (D2, 0.222.0): a moment before the deadline is kept as the plan — the
     * questions keep quiet until it and one is put at it ([planOwed]) — and a moment past it is a
     * put-off, which is what "after the deadline" means.
     */
    suspend fun plan(id: String, at: Instant): Planned = lock.withLock {
        val reminder = repository.get(id) ?: return@withLock Planned.REFUSED
        val now = clock.instant()
        if (at <= now || reminder.status != Status.ACTIVE) return@withLock Planned.REFUSED
        if (!reminder.isPlan(at, now, clock.zone, settings().dayStart)) {
            Diag.note(TAG_DIAG, "r=${short(id)} plan past the deadline: put off instead")
            putOff(id, at, said = "a plan past the deadline")
            return@withLock Planned.PUT_OFF
        }
        Diag.note(TAG_DIAG, "r=${short(id)} PLANNED for $at")
        AlertNotifications.cancelAsk(context, id)
        repository.setPlannedAt(id, at)
        repository.record(id, FiringKind.PLANNED, now, detail = at.toEpochMilli().toString())
        scheduler.rearmAll()
        Planned.PLANNED
    }

    /** What «¿Cuándo lo haces?» came to: kept, filed as a put-off, or refused (a moment gone, a pause). */
    enum class Planned { PLANNED, PUT_OFF, REFUSED }

    /**
     * "Posponer · a una fecha concreta": the same put-off, at a moment somebody picked off a
     * calendar rather than one of the offers' own lengths. A moment already behind us is
     * refused rather than written: a snooze into the past rings the instant it is armed.
     */
    suspend fun snoozeUntil(id: String, until: Instant): Long? = lock.withLock {
        if (until <= clock.instant()) {
            Diag.note(TAG_DIAG, "r=${short(id)} snooze to $until dropped: already behind us")
            return@withLock null
        }
        putOff(id, until, said = "a date")
    }

    /**
     * "Posponer 1 semana" on a contact's card: until the start of the day a week after the telling
     * ([contactPutOffUntil]), so it is back for that same weekday's window — and, being an answer,
     * with no word from the net in the meantime.
     */
    suspend fun putOffContact(id: String) = lock.withLock {
        val reminder = repository.get(id)
        if (reminder == null) {
            repeater.cancel(id)
            AlertNotifications.cancel(context, id)
            return@withLock
        }
        putOff(id, reminder.contactPutOffUntil(clock.instant(), clock.zone), said = "a week")
        Unit
    }

    /** Whether a contact of the same kind as [contact] has already rung on the day of [at]. */
    private suspend fun anotherContactToldThatDay(contact: Reminder, at: Instant): Boolean {
        val day = at.atZone(clock.zone).toLocalDate()
        return repository.openNow().any { other ->
            other.id != contact.id && other.contactKind == contact.contactKind &&
                other.lastFiredAt?.atZone(clock.zone)?.toLocalDate() == day
        }
    }

    /**
     * The write all of them make; the lock is the caller's. [said] is for the diagnostics line and
     * is a sentence; [counted] is the offer's key or null, and is the only thing the settings see.
     * Two parameters and not one, because the two were one and the key was reached by parsing an
     * English sentence: reword the sentence and a use lands on a snooze nobody pressed. Returns
     * the history line it wrote, for an undo.
     */
    private suspend fun putOff(id: String, until: Instant, said: String, counted: String? = null): Long? {
        // A notification outlives the row it was posted for (see [dismiss]), and "Posponer" on
        // one of those has nothing to write — but it still has a card to take down.
        if (repository.get(id) == null) {
            repeater.cancel(id)
            AlertNotifications.cancel(context, id)
            return null
        }
        val now = clock.instant()
        repository.snooze(id, until)
        Diag.note(TAG_DIAG, "r=${short(id)} snoozed ($said) until $until")
        val line = repository.record(id, FiringKind.SNOOZED, now, detail = until.toString())
        repeater.cancel(id)
        AlertNotifications.cancel(context, id)
        scheduler.rearmAll()
        // Which answer it was, counted (0.137.0): what orders the offers kept behind "a otro
        // momento", so the one somebody gives once a month is at the top of the list it is looked
        // for in. Last, and never in the way: a settings write that fails costs a ranking, not
        // the snooze — and `settingsKey` does not read it, so nothing is re-armed for it.
        //
        // **Only when there is something to count** (0.139.0), and bounded like the read above it:
        // "a una fecha", "1 semana" and the ten minutes an unreadable key falls back to have no
        // offer to credit, and the write is not free — it re-encodes and commits the whole blob,
        // holding the one lock every other firing path needs, inside a broadcast the system gives
        // about ten seconds. A cancellation is the caller's to hear, so it is not swallowed.
        if (counted != null) {
            runCatching { withTimeoutOrNull(SETTINGS_TIMEOUT_MS) { settingsStore.update { it.withSnoozeUsed(counted) } } }
                .onFailure { if (it is CancellationException) throw it }
        }
        return line
    }

    /**
     * "Cuando llegue a…" / "al salir de aquí": put off until the phone crosses [place]'s line.
     *
     * Nothing on the clock is armed — the circle is the alarm — and it reaches the fences and
     * the watch through the scheduling key, which carries the place. [fix] is where the phone is
     * now, when anything knows: the watch is told which side of the line it starts on, so the
     * first crossing it sees is a crossing and not a first look. "Al salir de aquí" always
     * knows, since the circle was drawn around that very position; "al llegar a casa" knows
     * when the watch has looked lately, and is baselined by its next look otherwise. [remember]
     * is the watch's own door for that memory (`PlaceWatcher.remember`), handed in rather than
     * held, because the watch is built after this and calls back into it.
     */
    suspend fun snoozeToPlace(id: String, place: Trigger.Location, fix: Fix?, remember: suspend (String, Transition) -> Unit): Long? {
        var line: Long? = null
        val written = lock.withLock {
            if (repository.get(id) == null) {
                repeater.cancel(id)
                AlertNotifications.cancel(context, id)
                return@withLock false
            }
            val now = clock.instant()
            repository.snooze(id, null, place)
            Diag.note(
            TAG_DIAG,
            "r=${short(id)} snoozed to a place #${GeofenceIds.tag(place.lat, place.lng, place.radiusM)} ${place.radiusM}m " +
                "(${place.snoozeDetail().substringBefore(':')}, side ${if (fix == null) "unknown" else "known"})",
        )
            line = repository.record(id, FiringKind.SNOOZED, now, detail = place.snoozeDetail())
            repeater.cancel(id)
            AlertNotifications.cancel(context, id)
            true
        }
        if (!written) return null
        // After the row and outside this lock: the watch takes its own to write it, and the
        // watch's look takes that lock before it reaches `fire`, which takes this one.
        if (fix != null) {
            val inside = distanceMeters(fix.lat, fix.lng, place.lat, place.lng) <= place.radiusM
            remember(GeofenceIds.encodeSnooze(id, place), if (inside) Transition.ENTER else Transition.EXIT)
        }
        scheduler.rearmAll()
        return line
    }

    /**
     * "La próxima vez que llegue a Mercadona": the ring is answered and nothing else is written —
     * no circle, no moment — so the reminder's own rules ring it again, with their hours, their
     * days and their fences, exactly as they would have ([Reminder.snoozedToRules]). Nothing
     * new reaches the fences or the watch: the door was already theirs. [door] is only what the
     * history line says, and null when the offer named none.
     */
    suspend fun snoozeToRules(id: String, door: Trigger.Location?): Long? = lock.withLock {
        if (repository.get(id) == null) {
            repeater.cancel(id)
            AlertNotifications.cancel(context, id)
            return@withLock null
        }
        val now = clock.instant()
        repository.snooze(id, null, toRules = true)
        Diag.note(TAG_DIAG, "r=${short(id)} put off to its own rules${door?.let { " (${it.snoozeDetail().substringBefore(':')} #${GeofenceIds.tag(it.lat, it.lng, it.radiusM)})" } ?: ""}")
        val line = repository.record(id, FiringKind.SNOOZED, now, detail = nextTimeDetail(door))
        repeater.cancel(id)
        AlertNotifications.cancel(context, id)
        scheduler.rearmAll()
        line
    }

    /**
     * Paused from a screen: whatever the reminder still has in the shade goes, and its sound
     * stops coming back. A pause is "not until I say", and a card left behind it was a "Hecho"
     * waiting to be pressed on something that was not going to ring — which, until a "hecho"
     * learned to leave a pause standing ([statusAfterDismissal]), lifted the pause as well.
     */
    suspend fun paused(id: String) = lock.withLock {
        repeater.cancel(id)
        AlertNotifications.cancel(context, id)
        Diag.note(TAG_DIAG, "r=${short(id)} paused; its cards are taken down")
    }

    /**
     * A ring's card swiped out of the shade (2026-11-04). It answers nothing — the reminder is
     * still waiting for its "hecho", and under «desde el hecho» it comes back a span after the
     * ring rather than never — so all this does is say so in the diagnostic log, which used to
     * have no line at all for the most common thing done to a notification.
     */
    suspend fun swiped(id: String) {
        val reminder = repository.get(id) ?: return
        Diag.note(TAG_DIAG, "r=${short(id)} card swiped away: not an answer (rang ${reminder.lastFiredAt}, dealt ${reminder.lastDealtAt})")
    }

    /**
     * "Quitar el posponer": back to its own moment, as if the answer had never been given.
     * Nothing to take down — a snooze already took the notification with it — so this is the
     * row and the alarm, under the same lock as everything else that writes them.
     */
    suspend fun unsnooze(id: String) = lock.withLock {
        if (repository.get(id) == null) return@withLock
        repository.snooze(id, null)
        Diag.note(TAG_DIAG, "r=${short(id)} snooze cancelled")
        scheduler.rearmAll()
    }

    /**
     * The settings, or the defaults if they will not read.
     *
     * Every answer this class gives needs them for something, and none of them is worth losing
     * over it: a swallowed exception here used to take the whole answer with it — the "hecho"
     * that never marked anything done, the "posponer" that only took the notification down.
     * The defaults are a fine way to ring, to postpone and to finish.
     *
     * Bounded as well as caught, because most of this runs inside a broadcast that the system
     * gives about ten seconds to: a read off the disk that will not come back would run that
     * clock out and take the answer with it, and a store that slow has nothing to say that is
     * worth a lost "posponer".
     */
    private suspend fun settings(): AppSettings = runCatching {
        withTimeoutOrNull(SETTINGS_TIMEOUT_MS) { settingsStore.settings.first() }
    }.getOrElse {
        Log.e(TAG, "settings would not read", it)
        null
    } ?: AppSettings().also { Log.w(TAG, "going with the default settings") }

    /**
     * Re-arms everything and speaks up about what was missed while the phone was off. Used at
     * launch, after a reboot, and by the safety-net worker — not on every edit, where a missed
     * firing is not news.
     */
    suspend fun rearmAndCatchUp() {
        // What was said generically before the first unlock (LockedBoot.kt), to be told properly —
        // read before the re-arm writes the mirror's moments afresh: the locked alarms to take down
        // are the ones armed from it as the boot found it, and a reminder deleted or paused since
        // is in that list and not in the new one.
        val locked = LockedMirror.read(context)
        val missed = scheduler.rearmAll()
        val settings = settings()
        val announced = locked.announced.mapTo(HashSet()) { it.id to it.at }
        val failed = HashSet<String>()
        for (reminder in missed) {
            // **One reminder at a time, each on its own.** A throw out of one used to end the
            // pass, and every missed reminder after it in the list stayed missed — held unarmed by
            // the re-arm (it holds what is owed), and caught up by nobody, on every pass after.
            try {
                catchUp(reminder, settings, announced)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed += reminder.id
                Log.e(TAG, "could not catch up ${reminder.id}", e)
                Diag.note(TAG_DIAG, "r=${short(reminder.id)} catch-up failed (${e::class.simpleName}); the next pass tries again")
            }
        }
        // The locked alarms and the generic words go once the reminders they stood for are told.
        // One whose catch-up failed keeps its word, and its mark: the next pass tells it quietly,
        // where without the mark it was a plain missed moment, and inside a quarter of an hour that
        // is a ring — the second, and loud.
        if (locked.armedLocked || locked.announced.isNotEmpty()) {
            val untold = locked.announced.filter { it.id in failed }
            LockedAlerts.settle(context, locked.copy(announced = locked.announced - untold.toSet()))
            LockedMirror.update(context) { it.copy(announced = untold, armedLocked = false) }
            Diag.note(TAG_DIAG, "unlocked after a locked boot: ${locked.announced.size} said generically${if (untold.isNotEmpty()) ", ${untold.size} still to tell" else ""}")
        }
    }

    private suspend fun catchUp(reminder: Reminder, settings: AppSettings, announced: Set<Pair<String, Long>>) {
        val at = missedFire(reminder, clock.instant()) ?: return
        // The rule the moment belonged to, or the whole thing is recorded against the wrong one.
        fire(reminder.id, late = at, ruleIndex = reminder.armedRule, announced = (reminder.id to at.toEpochMilli()) in announced)
        // Under ALL only the earliest pending moment is ever armed, and the next only once
        // the first is written down. A phone off across two of them wakes owing both, and
        // the second — never armed, so never "missed" — would otherwise leave the set
        // waiting for something that has already happened. Each is fired in turn; the
        // last one to complete the set rings.
        var left = reminder.rules.size
        while (left-- > 0) {
            val current = repository.get(reminder.id) ?: break
            val owed = owedUnderAll(current, at, clock.instant(), clock.zone, settings.defaultTime, settings.dayShape).firstOrNull() ?: break
            fire(reminder.id, late = owed.at, ruleIndex = owed.ruleIndex)
        }
    }

    private companion object {
        const val TAG = "RwilcoAlarms"
        const val TAG_DIAG = "fire"

        /** Eight characters of a UUID: enough to follow one reminder through a report. */
        fun short(id: String): String = id.take(8)

        /** " via=alert", or nothing for a caller that did not say. */
        fun saidVia(via: Door?): String = via?.let { " via=${it.name.lowercase()}" }.orEmpty()

        /** `FS+N+S+V`, which is what a firing is actually asked to do. */
        fun FiringPlan.summary(): String = buildString {
            if (fullScreen) append("FS+")
            if (notification) append("N+")
            if (sound) append(if (insistent) "S!+" else "S+")
            if (vibrate) append("V+")
        }.trimEnd('+').ifEmpty { "nothing" }

        /** Alarms arrive late, never early — but a few seconds of slack costs nothing. */
        const val EARLY_GRACE_SECONDS = 5L

        /**
         * How long a net's word held back by a card in the shade waits before looking again: soon
         * enough that a card swiped away is followed by its ICYMI within the hour, rare enough that
         * a card left showing for days costs a quiet wake an hour and nothing more.
         */
        val NET_RECHECK: java.time.Duration = java.time.Duration.ofHours(1)

        /**
         * Long enough for a cold process to read its own settings off the disk, short enough to
         * be well inside the window a broadcast has to answer in.
         */
        const val SETTINGS_TIMEOUT_MS = 5_000L
    }
}

/** Where a "hecho" was given, as the report says it ([ReminderFiring.dismiss]). */
enum class Door { ALERT, SHADE, HOME, ROUTINES }

/** How long a routine's question waits before it is tried again inside its window. */
private val ASK_RETRY: Duration = Duration.ofMinutes(15)

/**
 * The first condition that says no, or null when every one of them holds.
 *
 * Pure, and taking the watch as something to *ask* rather than something already read, because the
 * order is half of what it does: everything a clock can settle is asked first and costs nothing,
 * and [watch] is only called once something actually needs a position or a speed — that read is of
 * a fix somebody paid a radio for, and there is no sense paying it to find out something a clock
 * had already decided.
 *
 * **The split is [Condition.knownInAdvance]**, which is the very question being asked here, one
 * door later: the scheduler leaves out the fences nothing can answer about next Tuesday and arms
 * the alarm anyway, and this is where they finally get answered. It used to be
 * `it is Condition.AtPlace`, which left [Condition.Moving] in the clock half — asked with no fix
 * at all, and so **always true**. "Y sólo si voy en coche" fenced nothing: a ring came round on a
 * walk, and worse, a place that counts a routine as done ([TriggerRule.resets]) counted it done on
 * one. The only case that reached the reset gate was a fix WITH a speed on it ([speedUnvouched]
 * having already turned away the ones without), so the fence was inverted end to end: a speed
 * nobody could read stopped it, and a walking pace did not.
 */
internal suspend fun firstFailing(
    conditions: List<Condition>,
    askAll: Boolean,
    now: Instant,
    moment: Instant,
    zone: ZoneId,
    watch: suspend () -> PlaceWatchState,
): Condition? {
    val asked = if (askAll) conditions else conditions.filterNot { it.knownInAdvance }
    if (asked.isEmpty()) return null
    val (byTheClock, needAFix) = asked.partition { it.knownInAdvance }
    byTheClock.firstOrNull { !it.holdsAt(now, zone) }?.let { return it }
    if (needAFix.isEmpty()) return null
    return firstFailingWhere(needAFix, now, moment, zone, watch())
}

/**
 * The half of a rule's fences that only a position can answer, judged against what the watch
 * remembers: the first one that says no, or null when they all hold.
 *
 * Pure and apart from the class on purpose — this is the judgement the alarm, the geofence and the
 * catch-up all come through, and until now nothing could test it without a phone.
 *
 * **A place is asked of the watch, not of the fix.** The watch keeps which side of every circle it
 * last saw the phone on, and that memory knows two things a raw measurement does not: what the
 * system's geofences reported (a crossing writes straight into it, with no fix of its own) and
 * which way its own doubt was resolved. Measuring the fix again instead was a second, worse
 * opinion — and on a fifty-metre circle, the tightest the app allows and smaller than an ordinary
 * network fix is accurate, it resolved to "yes" wherever the phone was.
 *
 * **A speed is asked of [moment], not of [now].** It is the one fence about how the phone was
 * travelling when the thing happened: "al salir de casa, y sólo si voy en coche", slept through
 * and caught up at noon, is a question about the moment of leaving, and standing in a kitchen at
 * noon does not answer it. [Condition.holdsAt] re-asks [Fix.speaksFor] itself, so a fix too old
 * for that moment reads as no speed at all.
 *
 * And past [PlaceWatchPolicy.SPEED_MEMORY] either side of [moment] the memory is old news like
 * everything else, and the house rule takes over: **what nobody can vouch for holds**, because the
 * failure somebody notices is the one that never arrives. The one caller that needs it the other
 * way round — a place that counts a routine as done, where letting a fence through unchecked
 * restarts a count nobody asked to restart — asks [speedUnvouched] before it ever gets here.
 */
internal fun firstFailingWhere(
    conditions: List<Condition>,
    now: Instant,
    moment: Instant,
    zone: ZoneId,
    watch: PlaceWatchState,
): Condition? {
    val where = watch.lastFix?.takeIf { it.speaksFor(moment) }
    return conditions.firstOrNull { condition ->
        when (condition) {
            is Condition.AtPlace -> {
                val remembered = if (where != null) watch.sideOf(condition.lat, condition.lng, condition.radiusM, condition.inside) else null
                if (remembered != null) remembered != condition.inside else !condition.holdsAt(now, zone, where)
            }
            else -> !condition.holdsAt(moment, zone, where)
        }
    }
}
