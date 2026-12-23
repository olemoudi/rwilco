package dev.rwilco.ui.editor

import dev.rwilco.model.DayTiming
import dev.rwilco.model.LinkedReminder
import dev.rwilco.model.OFFERED_KINDS
import dev.rwilco.model.dayTimingOf
import dev.rwilco.model.Action
import dev.rwilco.model.toggling
import dev.rwilco.model.Condition
import dev.rwilco.model.Closeness
import dev.rwilco.model.ContactKind
import dev.rwilco.model.ContactSchedule
import dev.rwilco.model.DayWindow
import dev.rwilco.model.DEFAULT_PERSONAL_CONTACTS
import dev.rwilco.model.DEFAULT_WORK_CONTACTS
import dev.rwilco.model.RecurrenceUnit
import dev.rwilco.model.monthsFor
import java.time.DayOfWeek
import dev.rwilco.model.Deadline
import dev.rwilco.model.AppSettings
import dev.rwilco.model.DayParts
import dev.rwilco.model.SnoozeBoard
import dev.rwilco.model.snoozeBoard
import dev.rwilco.model.DayShape
import dev.rwilco.model.DEFAULT_ACTIONS
import dev.rwilco.model.MAX_PRESET_NAME
import dev.rwilco.model.MAX_TEXT_LENGTH
import dev.rwilco.model.Preset
import dev.rwilco.model.Recurrence
import dev.rwilco.model.planAsked
import dev.rwilco.model.isPlan
import dev.rwilco.model.isRoutine
import dev.rwilco.model.VoucherRecord
import dev.rwilco.model.resetsRoutine
import dev.rwilco.model.withConfirm
import dev.rwilco.model.Evidence
import dev.rwilco.model.countsFromRinging
import dev.rwilco.model.ROUTINE_KINDS
import dev.rwilco.model.SafetyNetSettings
import dev.rwilco.model.RecurrencePreset
import dev.rwilco.model.Reminder
import dev.rwilco.model.nextPresetColor
import dev.rwilco.model.RuleMatch
import dev.rwilco.model.FiringEvent
import dev.rwilco.model.ReminderStats
import dev.rwilco.model.SavedPlace
import dev.rwilco.model.SavedWindow
import dev.rwilco.model.Status
import dev.rwilco.model.Trigger
import dev.rwilco.model.TriggerKind
import dev.rwilco.model.TriggerRule
import dev.rwilco.model.ValidationError
import dev.rwilco.model.asRepeat
import dev.rwilco.model.clearCountdowns
import dev.rwilco.model.conditions
import dev.rwilco.model.withConditions
import dev.rwilco.model.isMoment
import dev.rwilco.model.kind
import dev.rwilco.model.settleDays
import dev.rwilco.model.startCountdowns
import dev.rwilco.model.normalizeTag
import dev.rwilco.model.validate
import dev.rwilco.model.ValidationWarning
import dev.rwilco.model.warnings
import java.time.Instant
import java.time.ZoneId
import java.time.LocalDate
import java.time.LocalTime
import dev.rwilco.model.DEFAULT_SNOOZE_MINUTES
import dev.rwilco.model.DEFAULT_DAY_START
import dev.rwilco.model.settleRelativeDates
import dev.rwilco.model.Understood
import dev.rwilco.model.roundExpiry
import dev.rwilco.model.deadlineApplies

/** What the editor is editing: the reminder minus its identity and bookkeeping. */
data class Draft(
    val text: String = "",
    val tags: List<String> = emptyList(),
    val rules: List<TriggerRule> = emptyList(),
    /** Only means anything with more than one rule; the editor hides the choice until then. */
    val ruleMatch: RuleMatch = RuleMatch.ANY,
    /** How it comes back after being dealt with. Asked for, never assumed. */
    val recurrence: Recurrence = Recurrence.None,
    val actions: Set<Action> = DEFAULT_ACTIONS,
    /** How long a set has to complete; only means anything under "todos" or "a la vez". */
    val deadline: Deadline? = null,
    /** Which kind of contact this is, when it is one at all (see `Contacts.kt`). */
    val contactKind: ContactKind? = null,
    /** How close, when it is a contact; null reads as close. */
    val contactCloseness: Closeness? = null,
    /** Whether a contact's cadence was set by hand, rather than following Settings. */
    val contactCadenceByHand: Boolean = false,
    /** A contact's days and window, when set by hand; null follows its kind's in Settings. */
    val contactDays: Set<DayOfWeek>? = null,
    val contactWindow: DayWindow? = null,
)

fun Reminder.toDraft() = Draft(
    text = text, tags = tags, rules = rules, ruleMatch = ruleMatch, actions = actions, recurrence = recurrence, deadline = deadline,
    contactKind = contactKind, contactCloseness = contactCloseness, contactCadenceByHand = contactCadenceByHand,
    contactDays = contactDays, contactWindow = contactWindow,
)

/** A contact is a routine wearing a kind: without the count, the draft is not one. */
private val Draft.isContact: Boolean get() = contactKind != null && recurrence is Recurrence.Since

/**
 * Note what is NOT carried over: the armed moment, which the scheduler writes again the instant
 * this is saved.
 *
 * **A snooze is carried, and only a change to the "when" drops it.** It used to go on every
 * save, and the argument was that editing re-decides when a reminder rings, so a "remind me in
 * ten minutes" from the old shape means nothing. That is true of an edit to the rules and false
 * of every other edit — a snooze is an *instant somebody chose* and it outranks the rules
 * anyway, so a typo fixed on a reminder put off until tomorrow silently un-answered it. What
 * that cost, from a real phone: the card left the section its snooze put it in and went to the
 * end of Home under "cuando ocurra", and the reminder went back to counting as rung-and-ignored,
 * so the safety net woke somebody at ten to seven about an alert they had answered the night
 * before. The caller decides ([EditorViewModel]); this only says what it is given.
 *
 * Two things are carried, and both have to be passed in because a save replaces the whole row.
 * [lastDealtAt] is not a firing's leftovers but the anchor every recurrence is measured from,
 * and dropping it to fix a typo either stops the reminder dead — with triggers there is nothing
 * left to count from until it is dealt with again — or throws its next moment back to the day it
 * was written. [lastFiredAt] is what makes a moment SPENT, and for an anchored recurrence it is
 * the only thing that does: its moment comes from an anchor that does not move until somebody
 * deals with the firing, so without the last ring an edit hands back a moment already gone —
 * on Home as "lo siguiente" in the past, and armed for an alarm that arrives at once.
 */
