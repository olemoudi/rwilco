package dev.rwilco.ui.home

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.UnfoldLess
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateContentSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import dev.rwilco.ui.localToday
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import dev.rwilco.ui.voice.VoiceSheet
import dev.rwilco.voice.EarlyEar
import dev.rwilco.voice.Listener
import dev.rwilco.voice.VoiceInput
import dev.rwilco.voice.VoiceOutcome
import dev.rwilco.voice.VoiceState
import dev.rwilco.model.plain
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material.icons.outlined.AutoAwesome
import dev.rwilco.cheer.CheerText
import dev.rwilco.model.CheerPick
import dev.rwilco.shortcuts.PresetShortcuts
import dev.rwilco.R
import dev.rwilco.model.Section
import dev.rwilco.model.SEARCH_LIMIT
import dev.rwilco.model.TagFilter
import dev.rwilco.ui.alert.openAlert
import dev.rwilco.ui.components.EmptyState
import dev.rwilco.ui.components.ListPlaceholder
import dev.rwilco.ui.components.LocalSnackbar
import dev.rwilco.ui.components.rememberWordActions
import dev.rwilco.ui.components.PauseUntilSheet
import dev.rwilco.ui.components.MomentSheet
import dev.rwilco.ui.components.SnoozeMoreSheet
import dev.rwilco.ui.components.SectionHeader
import dev.rwilco.ui.components.TagChip
import dev.rwilco.ui.components.UpdateReadyBadge
import dev.rwilco.ui.components.rememberNow
import dev.rwilco.ui.components.rememberStagedUpdate
import dev.rwilco.ui.format.currentLocale
import dev.rwilco.model.TriggerFamily
import dev.rwilco.ui.theme.LocalDarkTheme
import dev.rwilco.ui.theme.Tokens
import dev.rwilco.ui.theme.Tracking
import dev.rwilco.ui.theme.familyColor
import dev.rwilco.ui.theme.tagColor
import dev.rwilco.ui.format.rememberWords
import dev.rwilco.ui.format.dayWord
import dev.rwilco.ui.format.TimeText
import dev.rwilco.ui.settings.rememberAlertReadiness
import dev.rwilco.ui.settings.rememberPlaceReadiness
import dev.rwilco.ui.settings.stripProblems
import dev.rwilco.ui.settings.readinessShortRes
import dev.rwilco.ui.settings.stripShows
import dev.rwilco.ui.format.snoozePlacePhrase
import dev.rwilco.ui.format.nextTimePhrase
import dev.rwilco.model.placeOffersFor
import dev.rwilco.model.FiringEvent
import dev.rwilco.model.Reminder
import dev.rwilco.model.isRoutine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** So a test can scroll the list itself; a lazy list does not compose what is off screen. */
const val HOME_LIST_TAG = "homeList"

/** The line of encouragement under the hero, for the tests to find whatever it happens to say. */
const val HOME_CHEER_TAG = "homeCheer"

/**
 * A reminder the editor has just written, on its way to Home's list.
 *
 * [created] is the difference between the two saves. A **new** reminder has no place on the list
 * somebody was reading from — it did not exist a moment ago — so the list goes to it whether or
 * not it happens to be on screen, and the card is opened out: the words are there to read back
 * and the pencil is one tap away. An **edit** keeps the place it had, and the list moves only
 * when the card is no longer on it (see the effect below).
 */
data class JustSaved(val id: String, val created: Boolean)

/**
 * A reminder the editor has just deleted, on its way to Home's undo row.
 *
 * The editor's own undo was a four-second snackbar the next snackbar kills, while a delete
 * from a card has had the minute-long row since 0.67.0 — the same act, with a way back only
 * from one of its two doors (0.93.0). The editor's scope dies with its screen, so the row is
 * handed here the way a save is, history included: the undo puts back what the cascade took.
 */
