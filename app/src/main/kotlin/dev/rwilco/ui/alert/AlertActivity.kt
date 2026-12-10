package dev.rwilco.ui.alert

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.view.KeyEvent
import android.view.WindowManager
import dev.rwilco.diag.Diag
import dev.rwilco.model.doneOnTimeAt
import dev.rwilco.model.key
import dev.rwilco.notify.AlertAudio
import dev.rwilco.notify.AlertNotifications
import dev.rwilco.notify.audioDescription
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dev.rwilco.MainActivity
import dev.rwilco.RwilcoApplication
import dev.rwilco.alarm.Door
import dev.rwilco.alarm.ReminderScheduler
import dev.rwilco.model.AlertStacking
import dev.rwilco.model.Reminder
import dev.rwilco.model.SnoozeOffer
import dev.rwilco.model.VibrationLimits
import dev.rwilco.model.asksToBeSilenced
import dev.rwilco.model.awaitingAnswer
import dev.rwilco.model.firingPlan
import dev.rwilco.model.dayShape
import dev.rwilco.model.hushedByTheHour
import dev.rwilco.model.hushed
import dev.rwilco.model.insistsOnScreen
import dev.rwilco.model.tonesInARow
import dev.rwilco.model.soundFor
import dev.rwilco.ui.theme.RwilcoTheme
import dev.rwilco.ui.theme.resolvesToDark
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import dev.rwilco.model.notificationOffers
import android.widget.Toast
import androidx.compose.runtime.produceState
import dev.rwilco.geo.hereFix
import dev.rwilco.model.SnoozePlace
import dev.rwilco.model.circle
import dev.rwilco.model.hereCircle
import dev.rwilco.model.snoozePlaceOffers
import dev.rwilco.model.speaksForHere
import dev.rwilco.geo.hasBackgroundLocation
import dev.rwilco.R
import dev.rwilco.model.Actionable
import dev.rwilco.model.snoozeBoard
import dev.rwilco.model.ringsSkippedUntil
import dev.rwilco.model.snoozeTerms
import dev.rwilco.model.nextTimeOffer
import dev.rwilco.model.placeOffersFor
import dev.rwilco.ui.components.open

/**
 * The reminder — or reminders — taking over the screen.
 *
 * Its own activity, not a route in the app: a full-screen intent can only launch an activity,
 * showing over the lock screen and turning the screen on are activity-level, and an alarm at
 * three in the morning must not drop the person into the app's back stack when they dismiss it.
 *
 * One instance (`singleTask`), and every start reaches it: a second reminder ringing while the
 * first is still up arrives through [onNewIntent] and joins the screen instead of replacing it
 * — either behind the first, shown the instant it is answered, or beside it as a strip
 * ([AlertStacking]). Each stays until it is dealt with, here or from the shade: every reminder
 * on the screen is watched in the database, and one answered elsewhere leaves by itself.
 */
class AlertActivity : ComponentActivity() {

    private val ringer by lazy { AlertRinger(this) }
    private val app get() = application as RwilcoApplication

    /** The reminders on this screen, in the order they arrived. */
    private val ringing = mutableStateListOf<String>()
    private val loaded = mutableStateMapOf<String, Reminder>()
    private val rules = mutableStateMapOf<String, Int>()

    /** Reminders on the screen whose ring a place set off: the night does not hush them ([ReminderScheduler.EXTRA_BY_PLACE]). */
    private val byPlace = mutableStateListOf<String>()
    private val watches = mutableMapOf<String, Job>()

    /**
     * The ones being shown although nothing is owed: the safety net's notes about a reminder
     * that never rang, or one still waiting at a place. See [ReminderScheduler.EXTRA_ANYWAY].
     * They are held until they are answered here, and they arrive [silenced] — a note about
     * something that already got away is not an alarm.
     */
    private val anyway = mutableStateListOf<String>()

    /**
     * The ones that must make no noise: on the screen because a card was tapped, not because
     * their moment arrived. See [ReminderScheduler.EXTRA_TAPPED].
     *
     * The sound was made once already, when it rang — by this screen, or by the notification's
     * own channel when the screen was never taken. Making it again because somebody got round
     * to reading the card is the app shouting at a person who is already looking at it. The
     * reminder is still owed an answer and the screen is still the place to give it; it is only
     * the alarm that has been and gone.
     *
     * **Not "hasta que reciba caso" on a full screen** (0.162.0, [tapRings]): that alarm is not
     * gone until it is answered, and its card arrives here ringing, "Silenciar" first.
     */
    private val silenced = mutableStateListOf<String>()

