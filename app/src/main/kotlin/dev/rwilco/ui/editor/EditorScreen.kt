package dev.rwilco.ui.editor

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.PlayArrow
import dev.rwilco.model.resetsRoutine
import dev.rwilco.model.voucherKeyOf
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import kotlin.math.roundToInt
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.rwilco.R
import dev.rwilco.model.Closeness
import dev.rwilco.model.ContactKind
import dev.rwilco.model.monthsFor
import androidx.compose.ui.res.pluralStringResource
import dev.rwilco.model.RecurrenceWarning
import dev.rwilco.model.decidesItsOwnDates
import dev.rwilco.model.recurrenceWarning
import dev.rwilco.model.Preset
import dev.rwilco.model.FiringEvent
import dev.rwilco.model.Reminder
import dev.rwilco.model.TriggerKind
import dev.rwilco.model.ValidationError
import dev.rwilco.model.RuleMatch
import dev.rwilco.model.ValidationWarning
import dev.rwilco.model.warnings
import dev.rwilco.ui.alert.AlertContent
import dev.rwilco.ui.alert.AlertScreen
import dev.rwilco.ui.components.PresetChip
import dev.rwilco.ui.components.ListPlaceholder
import dev.rwilco.ui.components.DiscardDialog
import dev.rwilco.ui.editor.sheets.ConditionSheet
import dev.rwilco.ui.editor.sheets.CountdownSheet
import dev.rwilco.ui.editor.sheets.DateRangeSheet
import dev.rwilco.ui.editor.sheets.DateSheet
import dev.rwilco.ui.editor.sheets.IntervalSheet
import dev.rwilco.ui.editor.sheets.LocationSheet
import dev.rwilco.ui.editor.sheets.RandomSheet
import dev.rwilco.ui.editor.sheets.TimeOfDaySheet
import dev.rwilco.ui.editor.sheets.WeekdaySheet
import dev.rwilco.ui.editor.sheets.CalendarSheet
import dev.rwilco.model.Status
import dev.rwilco.model.hourNamed
import dev.rwilco.model.isOneShot
import dev.rwilco.model.repeats
import dev.rwilco.model.questionsNeverAsked
import dev.rwilco.model.namedDays
import dev.rwilco.model.namesAnHour
import dev.rwilco.model.ringCadence
import dev.rwilco.ui.format.currentLocale
import dev.rwilco.ui.theme.Motion
import dev.rwilco.ui.theme.Tokens
import dev.rwilco.ui.theme.Tracking
import java.time.LocalDate
import java.time.LocalTime
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import dev.rwilco.ui.components.LocalSnackbar
import dev.rwilco.model.ReminderLinks
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import dev.rwilco.model.upcomingMoments
import dev.rwilco.model.NextFire
import dev.rwilco.model.Recurrence
import dev.rwilco.model.RoundShape
import dev.rwilco.ui.format.TimeText
import dev.rwilco.model.Action
import dev.rwilco.model.DayShape
import dev.rwilco.model.cannotRing
import dev.rwilco.model.ROUTINE_KINDS
import kotlinx.coroutines.launch
import java.time.ZoneId
import dev.rwilco.model.Understood
import dev.rwilco.ui.editor.sheets.DeadlineSheet
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.material.icons.outlined.WarningAmber
import dev.rwilco.model.MAX_PRESET_NAME
import dev.rwilco.model.MAX_TEXT_LENGTH
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