data class JustDeleted(val reminder: Reminder, val history: List<FiringEvent>)

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    /** A pinned preset a launcher shortcut asked for: written here, the way its button is. */
    requestedPreset: String? = null,
    onPresetConsumed: () -> Unit = {},
    /** The "Dictar" launcher shortcut: the dictation sheet, open over Home. */
    requestedDictation: Boolean = false,
    onDictationConsumed: () -> Unit = {},
    /** A new reminder starting with these words: what a dictation could not write whole. */
    onNewFromWords: (String) -> Unit = {},
    /** A new reminder on a whole reading: a dictation understood but refused (see `Routes.Editor.spokenForm`). */
    onNewFromForm: (String) -> Unit = {},
    /** An existing reminder, with dictated words (or a whole dictated reading) put on its form (0.190.1). */
    onEditFromVoice: (id: String, text: String, form: String?) -> Unit = { _, _, _ -> },
    /** A reminder a save has just written, to be gone to and marked; see the effect below. */
    justSaved: JustSaved? = null,
    onJustSavedShown: () -> Unit = {},
    /** A reminder the editor has just deleted: its minute of undo is Home's row. */
    justDeleted: JustDeleted? = null,
    onJustDeletedShown: () -> Unit = {},
    onNew: () -> Unit,
    onNewFromPreset: (String) -> Unit,
    onEditPreset: (String) -> Unit,
    onNewPreset: () -> Unit,
    onOpen: (String) -> Unit,
    /** A new reminder shaped like this one, waiting for its own words. */
    onClone: (String) -> Unit,
    /** This reminder's shape, kept under a name: the preset form, already filled in. */
    onKeepAsPreset: (String) -> Unit,
    onDoneList: () -> Unit,
    onSettings: () -> Unit,
    onDiagnostics: () -> Unit,
    /** "Cómo funciona esto", offered under the invitation on an empty Home. */
    onGuide: () -> Unit = {},
    /** The routines screen, behind the one line Home keeps about them (see RoutinesLine). */
    /** The routines screen; the id is the one to scroll to, when the tap came from its row. */
    onRoutines: (String?) -> Unit = {},
    /** When the app was last opened (`elapsedRealtime`); see the waiting card's effects below. */
    openedAt: Long = 0L,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val search by viewModel.search.collectAsStateWithLifecycle()
    val presets by viewModel.presets.collectAsStateWithLifecycle()
    val pendingDelete by viewModel.pendingDelete.collectAsStateWithLifecycle()
    val pinned by viewModel.pinnedPresets.collectAsStateWithLifecycle()
    val compactHome by viewModel.compactHome.collectAsStateWithLifecycle()
    val flippedCards by viewModel.flippedCards.collectAsStateWithLifecycle()
    val snoozeCustomMinutes by viewModel.snoozeCustomMinutes.collectAsStateWithLifecycle()
    val placeOffers by viewModel.placeOffers.collectAsStateWithLifecycle()
    val cheer by viewModel.cheer.collectAsStateWithLifecycle()
    val hereLabel = stringResource(R.string.snooze_here_label)
    val noFixMessage = stringResource(R.string.snooze_no_fix)
    // Whether this phone can ring at all, re-read on every resume; Settings has the detail.
    val readiness = rememberAlertReadiness()
    // The eighth thing that can keep a reminder from arriving, and the one that used to be
    // said only in Settings, behind a fold: a place reminder with no "all the time" grant.
    // Null when there is nothing to watch — a phone with no places is not missing anything.
    val hasPlaces by viewModel.hasPlaceReminders.collectAsStateWithLifecycle()
    val placeReadiness = rememberPlaceReadiness()
    val placesReady = placeReadiness.ready.takeIf { hasPlaces && placeReadiness.read }
    val dismissedProblems by viewModel.dismissedAlertProblems.collectAsStateWithLifecycle()
    LaunchedEffect(readiness, placesReady) { viewModel.noteAlertReadiness(readiness, placesReady) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    // The dictation sheet (0.176.0), open from the button beside "Nuevo", the launcher shortcut or
    // the widget. Its state is the ViewModel's (see VoiceState for why), and read only inside
    // [DictationSheet]: the mic's level changes it a dozen times a second while listening, and
    // read here it would recompose the whole of Home with it.
    val micContext = LocalContext.current
    val micAllowed = { ContextCompat.checkSelfPermission(micContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }
    val openDictation = { viewModel.openVoice(micAllowed()) }
    // The ear, Home's rather than the sheet's (0.209.0): the button warms it while the finger is
    // still holding, and the sheet takes it over already listening ([EarlyEar]). Let go of with Home.
    val ear = remember { EarlyEar { VoiceInput.factory(micContext) } }
    DisposableEffect(ear) { onDispose { ear.cancel() } }
    val earLocale = LocalConfiguration.current.locales[0]
    // Only with the microphone already allowed: the question is the sheet's to ask, in its own time.
    val warmEar = { if (micAllowed()) ear.warm(earLocale, viewModel.vocabulary.value.bias) }
    // **"Nuevo" asks which kind whenever there is a kind to ask about** (0.65.3). The friction
    // pass (0.63.0) had it stop asking once a preset was pinned, on the argument that the row
    // above the list had already answered — and the owner reported the menu as gone. The row
    // is a shortcut to the presets it holds, not the door to the rest of them; "en blanco" or
    // "un preset" is asked from the moment a single preset exists, pinned row or no pinned
    // row. With nothing kept under a name there is no question to ask.
    val asksWhichKind = presets.isNotEmpty()
    var managingPins by rememberSaveable { mutableStateOf(false) }
    var managingTags by rememberSaveable { mutableStateOf(false) }
    // The preset whose words are being asked for before it can be written.
    var askingWordsFor by rememberSaveable { mutableStateOf<String?>(null) }
    // The card being held, and so the one the actions menu is about.
    var actingOn by rememberSaveable { mutableStateOf<String?>(null) }
    // Held on an overdue routine's row, which is not a card and has no card state to find.
    var actingOnRoutine by rememberSaveable { mutableStateOf<String?>(null) }
    // The card a calendar is open for: "posponer · a una fecha concreta" (see MomentSheet).
    var pickingDateFor by rememberSaveable { mutableStateOf<String?>(null) }
    /** The card "a otro momento" was asked for: the list of every other way of putting it off. */
    var choosingMoreFor by rememberSaveable { mutableStateOf<String?>(null) }
    val snoozeBoard by viewModel.snoozeBoard.collectAsStateWithLifecycle()
    val snoozeTerms by viewModel.snoozeTerms.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    val doneMessage = stringResource(R.string.home_marked_done)
    val deletedMessage = stringResource(R.string.home_deleted)
    val skippedMessage = stringResource(R.string.home_skipped)
    val undoLabel = stringResource(R.string.common_undo)
    val holdToDictate = stringResource(R.string.home_dictate_tapped)
    val cardActionsLabel = stringResource(R.string.home_card_actions)
    val createdMessage = stringResource(R.string.home_created)
    val pausedMessage = stringResource(R.string.home_paused)
    val resumedMessage = stringResource(R.string.home_resumed)
    val snoozeCancelledMessage = stringResource(R.string.home_snooze_cancelled)
    val tagRenamedMessage = stringResource(R.string.home_tag_renamed_none)
    val words = rememberWords()
    val zone = viewModel.clock.zone

    LaunchedEffect(viewModel) {
        viewModel.eventFlow.collect { event ->
            when (event) {
                // **"Hecho" says when it comes back** (0.74.0). A reminder with a "Vuelve" is
                // not finished by a "hecho" — the round is spent and the next one is armed —
                // and the app said the one word that reads as "this is over", which is how
                // somebody comes to believe the swipe killed their weekly reminder.
                is HomeEvent.Removed -> snackbar.show(
                    message = event.comesBackAt?.let { back ->
                        val here = back.atZone(zone)
                        val todayHere = viewModel.clock.instant().atZone(zone).toLocalDate()
                        val moment = dayWord(words, here.toLocalDate(), todayHere) + " " + TimeText.time(here.toLocalTime(), words.is24h, words.locale)
                        words.get(
                            if (event.kind == HomeEvent.Removed.Kind.SKIPPED) R.string.home_skipped_returns else R.string.home_marked_done_returns,
                            moment,
                        )
                    } ?: when (event.kind) {
                        HomeEvent.Removed.Kind.DONE -> doneMessage
                        HomeEvent.Removed.Kind.DELETED -> deletedMessage
                        HomeEvent.Removed.Kind.SKIPPED -> skippedMessage
                    },
                    undoLabel = undoLabel,
                    onUndo = { viewModel.undo(event) },
                )
                is HomeEvent.Created -> snackbar.show(
                    message = createdMessage,
                    undoLabel = undoLabel,
                    onUndo = { viewModel.undoCreated(event.reminder, event.preset) },
                )
                is HomeEvent.Paused -> snackbar.show(
                    message = event.until?.let { words.get(R.string.home_paused_until, dayWord(words, it, viewModel.clock.instant().atZone(zone).toLocalDate())) }
                        ?: if (event.paused) pausedMessage else resumedMessage,
                    undoLabel = undoLabel,
                    onUndo = { viewModel.undoPause(event) },
                )
                is HomeEvent.Snoozed -> snackbar.show(
                    message = if (event.cancelled) snoozeCancelledMessage
                    else event.place?.let { words.get(R.string.home_snoozed_until, snoozePlacePhrase(words, it)) }
                        ?: event.nextTime?.let { words.get(R.string.home_snoozed_until, nextTimePhrase(words, it)) }
                        ?: event.until?.let { until ->
                            val here = until.atZone(zone)
                            val todayHere = viewModel.clock.instant().atZone(zone).toLocalDate()
                            words.get(R.string.home_snoozed_until, dayWord(words, here.toLocalDate(), todayHere) + " " + TimeText.time(here.toLocalTime(), words.is24h, words.locale))
                        }
                        ?: snoozeCancelledMessage,
                    undoLabel = undoLabel,
                    onUndo = { viewModel.undoSnooze(event) },
                )
                HomeEvent.NoFix -> snackbar.show(message = noFixMessage)
                // Something it carries has already passed: the form, not a silent overdue.
                is HomeEvent.NeedsEditor -> onNewFromPreset(event.presetId)
                // A rename reaches every reminder wearing the tag and used to say nothing at
                // all (0.93.0); the undo is the same rename the other way, where that is one.
                is HomeEvent.TagRenamed -> snackbar.show(
                    message = if (event.count == 0) tagRenamedMessage
                    else words.plural(R.plurals.home_tag_renamed, event.count),
                    undoLabel = undoLabel.takeIf { event.undoable },
                    onUndo = { viewModel.renameTag(event.to, event.from) }.takeIf { event.undoable },
                )
            }
        }
    }

    BackHandler(enabled = search.open) { viewModel.setSearching(false) }
    // Then the filter: a list narrowed to one tag is a state somebody put the screen in, and
    // Back used to leave the app with the list still narrowed (0.93.0).
    BackHandler(enabled = !search.open && state.selectedTag != null) { viewModel.selectTag(null) }
    LaunchedEffect(justDeleted) {
        val deleted = justDeleted ?: return@LaunchedEffect
        viewModel.noteDeleted(deleted.reminder, deleted.history)
        onJustDeletedShown()
    }

    // The same two doors the pinned button has: words of its own, written on the spot; none,
    // asked for first. Waits for the presets to have arrived; a shortcut for a preset that no
    // longer exists is consumed and does nothing (the launcher's list is republished anyway).
    val context = LocalContext.current
    LaunchedEffect(requestedPreset, presets, state.loaded) {
        val id = requestedPreset ?: return@LaunchedEffect
        if (!state.loaded || presets.isEmpty()) return@LaunchedEffect
        val preset = presets.firstOrNull { it.id == id }
        if (preset != null) {
            PresetShortcuts.used(context, preset.id)
            if (preset.text.isBlank()) askingWordsFor = preset.id
            else viewModel.createFromPreset(preset, null, state.defaultTime, state.dayShape)
        }
        onPresetConsumed()
    }

    LaunchedEffect(requestedDictation) {
        if (!requestedDictation) return@LaunchedEffect
        openDictation()
        onDictationConsumed()
    }
    // A reminder just dictated, for the list to go to once its sheet has gone (0.184.0): the same
    // answer a save from the editor gets, since a dictation is a save without the form.
    var dictatedId by rememberSaveable { mutableStateOf<String?>(null) }
    DictationSheet(
        viewModel = viewModel,
        ear = ear,
        hereLabel = hereLabel,
        defaultTime = state.defaultTime,
        zone = zone,
        onOpen = onOpen,
        onNewFromWords = onNewFromWords,
        onNewFromForm = onNewFromForm,
        onEditFromVoice = onEditFromVoice,
        onDictated = { dictatedId = it },
    )

    if (choosing) {
        NewReminderChooser(
            presets = presets,
            defaultTime = state.defaultTime,
            onBlank = {
                choosing = false
                onNew()
            },
            onPreset = { preset ->
                choosing = false
                viewModel.usePreset(preset)
                onNewFromPreset(preset.id)
            },
            onEditPreset = { preset ->
                choosing = false
                onEditPreset(preset.id)
            },
            onDismiss = { choosing = false },
        )
    }

    if (managingPins) {
        PinPresetsPanel(
            presets = presets,
            onTogglePin = viewModel::togglePin,
            onCreate = {
                managingPins = false
                onNewPreset()
            },
            onDismiss = { managingPins = false },
            onEdit = { preset ->
                managingPins = false
                onEditPreset(preset.id)
            },
        )
    }
    // Read here and not only behind the panel: whether there is anything to administer is
    // what decides whether the row that opens it is drawn at all (see the list).
    val tagRows by viewModel.tagRows.collectAsStateWithLifecycle()
    if (managingTags) {
        TagsPanel(
            tags = tagRows,
            onTogglePin = viewModel::toggleTagPin,
            onRename = { from, to -> viewModel.renameTag(from, to) },
            onDelete = viewModel::deleteTag,
            onCreate = viewModel::createTag,
            onDismiss = { managingTags = false },
        )
    }
    // A rename onto a tag that already exists merges the two, and that has no way back: asked,
    // in the same dialog a removal is asked in, over the panel it came from (0.132.0).
    val tagMerge by viewModel.tagMerge.collectAsStateWithLifecycle()
    tagMerge?.let { ask ->
        AlertDialog(
            onDismissRequest = viewModel::cancelTagMerge,
            title = { Text(stringResource(R.string.curate_tag_merge_title, ask.from, ask.to)) },
            text = { Text(pluralStringResource(R.plurals.curate_tag_merge_body, ask.count, ask.count, ask.to)) },
            confirmButton = {
                TextButton(onClick = viewModel::confirmTagMerge) {
                    Text(stringResource(R.string.curate_tag_merge_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelTagMerge) { Text(stringResource(R.string.sheet_cancel)) }
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
        )
    }
    askingWordsFor?.let { id ->
        presets.firstOrNull { it.id == id }?.let { preset ->
            PresetWordsDialog(
                preset = preset,
                onConfirm = { words, actions ->
                    askingWordsFor = null
                    viewModel.createFromPreset(preset, words, state.defaultTime, state.dayShape, actions)
                },
                onDismiss = { askingWordsFor = null },
            )
        }
    }

    // Held on a card: what can be done to that reminder. The words come off the card rather
    // than the id alone, so the menu can say which one it caught.
    actingOn?.let { id ->
        val held = state.hero?.card?.takeIf { it.id == id }
            ?: state.sections.firstNotNullOfOrNull { section -> section.cards.firstOrNull { it.id == id } }
            // Held on a search result opened into its card, which a chip may keep off the list.
            ?: state.cards[id]
        // Dealt with from the shade while the menu was up: the menu goes with it. An effect,
        // not a write in the middle of composing (0.94.0) — it converged, but only by luck.
        LaunchedEffect(held == null) { if (held == null) actingOn = null }
        if (held != null) {
            ReminderActionsMenu(
                words = held.text,
                wordActions = rememberWordActions(held.text) { actingOn = null },
                paused = held.paused,
                snoozeOffered = held.snoozeOffered,
                snoozed = held.snoozedUntil != null || held.snoozedToPlace != null || held.snoozedToRules != null,
                unsnoozeLeavesNothing = held.unsnoozeLeavesNothing,
                customMinutes = snoozeCustomMinutes,
                places = placeOffersFor(placeOffers, held.nextTime),
                onSnoozeToPlace = { offer ->
                    actingOn = null
                    viewModel.snoozeToPlace(held.id, offer, hereLabel)
                },
                // The moment that would be let pass, said the way the card says a moment.
                skipHint = held.skipsMoment?.let { moment ->
                    val here = moment.atZone(zone)
                    val todayHere = viewModel.clock.instant().atZone(zone).toLocalDate()
                    words.get(R.string.home_skip_hint, dayWord(words, here.toLocalDate(), todayHere) + " " + TimeText.time(here.toLocalTime(), words.is24h, words.locale))
                },
                onDone = {
                    actingOn = null
                    viewModel.markDone(held.id)
                },
                onSkip = {
                    actingOn = null
                    viewModel.skipNext(held.id)
                },
                onPause = {
                    actingOn = null
                    viewModel.togglePause(held.id, held.paused)
                },
                onPauseUntil = {
                    actingOn = null
                    viewModel.askPauseUntil(held.id)
                },
                onDelete = {
                    actingOn = null
                    viewModel.delete(held.id)
                },
                onSnooze = { snooze ->
                    actingOn = null
                    viewModel.snooze(held.id, snooze)
                },
                // A second question, so the menu gets out of the way and the list of every other
                // answer takes over — the calendar is its first row.
                board = snoozeBoard,
                terms = snoozeTerms,
                clock = viewModel.clock,
                onSnoozeMore = {
                    actingOn = null
                    choosingMoreFor = held.id
                },
                onCancelSnooze = {
                    actingOn = null
                    viewModel.cancelSnooze(held.id)
                },
                onClone = {
                    actingOn = null
                    onClone(held.id)
                },
                onKeepAsPreset = {
                    actingOn = null
                    onKeepAsPreset(held.id)
                },
                onDismiss = { actingOn = null },
            )
        }
    }

    // **An overdue routine's row answers a held press too** (0.157.0). It was the one thing on
    // Home that did not, and "lo hice a su hora" is an answer a swipe cannot give. The routines
    // screen's own menu, less what needs that screen: "otro día" asks a calendar that lives there.
    // An owed routine is active and not put off, so neither "reanudar" nor "quitar el posponer".
    actingOnRoutine?.let { id ->
        val held = state.routines.overdue.firstOrNull { it.id == id }
        LaunchedEffect(held == null) { if (held == null) actingOnRoutine = null }
        if (held != null) {
            ReminderActionsMenu(
                words = held.text,
                wordActions = rememberWordActions(held.text) { actingOnRoutine = null },
                paused = false,
                snoozeOffered = held.snoozeOffered,
                snoozed = false,
                customMinutes = snoozeCustomMinutes,
                onDone = { actingOnRoutine = null; viewModel.markDone(held.id) },
                onPause = { actingOnRoutine = null; viewModel.togglePause(held.id, false) },
                onPauseUntil = { actingOnRoutine = null; viewModel.askPauseUntil(held.id) },
                onDelete = { actingOnRoutine = null; viewModel.delete(held.id) },
                onSnooze = { snooze -> actingOnRoutine = null; viewModel.snooze(held.id, snooze) },
                board = snoozeBoard,
                terms = snoozeTerms,
                clock = viewModel.clock,
                onSnoozeMore = { actingOnRoutine = null; choosingMoreFor = held.id },
                onCancelSnooze = { actingOnRoutine = null; viewModel.cancelSnooze(held.id) },
                onClone = { actingOnRoutine = null; onClone(held.id) },
                onKeepAsPreset = { actingOnRoutine = null; onKeepAsPreset(held.id) },
                onDismiss = { actingOnRoutine = null },
                routine = true,
                onTimeHint = held.onTimeAt?.let { due ->
                    val here = due.atZone(zone)
                    val todayHere = viewModel.clock.instant().atZone(zone).toLocalDate()
                    words.get(R.string.routines_done_on_time_hint, dayWord(words, here.toLocalDate(), todayHere) + " " + TimeText.time(here.toLocalTime(), words.is24h, words.locale))
                },
                onDoneOnTime = { actingOnRoutine = null; viewModel.markDoneOnTime(held.id) },
            )
        }
    }

    choosingMoreFor?.let { id ->
        SnoozeMoreSheet(
            board = snoozeBoard,
            terms = snoozeTerms,
            now = viewModel.clock.instant().atZone(zone),
            onPick = { snooze -> choosingMoreFor = null; viewModel.snooze(id, snooze) },
            onPickDate = { choosingMoreFor = null; pickingDateFor = id },
            onDismiss = { choosingMoreFor = null },
            places = placeOffersFor(placeOffers, state.cards[id]?.nextTime),
            onPickPlace = { offer -> choosingMoreFor = null; viewModel.snoozeToPlace(id, offer, hereLabel) },
        )
    }
    val pausing by viewModel.pausing.collectAsStateWithLifecycle()
    pausing?.let { asked ->
        PauseUntilSheet(
            reminder = asked.reminder,
            settings = asked.settings,
            now = viewModel.clock.instant().atZone(zone),
            onConfirm = viewModel::pauseUntil,
            onDismiss = viewModel::cancelPauseUntil,
        )
    }
    pickingDateFor?.let { id ->
        MomentSheet(
            now = viewModel.clock.instant().atZone(zone),
            defaultTime = state.defaultTime,
            onConfirm = { until -> pickingDateFor = null; viewModel.snoozeUntil(id, until) },
            onDismiss = { pickingDateFor = null },
        )
    }

    val spacing = Tokens.spacing
    // The row with the wordmark, the cog and the three icons is the screen's own, not the
    // list's first item: it leaves going down and comes back going up, so the way into
    // Settings is one flick away from anywhere in the list rather than a scroll to the top.
    // Pinned while searching — the field up there is what the thumb is aiming at.
    val headerScroll = rememberHeaderScroll(pinned = search.open)
    Scaffold(
        modifier = Modifier.nestedScroll(headerScroll.connection),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    // Moved, not re-laid-out: the height the Scaffold hands the list below
                    // stays what it was, so a drag costs one layer offset and no measuring.
                    .graphicsLayer { translationY = headerScroll.offsetPx }
                    // Opaque, because the cards travel under it rather than beside it.
                    .background(MaterialTheme.colorScheme.background)
                    .onSizeChanged { headerScroll.measured(it.height.toFloat()) }
                    // A top bar owes the status bar its own room; what the Scaffold hands the
                    // content below is this whole row, inset and all.
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                    .padding(start = spacing.screen, end = spacing.screen, top = spacing.md),
            ) {
                if (search.open) {
                    SearchField(
                        query = search.query,
                        onQueryChange = viewModel::setQuery,
                        onClose = { viewModel.setSearching(false) },
                    )
                } else {
                    Header(
                        onSearch = { viewModel.setSearching(true) },
                        onDoneList = onDoneList,
                        onSettings = onSettings,
                        onDiagnostics = onDiagnostics,
                        filter = state.selectedTag,
                        onClearFilter = { viewModel.selectTag(null) },
                    )
                }
            }
        },
        floatingActionButton = {
            val fabHaptics = Tokens.haptics
            // While searching the thumb is on the keyboard, not on "New": the button would only
            // be covering a result.
            if (!search.open) {
              Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                // **Above "Nuevo", and deliberately not amber.** Amber is what fires next and
                // nothing else, so the one button on this screen that is about *reading* the
                // list wears the neutral surface — and being the smaller of the two says which
                // of them the screen is for. Material's small FAB is 40dp; the floor here is 48.
                SmallFloatingActionButton(
                    onClick = { fabHaptics.perform(HapticFeedbackType.ContextClick); viewModel.setCompactHome(!compactHome) },
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.sizeIn(minWidth = Tokens.sizes.touch, minHeight = Tokens.sizes.touch),
                ) {
                    Icon(
                        imageVector = if (compactHome) Icons.Outlined.UnfoldMore else Icons.Outlined.UnfoldLess,
                        contentDescription = stringResource(if (compactHome) R.string.home_compact_off else R.string.home_compact_on),
                    )
                }
                // Saying a reminder, right beside writing one (0.195.0, the owner's: a floating
                // button the left thumb reaches with the phone in the left hand). Held, as "hecho"
                // is, so a thumb resting on the corner cannot open a microphone ([VoiceDoor]).
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.md), verticalAlignment = Alignment.CenterVertically) {
                    VoiceDoor(onOpen = openDictation, onTapped = { snackbar.show(holdToDictate) }, onWarm = warmEar, onCool = ear::cool)
                    // **Not amber either** (0.68.0). It was the biggest amber thing on the screen,
                    // and amber means what fires next; the one primary action wears the inverted
                    // neutral every other primary in the app wears (EmptyState, "Hecho"), and the
                    // hero's glow is the only amber left to look for.
                    ExtendedFloatingActionButton(
                        // Straight to the form unless there is a question worth asking; see [asksWhichKind].
                        onClick = { fabHaptics.perform(HapticFeedbackType.Confirm); if (asksWhichKind) choosing = true else onNew() },
                        icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                        text = { Text(stringResource(R.string.home_new), style = MaterialTheme.typography.titleMedium) },
                        containerColor = MaterialTheme.colorScheme.onSurface,
                        contentColor = MaterialTheme.colorScheme.surface,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.heightIn(min = Tokens.sizes.primary),
                    )
                }
              }
            }
        },
    ) { padding ->
        // The minute pulse for everything on this screen that is not the hero's live countdown —
        // read through derivedStateOf, so the list is told about it only when the day changes
        // (0.68.0): read plainly, every card recomposed in full once a minute.
        val nowState = rememberNow(60_000, viewModel.clock)
        val zone = viewModel.clock.zone
        val today by remember(zone) { derivedStateOf { nowState.value.atZone(zone).toLocalDate() } }
        val defaultTime = state.defaultTime

        // **At the top of the list, the row is there.** It travels by what the list consumed,
        // which is what keeps it glued to the cards — and it means the list at rest at the very
        // top can consume nothing, so a row hidden while the list is up there cannot be brought
        // back by any gesture: the only way out is to scroll away and come back. Scrolling by
        // hand never gets there (the two move 1:1 and arrive together), but anything that moves
        // the list without scrolling it does — a jump to an index, which is also how the tour
        // reaches Settings. The top of the list is where the row lives, so it is put back there.
        // **After a save, the card is found rather than looked for.** Editing the words leaves a
        // card where it was, and Home keeping the scroll is exactly right there. Editing *when*
        // it rings moves it — to another section, and sometimes to the very bottom under "cuando
        // ocurra" — and then keeping the scroll means looking at the place it used to be. So the
        // list goes to it, and it is marked for a moment so the eye knows which of them moved.
        //
        // For an *edit*, only when it is not already on screen: a list that jumps when nothing
        // has moved is worse than one that does not move at all. A reminder that has just been
        // **written** is the other case and gets the other answer ([JustSaved.created]): there is
        // no place to keep, so the list goes to wherever the new card landed and opens it —
        // "guardar" ending on a screen that looks unchanged is the app saying nothing about the
        // one thing that just happened. Re-run on the state as well as on the id, because the
        // save reaches the screen a beat after it reaches the database, and until it does there
        // is no row to go to.
        var marked by remember { mutableStateOf<String?>(null) }
        // Asked once and read twice — by the list that draws it and by the arithmetic that
        // counts past it — because the two disagreeing is a scroll to the wrong card.
        val stripShown = !search.open && stripShows(readiness, dismissedProblems, placesReady)
        // Asked once and read twice, like the strip: by the list and by the arithmetic that
        // counts past it. Not over the results — a search is a different list.
        val waitingShown = !search.open && state.waiting.isNotEmpty()
        // The line of encouragement: never while searching, and never over something owed (the
        // view model already goes quiet then; this is the frame before it notices).
        val cheerShown = cheer != null && !search.open && state.calm
        // The row of chips, and the "+" on it that administers the tags. Not only while a
        // chip has something to filter (0.93.0): a tag left on finished reminders alone is
        // the one 0.90.0 made deletable *from that panel*, and the panel had no door then.
        val tagsRowShown = state.tags.isNotEmpty() || tagRows.isNotEmpty()
        val listState = rememberLazyListState()
        // The results are a different list and start at their top (0.93.0): sharing the one
        // state put a search opened twenty cards down twenty rows into its own results, and
        // closing it left Home wherever the results had been.
        val searchListState = rememberLazyListState()
        LaunchedEffect(search.open) { if (search.open) searchListState.scrollToItem(0) }
        // Which result is open into its card; a new search starts with all of them closed.
        var expandedHit by rememberSaveable(search.open) { mutableStateOf<String?>(null) }
        val focusManager = LocalFocusManager.current
        val motion = Tokens.motion
        LaunchedEffect(justSaved, dictatedId, state.sections, state.hero) {
            val saved = justSaved ?: dictatedId?.let { JustSaved(it, created = true) } ?: return@LaunchedEffect
            val id = saved.id
            val index = homeCardIndex(
                state,
                id,
                strip = stripShown,
                pinned = presets.isNotEmpty(),
                undoRow = pendingDelete != null,
                tagsRow = tagsRowShown,
                // One door, or up to three rows and one more counting the rest (see the list).
                routinesRows = when {
                    !state.loaded -> 0
                    state.routines.overdue.isEmpty() -> 1
                    else -> minOf(state.routines.overdue.size, HOME_ROUTINE_ROWS) + (if (state.routines.overdue.size > HOME_ROUTINE_ROWS) 1 else 0)
                },
                // The same arithmetic as the contacts block in the list below; the two are a
                // pair, and a scroll that lands on the wrong card is what drift looks like.
                contactsRows = if (!state.loaded) 0 else {
                    minOf(state.routines.contacts.size, HOME_CONTACT_ROWS) +
                        (if (state.routines.contacts.size > HOME_CONTACT_ROWS) 1 else 0)
                },
                waitingRow = waitingShown,
                cheerRow = cheerShown,
            )
                ?: return@LaunchedEffect
            if (saved.created) {
                viewModel.expandCard(id)
                listState.animateScrollToItem(index)
            } else if (listState.layoutInfo.visibleItemsInfo.none { it.key == id || it.key == HERO_KEY_PREFIX + id }) {
                // The hero's row is keyed by its slot and not by the reminder alone, so a card
                // asked for by id was never found up there — and an edit to the one that fires
                // next threw the list to the top to "go to" a card already sitting on it.
                listState.animateScrollToItem(index)
            }
            marked = id
            if (saved == justSaved) onJustSavedShown() else dictatedId = null
        }
        // The mark is a moment, not a state: long enough to be seen from across a scroll,
        // short enough that it is gone before it becomes a thing the card wears.
        LaunchedEffect(marked) {
            if (marked == null) return@LaunchedEffect
            delay(MARK_MS)
            marked = null
        }
        LaunchedEffect(listState) {
            snapshotFlow { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 }
                .collect { if (it) headerScroll.show() }
        }
        // **What is waiting for an answer is what the app opens on** (0.173.0). The list keeps
        // its place by the key of its first visible row, so the waiting card, which arrives a
        // beat after the presets row (Home's rows are read and built; the presets are one map of
        // the settings), was put in *above* it, out of sight: the app opened on the presets.
        // So: the list showing its top keeps showing it when the card comes; and an opening —
        // a cold start, or back from another app or the alert — with something waiting starts
        // at the top whatever the list was left at. Only an opening: a card that turns up while
        // somebody is reading further down does not pull the list out from under them.
        LaunchedEffect(waitingShown) {
            if (waitingShown && listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) {
                listState.requestScrollToItem(0)
            }
        }
        val waitingNow by rememberUpdatedState(waitingShown)
        LaunchedEffect(openedAt) {
            // Measured from the opening itself, so Home entered later (back from a screen the app
            // was reopened on) is not an opening, and cannot fight a save's scroll to its card.
            val left = OPENING_WAIT_MS - (SystemClock.elapsedRealtime() - openedAt)
            if (left <= 0) return@LaunchedEffect
            // The rows are read again on the way in; the card can come a moment after the screen.
            withTimeoutOrNull(left) { snapshotFlow { waitingNow }.first { it } } ?: return@LaunchedEffect
            listState.scrollToItem(0)
        }
        LazyColumn(
            state = if (search.open) searchListState else listState,
            modifier = Modifier
                .fillMaxSize()
                .testTag(HOME_LIST_TAG),
            contentPadding = PaddingValues(
                start = spacing.screen,
                end = spacing.screen,
                top = padding.calculateTopPadding() + spacing.md,
                // Room for the whole column of buttons at the corner — "Nuevo" and the fold
                // above it — so the last card's own controls are not under the fold (0.93.0).
                bottom = padding.calculateBottomPadding() + Tokens.sizes.primary + spacing.sm + Tokens.sizes.touch + spacing.xl,
            ),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            // **Above the strip, which is the only thing that was ever up here.** A permission
            // that might stop a future ring is a smaller matter than a ring that has already
            // happened and is standing there waiting to be answered.
            if (waitingShown) {
                item(key = "waiting", contentType = "waiting") {
                    WaitingCard(
                        waiting = state.waiting,
                        now = nowState.value,
                        onAnswer = { id -> openAlert(context, id) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
            // A fold in Settings may never hide a phone that will not ring, and neither may
            // Home: the one screen somebody actually looks at says so, once, until waved off.
            if (stripShown) {
                item(key = "readiness", contentType = "readiness") {
                    val remaining = stripProblems(readiness, placesReady) - dismissedProblems
                    ReadinessStrip(
                        // What is left to say, not the total: naming a problem somebody has
                        // already waved off is the strip arguing with them.
                        problems = remaining.size,
                        worst = remaining.firstOrNull()?.let { stringResource(readinessShortRes(it)) },
                        onFix = onSettings,
                        onDismiss = { viewModel.dismissAlertStrip(stripProblems(readiness, placesReady)) },
                        modifier = Modifier.padding(bottom = spacing.sm),
                    )
                }
            }
            // Shown as soon as there is a shape worth a button — otherwise the "+" that adds
            // one would be hiding inside the row it is meant to fill.
            if (!search.open && presets.isNotEmpty()) {
                item(key = "pinned", contentType = "pinned") {
                    PinnedPresetsRow(
                        presets = pinned,
                        onPick = { preset ->
                            // Words of its own: written on the spot. None: ask for them first.
                            if (preset.text.isBlank()) askingWordsFor = preset.id
                            else viewModel.createFromPreset(preset, null, state.defaultTime, state.dayShape)
                        },
                        onManage = { managingPins = true },
                    )
                }
            }
            if (search.open) {
                // A field and a void, otherwise: with nothing typed yet, the tags are what
                // there is to reach for (0.68.0). Picking one is a filter, and closes the search.
                if (search.query.isBlank() && state.tags.isNotEmpty()) {
                    item(key = "search-tags", contentType = "tags") {
                        TagFilterRow(tags = state.tags, selected = null, onSelect = { tag -> if (tag is TagFilter.Named) viewModel.filterByTag(tag.tag) else viewModel.selectTagAndClose(tag) })
                    }
                }
                items(
                    search.hits,
                    key = { it.key },
                    contentType = { hit -> if (hit is SearchHitUi.OfReminder && hit.id == expandedHit) CONTENT_CARD else CONTENT_HIT },
                ) { hit ->
                    // **A result opens into its Home card, where it is** (0.146.0): the same
                    // card, the same swipes for "hecho" and "eliminar", the pencil for the form,
                    // the hold for the menu. The tap folds it back into the row, as a tap folds
                    // a card on Home. A routine still opens where it lives: it has no card.
                    val card = (hit as? SearchHitUi.OfReminder)?.takeIf { it.id == expandedHit }?.let { state.cards[it.id] }
                    Box(Modifier.animateItem().animateContentSize(tween(motion.medium, easing = motion.emphasized))) {
                        if (card != null) {
                            SwipeableCard(
                                onDone = { viewModel.markDone(card.id) },
                                onDelete = { viewModel.delete(card.id) },
                            ) {
                                ReminderCard(
                                    card = card,
                                    today = today,
                                    defaultTime = defaultTime,
                                    zone = zone,
                                    onEdit = { onOpen(card.id) },
                                    onTogglePause = { viewModel.togglePause(card.id, card.paused) },
                                    onLongClick = { actingOn = card.id },
                                    longClickLabel = cardActionsLabel,
                                    onToggleCompact = { expandedHit = null },
                                )
                            }
                        } else {
                            SearchResultRow(
                                hit = hit,
                                onOpen = { id ->
                                    if (id in state.cards) {
                                        // The keyboard down, so the card it opens into can be seen whole.
                                        focusManager.clearFocus()
                                        expandedHit = id
                                    } else {
                                        onOpen(id)
                                    }
                                },
                                onOpenRoutine = { id -> onRoutines(id) },
                                onFilterByTag = viewModel::filterByTag,
                                defaultTime = state.defaultTime,
                                today = today,
                            )
                        }
                    }
                }
                // Capped at twenty with nothing to say so: a search that found more read as a
                // search that found twenty (0.69.0).
                if (search.hits.size >= SEARCH_LIMIT) {
                    item(key = "search-more", contentType = "search-more") {
                        Text(
                            text = stringResource(R.string.home_search_more, SEARCH_LIMIT),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = spacing.sm),
                        )
                    }
                }
                if (search.nothingFound) {
                    item(key = "search-empty", contentType = "empty") {
                        EmptyState(
                            title = stringResource(R.string.home_search_none_title),
                            body = stringResource(R.string.home_search_none_body),
                            icon = Icons.Outlined.SearchOff,
                        )
                    }
                }
            } else {
                // Before the first emission the list is unknown, not empty: card shapes, so the
                // screen never says "nothing to remember" about reminders it has not read yet.
                if (!state.loaded) {
                    item(key = "loading", contentType = "loading") { ListPlaceholder() }
                }
                if (tagsRowShown) {
                    item(key = "tags", contentType = "tags") {
                        TagFilterRow(
                            tags = state.tags,
                            selected = state.selectedTag,
                            onSelect = viewModel::selectTag,
                            onManage = { managingTags = true },
                        )
                    }
                }
                // The last delete, for a minute: the snackbar's undo, kept where the list is
                // after the snackbar has gone (see HomeViewModel.pendingDelete).
                pendingDelete?.let { removed ->
                    item(key = "undo-delete", contentType = "undo") {
                        UndoDeleteRow(
                            text = removed.reminder.text,
                            onUndo = { viewModel.undo(removed) },
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
                // The routines, over the hero: the door to their screen when nothing is owed,
                // and **one row per overdue routine** when something is — each one landing on
                // the routine it names. Always there once the list has been read: the row is
                // the door, and a door that comes and goes is not one.
                if (state.loaded) {
                    if (state.routines.overdue.isEmpty()) {
                        item(key = "routines", contentType = "routines") {
                            RoutinesDoor(
                                total = state.routines.total,
                                nextDue = state.routines.nextDue,
                                now = nowState.value,
                                onOpen = { onRoutines(null) },
                                modifier = Modifier.animateItem(),
                            )
                        }
                    } else {
                        // Three rows, and the rest counted in one; and a row answers the way every
                        // card does — a swipe held is "sí, la he hecho", the other way deletes —
                        // because the one place a routine showed on Home was the one place it
                        // could not be dealt with. By the minute (`nowState`), or "hace 30 d"
                        // sat still for as long as nothing else moved.
                        items(state.routines.overdue.take(HOME_ROUTINE_ROWS), key = { "routine-" + it.id }, contentType = { "routine-overdue" }) { routine ->
                            SwipeableCard(
                                onDone = { viewModel.markDone(routine.id) },
                                onDelete = { viewModel.delete(routine.id) },
                                modifier = Modifier.animateItem(),
                            ) {
                                OverdueRoutineRow(
                                    routine = routine,
                                    now = nowState.value,
                                    onOpen = { onRoutines(routine.id) },
                                    onLongClick = { actingOnRoutine = routine.id },
                                )
                            }
                        }
                        val more = state.routines.overdue.size - HOME_ROUTINE_ROWS
                        if (more > 0) {
                            item(key = "routines-more", contentType = "routines-more") {
                                MoreOverdueRoutinesRow(more = more, onOpen = { onRoutines(null) }, modifier = Modifier.animateItem())
                            }
                        }
                    }
                    // **Keep in step with the contactsRows arithmetic above.** The contacts told
                    // about and left unanswered, under the routines and over the hero: at most
                    // four a week can arrive, so three rows and a count is the whole of it. They
                    // answer the way every card does — a swipe held is "hablado".
                    items(state.routines.contacts.take(HOME_CONTACT_ROWS), key = { "contact-" + it.id }, contentType = { "contact" }) { contact ->
                        SwipeableCard(
                            onDone = { viewModel.markDone(contact.id) },
                            onDelete = { viewModel.delete(contact.id) },
                            modifier = Modifier.animateItem(),
                        ) {
                            ContactRow(contact = contact, now = nowState.value, onOpen = { onRoutines(contact.id) })
                        }
                    }
                    val moreContacts = state.routines.contacts.size - HOME_CONTACT_ROWS
                    if (moreContacts > 0) {
                        item(key = "contacts-more", contentType = "contacts-more") {
                            MoreContactsRow(more = moreContacts, onOpen = { onRoutines(null) }, modifier = Modifier.animateItem())
                        }
                    }
                }
                state.hero?.let { hero ->
                    // Keyed by the reminder and not by the slot: a swipe acts on release, and
                    // a hero that changed under a held thumb was a different reminder marked done.
                    val heroId = hero.card.id
                    item(key = HERO_KEY_PREFIX + heroId, contentType = CONTENT_HERO) {
                        // Swipeable like every other card: it is a reminder, and the one that
                        // matters most is the last one that should be impossible to deal with.
                        SwipeableCard(
                            onDone = { viewModel.markDone(heroId) },
                            onDelete = { viewModel.delete(heroId) },
                            modifier = Modifier.animateItem(),
                            shape = MaterialTheme.shapes.extraLarge,
                        ) {
                            HeroCard(
                                hero = hero,
                                clock = viewModel.clock,
                                today = today,
                                defaultTime = state.defaultTime,
                                onClick = { onOpen(hero.card.id) },
                                onLongClick = { actingOn = hero.card.id },
                                longClickLabel = cardActionsLabel,
                                onTogglePause = { viewModel.togglePause(hero.card.id, hero.card.paused) },
                                // The just-saved mark, on the one card it was built for: an edit
                                // that gives a reminder the soonest moment lands here.
                                marked = hero.card.id == marked,
                            )
                        }
                    }
                }
                // Under what fires next, before the day's verdict: one quiet line, and a door to Hechos.
                val line = cheer
                if (cheerShown && line != null) {
                    item(key = "cheer", contentType = "cheer") {
                        CheerRow(pick = line, onClick = onDoneList, modifier = Modifier.animateItem())
                    }
                }
                if (state.quietToday) {
                    item(key = "quiet-today", contentType = "quiet") { QuietTodayRow() }
                }
                for (section in state.sections) {
                    item(key = "section-${section.section}", contentType = CONTENT_SECTION) {
                        SectionHeader(
                            title = stringResource(section.section.titleRes),
                            accent = if (section.section == Section.OVERDUE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            trailing = section.cards.size.toString(),
                        )
                    }
                    // **A card is only reusable as the same kind of card.** The pool a
                    // LazyColumn hands a scrolling row its nodes back out of is keyed by content
                    // type, and with every item left at the default — null — they are all one
                    // kind: a card could be handed the slot a section heading had just vacated,
                    // and a folded one the slot of an open one. The shapes do not match, so the
                    // subtree is torn down and built again instead of reused, which is precisely
                    // the work a fast fling cannot afford (measured: composition is the whole of
                    // the UI thread's time here). The two card heights are two types for the
                    // same reason: they are different trees.
                    items(
                        section.cards,
                        key = { it.id },
                        contentType = { if (compactHome != (it.id in flippedCards)) CONTENT_CARD_COMPACT else CONTENT_CARD },
                    ) { card ->
                        SwipeableCard(
                            onDone = { viewModel.markDone(card.id) },
                            onDelete = { viewModel.delete(card.id) },
                            modifier = Modifier.animateItem(),
                        ) {
                            // The mode is the answer and the flipped ones are the exceptions
                            // to it; see HomeViewModel.flippedCards.
                            val cardCompact = compactHome != (card.id in flippedCards)
                            ReminderCard(
                                card = card,
                                today = today,
                                defaultTime = defaultTime,
                                zone = zone,
                                // **The tap is the fold, both ways** (0.71.0), and the form is
                                // behind the pencil. A gesture that can be taken back by making
                                // it again is the one a whole list can answer to; leaving for a
                                // form is not that, so it is named and asked for.
                                onEdit = { onOpen(card.id) },
                                onTogglePause = { viewModel.togglePause(card.id, card.paused) },
                                onLongClick = { actingOn = card.id },
                                longClickLabel = cardActionsLabel,
                                compact = cardCompact,
                                onToggleCompact = { viewModel.flipCard(card.id) },
                                marked = card.id == marked,
                            )
                        }
                    }
                }
                if (state.failed) {
                    item(key = "failed", contentType = "failed") {
                        EmptyState(
                            title = stringResource(R.string.home_failed_title),
                            body = stringResource(R.string.home_failed_body),
                            icon = Icons.Outlined.ErrorOutline,
                            actionLabel = stringResource(R.string.home_diagnostics),
                            onAction = onDiagnostics,
                        )
                    }
                }
                if (state.empty) {
                    item(key = "empty", contentType = "empty") {
                        EmptyState(
                            title = stringResource(R.string.home_empty_title),
                            body = stringResource(R.string.home_empty_body),
                            icon = Icons.Outlined.Lightbulb,
                            actionLabel = stringResource(R.string.home_empty_action),
                            // The same door as "Nuevo", asking the same question or not asking it.
                            onAction = { if (asksWhichKind) choosing = true else onNew() },
                            // The gestures this paragraph teaches are the only place they were
                            // ever taught, and this screen is gone with the first reminder: the
                            // guide is where they keep being said.
                            secondaryLabel = stringResource(R.string.guide_title),
                            onSecondary = onGuide,
                        )
                    }
                }
            }
        }
    }
}

private val Section.titleRes: Int
    get() = when (this) {
        Section.OVERDUE -> R.string.home_section_overdue
        Section.TODAY -> R.string.home_section_today
        Section.TOMORROW -> R.string.home_section_tomorrow
        Section.THIS_WEEK -> R.string.home_section_this_week
        Section.LATER -> R.string.home_section_later
        Section.WHENEVER -> R.string.home_section_whenever
        Section.NO_TRIGGER -> R.string.home_section_no_trigger
        Section.PAUSED -> R.string.home_section_paused
    }

/**
 * The name, the way into the settings, and the two lists this screen is not.
 *
 * It used to be "Hoy" over the date in mono, which is two lines saying something the phone's own
 * status bar says better and the sections below say again — "Vencidos", "Hoy", "Mañana" are
 * where the day actually lives. So the corner says whose screen this is instead, and the cog
 * that used to be the fourth of four icons in the far corner comes and stands next to it.
 *
 * **The name and the cog are one control**, not a label beside a button: there is nothing else
 * this corner has ever done, so anything a thumb lands on here means "ajustes" — a target the
 * width of the wordmark rather than 48 square points. The cog is drawn larger than the ordinary
 * glyph ([Sizes.cog]) so it reads as the way in rather than as one more thing in a row.
 */
@Composable
private fun Header(
    onSearch: () -> Unit,
    onDoneList: () -> Unit,
    onSettings: () -> Unit,
    onDiagnostics: () -> Unit,
    /** The tag the list is filtered by, said up here where the row of chips is not (0.68.0). */
    filter: TagFilter? = null,
    onClearFilter: () -> Unit = {},
) {
    val locale = currentLocale()
    // Material's own buttons do not buzz; the hand-rolled controls on this screen do, and the
    // same tap felt different by component (0.69.0).
    val haptics = Tokens.haptics
    val tap: (() -> Unit) -> () -> Unit = { act -> { haptics.perform(HapticFeedbackType.ContextClick); act() } }
    // **The controls on the right keep their width; the wordmark gives.** A Row measures its
    // unweighted children first, so the name at 28sp plus the cog took what they needed and at
    // a large font scale the four controls beside them were measured into what was left —
    // search, Hechos and diagnostics clipped off the edge. Weighted with `fill = false` the
    // wordmark is measured last, into the width the controls leave, and ellipsises there.
    // Full width, said: the weighted Spacer that used to be here stretched the row on its own,
    // and without it the row wrapped its content and the controls sat beside the name.
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f, fill = false)
                .clip(MaterialTheme.shapes.small)
                .clickable(role = Role.Button, onClick = tap(onSettings))
                .heightIn(min = Tokens.sizes.touch)
                .padding(end = Tokens.spacing.sm),
        ) {
            Text(
                // The launcher's own name, said the way a wordmark is said. Uppercased here
                // rather than stored twice, so there is one place the app is called anything.
                text = stringResource(R.string.app_name).uppercase(locale),
                style = MaterialTheme.typography.headlineMedium.copy(letterSpacing = Tracking.wordmark),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(Tokens.spacing.sm))
            // A new version downloaded and waiting marks the way in to it, so it is not left
            // unseen until somebody happens to open Settings. The ring is the header's ground.
            val staged = rememberStagedUpdate()
            Box {
                Icon(
                    imageVector = Icons.Outlined.Settings,
                    // The row merges its children, so this is what names the whole control: a
                    // reader hears "RWILCO, ajustes, botón", which is the truth about it.
                    contentDescription = stringResource(R.string.home_settings),
                    modifier = Modifier.size(Tokens.sizes.cog),
                )
                UpdateReadyBadge(
                    visible = staged != null,
                    ground = MaterialTheme.colorScheme.background,
                    modifier = Modifier.align(Alignment.TopEnd),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Twenty cards down a filtered list nothing said the list was filtered, and the
            // row of chips was off the top; the header comes back on any upward flick, so the
            // filter rides on it, with the × that clears it.
            if (filter != null) {
                TagChip(
                    label = filter.label(),
                    selected = true,
                    onClick = onClearFilter,
                    tint = (filter as? TagFilter.Named)?.let { tagColor(it.tag) },
                    trailingIcon = Icons.Outlined.Close,
                )
                Spacer(Modifier.width(Tokens.spacing.xs))
            }
            // Only while the encrypted copy has something waiting; see BackupBadge.
            BackupBadge()
            IconButton(onClick = tap(onSearch)) {
                Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.home_search))
            }
            IconButton(onClick = tap(onDoneList)) {
                Icon(Icons.Outlined.History, contentDescription = stringResource(R.string.home_done_list))
            }
            // One tap, and the report is on the clipboard. It has always been three screens
            // deep in the settings, which is the wrong depth for the thing somebody reaches for
            // at the exact moment the app has just done something inexplicable — by the time
            // they have found it, the log has moved on.
            IconButton(onClick = tap(onDiagnostics)) {
                // The same size as the two beside it: it is a way out of trouble, not a
                // feature, and it should sit quietly until somebody needs it.
                Icon(Icons.Outlined.BugReport, contentDescription = stringResource(R.string.home_diagnostics))
            }
        }
    }
}

/**
 * The row of chips: "todas", then the tags in their own colours, then the app's own two —
 * "sin etiqueta" and "en pausa" — neutral, at the end, and only while they have anything in
 * them. Housekeeping belongs after the filing, not in the middle of it.
 */
@Composable
private fun TagFilterRow(
    tags: List<TagFilter>,
    selected: TagFilter?,
    onSelect: (TagFilter?) -> Unit,
    /**
     * The way to the panel that administers them, at the end of the row where the presets keep
     * theirs. Null on the search overlay: that row is a way of finding reminders, and a "+" on
     * it would offer to file while somebody is looking for something.
     */
    onManage: (() -> Unit)? = null,
) {
    // Docked rather than the last item, which is where the presets' one sits. Theirs is the end
    // of a handful of buttons; this row holds every tag there is and the app's own three, so
    // "at the end" would be two screens of scrolling away — the same hidden door this was meant
    // to replace. It stays at the end of the row, and always in it.
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.sm),
            modifier = Modifier.weight(1f),
        ) {
            item(key = "all", contentType = CONTENT_TAG) {
                TagChip(label = stringResource(R.string.home_all_tags), selected = selected == null, onClick = { onSelect(null) })
            }
            items(tags, key = { it.key }, contentType = { CONTENT_TAG }) { tag ->
                TagChip(
                    label = tag.label(),
                    selected = tag == selected,
                    onClick = { onSelect(tag) },
                    // The places wear the family's own colour and its pin, and no word at all: a
                    // pin is what a place looks like everywhere else in this app, and the hue is
                    // one no tag can have (the tag circle has the three family hues cut out of
                    // it), so it cannot be read as somebody's word for something.
                    tint = when (tag) {
                        is TagFilter.Named -> tagColor(tag.tag)
                        TagFilter.Place -> familyColor(TriggerFamily.PLACE, LocalDarkTheme.current)
                        else -> null
                    },
                    icon = Icons.Outlined.Place.takeIf { tag == TagFilter.Place },
                )
            }
        }
        if (onManage != null) {
            Spacer(Modifier.width(Tokens.spacing.sm))
            ManageTagsChip(onManage)
        }
    }
}