    /**
     * The one taken out of the strips to be dealt with on its own — "Ver" on a strip.
     *
     * A strip is the alert in small: two snoozes out of seven, no place answers, and the words
     * cut to four lines. "Ver" used to leave the alarm altogether for the edit form, which is
     * the one thing nobody reaches for with a phone buzzing in their hand; what it does now is
     * hand this reminder the whole screen — every answer, at full size — and the arrow up there
     * (or the back gesture) hands it back. Answering it does the same thing: the strips come
     * back with one fewer, because that is [drop]'s business and it clears this too.
     */
    private var focused by mutableStateOf<String?>(null)

    /**
     * The reminders whose words have been tapped open under the privacy guard (0.226.0,
     * [dev.rwilco.model.AppSettings.alertPrivacy]). By id, so one that joins the screen arrives
     * covered however long the others have been read; kept through a rotation, and **cleared
     * whenever the screen stops being seen** ([onStop]) — a phone put face down with the words
     * open and picked up again later, in company, is exactly the moment the cover is for.
     */
    private val uncovered = mutableStateListOf<String>()

    /** Bumped when a reminder joins: the noise and the two-minute budget start over for it. */
    private var ringEpoch by mutableIntStateOf(0)

    /**
     * Whether there is a noise going on right now — which is a different question from whether
     * this reminder asked for one, and the one the big button is about.
     *
     * It goes false three ways: somebody silenced it, the minute ran out, or the screen went
     * away. All three run through [hush], so the button and the ringer can never disagree.
     *
     * **And the screen is held on while it is true** (0.155.0, the owner's call, going back on
     * 0.63.0). The noise is this screen's own and stops when the screen stops being seen — which
     * is right for the power button, and wrong for a lock screen dimming by itself a few seconds
     * after the alert lit it: reported from the phone, three timers that "did not ring", one of
     * them re-alerting four times for half an hour. So while there is a noise the display stays
     * up; it lasts a minute at the most, and the hold goes with it.
     */
    private var noise: Boolean
        get() = noiseState
        set(value) {
            noiseState = value
            if (value) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    private var noiseState by mutableStateOf(false)

    /**
     * Stop the noise and say so. The alert stays up: the reminder is still owed an answer.
     * [why] goes in the diagnostics when there was a noise to stop — "¿sonó?" had no answer in the
     * report, because nothing about the sound itself was written down (0.155.0).
     */
    private fun hush(why: String? = null) {
        if (noise && why != null) Diag.note(TAG_DIAG, "stopped: $why")
        ringer.stop()
        noise = false
    }

    /**
     * Whether the noise was put out *for good* — the button, or the minute running out — as
     * opposed to the screen merely leaving ([onStop] hushes too, and the screen coming back
     * is meant to stay quiet either way).
     *
     * Carried across a configuration change (0.93.0). The recreated screen tracks every
     * reminder again and bumps the epoch, which is what starts the noise; so an alarm somebody
     * had just silenced rang again for a fresh minute the moment the phone was turned
     * sideways, with the red button back over "Hecho". [silenced] could not carry it: that
     * list is about reminders that *arrived* quiet, and it also decides whether the guard
     * counts down. A reminder joining the screen clears it — that one is owed its noise.
     *
     * **A tone said once is spent when it has been said** (0.165.0, moved to its end in 0.169.0),
     * so it sets this too. Nothing silences a tone that ends by itself, so a screen rebuilt after
     * it had rung started it over: reported from the phone, one "sonido" alert heard three times —
     * the ring, then twice more as the phone was picked up and turned, 23 and 25 seconds later.
     * Its end rather than its start: a rebuild *while* it plays — a turn in the first second, or a
     * cold start settling the tone under it — stops it, and a tone marked spent at its first note
     * would then never be heard, with its card already quieted.
     */
    private var hushedOnPurpose = false

    /** The person's answer to the noise, or the minute's: quiet, and quiet through a rotation. */
    private fun silence(why: String = "silenced") {
        hushedOnPurpose = true
        hush(why)
    }

    /**
     * A minute untouched on a locked phone and the lock screen comes back, to put the display out
     * (0.193.0). See [LockScreenReturn].
     */
    private val lockScreen = LockScreenReturn(this) {
        // The noise's own minute ends at this same moment, and starts a frame later than this
        // one: leaving first must not turn "the minute ran out" into a mere "the screen went
        // away", which a rebuilt screen would take as a noise never answered ([hushedOnPurpose]).
        if (noise) silence("the minute ran out")
        Diag.note(TAG_DIAG, "r=${ringing.joinToString(",") { it.take(8) }} back to the lock screen: a minute untouched")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The manifest attributes cover the launch; these cover being re-shown while alive.
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val wasHeld = savedInstanceState?.getStringArrayList(STATE_ANYWAY).orEmpty()
        // Carried across a rotation like the rest of the screen: every start bumps the epoch,
        // so an alert opened from a card and then turned sideways would have rung the alarm it
        // was careful not to ring in the first place.
        val wasQuiet = savedInstanceState?.getStringArrayList(STATE_SILENT).orEmpty()
        savedInstanceState?.getStringArrayList(STATE_BY_PLACE)?.let { byPlace += it }
        focused = savedInstanceState?.getString(STATE_FOCUSED)
        savedInstanceState?.getStringArrayList(STATE_UNCOVERED)?.let { uncovered += it }
        savedInstanceState?.getStringArrayList(STATE_RINGING)?.forEachIndexed { index, id ->
            val rule = savedInstanceState.getIntArray(STATE_RULES)?.getOrNull(index)?.takeIf { it >= 0 }
            track(id, rule, held = id in wasHeld, quiet = id in wasQuiet)
        }
        // After the tracks, which clear it: what was restored is the screen as it was, silenced.
        hushedOnPurpose = savedInstanceState?.getBoolean(STATE_HUSHED) ?: false
        intent?.let { arrived(it) }
        if (ringing.isEmpty()) {
            Diag.note(TAG_DIAG, "opened with no reminder to show")
            finish()
            return
        }

        setContent {
            val settings by app.settings.collectAsStateWithLifecycle()
            val current = settings ?: return@setContent
            val zone = app.clock.zone
            val today = remember { app.clock.instant().atZone(zone).toLocalDate() }
            val reminders = ringing.mapNotNull { loaded[it] }
            if (reminders.isEmpty()) return@setContent
            // What the screen is about to make a noise for, which is not everything on it. A
            // reminder opened by a tap on a card — the ring's own notification, or one of the
            // net's notes — arrives silent, because the noise it was asked for belongs to a
            // moment that has already been and gone ([silenced]) — and so does one whose hour is
            // one somebody is asleep at, which this screen has to ask for itself: it builds its
            // own plan from the row, so without this, being started at three in the morning
            // would begin the alarm the firing had just been careful not to make
            // ([hushedByTheHour]).
            val loud = reminders.filter { it.id !in silenced }
            val plans = loud
                .map { reminder ->
                    val plan = firingPlan(reminder.actions)
                    val momentFor = reminder.lastFiredAt ?: app.clock.instant()
                    // Not a ring a place set off: the one exception to the night ([ringsByPlace]).
                    if (reminder.id !in byPlace && hushedByTheHour(momentFor, app.clock.instant(), zone, current.dayShape)) plan.hushed() else plan
                }
            val sound = plans.any { it.sound }
            val vibrate = plans.any { it.vibrate }
            // One screen can carry several reminders; if any of them is the kind that keeps
            // asking, the tone is the one chosen for that.
            val tone = current.soundFor(plans.any { it.insistent })

            val insisting = insistsOnScreen(plans)
            val times = current.tonesInARow(insisting)
            DisposableEffect(sound, vibrate, current.vibration, tone, current.alertToHeadphones, times, ringEpoch) {
                if (hushedOnPurpose) {
                    // Rebuilt after a rotation, or the settings changed under a silenced
                    // screen: the noise was answered and stays answered. See [hushedOnPurpose].
                    noise = false
                } else {
                    ringer.start(
                        sound = sound,
                        vibrate = vibrate,
                        pattern = current.vibration,
                        tone = tone,
                        toHeadphones = current.alertToHeadphones,
                        // "Sonido" is once, here too: only the reminders that asked to be insisted
                        // at hear the tone again, as many times in a row as Settings say — and
                        // when the last has sounded, this alert's noise is over, buzz and all,
                        // exactly as if the minute had run out (0.154.0).
                        times = times,
                        onDone = when {
                            insisting -> ({ silence("the round is over") })
                            // A tone said once, with no buzz to outlive it: said, and so answered —
                            // a screen rebuilt under it now must not say it again ([hushedOnPurpose]).
                            !asksToBeSilenced(plans) -> ({
                                hushedOnPurpose = true
                                Diag.note(TAG_DIAG, "r=${reminders.joinToString(",") { it.id.take(8) }} the tone is over")
                            })
                            else -> null
                        },
                    )
                    if (sound || vibrate) {
                        // **The card rang first, and this screen takes the noise over** (0.163.0):
                        // the card carries the sound in case this screen never comes, so once it
                        // has come the card goes quiet — or the two ring over each other.
                        val cards = loud.map { it.id }
                        app.appScope.launch { cards.forEach { AlertNotifications.quiet(app, it) } }
                        val route = if (sound && current.alertToHeadphones && AlertAudio.headsetConnected(this@AlertActivity)) "headphones, speaker in 10 s" else "speaker"
                        Diag.note(
                            TAG_DIAG,
                            "r=${reminders.joinToString(",") { it.id.take(8) }} ringing sound=${if (sound) "${tone.key}x$times" else "no"} " +
                                "vibrate=${if (vibrate) "y" else "n"} to=$route ${audioDescription()}",
                        )
                    }
                    // **Only a noise that outlives the tap is one there is anything to answer.**
                    // A single tone is over in a second or two and nothing ever cleared this, so
                    // the red button sat on top of "hecho" for the rest of the minute, protecting
                    // somebody from a silence. See [asksToBeSilenced].
                    noise = asksToBeSilenced(plans)
                }
                onDispose { hush() }
            }
            // An alarm that rings for ever is one nobody leaves the house with. The alert stays
            // up; the noise gives up, exactly as an alarm clock does. The alert is still on the
            // screen when somebody comes back to it, and the notification is still in the shade
            // either way.
            //
            // **The screen is held on while there is a noise, and only then** ([noise], 0.155.0).
            // 0.63.0 stopped holding it at all — a phone kept lit is a decision about somebody's
            // battery and bedroom their own screen timeout had made — but the noise stops when
            // this screen stops being seen, so on a lock screen that dims a few seconds after the
            // alert lit it, the alarm lasted those few seconds. The minute below bounds the hold.
            //
            // **The noise stops when the buzz does** ([VibrationLimits.LONGEST]). The two are
            // one alarm and they used to end at different times — the motor at its minute, the
            // looping tone a minute later — so the last half of it was a sound with nothing
            // under it. A minute is what the vibration's own limit was argued down to, and a
            // ring that has gone round for one has made the same point.
            LaunchedEffect(ringEpoch) {
                delay(RING_TIMEOUT_MS)
                silence("the minute ran out")
            }

            // The place answers: the saved place this phone's reminders use most, as a doorway
            // in, and "al salir de aquí" — and, per ring, its own next time ([placeOffersFor]
            // below). Read once per screen; neither the saved places nor
            // where the watch last saw the phone change while an alarm is being answered.
            val places by produceState(initialValue = emptyList<SnoozePlace>(), current.savedPlaces) {
                value = snoozePlaceOffers(current.savedPlaces, app.repository.allNow(), app.placeWatch.read(), hasBackgroundLocation())
            }
            RwilcoTheme(darkTheme = current.theme.resolvesToDark(), haptics = current.haptics) {
                // "A su hora" is asked of the moment the screen is drawn; the firing asks again
                // under its lock when it is pressed ([ReminderFiring.doneOnTime]).
                val now = app.clock.instant()
                val items = reminders.map {
                    AlertItem(it.id, AlertContent.fromReminder(it, today, current.defaultTime, rules[it.id]).copy(onTimeAt = it.doneOnTimeAt(now, zone, current.dayStart)))
                }
                // The strip somebody asked to see on its own, while there is still a stack to
                // go back to: the last one left is the single alert anyway, and its arrow would
                // have nowhere to point.
                val stacked = items.size > 1 && current.alertStacking == AlertStacking.STRIPS
                val focusedItem = focused?.takeIf { stacked }?.let { id -> items.firstOrNull { it.id == id } }
                // The privacy guard: covered until tapped, and a tap uncovers what is on the screen.
                fun coveredOf(shown: List<AlertItem>) = current.alertPrivacy && shown.any { it.id !in uncovered }
                fun uncover(shown: List<AlertItem>) {
                    shown.forEach { if (it.id !in uncovered) uncovered += it.id }
                }
                BackHandler(enabled = focusedItem != null) { focused = null }
                // **"Hecho" here leaves no undo card** (0.162.0, the owner's call, going back on
                // 0.129.0 for this screen): "Hecho" is a hold on it, and a card saying "hecho"
                // after the screen just took it is the same answer twice. The shade keeps its own.
                if (stacked && focusedItem == null) {
                    AlertStackScreen(
                        items = items,
                        onDone = { id -> answer(id) { app.firing.dismiss(id, via = Door.ALERT) } },
                        onSnooze = { id, snooze -> answer(id) { app.firing.snooze(id, snooze) } },
                        // Not the form: this one reminder, on the whole screen. See [focused].
                        onView = { id -> focused = id },
                        snoozes = current.notificationOffers,
                        customMinutes = current.snoozeCustomMinutes,
                        onDoneAll = { answerAll(items.map { it.id }) { id -> app.firing.dismiss(id, via = Door.ALERT) } },
                        onSnoozeAll = { snooze -> answerAll(items.map { it.id }) { id -> app.firing.snooze(id, snooze) } },
                        ringing = noise,
                        onSilence = { silence() },
                        veiled = coveredOf(items),
                        onUnveil = { uncover(items) },
                    )
                } else {
                    val first = focusedItem ?: items.first()
                    // "La próxima vez que llegue a…" is this ring's own, worked out from its row.
                    val firstReminder = reminders.firstOrNull { it.id == first.id }
                    val nextTime = remember(firstReminder) {
                        firstReminder?.nextTimeOffer(now, zone, current.defaultTime, current.dayStart, current.dayShape)
                    }
                    AlertScreen(
                        content = first.content,
                        preview = false,
                        waiting = items.size - 1,
                        onDone = { answer(first.id) { app.firing.dismiss(first.id, via = Door.ALERT) } },
                        onDoneOnTime = { answer(first.id) { app.firing.doneOnTime(first.id, via = Door.ALERT) } },
                        onSnooze = { snooze: SnoozeOffer -> answer(first.id) { app.firing.snooze(first.id, snooze) } },
                        onView = { view(first.id, first.content.routine) },
                        onAct = ::act,
                        customMinutes = current.snoozeCustomMinutes,
                        // Which answers are on the screen and which wait behind "a otro momento".
                        board = snoozeBoard(current),
                        terms = current.snoozeTerms,
                        places = placeOffersFor(places, nextTime),
                        onSnoozeToPlace = { offer -> snoozeToPlace(first.id, offer) },
                        onSnoozeUntil = { until -> answer(first.id) { app.firing.snoozeUntil(first.id, until) } },
                        ringing = noise,
                        onSilence = { silence() },
                        // Silent because it was tapped open: the eyes arrived before the thumb.
                        // A strip opened out of the stack is the same thing — somebody chose to
                        // look at this one on a screen that was already armed, so the second
                        // countdown is one the guard has already charged for.
                        openedOnPurpose = first.id in silenced || focusedItem != null,
                        onBack = if (focusedItem != null) ({ focused = null }) else null,
                        veiled = coveredOf(listOf(first)),
                        onUnveil = { uncover(listOf(first)) },
                        skipped = { until -> firstReminder?.ringsSkippedUntil(until, app.clock.instant(), zone, current.defaultTime, current.dayStart, current.dayShape) ?: 0 },
                    )
                }
            }
        }
    }

    /** A reminder id carried by an intent: the launch, or a later start reaching the live screen. */
    /** [again] is a start delivered to the screen already up, never the one it was created with. */
    private fun arrived(intent: Intent, again: Boolean = false) {
        // The bundle tapped while collapsed (0.197.0): each ring under it, as its own card's tap
        // would bring it — together, the way rings that come in together are shown.
        if (ReminderScheduler.isBundle(intent)) {
            val taps = AlertNotifications.bundleTaps(this)
            Diag.note(TAG_DIAG, "bundle tapped open: ${taps.joinToString(",") { it.reminderId.take(8) }.ifEmpty { "no ring under it" }}")
            taps.forEach { arrived(AlertNotifications.tapIntent(this, it), again) }
            return
        }
        val id = ReminderScheduler.reminderIdOf(intent) ?: return
        val held = ReminderScheduler.anywayIn(intent)
        val tapped = ReminderScheduler.tappedIn(intent)
        // A tap is quiet, except on the card of an alarm that is not over until it is answered
        // (0.162.0): that one opens ringing, "Silenciar" first. See [tapRings].
        val quiet = held || (tapped && !ReminderScheduler.tapRingsIn(intent))
        // Whether the night may hush it is the arriving ring's to say: a place's ring is marked,
        // any other ring of the same reminder is not. A quiet tap makes no noise and says nothing.
        if (!quiet) {
            if (!ReminderScheduler.byPlaceIn(intent)) byPlace.remove(id) else if (id !in byPlace) byPlace += id
        }
        // **Each step between a full-screen ring and its noise, written down** (0.161.0). A
        // reminder shown full screen left no line at all when its noise never came, and "the
        // system never opened the screen", "it opened and was never seen" and "it was taken off
        // before it rang" read the same: nothing. A quiet tap is not a ring, so it says nothing;
        // one that rings says it was a tap, or it would read as the system opening the screen late.
        // A rotation rebuilds the screen from the start it was made with; that is not an arrival.
        if (!quiet && (again || id !in ringing)) {
            val how = when {
                tapped -> "tapped open"
                again -> "joined the screen"
                else -> "opened"
            }
            Diag.note(TAG_DIAG, "r=${id.take(8)} $how ${displayState()}")
        }
        track(
            id,
            ReminderScheduler.ruleIndexOf(intent),
            held = held,
            quiet = quiet,
            again = again,
        )
    }

    /** "display=off locked=y": whether the screen that just arrived could be seen, for the report. */
    private fun displayState(): String {
        val awake = getSystemService(PowerManager::class.java)?.isInteractive
        val locked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked
        return "display=${awake?.let { if (it) "on" else "off" } ?: "?"} locked=${locked?.let { if (it) "y" else "n" } ?: "?"}"
    }

    /**
     * Put a reminder on the screen and keep it there only while it is still owed an answer: the
     * row is watched, so "Hecho" from the notification takes it down here too. [held] is the
     * exception and the whole of it — a reminder shown because one of the net's notes was
     * tapped, which is owed nothing and stays until it is answered here.
     */
    private fun track(id: String, ruleIndex: Int?, held: Boolean = false, quiet: Boolean = held, again: Boolean = false) {
        if (id in ringing) {
            // Already on the screen — but one being shown *silently* because a card was tapped
            // stops being that the moment its own alarm arrives (a wait at a place, and the
            // door opened while the screen was up). It gets the noise it was asked for, and the
            // epoch is what starts it. A second tap on the same card is not that moment — unless
            // it is an insistent full screen's, which opens the alarm every time ([tapRings]).
            //
            // **Nor is its noise spent for good** (0.148.0): a repeat of "hasta que reciba caso"
            // comes back to a locked phone as this screen, and finds it still up from the first
            // ring — silenced, or hushed when the display went dark. The repeat is this screen's
            // to ring: its card rings only until the screen takes over, which is at once here.
            // [again] is what tells that repeat from a rotation, which rebuilds the screen from
            // the start it was created with and must stay as quiet as it was left.
            if (!quiet) {
                anyway.remove(id)
                if (silenced.remove(id) || again) {
                    hushedOnPurpose = false
                    ringEpoch++
                }
            }
            return
        }
        ringing += id
        if (ruleIndex != null) rules[id] = ruleIndex
        if (held) anyway += id
        if (quiet) silenced += id
        // A reminder joining the screen is owed its noise, whatever was silenced before it.
        hushedOnPurpose = false
        ringEpoch++
        watches[id] = lifecycleScope.launch {
            app.repository.observe(id).collect { reminder ->
                // One opened from a note is held until it is answered here: it was never owed
                // an answer, so the usual test would take it off the screen on the very first
                // emission and the tap would have flashed and done nothing. The explicit
                // answers still call [drop] themselves, and a deleted row still leaves.
                val owed = reminder != null && reminder.awaitingAnswer(app.clock.instant())
                if (reminder == null || !(owed || id in anyway)) {
                    // Answered here drops the watch first, so this is the shade, a deletion, or a
                    // screen opened for a reminder that was not waiting at all — the last being
                    // one way a full-screen ring ends before it makes a sound.
                    Diag.note(TAG_DIAG, "r=${id.take(8)} left the screen: ${if (reminder == null) "deleted" else "not waiting for an answer"}")
                    drop(id)
                } else {
                    loaded[id] = reminder
                }
            }
        }
    }

    private fun drop(id: String) {
        // Answered, here or from the shade: the screen goes back to the ones that are left.
        if (focused == id) focused = null
        watches.remove(id)?.cancel()
        ringing.remove(id)
        loaded.remove(id)
        rules.remove(id)
        anyway.remove(id)
        silenced.remove(id)
        byPlace.remove(id)
        uncovered.remove(id)
        if (ringing.isEmpty()) close()
    }

    /** Every answer takes the reminder off the screen first, then does the work off the main thread. */
    private fun answer(id: String, work: suspend () -> Unit) {
        drop(id)
        app.appScope.launch { work() }
    }

    /** One "al salir de aquí" at a time: the position takes a few seconds, and a second tap must not ask twice. */
    private var seekingHere = false

    /**
     * "Al llegar a casa" is answered like any snooze. "Al salir de aquí" first has to know where
     * here is, and the screen stays up while it asks: with nothing to draw the circle around
     * there is nothing to write, and the reminder is still owed an answer.
     */
    private fun snoozeToPlace(id: String, offer: SnoozePlace) {
        when (offer) {
            is SnoozePlace.NextTime -> answer(id) { app.firing.snoozeToRules(id, offer.door) }
            is SnoozePlace.Arrive -> answer(id) {
                val now = app.clock.instant()
                app.firing.snoozeToPlace(id, offer.circle(), app.placeWatch.read().lastFix?.takeIf { it.speaksForHere(now) }, app.placeWatcher::remember)
            }
            is SnoozePlace.LeaveHere -> {
                if (seekingHere) return
                seekingHere = true
                lifecycleScope.launch {
                    val fix = try { hereFix(this@AlertActivity, app.placeWatch, app.clock.instant()) } finally { seekingHere = false }
                    if (fix == null) {
                        Toast.makeText(this@AlertActivity, R.string.snooze_no_fix, Toast.LENGTH_SHORT).show()
                    } else {
                        val here = hereCircle(fix, getString(R.string.snooze_here_label))
                        answer(id) { app.firing.snoozeToPlace(id, here, fix, app.placeWatcher::remember) }
                    }
                }
            }
        }
    }

    /** The same, for all of them at once: the screen empties first, then each is answered in turn. */
    private fun answerAll(ids: List<String>, work: suspend (String) -> Unit) {
        ids.forEach(::drop)
        app.appScope.launch { for (id in ids) work(id) }
    }

    /** One unlock at a time: the bouncer takes seconds, and a second "Ver" must not ask twice. */
    private var askingUnlock = false

    /**
     * "Ver": the app, with this reminder in it — through the lock screen when there is one.
     *
     * This alert draws over the keyguard and MainActivity does not, and must not: the whole app
     * over a locked phone is every reminder readable by whoever picks it up. So a locked phone is
     * asked to unlock first and **the reminder is let go only once that goes through** ([openApp]).
     * It used to be let go before the start, so "Ver" at three in the morning took the alert away
     * and left the lock screen, with nothing to come back to but the notification.
     */
    private fun view(id: String, routine: Boolean = false) = throughTheLock { openApp(id, routine) }

    /**
     * The number or the link in the words (0.135.0): the dialer with it in, or the browser —
     * through the lock, as "Ver" goes, because neither draws over a keyguard. **The reminder is
     * not let go**: ringing somebody is how a thing gets done, not the same as having done it,
     * so the alert is still here, with every answer on it, when the call is over.
     */
    private fun act(actionable: Actionable) = throughTheLock {
        if (!open(actionable)) Toast.makeText(this, R.string.menu_nothing_opens_it, Toast.LENGTH_SHORT).show()
    }

    /**
     * Runs [then] with the phone unlocked: at once when it already is, after the system's own
     * bouncer when it is not, and never when that is refused — the alert stays as it was.
     */
    private fun throughTheLock(then: () -> Unit) {
        val keyguard = getSystemService(KeyguardManager::class.java)
        when (viewStep(locked = keyguard?.isKeyguardLocked == true)) {
            ViewStep.OPEN -> then()
            ViewStep.ASK_TO_UNLOCK -> {
                if (askingUnlock) return
                askingUnlock = true
                keyguard?.requestDismissKeyguard(
                    this,
                    object : KeyguardManager.KeyguardDismissCallback() {
                        override fun onDismissSucceeded() = unlocked(UnlockAnswer.SUCCEEDED, then)
                        override fun onDismissCancelled() = unlocked(UnlockAnswer.CANCELLED, then)
                        override fun onDismissError() = unlocked(UnlockAnswer.ERROR, then)
                    },
                )
            }
            ViewStep.STAY -> Unit
        }
    }

    /** What the keyguard answered. Only [ViewStep.OPEN] moves anything; the rest leave the alert alone. */
    private fun unlocked(answer: UnlockAnswer, then: () -> Unit) {
        askingUnlock = false
        if (viewStep(locked = true, unlock = answer) != ViewStep.OPEN) return
        runOnUiThread(then)
    }

    /** The way in, and the one place the reminder is let go: it is off the alert because it is elsewhere. */
    private fun openApp(id: String, routine: Boolean) {
        // A routine's home is the routines list, with it in view — the same door its question
        // card opens — not the form; the form is a tap further, behind the pencil.
        val destination = if (routine) MainActivity.routineDestination(id) else MainActivity.reminderDestination(id)
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_DESTINATION, destination)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        drop(id)
    }