fun Draft.toReminder(
    id: String,
    createdAt: Instant,
    now: Instant,
    status: Status,
    lastDealtAt: Instant? = null,
    lastFiredAt: Instant? = null,
    /** A moment already dealt with ahead of time stays dealt with across an edit. */
    dealtThrough: Instant? = null,
    /**
     * The round under way, and which rule the last ring was. Both are indices into the rules,
     * so the caller hands them over only while the rules are the ones they were counted
     * against; a text fixed on "al llegar a casa, y a las 21:00" after the arrival must not
     * put the arrival back on the list, and a place that rang must not read as a sibling's ring.
     */
    firedRules: Set<Int> = emptySet(),
    lastFiredRule: Int? = null,
    /** The net's one word about the firing at hand was said; an edit does not make it say it twice. */
    nudgedAt: Instant? = null,
    /** A routine's last question stands across an edit, or a typo fixed would have it asked again at once. */
    askedAt: Instant? = null,
    /** And so does the moment a pause was lifted: an edit is not a pause taken back. */
    resumedAt: Instant? = null,
    /** Nor a pause begun: a routine edited while it rests goes on resting, count frozen. */
    pausedAt: Instant? = null,
    pausedUntil: LocalDate? = null,
    /** The answer somebody already gave to a ring: kept unless this edit re-decided the "when". */
    snoozedUntil: Instant? = null,
    snoozedToPlace: Trigger.Location? = null,
    /** Left to its own rules: the rules are what this edit changes, so the answer stands across any of it. */
    snoozedToRules: Boolean = false,
    /**
     * When the deadline on the round under way runs out: carried while the round survives the
     * edit, and worked out again by the caller when it does not (see [EditorViewModel.save]).
     */
    expiresAt: Instant? = null,
    /** Where and how the day is shaped, for a date left to the day: see [settleDays]. */
    zone: ZoneId,
    shape: DayShape = DayShape.DEFAULT,
): Reminder = Reminder(
    id = id,
    text = text.trim(),
    tags = tags,
    // A countdown that has not started begins now; one already ticking keeps its own start, so
    // fixing a typo does not put half an hour back on the clock. A date left to the day is
    // drawn from what is left of it, or "hoy a cualquier hora" saved in the evening was born
    // overdue.
    rules = settleDays(startCountdowns(settleRelativeDates(rules, now, zone, shape), now), now, zone, shape),
    ruleMatch = ruleMatch,
    actions = actions,
    recurrence = recurrence,
    // A contact is a routine wearing a kind: lose the count and it is not one any more, so the
    // kind goes with it rather than sitting on a shape that cannot carry it — and so does
    // everything else only a contact has.
    contactKind = contactKind.takeIf { isContact },
    contactCloseness = contactCloseness.takeIf { isContact },
    contactCadenceByHand = contactCadenceByHand && isContact,
    contactDays = contactDays.takeIf { isContact },
    contactWindow = contactWindow.takeIf { isContact },
    status = status,
    createdAt = createdAt,
    updatedAt = now,
    lastDealtAt = lastDealtAt,
    lastFiredAt = lastFiredAt,
    dealtThrough = dealtThrough,
    firedRules = firedRules,
    lastFiredRule = lastFiredRule,
    nudgedAt = nudgedAt,
    askedAt = askedAt,
    resumedAt = resumedAt,
    pausedAt = pausedAt,
    pausedUntil = pausedUntil,
    snoozedUntil = snoozedUntil,
    snoozedToPlace = snoozedToPlace,
    snoozedToRules = snoozedToRules,
    deadline = deadline,
    expiresAt = expiresAt,
)

/** A routine another one can count as: its id and its words. */
data class RoutineChoice(val id: String, val text: String)

/** What is open on top of the editor. State, not navigation: it must survive rotation. */
sealed interface EditorSheet {
    data object None : EditorSheet
    data object PickKind : EditorSheet

    /**
     * Configuring a trigger; [index] is null when adding, otherwise the row being edited.
     * [vouches] is a routine's place that counts as done (0.217.0): added from «Se marca sola
     * cuando…», or a rule with [TriggerRule.resets] being edited.
     */
    data class Configure(val kind: TriggerKind, val index: Int?, val initial: Trigger?, val vouches: Boolean = false) : EditorSheet

    /** What kind of evidence to add to a routine (0.217.0). */
    data object PickEvidence : EditorSheet

    /** Which other routine counts as this one ([dev.rwilco.model.Evidence.OtherRoutine]). */
    data object PickRoutine : EditorSheet

    /** Which paired device counts as having done it ([dev.rwilco.model.Evidence.Bluetooth]). */
    data object PickBluetooth : EditorSheet

    /** Which app's time on screen counts ([dev.rwilco.model.Evidence.AppUse]). */
    data object PickApp : EditorSheet

    /** Whose call counts ([dev.rwilco.model.Evidence.Call]). */
    data object PickCall : EditorSheet

    /** Which movement counts ([dev.rwilco.model.Evidence.Activity]). */
    data object PickActivity : EditorSheet

    /** A restriction on the rule at [ruleIndex]; [conditionIndex] is null when adding one. */
    data class ConfigureCondition(val ruleIndex: Int, val conditionIndex: Int?, val initial: Condition?) : EditorSheet

    /** The calendar in "Vuelve"; [initial] is the one set, or null when there is none yet. */
    data class ConfigureCalendar(val initial: Trigger.Repeat?, val suggested: DayTiming? = null) : EditorSheet

    /** A fence on that calendar — the same "y sólo si" a rule has; [index] null when adding. */
    data class ConfigureRecurrenceCondition(val index: Int?, val initial: Condition?) : EditorSheet

    /** The deadline on the set; [initial] is the one set, or null when there is none yet. */
    data class ConfigureDeadline(val initial: Deadline?) : EditorSheet
}

data class EditorUiState(
    val loaded: Boolean = false,
    val isNew: Boolean = true,
    /** Opened on a finished reminder: a save puts it back on the list, and the form says so (0.94.0). */
    val revives: Boolean = false,
    /**
     * The row this form was opened on, as it stood then; null for anything new. Not part of the
     * draft — nothing here is edited — but what [rowToSave] carries across the edit is read off
     * it, so the line over "Guardar" can say "en pausa" or "pospuesto hasta…" (0.132.0).
     */
    val existing: Reminder? = null,
    val draft: Draft = Draft(),
    /** What was loaded (or the blank draft): the yardstick for "unsaved changes". */
    val initial: Draft = Draft(),
    /** Tags already in use, most-used-recently first. */
    val existingTags: List<String> = emptyList(),
    /** Reminder texts written before, most-used-recently first: the offer instead of a keyboard. */
    val suggestedTexts: List<String> = emptyList(),
    /**
     * And once there are letters in the field, the ones those letters are on their way to
     * ([dev.rwilco.model.textsMatching]): the offer used to vanish with the first keystroke.
     */
    val matchingTexts: List<String> = emptyList(),
    val sheet: EditorSheet = EditorSheet.None,
    val previewing: Boolean = false,
    /** Errors are only shown once a save was attempted; before that the form stays quiet. */
    val showErrors: Boolean = false,
    /** The "discard changes?" dialog; state so a rotation does not lose it. */
    val confirmingDiscard: Boolean = false,
    val defaultTime: LocalTime = LocalTime.of(9, 0),
    /** The hours this person is up: what "at random during the day" is drawn from. */
    val dayShape: DayShape = DayShape.DEFAULT,
    /** How long the custom snooze is, for the preview's buttons to read the way the real screen will. */
    val snoozeCustomMinutes: Int = DEFAULT_SNOOZE_MINUTES,
    /** Which snooze offers the real alert shows, so the preview shows those and no others. */
    val snoozeBoard: SnoozeBoard = snoozeBoard(AppSettings()),
    /**
     * Where "the next day" lands. Every other caller of nextFire passes it; without it the
     * editor's "Suena…" line answered 09:00 for a recurrence that rings at whatever hour the
     * settings say the day starts at.
     */
    val dayStart: LocalTime = DEFAULT_DAY_START,
    /** The hours "por la mañana", "por la tarde" and "por la noche" stand for, for the words and the quick chips. */
    val dayParts: DayParts = DayParts(),
    /** What the safety net waits for, so the card can say it in this reminder's own numbers. */
    val safetyNetSettings: SafetyNetSettings = SafetyNetSettings(),
    /** The kind the picker offers first, from the settings; null when there is no favourite. */
    val defaultKind: TriggerKind? = null,
    /** The order the six tiles come up in: their usual one, or what gets used most. */
    val kindOrder: List<TriggerKind> = OFFERED_KINDS,
    /** The "when"s used before, best first, already re-hung on now. */
    val suggestedTriggers: List<Trigger> = emptyList(),
    /** What the words themselves say about when, if anything; see [understoodOffer]. */
    val understood: Understood? = null,
    /** The places kept by name in Settings, offered whole in the place sheet. */
    val savedPlaces: List<SavedPlace> = emptyList(),
    /** The other routines, for "hacer otra rutina cuenta también" (0.217.0). */
    val otherRoutines: List<RoutineChoice> = emptyList(),
    /** What each thing that marks this routine done has done so far, by `voucherKey` (E3, 0.223.0). */
    val voucherRecords: Map<String, VoucherRecord> = emptyMap(),
    /** What has happened to this reminder, newest first; empty for a new one or a preset. */
    val history: List<FiringEvent> = emptyList(),
    /**
     * What that history comes to — the streak, the hechos, the first-time answers — or null for a
     * new reminder, a preset, and until it has been worked out (it arrives a beat after the form).
     */
    val stats: ReminderStats? = null,
    /** The stretches of the day kept by name, offered wherever one is asked for. */
    val savedWindows: List<SavedWindow> = emptyList(),
    /**
     * Whether what is being written is a preset rather than a reminder: same form, same four
     * parts, but nothing waiting to ring — and the words become the preset's name.
     */
    val asPreset: Boolean = false,
    /** What it was when the screen opened, so flipping the toggle counts as an unsaved change. */
    val initialAsPreset: Boolean = false,
    /** The preset being edited, when this screen was opened on one. */
    val editingPreset: Preset? = null,
    /** Everything ever written, for the panel that mends the offers; the chips show fewer. */
    val allTexts: List<String> = emptyList(),
    /**
     * Whether the panel that mends the phrases on offer is open.
     *
     * The tags used to have one of these too, reached the same way — by holding a chip. They
     * are administered from Home now (TagsPanel), where the row of them lives: a hold is a
     * gesture nobody finds, and it was the only door to renaming one (0.87.0).
     */
    val curatingTexts: Boolean = false,
    /** The recurrences kept under a name, most used first. */
    val recurrencePresets: List<RecurrencePreset> = emptyList(),
    /** What Settings say about each kind of contact: the defaults a contact's form follows. */
    val workContacts: ContactSchedule = DEFAULT_WORK_CONTACTS,
    val personalContacts: ContactSchedule = DEFAULT_PERSONAL_CONTACTS,
    /** The preset this reminder was started from, when it was: named on the screen. */
    val fromPresetName: String? = null,
    /**
     * A preset's default words, while one is being written. Empty means the reminders made from
     * it start blank with the keyboard up. Kept out of [draft] because a draft is a reminder in
     * waiting and this is not part of one.
     */
    val presetText: String = "",
    /** What it was on arrival, so typing into it counts as an unsaved change. */
    val initialPresetText: String = "",
    /**
     * Whether to put the cursor in the words and open the keyboard on arrival. True only when
     * a preset answered everything else: the offers below are not the fast path any more, and
     * the one thing left to do is type.
     */
    val focusText: Boolean = false,
) {
    val dirty: Boolean get() = draft != initial || asPreset != initialAsPreset || presetText != initialPresetText
    val errors: List<ValidationError> get() = validate(draft.text, draft.rules, draft.recurrence)
    val canSave: Boolean get() = errors.isEmpty()
}