/** The "+" that ends the row: the same door, in the same place, as the presets' one. */
@Composable
private fun ManageTagsChip(onClick: () -> Unit) {
    val haptics = Tokens.haptics
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = {
            haptics.perform(HapticFeedbackType.Confirm)
            onClick()
        },
        shape = MaterialTheme.shapes.small,
        color = scheme.surfaceContainerHigh,
        border = BorderStroke(Tokens.strokes.control, scheme.outline),
        modifier = Modifier
            .heightIn(min = Tokens.sizes.touch)
            .width(Tokens.sizes.touch),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Outlined.Add,
                contentDescription = stringResource(R.string.home_tags_manage),
                tint = scheme.onSurface,
                modifier = Modifier.size(Tokens.sizes.glyphMedium),
            )
        }
    }
}

/** Stable across a rename of nothing: a tag is its own key, and the app's two are constants. */
private val TagFilter.key: String
    get() = when (this) {
        is TagFilter.Named -> "tag-$tag"
        TagFilter.Untagged -> "rwilco-untagged"
        TagFilter.Paused -> "rwilco-paused"
        TagFilter.Place -> "rwilco-place"
    }

@Composable
private fun TagFilter.label(): String = when (this) {
    is TagFilter.Named -> tag
    TagFilter.Untagged -> stringResource(R.string.home_tag_untagged)
    TagFilter.Paused -> stringResource(R.string.home_tag_paused)
    TagFilter.Place -> stringResource(R.string.home_tag_place)
}