    private fun close() {
        hush("answered")
        finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // A second reminder firing while this one is up joins the screen; it does not swap the
        // words under somebody's thumb (sequential) or take the screen for itself (strips).
        arrived(intent, again = true)
        lockScreen.restart()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        lockScreen.restart()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        lockScreen.focusChanged(hasFocus)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(STATE_RINGING, ArrayList(ringing))
        outState.putIntArray(STATE_RULES, IntArray(ringing.size) { rules[ringing[it]] ?: -1 })
        outState.putStringArrayList(STATE_ANYWAY, ArrayList(anyway))
        outState.putStringArrayList(STATE_SILENT, ArrayList(silenced))
        outState.putStringArrayList(STATE_BY_PLACE, ArrayList(byPlace))
        outState.putString(STATE_FOCUSED, focused)
        outState.putBoolean(STATE_HUSHED, hushedOnPurpose)
        outState.putStringArrayList(STATE_UNCOVERED, ArrayList(uncovered))
    }

    /**
     * **The volume keys silence it** (0.148.0), as they do an alarm clock: the one control on a
     * phone that can be found by feel, in a pocket or in the dark, and that works over the lock
     * screen without unlocking anything. Only the noise — the reminder is still owed its answer,
     * exactly as after "Silenciar" — and only while there is noise: a quiet screen leaves the
     * keys to the volume. (Power already hushes it: the screen going dark stops this activity.)
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (noise && keyCode in SILENCING_KEYS) {
            silence("a volume key")
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    /** Once per screen: the report's word that an alert which opened was also brought up (0.161.0). */
    private var shownNoted = false