/**
 * What the list of next moments over "Guardar" needs saying **after** it, which depends only on
 * the "Vuelve" behind it (see `UpcomingLine`). The moments themselves are the rules' own — the
 * walk pretends each one rang and asks again — so on their own they read as a schedule, and for
 * two of the three shapes that is not what they are.
 */
enum class UpcomingTail {
    /** Nothing to add: a recurrence that repeats on its own, so the list is the schedule. */
    NONE,

    /**
     * "…y así hasta que lo hagas · después vuelve cada X" (0.68.0): a span counted from the
     * "hecho" has no moments of its own until something is dealt with, so the list is the rules
     * going round, and without this it read as the span being missing.
     */
    UNTIL_DONE,

    /**
     * "…si no lo das por hecho antes" (0.140.0): with **no** "Vuelve" the first moment is the
     * one that is promised, and every one after it happens only while nobody has answered. Three
     * dates under a form that says "No repetir" read as a repetition — the one thing the person
     * had just said it was not.
     */
    UNLESS_DONE,
}

fun upcomingTail(recurrence: Recurrence, moments: Int): UpcomingTail = when {
    moments <= 1 -> UpcomingTail.NONE
    recurrence is Recurrence.After && !recurrence.countsFromRinging -> UpcomingTail.UNTIL_DONE
    recurrence == Recurrence.None -> UpcomingTail.UNLESS_DONE
    else -> UpcomingTail.NONE
}

/** What the form is called: the thing being written, and whether it is new. */
enum class EditorTitle { NEW, EDIT, NEW_PRESET, EDIT_PRESET, NEW_ROUTINE, EDIT_ROUTINE, NEW_CONTACT, EDIT_CONTACT }

/** The name of a form that has loaded. The words follow the thing: a routine's form is not "Nuevo recordatorio". */
fun editorTitle(state: EditorUiState): EditorTitle {
    val contact = state.draft.contactKind != null
    val routine = state.draft.recurrence is Recurrence.Since
    return when {
        state.asPreset && state.editingPreset != null -> EditorTitle.EDIT_PRESET
        state.asPreset -> EditorTitle.NEW_PRESET
        contact -> if (state.isNew) EditorTitle.NEW_CONTACT else EditorTitle.EDIT_CONTACT
        routine -> if (state.isNew) EditorTitle.NEW_ROUTINE else EditorTitle.EDIT_ROUTINE
        state.isNew -> EditorTitle.NEW
        else -> EditorTitle.EDIT
    }
}

/**
 * What the way the form was opened says about it, **before anything has been read** — or null
 * where only the row can say.
 *
 * The state is born blank and the load takes a moment, and for that moment every form was headed
 * "Nuevo recordatorio": an existing reminder's, a routine's, a preset's. The openings that carry
 * their own answer say it from the first frame; an existing row, a copy of one and a shape kept
 * under a name may each be a reminder, a routine or a contact, so they say nothing until the row
 * is in — a blank for two frames, never a title that was false (0.132.0).
 */
fun titleFromRoute(
    reminderId: String?,
    fromPresetId: String?,
    cloneOfId: String?,
    editPresetId: String?,
    newPreset: Boolean,
    routine: Boolean,
    contactKind: ContactKind?,
): EditorTitle? = when {
    editPresetId != null -> EditorTitle.EDIT_PRESET
    newPreset -> EditorTitle.NEW_PRESET
    reminderId != null || cloneOfId != null || fromPresetId != null -> null
    contactKind != null -> EditorTitle.NEW_CONTACT
    routine -> EditorTitle.NEW_ROUTINE
    else -> EditorTitle.NEW
}

/**
 * The toggle. Nothing else about the draft changes: a preset keeps all four parts — except
 * that a name has a shorter cap than a reminder's words, and it is applied here rather than
 * silently at the save (0.68.0).
 */
fun EditorUiState.setAsPreset(asPreset: Boolean): EditorUiState =
    copy(asPreset = asPreset, draft = if (asPreset) draft.copy(text = draft.text.take(MAX_PRESET_NAME)) else draft)

/** The words reminders made from this preset start with; empty for "ask me every time". */
fun EditorUiState.setPresetText(text: String): EditorUiState = copy(presetText = text.take(MAX_TEXT_LENGTH))

/** The draft as a preset — new when [existing] is null, otherwise that one rewritten. */
fun EditorUiState.toPreset(id: String, now: Instant, existing: Preset?, others: List<Preset>): Preset = Preset(
    id = id,
    name = draft.text.trim().take(MAX_PRESET_NAME),
    text = presetText.trim(),
    tags = draft.tags,
    // A shape holds the length of a countdown, never the moment it once landed on.
    rules = clearCountdowns(draft.rules),
    ruleMatch = draft.ruleMatch,
    actions = draft.actions,
    // A shape holds how often, never the day one routine happened to start on.
    recurrence = (draft.recurrence as? Recurrence.Since)?.copy(startsAt = null) ?: draft.recurrence,
    deadline = draft.deadline,
    // A preset keeps the colour it was given: it is how it is recognised, and a colour that
    // moves is worse than no colour at all.
    colorIndex = existing?.colorIndex ?: nextPresetColor(others),
    uses = existing?.uses ?: 0,
    lastUsedAt = existing?.lastUsedAt,
    createdAt = existing?.createdAt ?: now,
)

/**
 * The form as a `rwilco://new` link (0.225.0, «Copiar enlace»): its shape, the way a preset keeps
 * one — a countdown's length and not its start (`ReminderLinks.write` sees to that), a routine's
 * span and not the day this one began. On a preset the words are the ones its reminders start
 * with, not its name: the name labels a button on this phone, and the link is a reminder.
 */