@Composable
fun EditorScreen(
    viewModel: EditorViewModel,
    onClose: () -> Unit,
    /**
     * The row that was just written, so Home can go and find it; never called for a preset. The
     * flag is whether this save created it — see [EditorEvent.Saved].
     */
    onSaved: (id: String, created: Boolean) -> Unit = { _, _ -> },
    onDeleted: (Reminder, List<FiringEvent>) -> Unit,
    /** A preset was deleted from here; the caller's snackbar outlives this screen and offers it back. */
    onPresetDeleted: (Preset, Int) -> Unit = { _, _ -> },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // A routine, and so a different form: its own name over it and in every word on it, the
    // card that says where its count starts, rules that ask rather than ring, and a "Vuelve"
    // that is only the plazo. All of it hangs off the one predicate ([Reminder.isRoutine])
    // rather than off the door it came in through, so a reminder turned into a routine on this
    // very screen is one at once.
    val routine = state.draft.recurrence is Recurrence.Since
    // And a contact is a routine that belongs to somebody. Off the draft for the same reason:
    // what the form is is what is on it, not the door it was opened by.
    val contact = state.draft.contactKind != null
    // **Creating one asks for the name and nothing else** (0.119.0): the kind and how close were
    // answered on the way in, and Settings answer the rest. Everything else is on the form when
    // it is opened again, which is where a contact is changed by hand.
    val creatingContact = contact && state.isNew
    val focusManager = LocalFocusManager.current
    val haptics = Tokens.haptics
    val snackbar = LocalSnackbar.current
    val clipboard = LocalClipboardManager.current
    val linkCopiedMessage = stringResource(R.string.editor_link_copied)
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    // Bumped when a refused save wants the words: TextSection takes it as a key to focus on.
    var focusNonce by remember { mutableIntStateOf(0) }
    val textBlankMessage = stringResource(
        when {
            contact -> R.string.editor_error_contact_text
            routine -> R.string.editor_error_routine_text
            else -> R.string.editor_error_text
        },
    )
    val textLongMessage = stringResource(R.string.editor_error_text_long)
    val triggerMessage = stringResource(R.string.editor_error_trigger)
    val recurrenceMessage = stringResource(R.string.editor_error_recurrence)
    val recurrencePresetDeletedMessage = stringResource(R.string.recur_preset_deleted)
    val presetSavedMessage = stringResource(R.string.editor_preset_saved)
    val pinLabel = stringResource(R.string.home_pin_action)
    // Where each card sits in the scrolling column, so a refusal can go to the one it is about.
    val sectionTops = remember { mutableStateMapOf<String, Int>() }
    val triggerRemovedMessage = stringResource(R.string.editor_trigger_removed)
    val evidenceRemovedMessage = stringResource(R.string.evidence_removed)
    val conditionRemovedMessage = stringResource(R.string.editor_condition_removed)
    val deadlineRemovedMessage = stringResource(R.string.editor_deadline_removed)
    val undoLabel = stringResource(R.string.common_undo)
    LaunchedEffect(viewModel) {
        viewModel.eventFlow.collect { event ->
            when (event) {
                is EditorEvent.Saved -> {
                    event.reminderId?.let { onSaved(it, event.created) }
                    // A preset saved used to close the screen and say nothing — and unless it
                    // was pinned, leave no trace anywhere. Said, with the one thing worth
                    // doing to it next (0.68.0).
                    event.presetId?.let { id -> snackbar.show(presetSavedMessage, pinLabel) { viewModel.pinPreset(id) } }
                    onClose()
                }
                is EditorEvent.Deleted -> {
                    onDeleted(event.reminder, event.history)
                    onClose()
                }
                is EditorEvent.PresetDeleted -> {
                    onPresetDeleted(event.preset, event.index)
                    onClose()
                }
                is EditorEvent.RecurrencePresetDeleted -> snackbar.show(recurrencePresetDeletedMessage, undoLabel) {
                    viewModel.restoreRecurrencePreset(event.preset)
                }
                // The one destructive act on this form, and the bin sits beside the pencil.
                is EditorEvent.TriggerRemoved -> snackbar.show(triggerRemovedMessage, undoLabel) {
                    viewModel.restoreTrigger(event.index, event.rule, event.recurrence)
                }
                // And the three smaller ones beside it, whose × sits inside the very chip that
                // edits them: a fence on a rule, a fence on the calendar, the set's deadline.
                is EditorEvent.ConditionRemoved -> snackbar.show(conditionRemovedMessage, undoLabel) {
                    viewModel.restoreCondition(event.ruleIndex, event.conditionIndex, event.trigger, event.condition)
                }
                is EditorEvent.RecurrenceConditionRemoved -> snackbar.show(conditionRemovedMessage, undoLabel) {
                    viewModel.restoreRecurrenceCondition(event.index, event.condition)
                }
                is EditorEvent.DeadlineCleared -> snackbar.show(deadlineRemovedMessage, undoLabel) {
                    viewModel.restoreDeadline(event.deadline)
                }
                is EditorEvent.EvidenceRemoved -> snackbar.show(evidenceRemovedMessage, undoLabel) {
                    viewModel.restoreEvidence(event.index, event.evidence)
                }
                EditorEvent.Close -> onClose()
                is EditorEvent.Invalid -> {
                    haptics.perform(HapticFeedbackType.Reject)
                    snackbar.show(
                        when (event.error) {
                            ValidationError.TextBlank -> textBlankMessage
                            ValidationError.TextTooLong -> textLongMessage
                            is ValidationError.BadTrigger -> triggerMessage
                            is ValidationError.BadRecurrence -> recurrenceMessage
                        },
                    )
                    // The words are the top card: go there and put the cursor in them. A bad
                    // rule or a bad "Vuelve" goes to its card the same way (0.68.0): the
                    // refusal used to be a snackbar at the far end of the screen and a card
                    // with no mark on it.
                    when (event.error) {
                        ValidationError.TextBlank, ValidationError.TextTooLong -> {
                            scope.launch { scrollState.animateScrollTo(0) }
                            if (event.error == ValidationError.TextBlank) focusNonce++
                        }
                        is ValidationError.BadTrigger -> sectionTops[SECTION_WHEN]?.let { top -> scope.launch { scrollState.animateScrollTo(top) } }
                        is ValidationError.BadRecurrence -> sectionTops[SECTION_RETURNS]?.let { top -> scope.launch { scrollState.animateScrollTo(top) } }
                    }
                }
            }
        }
    }

    // Back closes the topmost thing: the preview, then a sheet, then the editor itself (which
    // asks first when there are unsaved changes).
    BackHandler {
        when {
            state.previewing -> viewModel.setPreviewing(false)
            state.sheet != EditorSheet.None -> viewModel.closeSheet()
            else -> viewModel.requestClose()
        }
    }

    val now = viewModel.clock.instant()
    val zone = viewModel.clock.zone
    val today = now.atZone(zone).toLocalDate()
    val spacing = Tokens.spacing
    val motion = Tokens.motion
    // One line per rule, the worst thing there is to say about it. Remembered rather than
    // recomputed: working out that a rule can never fire means walking its next sixty-four
    // moments (nextFireOfRule), and that is not work for a recomposition. Asked with the id the
    // draft will be saved under, because a random window's moments are drawn from it: the same
    // question asked of another seed answers about another reminder. Not a remember() key —
    // it is minted once, when the editor opens, and cannot change under it.
    val ruleWarnings = remember(state.draft.rules, state.draft.ruleMatch, state.draft.deadline, state.draft.recurrence, state.defaultTime, state.dayStart) {
        val worst = HashMap<Int, Int>()
        for (warning in warnings(state.draft.rules, now, zone, state.defaultTime, state.draft.ruleMatch, state.dayShape, viewModel.draftId, deadline = state.draft.deadline).sortedBy(::severityOf)) {
            val (index, message) = when (warning) {
                // The strongest thing that can be said: under "todos" one dud rule is the
                // whole reminder, so it is said on the rule that causes it.
                is ValidationWarning.NeverCompletes -> warning.index to R.string.editor_warning_never_completes
                is ValidationWarning.PlacesConflict -> warning.index to R.string.editor_warning_places_conflict
                is ValidationWarning.NeverFires -> warning.index to R.string.editor_warning_never_fires
                is ValidationWarning.InPast -> warning.index to R.string.editor_warning_past
                // Advice, not a fault, and it goes on the place: that is the half somebody
                // would put the condition on.
                is ValidationWarning.MomentsCannotCoincide -> warning.index to R.string.editor_warning_moments_apart
                is ValidationWarning.BetterAsCondition -> warning.placeIndex to R.string.editor_warning_better_as_condition
            }
            worst.putIfAbsent(index, message)
        }
        // And under a routine, a rule that is not a question at all (see Draft.rulesNotQuestions).
        for (index in state.draft.rulesNotQuestions()) worst.putIfAbsent(index, R.string.editor_warning_not_a_question)
        // And a question at an hour the routine never asks at (questionsNeverAsked, 2026-11-04).
        if (state.draft.recurrence is Recurrence.Since) {
            val drafted = state.draft.toReminder(viewModel.draftId, now, now, Status.ACTIVE, zone = zone, shape = state.dayShape)
            for (index in drafted.questionsNeverAsked(zone, state.defaultTime, state.dayStart, state.dayShape)) worst.putIfAbsent(index, R.string.editor_warning_question_never_asked)
        }
        worst
    }
    // How often this shape comes back, which is what the safety net stretches under. Walking
    // two of its moments is not work for a recomposition, so it is remembered like the warnings
    // above — and asked of the draft as it would be saved, which is what the net will see.
    val netCadence = remember(state.draft.rules, state.draft.ruleMatch, state.draft.recurrence, state.defaultTime, state.dayStart, state.dayShape) {
        state.draft
            .toReminder(viewModel.draftId, now, now, Status.ACTIVE, zone = zone, shape = state.dayShape)
            .ringCadence(now, zone, state.defaultTime, state.dayStart, state.dayShape)
    }
    // **The row a save would write, and not a bare draft** (0.132.0): the pause, the snooze and the
    // anchor a routine counts from all live on the row the form was opened on, and a line worked
    // out without them promised "Suena mañana 09:00" over a reminder that was resting. With the
    // deadline's close a save would write, too, so the moments read back are the ones the alarm
    // will be set for. Remembered like the cadence above, on what it is made of.
    val rowToSave = remember(state.draft.rules, state.draft.ruleMatch, state.draft.recurrence, state.draft.deadline, state.defaultTime, state.dayStart, state.dayShape, state.existing) {
        state.rowToSave(state.existing, viewModel.draftId, now, zone)
    }
    val standing = remember(rowToSave, state.asPreset) { state.standing(rowToSave, now) }
    // What the draft will actually do, read back beside the sentence that says what was asked
    // for: it walks up to three moments. Not for a preset, which is a shape and rings nothing,
    // and not for one that rests, which rings nothing either until somebody lifts the pause.
    val upcoming = remember(rowToSave, state.defaultTime, state.dayStart, state.dayShape, state.asPreset, standing) {
        if (state.asPreset || standing is Standing.Paused) emptyList()
        else upcomingMoments(rowToSave, now, zone, state.defaultTime, state.dayStart, state.dayShape)
    }
    // Nothing at all is coming. Only asked when the walk above already came back empty — which
    // is the only way it can be true, and the walk behind this one is not free either
    // ([lastMomentGone] steps through a thousand moments before giving up). A preset rings
    // nothing by nature and is never this.
    val cannotRing = remember(upcoming, state.draft.rules, state.draft.recurrence, state.defaultTime, state.dayStart, state.dayShape, state.asPreset, standing) {
        // Asked of the bare shape, as it always was: whether an arrangement can ever produce a
        // moment has nothing to do with what this row has been through. Not of one that rests —
        // its list is empty because of the pause, which is what the line says instead.
        !state.asPreset && standing !is Standing.Paused && upcoming.isEmpty() &&
            state.draft.toReminder(viewModel.draftId, now, now, Status.ACTIVE, zone = zone, shape = state.dayShape)
                .cannotRing(now, zone, state.defaultTime, state.dayStart, state.dayShape)
    }
    // The same question for the calendar in "Vuelve", which has fences of its own and no rule
    // index to hang a message on. Remembered for the same reason: it walks moments.
    val recurrenceWarning = remember(state.draft.recurrence, state.defaultTime, state.dayShape) {
        when (recurrenceWarning(state.draft.recurrence, now, zone, state.dayShape)) {
            RecurrenceWarning.OVER -> R.string.editor_warning_recurrence_over
            RecurrenceWarning.NEVER_FIRES -> R.string.editor_warning_never_fires
            null -> null
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                EditorTopBar(
                    // "Nueva rutina" opened a form called "Nuevo recordatorio": true of the model —
                    // a routine is a reminder — and a lie about what the screen is for. The words
                    // follow the thing being written ([editorTitle]) — and until the row has been
                    // read, only what the way in already says ([titleFromRoute]): every form used
                    // to be "Nuevo recordatorio" for the moment the load took (0.132.0).
                    title = when (if (state.loaded) editorTitle(state) else viewModel.openingTitle) {
                        EditorTitle.EDIT_PRESET -> stringResource(R.string.editor_title_edit_preset)
                        EditorTitle.NEW_PRESET -> stringResource(R.string.editor_title_new_preset)
                        EditorTitle.NEW_CONTACT -> stringResource(R.string.editor_title_new_contact)
                        EditorTitle.EDIT_CONTACT -> stringResource(R.string.editor_title_edit_contact)
                        EditorTitle.NEW_ROUTINE -> stringResource(R.string.editor_title_new_routine)
                        EditorTitle.EDIT_ROUTINE -> stringResource(R.string.editor_title_edit_routine)
                        EditorTitle.NEW -> stringResource(R.string.editor_title_new)
                        EditorTitle.EDIT -> stringResource(R.string.editor_title_edit)
                        null -> ""
                    },
                    // A preset has nothing to ring, so there is no alert to look at — and nothing
                    // is looked at, or thrown away, before it has been read.
                    onPreview = if (state.asPreset || !state.loaded) null else {
                        {
                            focusManager.clearFocus()
                            viewModel.setPreviewing(true)
                        }
                    },
                    // The form as a rwilco://new link (0.225.0): its shape, for another phone, a QR
                    // code or a note. Not on a contact, whose cadence and slots are this phone's
                    // own list and mean nothing written down anywhere else.
                    onCopyLink = if (!state.loaded || contact) null else {
                        {
                            clipboard.setText(AnnotatedString(ReminderLinks.write(state.toLink())))
                            snackbar.show(linkCopiedMessage)
                        }
                    },
                    onDelete = if (!state.loaded || (state.isNew && state.editingPreset == null)) null else viewModel::delete,
                    deleteDescription = stringResource(
                        when {
                            state.editingPreset != null -> R.string.editor_delete_preset
                            contact -> R.string.editor_delete_contact
                            routine -> R.string.editor_delete_routine
                            else -> R.string.editor_delete
                        },
                    ),
                    onBack = viewModel::requestClose,
                )
            },
            bottomBar = {
                // Always. The one primary action of the screen used to step aside while a tag
                // was being typed, and a person who left that field open lost the way to save
                // at all — see TagsSection, where that field is a dialog now. Nothing is worth
                // hiding "Guardar" for.
                SaveBar(
                    enabled = state.loaded,
                    revives = state.revives,
                    // Read back over the button that commits it: five cards up a scrolling
                    // column is too far to hold the whole thing in your head.
                    sentence = sentenceParts(
                        text = state.draft.text,
                        rules = state.draft.rules,
                        match = state.draft.ruleMatch,
                        recurrence = state.draft.recurrence,
                        deadline = state.draft.deadline,
                        now = now,
                    ),
                    today = today,
                    defaultTime = state.defaultTime,
                    upcoming = upcoming,
                    standing = standing,
                    recurrence = state.draft.recurrence,
                    cannotRing = cannotRing,
                    dayShape = state.dayShape,
                    actions = state.draft.actions,
                    zone = zone,
                    caveat = setCaveatOf(state.draft.rules, state.draft.ruleMatch),
                    widen = state.draft.widenedMoment()?.second,
                    onWiden = viewModel::widenMoment,
                    onSave = {
                        // Not while the row is still being read (0.139.0): the placeholder is in
                        // the content, the bar is not, and a tap in that window ran `save()`
                        // against the blank state — a red refusal and a buzz about a form the
                        // person is watching load, wiped a moment later by the row arriving.
                        if (state.loaded) {
                            haptics.perform(HapticFeedbackType.Confirm)
                            focusManager.clearFocus()
                            viewModel.save()
                        }
                    },
                )
            },
        ) { padding ->
            // Before the row has been read, the shapes of the cards rather than the form of a
            // blank new reminder: opening an existing one showed an empty "¿Qué quieres
            // recordar?" for a moment and then swapped it for the real thing, which is exactly
            // the pop the rest of the app's lists stopped making (0.130.0).
            if (!state.loaded) {
                ListPlaceholder(
                    modifier = Modifier
                        .padding(padding)
                        .padding(horizontal = spacing.screen)
                        .padding(top = spacing.md),
                    count = LOADING_CARDS,
                )
                return@Scaffold
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(scrollState)
                    .padding(horizontal = spacing.screen),
            ) {
                EditorSection(
                    // "Recordatorio · Escribir el recordatorio · ¿Qué quieres recordar?" on a
                    // form headed "Nueva rutina": the word has to follow the thing everywhere
                    // it appears, not only over the door.
                    title = stringResource(
                        when {
                            state.asPreset -> R.string.editor_preset_title
                            // A person's name is what is written on a contact's form, not a chore.
                            contact -> R.string.editor_contact_title
                            routine -> R.string.editor_routine_title
                            else -> R.string.editor_text_title
                        },
                    ),
                    icon = if (state.asPreset) Icons.Outlined.Bookmarks else Icons.AutoMirrored.Outlined.Notes,
                    // Which shape this came from, so the form is not a mystery already filled in.
                    note = state.fromPresetName,
                ) {
                    // The toggle first: it changes what every part under it means. Only where
                    // it means something — turning a reminder that already exists into a
                    // preset would leave a question about the reminder nobody asked.
                    if ((state.isNew || state.editingPreset != null) && !contact) {
                        PresetToggle(asPreset = state.asPreset, onChange = viewModel::setAsPreset)
                        Spacer(Modifier.height(spacing.md))
                    }
                    TextSection(
                        text = state.draft.text,
                        // A person's name is not one of the words written before: no offers.
                        suggestions = if (state.asPreset || contact) emptyList() else state.suggestedTexts,
                        allSuggestions = if (state.asPreset || contact) emptyList() else state.allTexts,
                        // And while there are letters, the phrases they are on their way to —
                        // unless the words already say a "when", whose chip has that spot.
                        matching = if (state.asPreset || contact || state.understoodOffer() != null) emptyList() else state.matchingTexts,
                        onTextChange = viewModel::setText,
                        error = state.showErrors && ValidationError.TextBlank in state.errors,
                        placeholderRes = when {
                            state.asPreset -> R.string.editor_preset_name_placeholder
                            contact -> R.string.editor_contact_placeholder
                            routine -> R.string.editor_routine_placeholder
                            else -> R.string.editor_text_placeholder
                        },
                        writeRes = when {
                            state.asPreset -> R.string.editor_name_preset
                            contact -> R.string.editor_contact_write
                            routine -> R.string.editor_routine_write
                            else -> R.string.editor_write
                        },
                        errorRes = when {
                            contact -> R.string.editor_error_contact_text
                            routine -> R.string.editor_error_routine_text
                            else -> R.string.editor_error_text
                        },
                        onCurate = { viewModel.curateTexts(true) },
                        autoFocus = state.focusText,
                        focusKey = focusNonce,
                        cap = if (state.asPreset) MAX_PRESET_NAME else MAX_TEXT_LENGTH,
                    )
                    // What the words say about when, one tap away from where they are being
                    // typed; the same chip the "Cuándo" card offers.
                    val read = if (state.asPreset || routine) null else state.understoodOffer()
                    // Held past its own going, so the chip folds away with its words still on
                    // it instead of vanishing a frame before the space it took has closed.
                    var lastRead by remember { mutableStateOf(read) }
                    if (read != null) lastRead = read
                    AnimatedVisibility(visible = read != null, enter = partEnter(motion), exit = partExit(motion)) {
                        Column {
                            Spacer(Modifier.height(spacing.sm))
                            lastRead?.let { offer ->
                                UnderstoodChip(offer, today, state.defaultTime) {
                                    focusManager.clearFocus()
                                    viewModel.commitUnderstood(it)
                                }
                            }
                        }
                    }
                    // A preset carries optional wording; a reminder is its wording.
                    AnimatedVisibility(visible = state.asPreset, enter = partEnter(motion), exit = partExit(motion)) {
                        Column {
                            Spacer(Modifier.height(spacing.lg))
                            PresetTextField(text = state.presetText, onChange = viewModel::setPresetText)
                        }
                    }
                }
                // Which half of a life this person belongs to, which is the whole of what
                // "and besides" means for a contact: it decides nothing but the days they are
                // raised on, and there is nothing else to ask.
                state.draft.contactKind?.takeIf { !creatingContact }?.let { kind ->
                    EditorSection(
                        title = stringResource(R.string.editor_contact_kind),
                        icon = Icons.Outlined.Group,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.sm)) {
                            for (option in ContactKind.entries) {
                                PresetChip(
                                    label = stringResource(
                                        if (option == ContactKind.WORK) R.string.routines_filter_work else R.string.routines_filter_personal,
                                    ),
                                    selected = option == kind,
                                    onClick = { viewModel.setContactKind(option) },
                                )
                            }
                        }
                        Spacer(Modifier.height(spacing.sm))
                        // And how close, which decides how often they come round and who goes first.
                        val closeness = state.draft.contactCloseness ?: Closeness.CLOSE
                        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.sm)) {
                            for (option in Closeness.entries) {
                                PresetChip(
                                    label = stringResource(
                                        if (option == Closeness.CLOSE) R.string.editor_contact_close else R.string.editor_contact_distant,
                                    ),
                                    selected = option == closeness,
                                    onClick = { viewModel.setContactCloseness(option) },
                                )
                            }
                        }
                    }
                }
                // Where the count starts, which is a question only a routine has — and the
                // first one it has, because everything under it is measured from the answer.
                (state.draft.recurrence as? Recurrence.Since)?.takeIf { !creatingContact }?.let { since ->
                    EditorSection(
                        title = stringResource(R.string.editor_start_title),
                        icon = Icons.Outlined.PlayArrow,
                    ) {
                        RoutineStartSection(
                            recurrence = since,
                            now = now.atZone(zone),
                            today = today,
                            defaultTime = state.defaultTime,
                            onStart = viewModel::setRoutineStart,
                        )
                    }
                }
                // A routine's rules ask rather than ring — or vouch for the deed — so the card
                // is what it is: everything the routine does besides run its plazo out (see
                // Routines.kt).
                // **A contact has no rules at all.** Only "cada X semanas": asking "¿has llamado
                // a tu madre?" at the door of the supermarket is not the shape of this, and a
                // card offering it would be offering something the model would then drop.
                if (!contact) EditorSection(
                    title = stringResource(if (routine) R.string.editor_when_ask_title else R.string.editor_when_title),
                    icon = Icons.Outlined.Schedule,
                    note = stringResource(R.string.editor_optional),
                    modifier = Modifier.onGloballyPositioned { sectionTops[SECTION_WHEN] = it.positionInParent().y.roundToInt() },
                ) {
                    TriggersSection(
                        rules = state.draft.rules,
                        ruleMatch = state.draft.ruleMatch,
                        onRuleMatch = viewModel::setRuleMatch,
                        routine = routine,
                        // A routine's places that count as done are on their own card, below.
                        shown = if (routine) { rule -> !rule.resetsRoutine } else { _ -> true },
                        deadline = state.draft.deadline,
                        // Every door to a sheet puts the keyboard down first (0.93.0): the six
                        // that did not opened theirs over it.
                        onDeadline = {
                            focusManager.clearFocus()
                            viewModel.openDeadline()
                        },
                        onClearDeadline = viewModel::clearDeadline,
                        clock = viewModel.clock,
                        today = today,
                        defaultTime = state.defaultTime,
                        dayStart = state.dayStart,
                        dayParts = state.dayParts,
                        ruleWarnings = ruleWarnings,
                        ruleErrors = if (state.showErrors) {
                            state.errors.filterIsInstance<ValidationError.BadTrigger>().associate { it.index to R.string.editor_error_trigger }
                        } else {
                            emptyMap()
                        },
                        onAdd = {
                            focusManager.clearFocus()
                            viewModel.openKindPicker()
                        },
                        onQuickAdd = { trigger ->
                            focusManager.clearFocus()
                            viewModel.commitTrigger(null, trigger)
                        },
                        suggestions = state.suggestedTriggers,
                        // A moment goes here; a repeat goes to "Vuelve", where the answer lives.
                        understood = state.understoodOffer() as? Understood.Once,
                        onUnderstood = { read ->
                            focusManager.clearFocus()
                            viewModel.commitUnderstood(read)
                        },
                        onEdit = { index ->
                            focusManager.clearFocus()
                            viewModel.editTrigger(index)
                        },
                        onRemove = viewModel::removeTrigger,
                        onAddCondition = { ruleIndex ->
                            focusManager.clearFocus()
                            viewModel.addCondition(ruleIndex)
                        },
                        onEditCondition = { ruleIndex, conditionIndex ->
                            focusManager.clearFocus()
                            viewModel.editCondition(ruleIndex, conditionIndex)
                        },
                        onRemoveCondition = viewModel::removeCondition,
                    )
                }
                // «Se marca sola cuando…» (0.217.0): what counts a routine as done without a tap.
                // On a contact too since 0.219.0, where the one thing offered is a call: its
                // "hablado" is the answer, and the call log can give it. Not while a contact is
                // being created, which asks for the name alone.
                if (routine && !creatingContact) EditorSection(
                    title = stringResource(R.string.editor_evidence_title),
                    icon = Icons.Outlined.TaskAlt,
                    note = stringResource(R.string.editor_optional),
                ) {
                    EvidenceSection(
                        rules = state.draft.rules,
                        evidence = (state.draft.recurrence as? Recurrence.Since)?.evidence.orEmpty(),
                        allWithin = (state.draft.recurrence as? Recurrence.Since)?.allPlacesWithinMinutes,
                        onAllWithin = viewModel::setAllPlacesWithin,
                        today = today,
                        defaultTime = state.defaultTime,
                        onAdd = {
                            focusManager.clearFocus()
                            viewModel.openEvidencePicker()
                        },
                        onEditRule = { index ->
                            focusManager.clearFocus()
                            viewModel.editTrigger(index)
                        },
                        onRemoveRule = viewModel::removeTrigger,
                        onAddCondition = { ruleIndex ->
                            focusManager.clearFocus()
                            viewModel.addCondition(ruleIndex)
                        },
                        onEditCondition = { ruleIndex, conditionIndex ->
                            focusManager.clearFocus()
                            viewModel.editCondition(ruleIndex, conditionIndex)
                        },
                        onRemoveCondition = viewModel::removeCondition,
                        onEvidenceConfirm = viewModel::setEvidenceConfirm,
                        onRemoveEvidence = viewModel::removeEvidence,
                        contact = contact,
                        records = state.voucherRecords,
                        // Asked of the routine as it was saved: a row edited since is not the one its lines are about.
                        // And only while the draft's row is still that row: a place removed in the
                        // form shifts the indices, and the next row must not wear its record.
                        keyOf = { voucher ->
                            val saved = state.existing
                            val same = when (voucher) {
                                is dev.rwilco.model.Voucher.Place -> saved?.rules?.getOrNull(voucher.ruleIndex) == state.draft.rules.getOrNull(voucher.ruleIndex)
                                is dev.rwilco.model.Voucher.Source -> true
                            }
                            saved?.voucherKeyOf(voucher)?.takeIf { same }
                        },
                        onRuleConfirm = viewModel::setRuleConfirm,
                    )
                }
                if (!creatingContact) EditorSection(
                    // A routine's "Vuelve" is its whole arrangement, so the card is named for
                    // the question it answers there: how often.
                    title = stringResource(if (routine) R.string.editor_period_title else R.string.editor_recurrence_title),
                    icon = Icons.Outlined.Repeat,
                    // The only one of the five that did not say so, which made it read as a
                    // question the form was waiting on. Most reminders never come back.
                    note = if (routine) null else stringResource(R.string.editor_optional),
                    modifier = Modifier.onGloballyPositioned { sectionTops[SECTION_RETURNS] = it.positionInParent().y.roundToInt() },
                ) {
                    if (state.showErrors && state.errors.any { it is ValidationError.BadRecurrence }) {
                        FieldError(stringResource(R.string.editor_error_recurrence), Modifier.padding(bottom = spacing.sm))
                    }
                    RecurrenceSection(
                        recurrence = state.draft.recurrence,
                        presets = state.recurrencePresets,
                        today = today,
                        understood = (state.understoodOffer() as? Understood.Comes)?.recurrence,
                        onUnderstood = { read ->
                            focusManager.clearFocus()
                            viewModel.commitUnderstood(Understood.Comes(read))
                        },
                        chanceDecides = state.draft.rules.any { it.trigger.decidesItsOwnDates },
                        defaultTime = state.defaultTime,
                        rulesNameAnHour = state.draft.rules.any { it.namesAnHour },
                        rulesSayOnce = state.draft.rules.isNotEmpty() && state.draft.rules.all { it.trigger.isOneShot },
                        // The same union the scheduler bends a span to (Reminder.daysNamedByRules),
                        // asked of the draft: what the rules and their fences allow, together.
                        rulesDays = state.draft.rules.flatMapTo(LinkedHashSet()) { rule ->
                            rule.trigger.namedDays + rule.conditions.flatMap { it.namedDays }
                        },
                        rulesHour = state.draft.rules.firstNotNullOfOrNull { it.trigger.hourNamed },
                        warning = recurrenceWarning,
                        onPick = { preset ->
                            focusManager.clearFocus()
                            viewModel.pickRecurrencePreset(preset)
                        },
                        onCustom = viewModel::setRecurrence,
                        onCalendar = {
                            focusManager.clearFocus()
                            viewModel.openCalendar()
                        },
                        onAddCondition = viewModel::addRecurrenceCondition,
                        onEditCondition = viewModel::editRecurrenceCondition,
                        onRemoveCondition = viewModel::removeRecurrenceCondition,
                        onSavePreset = viewModel::saveRecurrencePreset,
                        onDeletePreset = viewModel::deleteRecurrencePreset,
                        contact = contact,
                    )
                    // "Cada 2–3 semanas" (D4, 0.221.0): a routine's span can carry an ideal under it.
                    (state.draft.recurrence as? Recurrence.Since)?.takeIf { routine && !contact && it.amount > 1 }?.let { since ->
                        FlexibleSpanRow(since = since, onIdeal = viewModel::setIdealAmount)
                    }
                    // A contact's cadence is Settings' or its own, and the form says which.
                    state.draft.contactKind?.let { kind ->
                        val months = state.contactSchedule(kind).monthsFor(state.draft.contactCloseness ?: Closeness.CLOSE)
                        SettingsFollowRow(
                            byHand = state.draft.contactCadenceByHand,
                            follows = stringResource(R.string.editor_contact_follows) + stringResource(R.string.common_separator) +
                                pluralStringResource(R.plurals.trigger_repeat_months, months, months),
                            onReset = viewModel::resetContactCadence,
                        )
                    }
                }
                // **When a contact is told about** — its kind's days and window in Settings, or
                // its own once changed here, which stops Settings reaching them (`Contacts.kt`).
                state.draft.contactKind?.takeIf { !creatingContact }?.let { kind ->
                    val schedule = state.contactSchedule(kind)
                    EditorSection(
                        title = stringResource(R.string.editor_contact_when),
                        icon = Icons.Outlined.Schedule,
                    ) {
                        ContactWhenSection(
                            days = state.draft.contactDays ?: schedule.days,
                            window = state.draft.contactWindow ?: schedule.window,
                            byHand = state.draft.contactDays != null || state.draft.contactWindow != null,
                            onToggleDay = viewModel::toggleContactDay,
                            onWindow = viewModel::setContactWindow,
                            onReset = viewModel::resetContactWhen,
                        )
                    }
                }
                // **After the "when" and the "vuelve"** (0.94.0). Tags are the part of a
                // reminder most people leave alone, and the card sat between the words and
                // the "cuándo" — the two things somebody actually came to answer, a card's
                // height apart. The words and the when read as one form now; the tags follow.
                if (!creatingContact) EditorSection(
                    title = stringResource(R.string.editor_tags_title),
                    icon = Icons.Outlined.LocalOffer,
                    note = stringResource(R.string.editor_optional),
                ) {
                    TagsSection(
                        existingTags = state.existingTags,
                        selected = state.draft.tags,
                        onToggle = viewModel::toggleTag,
                        onAdd = viewModel::addTag,
                    )
                }
                // Nor any choice about how it is told: quiet, never a sound, fixed in the
                // firing itself (CONTACT_PLAN). A card of tiles here would be a promise the
                // app deliberately does not keep.
                if (!contact) EditorSection(
                    title = stringResource(R.string.editor_what_title),
                    icon = Icons.Outlined.NotificationsActive,
                    note = stringResource(R.string.editor_optional),
                ) {
                    ActionsSection(
                        selected = state.draft.actions,
                        onToggle = viewModel::toggleAction,
                    )
                }
                // What the history comes to, over the history itself (0.149.0). Not for a one-off:
                // "done once" is what its card already says. The routine's old "hecha N veces"
                // line lived on the history card and counted only the fourteen lines shown; this
                // counts the lot.
                // It arrives a beat after the form, so it opens into place rather than pushing
                // the history down on the next frame.
                val stats = state.stats
                AnimatedVisibility(
                    visible = stats != null && stats.shape != RoundShape.ONE_OFF && stats.done + stats.notDone > 0,
                    enter = partEnter(motion),
                    exit = partExit(motion),
                ) {
                    if (stats != null) EditorSection(
                        title = stringResource(R.string.stats_title),
                        icon = Icons.Outlined.Insights,
                        note = stats.since?.let { stringResource(R.string.stats_since, TimeText.dayDate(it.atZone(zone).toLocalDate(), currentLocale(), today)) },
                    ) {
                        StatsCard(stats = stats, contact = contact)
                    }
                }
                if (state.history.isNotEmpty()) {
                    EditorSection(
                        title = stringResource(R.string.history_title),
                        icon = Icons.Outlined.History,
                        note = stringResource(if (routine) R.string.history_note_routine else R.string.history_note),
                    ) {
                        HistoryList(history = state.history, today = today, zone = zone)
                    }
                }
                // What happens if none of the four cards above it lands: the last word on the
                // form, and the only one the person did not have to answer.
                Spacer(Modifier.height(spacing.lg))
                if (contact) {
                    // A contact's net is its own (`Contacts.kt`): the next day at the same time,
                    // and silent like the telling. The generic note says "si suena", which a
                    // contact never does.
                    if (!creatingContact) Text(
                        text = stringResource(R.string.editor_net_contact_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.lg),
                    )
                } else {
                    SafetyNetNote(cadence = netCadence, settings = state.safetyNetSettings)
                }
                Spacer(Modifier.height(spacing.xxl))
            }
        }

        when (val sheet = state.sheet) {
            EditorSheet.None -> Unit
            EditorSheet.PickEvidence -> EvidenceKindSheet(
                onPlace = viewModel::openEvidencePlace,
                onRoutine = viewModel::openRoutinePicker,
                onBluetooth = viewModel::openBluetoothPicker,
                onApp = viewModel::openAppPicker,
                onCall = viewModel::openCallPicker,
                onActivity = viewModel::openActivityPicker,
                onDismiss = viewModel::closeSheet,
                contact = contact,
            )
            EditorSheet.PickApp -> AppPickerSheet(
                onPick = { app, minutes -> viewModel.addAppEvidence(app.packageName, app.name, minutes) },
                onDismiss = viewModel::closeSheet,
            )
            EditorSheet.PickActivity -> ActivityPickerSheet(
                onPick = { movement, minutes -> viewModel.addActivityEvidence(movement, minutes) },
                onDismiss = viewModel::closeSheet,
            )
            EditorSheet.PickCall -> CallPickerSheet(
                onPick = { picked, minutes -> viewModel.addCallEvidence(picked.name, picked.number, minutes) },
                onDismiss = viewModel::closeSheet,
            )
            EditorSheet.PickBluetooth -> BluetoothPickerSheet(
                onPick = { device, minutes -> viewModel.addBluetoothEvidence(device.address, device.name, minutes) },
                onDismiss = viewModel::closeSheet,
            )
            EditorSheet.PickRoutine -> RoutinePickerSheet(
                routines = state.otherRoutines,
                onPick = { viewModel.addRoutineEvidence(it.id, it.text) },
                onDismiss = viewModel::closeSheet,
            )
            EditorSheet.PickKind -> TriggerKindSheet(
                // A routine's three, always in the same order and with no favourite leading
                // them: a favourite is a shortcut through eight rows, and there are three.
                kinds = if (routine) ROUTINE_KINDS else state.kindOrder,
                preferred = if (routine) null else state.defaultKind,
                routine = routine,
                onPick = viewModel::pickKind,
                onDismiss = viewModel::closeSheet,
            )
            is EditorSheet.ConfigureCalendar -> CalendarSheet(
                initial = sheet.initial,
                suggested = sheet.suggested,
                today = today,
                defaultTime = state.defaultTime,
                shape = state.dayShape,
                savedWindows = state.savedWindows,
                onConfirm = viewModel::commitCalendar,
                onDismiss = viewModel::closeSheet,
            )
            is EditorSheet.ConfigureRecurrenceCondition -> ConditionSheet(
                initial = sheet.initial,
                savedPlaces = state.savedPlaces,
                onConfirm = { condition -> viewModel.commitRecurrenceCondition(sheet.index, condition) },
                onDismiss = viewModel::closeSheet,
                onKeepPlace = viewModel::keepPlace,
            )
            is EditorSheet.ConfigureCondition -> ConditionSheet(
                initial = sheet.initial,
                savedPlaces = state.savedPlaces,
                onConfirm = { condition -> viewModel.commitCondition(sheet.ruleIndex, sheet.conditionIndex, condition) },
                onDismiss = viewModel::closeSheet,
                onKeepPlace = viewModel::keepPlace,
            )
            is EditorSheet.ConfigureDeadline -> DeadlineSheet(
                initial = sheet.initial,
                // A timer counts from the first trigger, which "a la vez" does not have.
                allowTimer = state.draft.ruleMatch == RuleMatch.ALL,
                savedWindows = state.savedWindows,
                onConfirm = viewModel::commitDeadline,
                onDismiss = viewModel::closeSheet,
                returns = state.draft.recurrence.repeats,
            )
            is EditorSheet.Configure -> {
                val commit = { trigger: dev.rwilco.model.Trigger -> viewModel.commitTrigger(sheet.index, trigger) }
                when (sheet.kind) {
                    // One tile for a date, whether it carries an hour or not; DATE_TIME is a
                    // stored favourite from when there were two, and opens the same sheet.
                    TriggerKind.DATE, TriggerKind.DATE_TIME -> DateSheet(
                        initial = sheet.initial,
                        now = now.atZone(zone),
                        defaultTime = state.defaultTime,
                        shape = state.dayShape,
                        savedWindows = state.savedWindows,
                        onConfirm = commit,
                        onDismiss = viewModel::closeSheet,
                    )
                    TriggerKind.DATE_RANGE -> DateRangeSheet(
                        initial = sheet.initial as? dev.rwilco.model.Trigger.DateRange,
                        today = today,
                        combining = state.draft.ruleMatch == RuleMatch.TOGETHER && state.draft.rules.size > 1,
                        onConfirm = commit,
                        onDismiss = viewModel::closeSheet,
                    )
                    TriggerKind.TIME_OF_DAY -> TimeOfDaySheet(
                        initial = sheet.initial as? dev.rwilco.model.Trigger.TimeOfDay,
                        defaultTime = state.defaultTime,
                        combining = state.draft.ruleMatch == RuleMatch.TOGETHER && state.draft.rules.size > 1,
                        onConfirm = commit,
                        onDismiss = viewModel::closeSheet,
                    )
                    TriggerKind.WEEKDAY -> WeekdaySheet(
                        initial = sheet.initial as? dev.rwilco.model.Trigger.Weekday,
                        combining = state.draft.ruleMatch == RuleMatch.TOGETHER && state.draft.rules.size > 1,
                        onConfirm = commit,
                        onDismiss = viewModel::closeSheet,
                    )
                    TriggerKind.INTERVAL -> IntervalSheet(
                        initial = sheet.initial as? dev.rwilco.model.Trigger.Interval,
                        combining = state.draft.ruleMatch == RuleMatch.TOGETHER && state.draft.rules.size > 1,
                        savedWindows = state.savedWindows,
                        onConfirm = commit,
                        onDismiss = viewModel::closeSheet,
                    )
                    // A repeating time is not a tile any more — it is the calendar in
                    // "Vuelve" — but the kind is still a stored favourite, so it opens the
                    // nearest thing the sheet still has rather than nothing at all.
                    TriggerKind.REPEAT_TIME -> DateSheet(
                        initial = sheet.initial,
                        now = now.atZone(zone),
                        defaultTime = state.defaultTime,
                        shape = state.dayShape,
                        savedWindows = state.savedWindows,
                        onConfirm = commit,
                        onDismiss = viewModel::closeSheet,
                    )
                    TriggerKind.COUNTDOWN -> CountdownSheet(
                        clock = viewModel.clock,
                        initial = sheet.initial as? dev.rwilco.model.Trigger.Countdown,
                        onConfirm = commit,
                        onDismiss = viewModel::closeSheet,
                    )
                    TriggerKind.RANDOM -> RandomSheet(
                        initial = sheet.initial as? dev.rwilco.model.Trigger.Random,
                        onConfirm = commit,
                        onDismiss = viewModel::closeSheet,
                    )
                    TriggerKind.PLACE -> LocationSheet(
                        initial = sheet.initial as? dev.rwilco.model.Trigger.Location,
                        onConfirm = commit,
                        onDismiss = viewModel::closeSheet,
                        savedPlaces = state.savedPlaces,
                        onKeepPlace = viewModel::keepPlace,
                        vouching = routine && sheet.vouches,
                        initialConfirm = sheet.index?.let { state.draft.rules.getOrNull(it)?.confirm } ?: false,
                        // The fence the rule already carries, so re-opening the place offers back
                        // the speed that was chosen rather than an empty switch.
                        initialSpeed = sheet.index?.let { index ->
                            state.draft.rules.getOrNull(index)?.conditions?.filterIsInstance<dev.rwilco.model.Condition.Moving>()?.firstOrNull()
                        },
                        // One door now, routine or not: the sheet hands back the place with
                        // whatever it decided beside it. Which card it was opened from is what
                        // makes a routine's place vouch or ask (0.217.0); `confirm` only means
                        // anything for one that vouches.
                        onConfirmRule = { place, fence, confirm ->
                            val vouches = routine && sheet.vouches
                            viewModel.commitTrigger(sheet.index, place, vouches.takeIf { routine }, fence, confirm.takeIf { vouches })
                        },
                    )
                }
            }
        }

        if (state.confirmingDiscard) {
            DiscardDialog(onKeep = viewModel::keepEditing, onDiscard = viewModel::discard)
        }

        if (state.curatingTexts) {
            CuratePanel(
                items = state.allTexts,
                onRename = viewModel::renameText,
                onRemove = viewModel::hideText,
                onDismiss = { viewModel.curateTexts(false) },
            )
        }

        if (state.previewing) {
            AlertScreen(
                content = AlertContent.fromDraft(state.draft, today, state.defaultTime),
                preview = true,
                onDone = { viewModel.setPreviewing(false) },
                onSnooze = { _ -> viewModel.setPreviewing(false) },
                onView = { viewModel.setPreviewing(false) },
                // Shown as the real screen will show them, and doing what every answer on a
                // preview does: a number typed into the words is a row somebody should see
                // coming, and a rehearsal is not the place to ring it.
                onAct = { viewModel.setPreviewing(false) },
                customMinutes = state.snoozeCustomMinutes,
                board = state.snoozeBoard,
            )
        }
    }
}