/** How long a just-saved card stays lit: long enough to be caught, short enough not to be worn. */
private const val MARK_MS = 1_400L

/**
 * How long after the app opens a waiting card that arrives still takes the list to the top.
 * Home's rows are local and read in well under this; past it, the list is somebody's again.
 */
private const val OPENING_WAIT_MS = 3_000L

/** The hero's row is keyed by its slot, not by the reminder alone; read by the just-saved effect. */
private const val HERO_KEY_PREFIX = "hero-"

/*
 * What each row of Home *is*, for the list's reuse pool.
 *
 * A LazyColumn keeps the nodes of a row that scrolls off and hands them to the next row of the
 * same content type, so that composing it can skip everything the two have in common. Left at
 * the default the type is null for every row, which makes them all one kind and the reuse
 * worthless: the tree that comes back is a section heading's and the tree being asked for is a
 * card's, so it is thrown away and built from nothing. Naming them is the whole fix, and it is
 * worth naming even the one-off rows — a card must not be given the strip's slot either.
 */
private const val CONTENT_CARD = "card"
private const val CONTENT_CARD_COMPACT = "card-compact"
private const val CONTENT_HERO = "hero"
private const val CONTENT_SECTION = "section"
private const val CONTENT_TAG = "tag"
private const val CONTENT_HIT = "hit"