fun EditorUiState.toLink(): LinkedReminder = LinkedReminder(
    text = (if (asPreset) presetText else draft.text).trim(),
    tags = draft.tags,
    rules = draft.rules,
    match = draft.ruleMatch,
    actions = draft.actions,
    recurrence = (draft.recurrence as? Recurrence.Since)?.copy(startsAt = null) ?: draft.recurrence,
    deadline = draft.deadline,
)

fun EditorUiState.withText(text: String): EditorUiState =
    copy(draft = draft.copy(text = text.take(if (asPreset) MAX_PRESET_NAME else MAX_TEXT_LENGTH)))

/**
 * The "when" read from the words, offered only while the form has not answered it another
 * way: a moment while there is no rule, a repeat while "Vuelve" still says no. Once it has been
 * taken — or answered through a sheet — the chip would be asking a question already answered.
 */
fun EditorUiState.understoodOffer(): Understood? = when (val read = understood) {
    null -> null
    is Understood.Once -> read.takeIf { draft.rules.isEmpty() }
    is Understood.Comes -> read.takeIf { draft.recurrence == Recurrence.None }
}

/** The chip's tap goes through the same doors a sheet's result does. */
fun EditorUiState.commitUnderstood(read: Understood): EditorUiState = when (read) {
    is Understood.Once -> commitTrigger(null, read.trigger)
    is Understood.Comes -> when (val recurrence = read.recurrence) {
        is Recurrence.Calendar -> commitCalendar(recurrence.repeat)
        else -> setRecurrence(recurrence)
    }
}

/** A tag on the draft comes off; one off the draft (or brand new) goes on. */
fun EditorUiState.toggleTag(tag: String): EditorUiState {
    val present = draft.tags.firstOrNull { it.equals(tag, ignoreCase = true) }
    val tags = if (present != null) draft.tags - present else draft.tags + tag
    return copy(draft = draft.copy(tags = tags))
}

/** Free text from the "new tag" field: normalised, and a no-op when blank or already on. */
fun EditorUiState.addTag(raw: String): EditorUiState {
    val tag = normalizeTag(raw) ?: return this
    if (draft.tags.any { it.equals(tag, ignoreCase = true) }) return this
    // Reuse the existing spelling so "compra" and "Compra" stay one tag across reminders.
    val spelling = existingTags.firstOrNull { it.equals(tag, ignoreCase = true) } ?: tag
    return copy(draft = draft.copy(tags = draft.tags + spelling))
}

/**
 * What "hecho" means for this one.
 *
 * Picking a routine ([Recurrence.Since]) changes what the rules are: questions, never a set
 * that rings. So the set's reading goes back to "cualquiera" and its deadline goes. A place
 * keeps the side of the line it was written with — a doorway ("al salir del garaje") or a state
 * ("si ya estoy en el garaje"), which is the one a phone that never crosses the line needs.
 */
fun EditorUiState.setRecurrence(recurrence: Recurrence): EditorUiState {
    if (recurrence !is Recurrence.Since) return copy(draft = draft.copy(recurrence = recurrence))
    // How often, picked here for a contact, is picked by hand: Settings stop reaching it. Only a
    // change of how often counts — the hour it lands on is nothing Settings say.
    val before = draft.recurrence as? Recurrence.Since
    val touched = draft.contactKind != null && (before == null || before.amount != recurrence.amount || before.unit != recurrence.unit)
    return copy(
        draft = draft.copy(
            recurrence = recurrence,
            ruleMatch = RuleMatch.ANY,
            deadline = null,
            contactCadenceByHand = draft.contactCadenceByHand || touched,
        ),
    )
}

/**
 * The rules on a routine that are not questions: a date, a range, a window, a countdown, a
 * draw — shapes that name one moment and then have nothing more to say ([ROUTINE_KINDS]). A
 * reminder turned into a routine keeps its rules, and the picker no longer offers these, so
 * one left on the form looks live and asks once, or never. Indices, for the row's warning.
 */
fun Draft.rulesNotQuestions(): List<Int> =
    if (recurrence !is Recurrence.Since) emptyList()
    else rules.indices.filter { rules[it].trigger.kind !in ROUTINE_KINDS }

/**
 * Whether saving [draft] over [before] is the edit that turns a reminder into a routine — the
 * one edit that sheds the old ring (`EditorViewModel.save`). A routine's deadline is its anchor
 * plus its span, and a moment at or before the last ring is spent; carried across, a ring given
 * last week put the first deadline behind it, and the routine never armed, never asked and
 * never got the net's word (the word had been said about that same ring).
 */
fun becomesRoutine(before: Reminder?, draft: Draft): Boolean =
    before != null && before.recurrence !is Recurrence.Since && draft.recurrence is Recurrence.Since

/**
 * Whether an edit left "the when" alone: the rules, how they combine, the recurrence and the
 * deadline. It is what decides whether a snooze survives the save ([rowToSave]), and what the
 * line over "Guardar" reads to say so before the button is pressed.
 */
fun whenUntouched(before: Reminder?, draft: Draft): Boolean =
    before != null &&
        before.rules == draft.rules &&
        before.ruleMatch == draft.ruleMatch &&
        before.recurrence == draft.recurrence &&
        before.deadline == draft.deadline

/**
 * What the line over "Guardar" has to say about the row beyond its next moments: the two things
 * an edit does not decide and the form never used to mention.
 */
sealed interface Standing {
    data object Plain : Standing

    /** Nothing rings until it is resumed — by hand, or by itself on [until] — whatever the rules on the form say. */
    data class Paused(val until: LocalDate? = null) : Standing

    /** Put off, and this edit leaves that answer where it is: the first moment IS the snooze. */
    data object SnoozeKept : Standing

    /** Put off until [until] or [place], and saving this edit takes that answer away. */
    data class SnoozeDropped(val until: Instant?, val place: Trigger.Location?) : Standing
}

/**
 * How [row] — what [rowToSave] would write — stands against the row the form was opened on.
 * A snooze already behind the clock is not one: it rang, and what is owed now is an answer.
 */
fun EditorUiState.standing(row: Reminder, now: Instant): Standing {
    if (asPreset) return Standing.Plain
    if (row.status == Status.PAUSED) return Standing.Paused(row.pausedUntil)
    val before = existing ?: return Standing.Plain
    val until = before.snoozedUntil?.takeIf { it.isAfter(now) }
    val place = before.snoozedToPlace
    if (until == null && place == null) return Standing.Plain
    val kept = row.snoozedUntil == before.snoozedUntil && row.snoozedToPlace == before.snoozedToPlace
    return if (kept) Standing.SnoozeKept else Standing.SnoozeDropped(until, place)
}

/**
 * The row a save writes, given the row as it stands — [before], null for a new reminder.
 *
 * Pure, and out of the ViewModel (0.132.0), because two things have to agree on it: the button
 * that writes it and the line over that button that says what will happen. The line used to be
 * worked out from a bare draft — written now, never dealt with, never rung, always active — so
 * a paused reminder's form promised "Suena mañana 09:00", one put off until Friday promised its
 * rule's own moment, and an existing routine's "Vence…" counted its three weeks from the second
 * the form opened. What the screen says and what is written come off the same function now.
 */