    override fun onResume() {
        super.onResume()
        if (!shownNoted && ringing.isNotEmpty()) {
            shownNoted = true
            Diag.note(TAG_DIAG, "r=${ringing.joinToString(",") { it.take(8) }} on screen ${displayState()}")
        }
    }

    override fun onStop() {
        super.onStop()
        // Left the screen without answering: the notification is still there, so go quiet. With the
        // display held while there is a noise, this is the power button or somebody leaving it
        // (0.155.0) — no longer the lock screen timing out on its own.
        hush("the screen went away")
        // Covered again for whoever is there when it comes back — but not for a rotation, which
        // is the same person turning the same phone ([uncovered]).
        if (!isChangingConfigurations) uncovered.clear()
        // A bouncer whose callback never came back (it happens on some skins) must not leave
        // "Ver" deaf for the rest of the screen's life.
        askingUnlock = false
    }

    override fun onDestroy() {
        super.onDestroy()
        hush("closed")
    }

    private companion object {
        /** The diagnostics' word for the alert screen's own noise. */
        const val TAG_DIAG = "ring"

        /** As long as the buzz beside it, and no longer: see the LaunchedEffect above. */
        val RING_TIMEOUT_MS = VibrationLimits.LONGEST.toMillis()
        const val STATE_RINGING = "ringing"
        const val STATE_RULES = "rules"
        const val STATE_ANYWAY = "anyway"
        const val STATE_SILENT = "silenced"
        const val STATE_BY_PLACE = "by_place"
        const val STATE_FOCUSED = "focused"
        const val STATE_HUSHED = "hushed"
        const val STATE_UNCOVERED = "uncovered"
        val SILENCING_KEYS = setOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE)
    }
}

/**
 * The alert screen for one reminder, opened from inside the app — Home's "esperando respuesta"
 * card, which is the one door on Home that leads to the answers rather than to the form.
 *
 * **Silent and held**, which is the whole of what it adds. Silent ([ReminderScheduler.EXTRA_TAPPED])
 * because the noise this reminder asked for was made when its moment came, and making it again
 * because somebody got round to reading the card is the app shouting at a person who is already
 * looking at it. Held ([ReminderScheduler.EXTRA_ANYWAY]) because the card is also shown for
 * things that are not *owed* an answer — a routine's question, a note from the net — and without
 * it the screen would drop them on its first look and the tap would flash and do nothing.
 *
 * And it opens whatever the reminder asked for: the full screen is where its answers live, and
 * "pantalla completa" is a setting about what an alarm does at three in the morning, not about
 * where a person is allowed to answer it from.
 */
fun openAlert(context: Context, reminderId: String) {
    runCatching {
        context.startActivity(
            Intent(context, AlertActivity::class.java)
                .setData(ReminderScheduler.reminderUri(reminderId))
                .putExtra(ReminderScheduler.EXTRA_TAPPED, true)
                .putExtra(ReminderScheduler.EXTRA_ANYWAY, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