/**
 * The line of encouragement (0.151.0): the same quiet weight as "nada para hoy" — a small glyph
 * and a line in the second ink, no card, no colour — because it is a remark, not a thing to do.
 * The whole row is the door to Hechos, where the numbers it talks about live.
 */
@Composable
private fun CheerRow(pick: CheerPick, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val resources = LocalContext.current.resources
    val configuration = LocalConfiguration.current
    val text = remember(pick, configuration) { CheerText.format(resources, pick) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClickLabel = stringResource(R.string.cheer_open_done), onClick = onClick)
            .testTag(HOME_CHEER_TAG)
            .heightIn(min = Tokens.sizes.touch)
            .padding(vertical = Tokens.spacing.xs),
    ) {
        Icon(
            imageVector = Icons.Outlined.AutoAwesome,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(Tokens.sizes.glyph),
        )
        Spacer(Modifier.width(Tokens.spacing.sm))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** "Nada para hoy": one quiet line where the day's section would be, so the list has a verdict. */
@Composable
private fun QuietTodayRow() {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = Tokens.spacing.xs)) {
        Icon(
            imageVector = Icons.Outlined.EventAvailable,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(Tokens.sizes.glyph),
        )
        Spacer(Modifier.width(Tokens.spacing.sm))
        Text(
            text = stringResource(R.string.home_quiet_today),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The dictation sheet, when there is one: the only place on Home that reads its state. */
@Composable
private fun DictationSheet(
    viewModel: HomeViewModel,
    ear: Listener,
    hereLabel: String,
    defaultTime: java.time.LocalTime,
    zone: java.time.ZoneId,
    onOpen: (String) -> Unit,
    onNewFromWords: (String) -> Unit,
    onNewFromForm: (String) -> Unit,
    onEditFromVoice: (id: String, text: String, form: String?) -> Unit,
    /** A reminder was written and its sheet has gone: the list goes to its card. */
    onDictated: (String) -> Unit,
) {
    val voice by viewModel.voice.collectAsStateWithLifecycle()
    val current = voice ?: return
    val preview by viewModel.voicePreview.collectAsStateWithLifecycle()
    val vocabulary by viewModel.vocabulary.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    val voiceWhy = mapOf(
        VoiceOutcome.Why.NOTHING to stringResource(R.string.voice_to_editor_nothing),
        VoiceOutcome.Why.PARTIAL to stringResource(R.string.voice_to_editor_partial),
        VoiceOutcome.Why.NO_WORDS to stringResource(R.string.voice_to_editor_no_words),
        VoiceOutcome.Why.NO_FIX to stringResource(R.string.voice_to_editor_no_fix),
        VoiceOutcome.Why.REFUSED to stringResource(R.string.voice_to_editor_refused),
        VoiceOutcome.Why.GEMINI_KEY to stringResource(R.string.voice_to_editor_gemini_key),
        VoiceOutcome.Why.GEMINI_FAILED to stringResource(R.string.voice_to_editor_gemini_failed),
    )
    val voiceUndone = stringResource(R.string.voice_undone)
    val createdUndo = stringResource(R.string.voice_created_named)
    val undoLabel = stringResource(R.string.common_undo)
    VoiceSheet(
        state = current,
        listener = ear,
        preview = preview,
        vocabulary = vocabulary,
        today = localToday(),
        defaultTime = defaultTime,
        zone = zone,
        onEvent = { event -> viewModel.onVoice(event, hereLabel) },
        onStop = viewModel::stopVoice,
        onUndo = { reminder ->
            viewModel.closeVoice()
            viewModel.undoSpoken(reminder)
            snackbar.show(voiceUndone)
        },
        onEdit = { reminder ->
            viewModel.closeVoice()
            onOpen(reminder.id)
        },
        onAlternative = viewModel::useAlternative,
        onConfirm = viewModel::confirmVoice,
        onToEditor = { words, why, form, replacing ->
            // Never the marks of words kept as words: the editor shows plain words.
            val text = plain(words)
            viewModel.closeVoice()
            why?.let { snackbar.show(voiceWhy.getValue(it)) }
            when {
                // A fix of a reminder already written opens on that reminder, the new words on it.
                replacing != null -> onEditFromVoice(replacing, text, form)
                form != null -> onNewFromForm(form)
                else -> onNewFromWords(text)
            }
        },
        onClosed = {
            // Asked at the moment it goes, not when the sheet was drawn: a reading chosen since is
            // the same id, and a sheet that never wrote anything has nothing to go to. A routine
            // has no card on the list (as when the editor saves one), so the list stays put.
            val created = (viewModel.voice.value as? VoiceState.Created)?.reminder
            viewModel.closeVoice()
            created?.takeIf { !it.isRoutine }?.id?.let(onDictated)
            // The sheet may have gone by itself: the undo stays a moment longer, down here (0.191.0).
            created?.let { reminder -> snackbar.show(createdUndo.format(reminder.text), undoLabel) { viewModel.undoSpoken(reminder) } }
        },
    )
}