fun EditorUiState.rowToSave(before: Reminder?, draftId: String, now: Instant, zone: ZoneId): Reminder {
    val whenUntouched = whenUntouched(before, draft)
    // The round under way survives an edit that leaves the set alone — the rules, the
    // reading and the deadline — and its clock with it; anything else, or a reminder
    // brought back from "hecho", is a round starting now, and a window's close is
    // worked out again below for the day the round falls on. A timer's clock starts
    // with the round's first moment, and is nothing until then.
    val roundUntouched = before != null && before.status != Status.DONE &&
        before.rules == draft.rules &&
        before.ruleMatch == draft.ruleMatch &&
        before.deadline == draft.deadline
    val becomesRoutine = becomesRoutine(before, draft)
    val built = draft.toReminder(
        id = before?.id ?: draftId,
        createdAt = before?.createdAt ?: now,
        now = now,
        // Editing something already done brings it back; otherwise the status is not
        // the editor's business.
        status = if (before == null || before.status == Status.DONE) Status.ACTIVE else before.status,
        // The recurrence's anchor and the last ring survive an edit; the armed moment
        // does not. See Draft.toReminder.
        //
        // **Except across the edit that makes it a routine.** A routine's deadline is
        // `anchor + span`, and `recurrenceMoment` spends any moment at or before the
        // last ring — so a reminder that rang last week, turned into "cada 21 días
        // desde la última vez" today, had a first deadline older than its own last
        // ring: nothing armed, no questions (`awaitingAnswer` held), and the net cut
        // by the word it had already said. The ring, the round and the net's word
        // belonged to a reminder that no longer exists; the anchor ("hecho") stays.
        lastDealtAt = before?.lastDealtAt,
        lastFiredAt = before?.lastFiredAt.takeUnless { becomesRoutine },
        dealtThrough = before?.dealtThrough,
        // The round under way survives a typo; a change to the rules themselves is
        // the one edit that starts it again (the indices would name other rules).
        firedRules = if (before != null && before.rules == draft.rules && !becomesRoutine) before.firedRules else emptySet(),
        lastFiredRule = if (before != null && before.rules == draft.rules && !becomesRoutine) before.lastFiredRule else null,
        nudgedAt = before?.nudgedAt.takeUnless { becomesRoutine },
        askedAt = before?.askedAt,
        resumedAt = before?.resumedAt,
        pausedAt = before?.pausedAt,
        pausedUntil = before?.pausedUntil,
        // **Only a change to the "when" un-answers a snooze.** Somebody who put a ring
        // off until tomorrow has answered it; fixing a word in the text does not take
        // that back, and dropping it did two visible things — the card left the section
        // the snooze put it in for the bottom of Home, and the reminder read as
        // rung-and-ignored again, which is a safety net going off about an alert that
        // was answered. A change to the rules, the reading or the recurrence IS a
        // re-decision of when it rings, and there the old answer really is meaningless.
        snoozedUntil = if (whenUntouched) before?.snoozedUntil else null,
        snoozedToPlace = if (whenUntouched) before?.snoozedToPlace else null,
        // **Except "la próxima vez", which a new "when" does not make meaningless:** it outranks
        // nothing and says only that the ring was answered — whatever the rules now are, they
        // are what it was left to. Dropped, the ring read as owed again and the waiting card
        // came back over an answer given. Not across the edit that makes it a routine, whose
        // rules never ring (and whose last ring goes with it, above).
        snoozedToRules = before?.snoozedToRules == true && !becomesRoutine,
        expiresAt = if (roundUntouched) before?.expiresAt else null,
        zone = zone,
        shape = dayShape,
    )
    // «¿Cuándo lo haces?» survives an edit (0.224.0, the review): a typo fixed must not take back
    // a promise. Kept only while it is still a plan under the routine as saved — a new span that
    // puts the deadline before it makes it a put-off nobody asked for, so it goes.
    val plan = before?.plannedAt?.takeIf { built.isRoutine && (before.planAsked || built.isPlan(it, now, zone, dayStart)) }
    val kept = built.copy(plannedAt = plan)
    return if (roundUntouched) kept else kept.copy(expiresAt = kept.roundExpiry(now, zone, defaultTime, dayStart, dayShape))
}

/**
 * Which half of a life a contact belongs to; anything that is not one is left alone. A cadence
 * still following Settings follows the new kind's, as the saved contact would.
 */
fun EditorUiState.setContactKind(kind: ContactKind): EditorUiState {
    if (draft.contactKind == null) return this
    return copy(draft = draft.copy(contactKind = kind).withSettingsCadence(contactSchedule(kind)))
}

/** How close, which is what decides how often; the same rule about a cadence following Settings. */
fun EditorUiState.setContactCloseness(closeness: Closeness): EditorUiState {
    val kind = draft.contactKind ?: return this
    return copy(draft = draft.copy(contactCloseness = closeness).withSettingsCadence(contactSchedule(kind)))
}

/** "Volver a Ajustes" under the cadence: following them again, at the months they say now. */
fun EditorUiState.resetContactCadence(): EditorUiState {
    val kind = draft.contactKind ?: return this
    return copy(draft = draft.copy(contactCadenceByHand = false).withSettingsCadence(contactSchedule(kind)))
}

/**
 * A day on or off for this contact alone, starting from its kind's days in Settings. The last day
 * stays on: a contact told on no day at all is never told about, which is not what anybody means
 * by tapping a day off.
 */
fun EditorUiState.toggleContactDay(day: DayOfWeek): EditorUiState {
    val kind = draft.contactKind ?: return this
    val days = draft.contactDays ?: contactSchedule(kind).days
    val next = if (day in days) days - day else days + day
    if (next.isEmpty()) return this
    return copy(draft = draft.copy(contactDays = next))
}

/** The stretch of those days, for this contact alone. One with no length has no moment in it, and is refused. */
fun EditorUiState.setContactWindow(window: DayWindow): EditorUiState {
    if (draft.contactKind == null || window.from == window.to) return this
    return copy(draft = draft.copy(contactWindow = window))
}

/** "Volver a Ajustes" under the days: its kind's days and window again, and whatever Settings say from here on. */
fun EditorUiState.resetContactWhen(): EditorUiState = copy(draft = draft.copy(contactDays = null, contactWindow = null))

/** What Settings say about [kind], as they stood when the form opened. */
fun EditorUiState.contactSchedule(kind: ContactKind): ContactSchedule =
    if (kind == ContactKind.WORK) workContacts else personalContacts

/** The cadence Settings give this draft while it follows them; one set by hand is left as it is. */
private fun Draft.withSettingsCadence(schedule: ContactSchedule): Draft {
    if (contactCadenceByHand) return this
    val since = recurrence as? Recurrence.Since ?: return this
    return copy(recurrence = since.copy(amount = schedule.monthsFor(contactCloseness ?: Closeness.CLOSE), unit = RecurrenceUnit.MONTHS))
}

/**
 * Where a routine's count starts: null is "ahora mismo" — the day it is written — and a moment
 * is the one somebody picked. Only a routine has the question; anything else is left alone.
 */
fun EditorUiState.setRoutineStart(startsAt: Instant?): EditorUiState {
    val since = draft.recurrence as? Recurrence.Since ?: return this
    return copy(draft = draft.copy(recurrence = since.copy(startsAt = startsAt)))
}

/**
 * Whether a routine's places that count as done count each on its own (null) or only all
 * together, inside this many minutes (0.216.0, `AllPlaces.kt`). Only a routine has the question.
 */
/** "Lo ideal" under a routine's span (D4): null is the fixed span; anything not below the limit is too. */
fun EditorUiState.setIdealAmount(amount: Int?): EditorUiState {
    val since = draft.recurrence as? Recurrence.Since ?: return this
    return copy(draft = draft.copy(recurrence = since.copy(idealAmount = amount?.takeIf { it in 1 until since.amount })))
}

fun EditorUiState.setAllPlacesWithin(minutes: Int?): EditorUiState {
    val since = draft.recurrence as? Recurrence.Since ?: return this
    return copy(draft = draft.copy(recurrence = since.copy(allPlacesWithinMinutes = minutes?.takeIf { it > 0 })))
}

/**
 * The calendar sheet, opened on whatever is already set — including a legacy "el cuarto
 * miércoles", which opens as the calendar it always was and is written back as one.
 */
fun EditorUiState.openCalendar(): EditorUiState =
    copy(sheet = EditorSheet.ConfigureCalendar(draft.recurrence.asRepeat(), dayTimingOf(draft.rules)))

/** The sheet's result. The fences already on the calendar stay on it. */
fun EditorUiState.commitCalendar(repeat: Trigger.Repeat): EditorUiState = copy(
    draft = draft.copy(recurrence = Recurrence.Calendar(repeat, draft.recurrence.conditions)),
    sheet = EditorSheet.None,
)