@Composable
private fun EditorTopBar(
    title: String,
    onBack: () -> Unit,
    onPreview: (() -> Unit)?,
    onCopyLink: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    deleteDescription: String,
) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = Tokens.spacing.sm)
                .heightIn(min = Tokens.sizes.control),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.common_back))
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = Tokens.spacing.sm),
            )
            if (onPreview != null) {
                IconButton(onClick = onPreview) {
                    Icon(Icons.Outlined.Visibility, contentDescription = stringResource(R.string.editor_preview))
                }
            }
            if (onCopyLink != null) {
                IconButton(onClick = onCopyLink) {
                    Icon(Icons.Outlined.Link, contentDescription = stringResource(R.string.editor_copy_link))
                }
            }
            if (onDelete != null) {
                IconButton(onClick = onDelete) {
                    Icon(Icons.Outlined.Delete, contentDescription = deleteDescription)
                }
            }
        }
    }
}

/** The one primary action, fixed at the bottom, above the keyboard when it is up. */
@Composable
private fun SaveBar(
    enabled: Boolean,
    sentence: List<SentencePart>,
    today: LocalDate,
    defaultTime: LocalTime,
    onSave: () -> Unit,
    upcoming: List<NextFire> = emptyList(),
    /** A pause, or a snooze the edit keeps or drops: what the row says that the draft cannot. */
    standing: Standing = Standing.Plain,
    zone: ZoneId = ZoneId.systemDefault(),
    recurrence: Recurrence = Recurrence.None,
    revives: Boolean = false,
    /** The draft produces no moment at all, and the line over the button has to say so. */
    cannotRing: Boolean = false,
    /** The person's hours, for the moment that will arrive silent. */
    dayShape: DayShape = DayShape.DEFAULT,
    /** What was asked to happen, so silence is only mentioned where it takes something away. */
    actions: Set<Action> = emptySet(),
    caveat: SetCaveat? = null,
    widen: dev.rwilco.model.Trigger.Interval? = null,
    onWiden: () -> Unit = {},
) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = Tokens.spacing.screen, vertical = Tokens.spacing.md),
        ) {
            // A finished reminder opened from Hechos or from a search result: saving it puts
            // it back on the list, which nothing in the form said (0.94.0). Said over the
            // button that does it.
            if (revives) {
                Text(
                    text = stringResource(R.string.editor_revives),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = Tokens.spacing.sm),
                )
            }
            // Only once there is an arrangement to read: while somebody is typing the words into
            // a blank draft this would be their own sentence handed back to them, under the
            // keyboard, in the room the form needs.
            if (sentence.saysMoreThanWords()) {
                ReminderSentence(
                    parts = sentence,
                    today = today,
                    defaultTime = defaultTime,
                    zone = zone,
                    modifier = Modifier.padding(bottom = Tokens.spacing.sm),
                )
            }
            // What the arrangement above comes to: the next moments it will actually ring at.
            UpcomingLine(
                upcoming = upcoming,
                today = today,
                zone = zone,
                standing = standing,
                recurrence = recurrence,
                cannotRing = cannotRing,
                dayShape = dayShape,
                actions = actions,
                caveat = caveat,
                widen = widen,
                onWiden = onWiden,
                modifier = Modifier.padding(bottom = Tokens.spacing.sm),
            )
            Button(
                onClick = onSave,
                enabled = enabled,
                shape = MaterialTheme.shapes.medium,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.onSurface,
                    contentColor = MaterialTheme.colorScheme.surface,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    // The one button the screen is about, at the height the token names (0.68.0).
                    .heightIn(min = Tokens.sizes.primary),
            ) {
                Text(stringResource(R.string.common_save), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

/**
 * One step of the form: its own raised card, an icon to recognise it by, and its name.
 *
 * Four labelled bands under hairlines were not enough — the eye slid down one flat column and
 * the headings read as more text. A card that stands off the ground, with a badge in front of
 * its name, says "this is a part" before anything is read at all.
 */
@Composable
private fun EditorSection(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    note: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val spacing = Tokens.spacing
    val scheme = MaterialTheme.colorScheme
    val motion = Tokens.motion
    // The same step off the ground as a card on Home: at "low" the card was only its outline.
    Surface(
        shape = MaterialTheme.shapes.large,
        color = scheme.surfaceContainer,
        border = BorderStroke(Tokens.strokes.edge, scheme.outlineVariant),
        modifier = modifier
            .fillMaxWidth()
            .padding(top = spacing.md)
            // A rule added, a chip taken away, the words opened: the card grows or shrinks to
            // what it holds rather than being a different size on the next frame. Nothing
            // under it pops, because nothing under it is placed until this has moved.
            .animateContentSize(tween(motion.medium, easing = motion.emphasized)),
    ) {
        Column(modifier = Modifier.padding(spacing.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(Tokens.sizes.badge)
                        .background(scheme.surfaceContainerHighest, RoundedCornerShape(Tokens.sizes.badge / 3)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(Tokens.sizes.badge / 2),
                    )
                }
                Spacer(Modifier.width(spacing.sm))
                Text(
                    text = title.uppercase(currentLocale()),
                    style = MaterialTheme.typography.labelMedium.copy(letterSpacing = Tracking.eyebrow, fontWeight = FontWeight.SemiBold),
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.semantics { heading() },
                )
                if (note != null) {
                    Spacer(Modifier.width(spacing.sm))
                    // Quieter by weight and case, not by fading: at 12sp a faded grey on the
                    // light scheme falls under the contrast anyone can read.
                    Text(
                        text = note,
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(spacing.md))
            content()
        }
    }
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(bottom = Tokens.spacing.sm),
    )
}

@Composable
internal fun FieldError(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.error,
        // Announced as it appears (0.94.0): a line that comes and goes under a control whose
        // button also quietly greys is otherwise a sheet that went wrong with no word why.
        modifier = modifier
            .padding(top = Tokens.spacing.xs)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/**
 * The warnings that mean the reminder will not ring at all, as opposed to the ones that only
 * say something about it; the first wear the error ink, the rest the muted one.
 */
internal val SEVERE_WARNINGS = setOf(R.string.editor_warning_never_fires, R.string.editor_warning_never_completes)

/** Worst first, so the line a rule gets is the one that matters most. */
private fun severityOf(warning: ValidationWarning): Int = when (warning) {
    is ValidationWarning.NeverCompletes -> 0
    is ValidationWarning.MomentsCannotCoincide -> 1
    is ValidationWarning.PlacesConflict -> 1
    is ValidationWarning.NeverFires -> 2
    is ValidationWarning.InPast -> 3
    is ValidationWarning.BetterAsCondition -> 4
}

/**
 * A warning under a rule or the recurrence. **Not amber** (0.94.0): amber means what fires
 * next, by the app's own rule, and "nunca sonará" wore the colour of the happy path. A glyph
 * and the muted ink for a thing worth knowing; the error ink, for a warning that means the
 * reminder will never ring ([SEVERE_WARNINGS]) — those kill it as surely as an error does,
 * and only differ in being allowed through the save.
 */
@Composable
internal fun FieldWarning(text: String, modifier: Modifier = Modifier, severe: Boolean = false) {
    val ink = if (severe) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .padding(top = Tokens.spacing.xs)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Icon(
            imageVector = Icons.Outlined.WarningAmber,
            contentDescription = null,
            tint = ink,
            modifier = Modifier.size(Tokens.sizes.glyphSmall),
        )
        Spacer(Modifier.width(Tokens.spacing.xs))
        Text(text = text, style = MaterialTheme.typography.labelMedium, color = ink)
    }
}

/** How many card shapes stand in for the form while its row is read: the four parts a form has. */
private const val LOADING_CARDS = 4

/** Keys of the cards a refusal can be sent to; see the `Invalid` event. */
private const val SECTION_WHEN = "when"
private const val SECTION_RETURNS = "returns"

/** How a part of a card comes and goes: the fold Settings' groups use, so the form moves like the rest. */
private fun partEnter(motion: Motion): EnterTransition =
    expandVertically(tween(motion.medium, easing = motion.emphasized)) + fadeIn(tween(motion.fast))

private fun partExit(motion: Motion): ExitTransition =
    shrinkVertically(tween(motion.fast, easing = motion.emphasized)) + fadeOut(tween(motion.fast))
