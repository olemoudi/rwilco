@file:UseSerializers(LocalTimeSerializer::class, DayOfWeekSerializer::class)

package dev.rwilco.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import java.time.DayOfWeek
import java.time.LocalTime

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/**
 * Everything the person can set. Stored as one JSON blob; every field has a default and the
 * decoder ignores unknown keys, so adding a field never needs a migration.
 */
@Serializable
data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** When a date-only reminder rings. */
    val defaultTime: LocalTime = LocalTime.of(9, 0),
    /** Touch feedback in the UI; unrelated to a reminder's own VIBRATE action. */
    val haptics: Boolean = true,
    /**
     * The kind of trigger offered first when adding one. Null means "no favourite": the six
     * tiles come up in their usual order. Only the order and the mark change — every kind is
     * still one tap away, because the answer to "when?" is not the same twice running.
     */
    val defaultTriggerKind: TriggerKind? = null,
    /**
     * Or let the tiles sort themselves by what actually gets used, which is a favourite nobody
     * has to keep choosing. Wins over [defaultTriggerKind] when both are set, and the two are
     * offered as one row of answers, so that only happens to a settings file edited by hand.
     */
    val popularTriggersFirst: Boolean = false,
    /**
     * What "el finde" means to this person when they postpone something to it. Friday evening
     * by default: the weekend starts when the week stops asking, not on Saturday morning.
     */
    val weekendDay: DayOfWeek = DayOfWeek.FRIDAY,
    val weekendTime: LocalTime = LocalTime.of(20, 30),
    /**
     * And when it stops. Sunday evening: the lie-in is still the weekend's but the early night
     * is the week's, which is what makes a Sunday feel like a Sunday. Together with
     * [weekendDay]/[weekendTime] this is the span [AwakeHours] is read against — see [awakeOn].
     */
    val weekendEndDay: DayOfWeek = DayOfWeek.SUNDAY,
    val weekendEndTime: LocalTime = LocalTime.of(22, 0),
    /**
     * The hours this person is up, which is the window "at random during the day" draws from.
     * Ignored the moment a trigger is given a time of its own: an explicit hour is somebody
     * saying exactly when, and nothing here is allowed to argue with it.
     */
    val awake: AwakeHours = AwakeHours(),
    /**
     * A ring set off by a place ([ringsByPlace]) makes its noise inside the sleeping hours too —
     * the one exception to them (owner, 2026-11-18). On by default; off, places keep the night
     * like everything else.
     */
    val placesRingAtNight: Boolean = true,
    /** What's-new sheet bookkeeping: the last versionCode whose notes were shown. */
    val lastSeenVersionCode: Int = 0,
    /** Places named once and offered whole whenever a rule needs one: home, work, the gym. */
    @Serializable(with = TolerantPlaces::class)
    val savedPlaces: List<SavedPlace> = emptyList(),
    /**
     * Stretches of the day named once and offered wherever one is asked for: "a la hora de
     * comer", "por la tarde". The same idea as [savedPlaces] — a thing you answer over and over
     * is worth answering once — and, like a place, what a trigger keeps is the two times rather
     * than a reference, so renaming or deleting one never reaches back into a reminder.
     */
    @Serializable(with = TolerantWindows::class)
    val savedWindows: List<SavedWindow> = emptyList(),
    /**
     * What a blank reminder starts with. The old default is still the default; this is for
     * somebody who never wants a sound, or always wants the screen.
     */
    @Serializable(with = TolerantActions::class)
    val defaultActions: Set<Action> = DEFAULT_ACTIONS,
    /**
     * The same, for a blank **routine** (see `Routines.kt`): what its deadline does when the
     * span is up. Its own answer because a routine is a different kind of thing to be told
     * about — "hace tres semanas que no mueves el coche" is rarely a full-screen alarm.
     */
    @Serializable(with = TolerantActions::class)
    val routineActions: Set<Action> = DEFAULT_ACTIONS,
    /** Reminders kept by shape, under a name: see [Preset]. */
    @Serializable(with = TolerantPresets::class)
    val presets: List<Preset> = emptyList(),
    /** Phrases dismissed from the "or reuse one" offers; the reminders that used them stay. */
    val hiddenTexts: List<String> = emptyList(),
    /**
     * The little the app has to remember about tags themselves: see [TagPref]. Everything else
     * about a tag is read off the reminders wearing it.
     */
    val tagPrefs: List<TagPref> = emptyList(),
    /**
     * What "the next day" means: the hour a recurrence measured in days, weeks or months lands
     * on. Never earlier — a reminder dealt with at midnight comes back in the morning, not at
     * one minute past.
     */
    val dayStart: LocalTime = DEFAULT_DAY_START,
    /**
     * The hour "por la tarde" stands for, and "por la noche": with [dayStart] for the morning,
     * the three parts of a day as this person keeps them ([DayParts], 0.136.0). Read by the words
     * of a reminder, by the quick chips under "Cuándo" and by the snoozes that name a part of
     * the day.
     */
    val afternoon: LocalTime = DEFAULT_AFTERNOON,
    val evening: LocalTime = DEFAULT_EVENING,
    /**
     * How contacts are told about, per kind (see `Contacts.kt`): on which days, inside which
     * stretch of them, and every how many months somebody close and somebody sporadic comes
     * round. **Every contact follows these**, including the ones already written — except what
     * was changed by hand on a contact itself. No days at all is a kind never told about.
     */
    val workContacts: ContactSchedule = DEFAULT_WORK_CONTACTS,
    val personalContacts: ContactSchedule = DEFAULT_PERSONAL_CONTACTS,
    /** Recurrences kept under a name, plus the four everybody needs before they need any others. */
    val recurrencePresets: List<RecurrencePreset> = defaultRecurrencePresets(),
    /**
     * Say so when the place watch reads the phone's location more than
     * [PlaceWatchPolicy.BUSY_POLLS] times in an hour. Off by default: it is a notification about
     * the app's own behaviour, which is a thing to go looking for and not a thing to be handed.
     */
    val busyWatchNotice: Boolean = false,
    /**
     * What a reminder feels like: how hard it buzzes and whether it buzzes in one stretch. The
     * default is what the app did before there was a choice, so nobody's phone changes
     * character by updating. See [waveformFor] for the minute it is capped at.
     */
    val vibration: VibrationPattern = VibrationPattern(),
    /**
     * What a reminder sounds like: the phone's own alarm tone, one of the app's chimes, or a
     * file. The phone's by default, and deliberately — the chimes are *subtler* than an alarm
     * tone, and changing what somebody's alarm sounds like without asking is how an alarm gets
     * slept through. They are one tap away in Settings.
     */
    @Serializable(with = TolerantSound::class)
    val alertSound: AlertSound = AlertSound.System,
    /**
     * A second tone for the reminders that keep asking ([Action.SOUND_UNTIL_ANSWERED]), or null
     * to use [alertSound] for both.
     *
     * Null and not a default of its own, because the two are not equal choices: one of them is
     * *the* sound and the other is a distinction somebody draws on purpose. A default would also
     * have quietly changed what half of everybody's reminders sound like on the update, which is
     * the one thing an alarm is never allowed to do. See [soundFor].
     */
    @Serializable(with = TolerantSoundOrNull::class)
    val insistentSound: AlertSound? = null,
    /**
     * For [Action.SOUND_UNTIL_ANSWERED]: how many times the tone sounds back to back each time it
     * alerts, and how many minutes apart the alerts are. Until 0.154.0 the first was how many
     * alerts; that is [soundRounds] now, and a stored number keeps its value and takes the new
     * reading — "3" was three alerts and is three tones in a row, beside three alerts by default.
     */
    val soundPlays: Int = SoundLimits.DEFAULT_PLAYS,
    val soundGapMinutes: Int = SoundLimits.DEFAULT_GAP_MINUTES,
    /** How many times an insistent reminder alerts at most (0.154.0); see [SoundLimits]. */
    val soundRounds: Int = SoundLimits.DEFAULT_ROUNDS,
    /**
     * Two full-screen reminders within moments of each other: one after the other (the next
     * appears the instant the first is answered) or all at once, the screen split into a
     * strip per reminder. Sequential by default: it is what a single alert already looks
     * like, and nothing changes under a thumb that is mid-answer.
     */
    val alertStacking: AlertStacking = AlertStacking.SEQUENTIAL,
    /**
     * The privacy guard (0.226.0): a full-screen reminder comes up with its words covered, and
     * nothing on it answers — Silence excepted — until they are tapped open, so whoever is beside
     * the phone does not read them first. Only the full screen: a notification is Android's to
     * draw, and its lock-screen copy already follows the system's own "contenido sensible".
     * Off by default: a cover is one more tap on an alarm, and that is somebody's own call.
     */
    val alertPrivacy: Boolean = false,
    /**
     * Check for and download updates only where the data is not being paid for by the megabyte.
     * The APK is fifty megabytes; the check itself is a hundred bytes, but downloading what it
     * finds is what somebody notices on their bill. "Buscar ahora" is always allowed: a tap is
     * somebody deciding for themselves.
     */
    val updatesWifiOnly: Boolean = false,
    /**
     * Which stream of builds this phone follows. See [UpdateChannel].
     *
     * [UpdateChannel.BETA] by default, and that is what makes the migration onto channels cost
     * nothing: an install that predates them reads the default and is already where it was.
     */
    val updateChannel: UpdateChannel = UpdateChannel.BETA,
    /**
     * Send a reminder's sound to the headphones when any are connected, instead of letting it
     * out of the phone's own speaker as an alarm otherwise would. On, because somebody wearing
     * headphones is the person most likely to miss the speaker — and off is the honest setting
     * for anybody whose earbuds live in a drawer, where a reminder would play to nobody.
     */
    val alertToHeadphones: Boolean = true,
    /**
     * How long the safety net waits before saying anything, and what shapes it will not be
     * armed on at all. See [SafetyNetSettings], which holds the whole of the reasoning.
     */
    val safetyNet: SafetyNetSettings = SafetyNetSettings(),
    /** How long [Snooze.CUSTOM] is: the one snooze length that is the person's own. */
    val snoozeCustomMinutes: Int = DEFAULT_SNOOZE_MINUTES,
    /**
     * The two offers on the notification, which has room for no more (three actions, and
     * "hecho" is one). What the alert screen offers is [hiddenSnoozes]' business, not this one's.
     *
     * **Names, not the enum.** A settings blob is decoded all at once, so an unreadable member
     * here — a vault taken to an older build, a name that changes one day — would not cost a
     * snooze offer, it would reset every setting there is. Read back through
     * [notificationOffers], which drops what it does not recognise. One of the person's own
     * ([customSnoozes]) may be here too, under its key.
     */
    val notificationSnoozes: List<String> = DEFAULT_NOTIFICATION_SNOOZES.map { it.name },
    /**
     * The snooze offers kept off the alert and behind "a otro momento" instead, by name — and
     * [SNOOZE_PLACES] for the place answers as one. Names and not the enum, for the reason
     * [notificationSnoozes] is: one this build does not know hides nothing. See [snoozeBoard].
     */
    val hiddenSnoozes: Set<String> = emptySet(),
    /** How many times each offer has been taken: what orders the ones behind "a otro momento". */
    val snoozeUses: Map<String, Int> = emptyMap(),
    /**
     * The snoozes that are the person's own — "esta noche", "mañana por la tarde", "dentro de 3
     * días" — each as the key that says what it is ([SnoozeSpec.key]), in the order they were
     * added. Keys and not objects, for the reason [notificationSnoozes] are names: one this build
     * cannot read is not an offer ([snoozeSpecOf]), and costs nothing else.
     */
    val customSnoozes: List<String> = emptyList(),
    /**
     * The alert problems Home's strip has been told "not now" about, by name. Cleared whenever
     * everything is granted, so a phone fixed and then broken again is told again.
     */
    val dismissedAlertProblems: Set<String> = emptySet(),
    /**
     * Home's cards down to a line each: the words, a row of small glyphs for what rings them
     * and what they do, and the tags. It is a way of *reading the list* rather than a way of
     * reading a reminder — thirty cards at full height is a lot of scrolling to answer "what
     * have I got on" — so it is a preference and not a per-reminder anything, and either card
     * can still be opened out on its own where the list is not the question.
     */
    val compactHome: Boolean = false,
    /**
     * The same fold on the routines: a routine down to its words and the track of its plazo.
     *
     * Its own flag rather than [compactHome] because the two lists are read for different
     * things — Home is "what have I got on today", the routines are "what is owed" — and
     * somebody who wants one folded away has said nothing about the other.
     */
    val compactRoutines: Boolean = false,
    /**
     * Whether the notice about what this app is has been silenced for good.
     *
     * False by default, and that is what makes it appear on a phone that already has the app:
     * the flag arrives absent, reads as false, and the notice is shown until somebody turns it
     * off deliberately. Pressing "OK" does not set it — see [dev.rwilco.ui.Disclaimer].
     */
    val disclaimerRead: Boolean = false,
    /**
     * The milestones earned (0.150.0), each once and for good: see `Achievements.kt` for why they
     * are kept rather than worked out. Read one by one, so an unknown family drops only itself.
     */
    @Serializable(with = TolerantUnlocks::class)
    val achievements: List<Unlocked> = emptyList(),
    /** A quiet line of encouragement on Home, under what fires next (0.151.0, `Cheers.kt`). */
    val cheerLine: Boolean = true,
    /** And a silent notification every two or three days, when there is something new to say. */
    val cheerNotifications: Boolean = true,
    /**
     * What the person put right in a dictation by hand (0.190.0), to be put right the same way
     * next time: the word before and the word as heard, folded ("a visto") → as written ("Vito").
     * See `Vocabulary.kt`.
     */
    val voiceFixes: Map<String, String> = emptyMap(),
)

/** How the alert screen holds more than one reminder. See [AppSettings.alertStacking]. */
@Serializable
enum class AlertStacking { SEQUENTIAL, STRIPS }

/** Nine in the morning, until somebody says otherwise. */
val DEFAULT_DAY_START: LocalTime = LocalTime.of(9, 0)