fun EditorUiState.addRecurrenceCondition(): EditorUiState =
    copy(sheet = EditorSheet.ConfigureRecurrenceCondition(null, null))

fun EditorUiState.editRecurrenceCondition(index: Int): EditorUiState {
    val condition = draft.recurrence.conditions.getOrNull(index) ?: return this
    return copy(sheet = EditorSheet.ConfigureRecurrenceCondition(index, condition))
}

fun EditorUiState.removeRecurrenceCondition(index: Int): EditorUiState =
    withRecurrenceConditions { it.filterIndexed { at, _ -> at != index } }

/**
 * A fence taken off the calendar, back where it was — while "Vuelve" is still a calendar, which
 * is the only shape that carries one ([withConditions] leaves every other alone, and the undo
 * outlives whatever was picked since). See [restoreCondition].
 */
fun EditorUiState.restoreRecurrenceCondition(index: Int, condition: Condition): EditorUiState {
    if (draft.recurrence !is Recurrence.Calendar || condition in draft.recurrence.conditions) return this
    return withRecurrenceConditions { conditions -> conditions.toMutableList().apply { add(index.coerceIn(0, size), condition) } }
}

fun EditorUiState.commitRecurrenceCondition(index: Int?, condition: Condition): EditorUiState =
    withRecurrenceConditions { conditions ->
        if (index != null && index in conditions.indices) {
            conditions.mapIndexed { at, existing -> if (at == index) condition else existing }
        } else {
            conditions + condition
        }
    }.copy(sheet = EditorSheet.None)

private fun EditorUiState.withRecurrenceConditions(
    transform: (List<Condition>) -> List<Condition>,
): EditorUiState =
    copy(draft = draft.copy(recurrence = draft.recurrence.withConditions(transform(draft.recurrence.conditions))))

/**
 * Changing how the rules combine starts the round over: what had already happened under ALL was
 * an answer to a different question, and carrying it into the new shape would ring something
 * half-satisfied by history.
 */
fun EditorUiState.setRuleMatch(match: RuleMatch): EditorUiState =
    // A routine's rules do not combine — each is its own question — so there is nothing to set.
    if (draft.recurrence is Recurrence.Since) this
    else copy(
        draft = draft.copy(
            ruleMatch = match,
            // A timer has no "first trigger" under "a la vez" and the sheet does not offer one
            // there; a value the form cannot show is not a value worth saving.
            deadline = draft.deadline.takeUnless { it is Deadline.Timer && match == RuleMatch.TOGETHER },
        ),
    )

fun EditorUiState.openDeadline(): EditorUiState = copy(sheet = EditorSheet.ConfigureDeadline(draft.deadline))

fun EditorUiState.commitDeadline(deadline: Deadline): EditorUiState =
    copy(draft = draft.copy(deadline = deadline), sheet = EditorSheet.None)

fun EditorUiState.clearDeadline(): EditorUiState = copy(draft = draft.copy(deadline = null))

/**
 * A cleared deadline, back — onto a set it still applies to ([deadlineApplies]: two rules or
 * more, not "cualquiera", and no timer under "a la vez"), and never over one set by hand since.
 * A value the form cannot show is not a value worth putting back.
 */
fun EditorUiState.restoreDeadline(deadline: Deadline): EditorUiState =
    if (draft.deadline != null || !deadlineApplies(deadline, draft.rules, draft.ruleMatch)) this
    else copy(draft = draft.copy(deadline = deadline))

/**
 * A tile on or off — except that the two sound tiles are one choice. Asking for a sound once
 * and also for it until somebody answers is asking for two contradictory things, so turning on
 * either puts the other away rather than leaving the reminder to be interpreted later.
 */
fun EditorUiState.toggleAction(action: Action): EditorUiState =
    copy(draft = draft.copy(actions = draft.actions.toggling(action)))

fun EditorUiState.openKindPicker(): EditorUiState = copy(sheet = EditorSheet.PickKind)

fun EditorUiState.pickKind(kind: TriggerKind): EditorUiState =
    copy(sheet = EditorSheet.Configure(kind, index = null, initial = null))

fun EditorUiState.editTrigger(index: Int): EditorUiState {
    val rule = draft.rules.getOrNull(index) ?: return this
    return copy(sheet = EditorSheet.Configure(rule.trigger.kind, index, rule.trigger, vouches = rule.resetsRoutine))
}

/** «Añadir» on «Se marca sola cuando…»: what kind of evidence. */
fun EditorUiState.openEvidencePicker(): EditorUiState = copy(sheet = EditorSheet.PickEvidence)

/** A place that counts as done, being added: the place sheet, as evidence. */
fun EditorUiState.openEvidencePlace(): EditorUiState = copy(sheet = EditorSheet.Configure(TriggerKind.PLACE, index = null, initial = null, vouches = true))

fun EditorUiState.openRoutinePicker(): EditorUiState = copy(sheet = EditorSheet.PickRoutine)

/** The routine's evidence as it stands, rewritten by [change]; anything that is not a routine is left alone. */
private fun EditorUiState.withEvidence(change: (List<Evidence>) -> List<Evidence>): EditorUiState {
    val since = draft.recurrence as? Recurrence.Since ?: return this
    return copy(draft = draft.copy(recurrence = since.copy(evidence = change(since.evidence))))
}

/**
 * "Hacer «[text]» cuenta también": another routine as evidence, counting by itself. Naming the
 * same routine twice keeps the one already there. Closes the sheet.
 */
fun EditorUiState.addRoutineEvidence(routineId: String, text: String, newId: String): EditorUiState =
    withEvidence { list ->
        if (list.any { it is Evidence.OtherRoutine && it.routineId == routineId }) list
        else list + Evidence.OtherRoutine(id = newId, routineId = routineId, text = text)
    }.copy(sheet = EditorSheet.None)

fun EditorUiState.openBluetoothPicker(): EditorUiState = copy(sheet = EditorSheet.PickBluetooth)

/**
 * "Conectado a «[name]» al menos [minutes]": a paired device as evidence, counting by itself. The
 * same device picked again replaces its length rather than adding a second row. Closes the sheet.
 */
fun EditorUiState.addBluetoothEvidence(address: String, name: String, minutes: Int, newId: String): EditorUiState =
    withEvidence { list ->
        val same = list.indexOfFirst { it is Evidence.Bluetooth && it.address.equals(address, ignoreCase = true) }
        if (same >= 0) list.mapIndexed { i, it -> if (i == same) (it as Evidence.Bluetooth).copy(minMinutes = minutes.coerceAtLeast(0), name = name) else it }
        else list + Evidence.Bluetooth(id = newId, address = address, name = name, minMinutes = minutes.coerceAtLeast(0))
    }.copy(sheet = EditorSheet.None)

fun EditorUiState.openAppPicker(): EditorUiState = copy(sheet = EditorSheet.PickApp)

fun EditorUiState.openCallPicker(): EditorUiState = copy(sheet = EditorSheet.PickCall)

/**
 * "[minutes] en [appName]": an app as evidence, **asking first** — an app opened is likelier than
 * a device connected to be something other than the deed. The same app again replaces its length.
 */
fun EditorUiState.addAppEvidence(packageName: String, appName: String, minutes: Int, newId: String): EditorUiState =
    withEvidence { list ->
        val same = list.indexOfFirst { it is Evidence.AppUse && it.packageName == packageName }
        if (same >= 0) list.mapIndexed { i, it -> if (i == same) (it as Evidence.AppUse).copy(minMinutes = minutes.coerceAtLeast(0)) else it }
        else list + Evidence.AppUse(id = newId, packageName = packageName, appName = appName, minMinutes = minutes.coerceAtLeast(0), confirm = true)
    }.copy(sheet = EditorSheet.None)

/**
 * "Una llamada con [name] de al menos [minutes]": a call as evidence, counting by itself. The same
 * person picked again (by name) gains the number rather than a second row.
 */
fun EditorUiState.addCallEvidence(name: String, number: String, minutes: Int, newId: String): EditorUiState =
    withEvidence { list ->
        val same = list.indexOfFirst { it is Evidence.Call && it.name == name }
        val seconds = minutes.coerceAtLeast(1) * 60
        if (same >= 0) {
            list.mapIndexed { i, it ->
                if (i != same) it else (it as Evidence.Call).let { call -> call.copy(numbers = (call.numbers + number).distinct(), minSeconds = seconds) }
            }
        } else {
            list + Evidence.Call(id = newId, numbers = listOf(number), name = name, minSeconds = seconds)
        }
    }.copy(sheet = EditorSheet.None)

fun EditorUiState.openActivityPicker(): EditorUiState = copy(sheet = EditorSheet.PickActivity)

/**
 * "[movement] al menos [minutes]": a movement as evidence, **asking first** — the phone's reading
 * of how it is being moved is a guess. The same movement again replaces its length.
 */
fun EditorUiState.addActivityEvidence(movement: dev.rwilco.model.ActivityKind, minutes: Int, newId: String): EditorUiState =
    withEvidence { list ->
        val length = minutes.coerceAtLeast(1)
        val same = list.indexOfFirst { it is Evidence.Activity && it.movement == movement }
        if (same >= 0) list.mapIndexed { i, it -> if (i == same) (it as Evidence.Activity).copy(minMinutes = length) else it }
        else list + Evidence.Activity(id = newId, movement = movement, minMinutes = length, confirm = true)
    }.copy(sheet = EditorSheet.None)

fun EditorUiState.removeEvidence(id: String): EditorUiState = withEvidence { list -> list.filterNot { it.id == id } }

/** A removed piece of evidence, back where it was. */
fun EditorUiState.restoreEvidence(index: Int, evidence: Evidence): EditorUiState =
    withEvidence { list -> list.toMutableList().apply { add(index.coerceIn(0, size), evidence) } }

/** Count by itself, or ask first ([Evidence.confirm]). */
fun EditorUiState.setEvidenceConfirm(id: String, confirm: Boolean): EditorUiState =
    withEvidence { list -> list.map { if (it.id == id) it.withConfirm(confirm) else it } }

/** The same for a place that counts as done ([TriggerRule.confirm]). */
fun EditorUiState.setRuleConfirm(index: Int, confirm: Boolean): EditorUiState =
    copy(draft = draft.copy(rules = draft.rules.mapIndexed { i, rule -> if (i == index && rule.resetsRoutine) rule.copy(confirm = confirm) else rule }))

fun EditorUiState.removeTrigger(index: Int): EditorUiState {
    val rules = draft.rules.filterIndexed { i, _ -> i != index }
    // "Vuelve" was the random window's own answer; with the last window gone the answer goes
    // too, or a date rule added next inherits a repeat nothing on the form asked for.
    val recurrence = if (draft.recurrence == Recurrence.ByTrigger && rules.none { it.trigger is Trigger.Random }) Recurrence.None else draft.recurrence
    return copy(draft = draft.copy(rules = rules, recurrence = recurrence))
}

/**
 * A removed rule, back where it was.
 *
 * Removing one is the editor's only destructive act with no inverse — every other one in the
 * app has an undo or a question in front of it — and it sits one `IconButton` away from the
 * pencil that edits it, so a slip costs a place with its radius dragged or a calendar with its
 * end date, and the only way back is to build it again. The recurrence is put back too: taking
 * the last random window out clears `ByTrigger`, and an undo that left that cleared would hand
 * back a different arrangement from the one that was removed.
 */
fun EditorUiState.restoreTrigger(index: Int, rule: TriggerRule, recurrence: Recurrence): EditorUiState {
    val rules = draft.rules.toMutableList()
    rules.add(index.coerceIn(0, rules.size), rule)
    return copy(draft = draft.copy(rules = rules, recurrence = recurrence))
}

/**
 * The configurator's result: replaces the trigger of the rule being edited — keeping whatever
 * conditions were put on it, bar the one the sheet itself answers ([fence]) — or appends a rule
 * carrying that answer and nothing else. Closes the sheet.
 */
fun EditorUiState.commitTrigger(
    index: Int?,
    trigger: Trigger,
    resets: Boolean? = null,
    /** Under [resets], whether it asks first ([TriggerRule.confirm]); null leaves the rule's own answer. */
    confirm: Boolean? = null,
    /**
     * The speed fence the place sheet set, or null for none. **Replaces** whatever [Condition.Moving]
     * the rule already carried rather than joining it: the sheet opened showing that one, so what
     * comes back is an answer to it, and two speed fences on one rule is a rule that means the
     * faster of them and reads as neither.
     */
    fence: Condition.Moving? = null,
    now: Instant? = null,
    zone: ZoneId? = null,
    draftId: String = "",
): EditorUiState {
    val adding = index == null || index !in draft.rules.indices
    // **Only a place sheet ever answers the speed question**, so only a place may rewrite the
    // answer. Every other sheet calls this with the default null, and applying that would strip
    // the fence off "a las nueve, y sólo si voy en coche" the moment somebody changed the hour.
    //
    // And only a *doorway*: a speed is about the instant of crossing a line, so the sheet does
    // not put the question under the state reading — and what it did not ask, it must not
    // answer. A place read as a state keeps whatever fence "y sólo si" gave the rule.
    val asked = trigger is Trigger.Location && trigger.onCrossing
    fun List<Condition>.withFence(): List<Condition> =
        if (!asked) this else filterNot { it is Condition.Moving } + listOfNotNull(fence)
    // What a routine's place does — ask, or count as done — rides beside it ([TriggerRule.resets]);
    // null leaves the rule's own answer, and a rule that is not a place has none.
    val rules = if (!adding) {
        draft.rules.mapIndexed { i, rule ->
            if (i == index) {
                val vouches = resets ?: rule.resets
                rule.copy(trigger = trigger, conditions = rule.conditions.withFence(), resets = vouches, confirm = vouches && (confirm ?: rule.confirm))
            } else {
                rule
            }
        }
    } else {
        val vouches = resets ?: false
        draft.rules + TriggerRule(trigger, conditions = if (asked) listOfNotNull(fence) else emptyList(), resets = vouches, confirm = vouches && (confirm ?: false))
    }
    // **An edit that turns a moment into a state, or back, asks the question again** (2026-11-04):
    // "al llegar a casa" beside "a las 19:00" was two moments and so "cualquiera"; made "mientras
    // esté en casa", the pair is the sentence "a la vez" is for — and the other way round, a
    // "a la vez" left over two moments can never ring. Exactly the answer adding the rule gives.
    val flipped = !adding && index != null && draft.rules[index].trigger.isMoment != trigger.isMoment
    val match = matchAfterAdding(rules, adding || flipped, now, zone, draftId)
    // Choosing "at random" IS choosing a recurrence — "tres veces al día" says so outright — so
    // it says so in plain sight, right under the row, and changeable. Every other kind leaves
    // the answer alone: a place or a date is one-shot until somebody says otherwise, and a
    // calendar is asked for in "Vuelve" rather than arrived at from here.
    // Only on CHOOSING the window: editing it later must not put back an answer somebody has
    // since changed to "no repetir" on purpose.
    val recurrence = when {
        draft.recurrence != Recurrence.None -> draft.recurrence
        index == null && trigger is Trigger.Random -> Recurrence.ByTrigger
        else -> draft.recurrence
    }
    return copy(draft = draft.copy(rules = rules, ruleMatch = match, recurrence = recurrence), sheet = EditorSheet.None)
}

/**
 * What a **second** rule means, when nobody has said: "a la vez".
 *
 * Somebody writing one "cuándo" and then another almost always means one arrangement with two
 * halves — "los viernes" *and* "a las 14:00", "a las nueve" *and* "en casa" — and the old default
 * read it as two arrangements either of which rings. So the reminder went off twice, on the two
 * halves of a sentence that was only ever meant once, and the fix was a segmented control most
 * people never noticed was there.
 *
 * **Except when "a la vez" would mean silence.** Two triggers that are each true at one instant
 * never coincide ([Reminder.momentsCannotCoincide]) — "a las 09:00" beside "a las 21:00", or
 * beside "al llegar a casa", which is a doorway and so a moment too. Defaulting those to "a la
 * vez" would hand somebody a reminder that can never ring, quietly, at the moment they were
 * least looking; the editor warns, but a default whose warning is load-bearing is a bad default.
 * There "cualquiera" is both the old answer and the right one.
 *
 * Only on the *second* rule, and only while the choice is still the untouched default: a third
 * rule, or one added after somebody has picked for themselves, changes nothing.
 *
 * With one exception, which is the same guard read the other way round. Take two rules away and
 * add two moments back and the leftover would be a `TOGETHER` **this function wrote** — nobody
 * can have chosen it, because the control only exists with two rules on the form — so the
 * second half of the pair would inherit a machine's answer that guarantees silence. A
 * `TOGETHER` over two moments is never worth keeping, whoever wrote it; `ALL` over two moments
 * means something ("both have happened") and is never touched.
 */
private fun EditorUiState.matchAfterAdding(
    rules: List<TriggerRule>,
    adding: Boolean,
    now: Instant?,
    zone: ZoneId?,
    draftId: String,
): RuleMatch {
    // A routine's rules are questions asked one at a time, never a set: "cualquiera", always.
    if (draft.recurrence is Recurrence.Since) return RuleMatch.ANY
    if (!adding || rules.size != 2) return draft.ruleMatch
    val moments = rules.all { it.trigger.isMoment }
    return when {
        moments -> if (draft.ruleMatch == RuleMatch.TOGETHER) RuleMatch.ANY else draft.ruleMatch
        draft.ruleMatch == RuleMatch.ANY -> RuleMatch.TOGETHER.takeUnless { silentTogether(rules, now, zone, draftId) } ?: RuleMatch.ANY
        else -> draft.ruleMatch
    }
}

/**
 * Whether "a la vez" over these two rules would be a reminder that never rings.
 *
 * The two-moments guard above is the case anybody can see coming; it is not the only one. Two
 * time ranges with no hour in common, a range and an hour outside it, a weekday beside a rule
 * dated on another day — none of them is two moments, all of them fold into a set with no
 * instant in it. The editor warns, and the comment on [matchAfterAdding] is exactly why that
 * is not enough: **a default whose warning is load-bearing is a bad default**, and this is the
 * same argument the two-moments guard was already written from.
 *
 * Asked with the same walk that will draw the warning ([warnings] under [RuleMatch.TOGETHER],
 * which folds every rule into every other one exactly as the firing will), so what it finds is
 * what the person would have been told about. Without a clock it cannot be asked at all, and
 * then the old answer stands: this is a better default, not a new rule.
 */
private fun EditorUiState.silentTogether(rules: List<TriggerRule>, now: Instant?, zone: ZoneId?, draftId: String): Boolean {
    if (now == null || zone == null) return false
    val found = warnings(rules, now, zone, defaultTime, RuleMatch.TOGETHER, dayShape, draftId, draft.deadline)
    return found.any {
        it is ValidationWarning.NeverFires ||
            it is ValidationWarning.NeverCompletes ||
            it is ValidationWarning.MomentsCannotCoincide
    }
}

fun EditorUiState.addCondition(ruleIndex: Int): EditorUiState =
    if (ruleIndex !in draft.rules.indices) this
    else copy(sheet = EditorSheet.ConfigureCondition(ruleIndex, null, null))

fun EditorUiState.editCondition(ruleIndex: Int, conditionIndex: Int): EditorUiState {
    val condition = draft.rules.getOrNull(ruleIndex)?.conditions?.getOrNull(conditionIndex) ?: return this
    return copy(sheet = EditorSheet.ConfigureCondition(ruleIndex, conditionIndex, condition))
}

fun EditorUiState.removeCondition(ruleIndex: Int, conditionIndex: Int): EditorUiState =
    mapRule(ruleIndex) { rule -> rule.copy(conditions = rule.conditions.filterIndexed { i, _ -> i != conditionIndex }) }

/**
 * A removed "y sólo si", back where it was.
 *
 * A removed *rule* has had this since 0.63.0, for the argument that its bin sits one button from
 * its pencil. A condition's × sits *inside* the chip that edits it, and what a slip costs is a
 * whole sheet — "y sólo si voy en coche", a place with its radius — so it gets the same (0.133.0).
 * [trigger] is the rule it was taken from: the snackbar outlives edits, and a condition is only
 * put back on the rule it left — never on whatever sits at that index by now — and never twice.
 */
fun EditorUiState.restoreCondition(ruleIndex: Int, conditionIndex: Int, trigger: Trigger, condition: Condition): EditorUiState {
    val rule = draft.rules.getOrNull(ruleIndex) ?: return this
    if (rule.trigger != trigger || condition in rule.conditions) return this
    return mapRule(ruleIndex) { it.copy(conditions = it.conditions.toMutableList().apply { add(conditionIndex.coerceIn(0, size), condition) }) }
}

fun EditorUiState.commitCondition(ruleIndex: Int, conditionIndex: Int?, condition: Condition): EditorUiState =
    mapRule(ruleIndex) { rule ->
        val conditions = if (conditionIndex != null && conditionIndex in rule.conditions.indices) {
            rule.conditions.mapIndexed { i, existing -> if (i == conditionIndex) condition else existing }
        } else {
            rule.conditions + condition
        }
        rule.copy(conditions = conditions)
    }.copy(sheet = EditorSheet.None)

private fun EditorUiState.mapRule(index: Int, transform: (TriggerRule) -> TriggerRule): EditorUiState {
    if (index !in draft.rules.indices) return this
    return copy(draft = draft.copy(rules = draft.rules.mapIndexed { i, rule -> if (i == index) transform(rule) else rule }))
}

/**
 * Cancel, Back or the scrim on whatever sheet is up. A configurator opened *from the picker* —
 * a new rule, with nothing behind it yet — goes back to the picker rather than to the bare form
 * (0.93.0): "Añadir → Fecha → no, I meant Lugar" used to cost a cancel, a fresh "Añadir" and a
 * second read of the list. Editing an existing rule, and every other sheet, closes outright.
 */
fun EditorUiState.closeSheet(): EditorUiState = copy(
    sheet = when (val open = sheet) {
        is EditorSheet.Configure -> if (open.initial == null) EditorSheet.PickKind else EditorSheet.None
        else -> EditorSheet.None
    },
)

/**
 * "A las 19:00, y a la vez en casa" rings only if the phone is home at 19:00 (2026-11-04): the
 * hour is an instant, and "a la vez" asks the place at that instant and no other. The offer the
 * editor makes beside it is the reading most people meant — **the hour as the start of a
 * stretch** ("de 19:00 a 22:00, y a la vez en casa"), which rings on arriving inside it. The
 * stretch it would become, or null when the draft is not that shape: "a la vez", one time of day
 * and a place read as a state.
 */
fun Draft.widenedMoment(): Pair<Int, Trigger.Interval>? {
    if (ruleMatch != RuleMatch.TOGETHER || rules.size < 2) return null
    if (rules.none { (it.trigger as? Trigger.Location)?.onCrossing == false }) return null
    val index = rules.indexOfFirst { it.trigger is Trigger.TimeOfDay }.takeIf { it >= 0 } ?: return null
    if (rules.count { it.trigger is Trigger.TimeOfDay } != 1) return null
    val moment = rules[index].trigger as Trigger.TimeOfDay
    return index to Trigger.Interval(moment.time, moment.time.plusHours(WIDENED_HOURS), moment.days)
}

/** How long the stretch the offer makes of an hour lasts: an evening's worth. */
const val WIDENED_HOURS = 3L

fun EditorUiState.widenMoment(): EditorUiState {
    val (index, stretch) = draft.widenedMoment() ?: return this
    return copy(draft = draft.copy(rules = draft.rules.mapIndexed { at, rule -> if (at == index) rule.copy(trigger = stretch) else rule }))
}
