package dev.rwilco.ui.routines

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.rwilco.RwilcoApplication
import dev.rwilco.alarm.ReminderFiring
import dev.rwilco.alarm.Door
import dev.rwilco.model.isRoutine
import dev.rwilco.model.routineDeadline
import dev.rwilco.model.planChoices
import dev.rwilco.model.PlanChoice
import dev.rwilco.model.dayParts
import dev.rwilco.model.FiringEvent
import dev.rwilco.model.FiringKind
import dev.rwilco.data.ReminderRepository
import dev.rwilco.data.SettingsStore
import dev.rwilco.model.AppSettings
import dev.rwilco.model.Reminder
import dev.rwilco.model.snoozeTerms
import dev.rwilco.model.snoozeBoard
import dev.rwilco.model.SnoozeTerms
import dev.rwilco.model.SnoozeBoard
import dev.rwilco.model.contactScheduleOf
import dev.rwilco.model.RoutineFilter
import dev.rwilco.model.SnoozeOffer
import dev.rwilco.model.Status
import dev.rwilco.model.dayShape
import dev.rwilco.model.nextFire
import dev.rwilco.model.moment
import dev.rwilco.ui.home.UNDO_DELETE_MS
import dev.rwilco.ui.home.shownOpen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import dev.rwilco.ui.components.PauseAsk
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** What the routines screen says in a snackbar, each with a way back. */
sealed interface RoutinesEvent {
    /**
     * «¿He hecho «X»? Sí»: the count starts again; [comesBackAt] is when it will next ask, and
     * [line] the history line it wrote, which its undo takes back.
     */
    data class Done(val reminder: Reminder, val comesBackAt: Instant?, val line: Long? = null) : RoutinesEvent

    /** A routine left the list; [history] is what the cascade took with it, for the undo. */
    data class Deleted(val reminder: Reminder, val history: List<FiringEvent>) : RoutinesEvent

    /** Paused or resumed; [until] is the day a pause lifts itself, when it was given one. */
    data class Paused(val reminder: Reminder, val paused: Boolean, val until: LocalDate? = null) : RoutinesEvent

    /**
     * Put off until [until]; null with [cancelled] is the snooze being taken back. [line] is the
     * history line it wrote, which the undo takes back with the row.
     */
    data class Snoozed(val reminder: Reminder, val until: Instant?, val cancelled: Boolean = false, val line: Long? = null) : RoutinesEvent

    /** «¿Cuándo lo haces?» answered with [at]: kept as a plan, or — past the deadline — put off. */
    data class Planned(val at: Instant, val result: ReminderFiring.Planned) : RoutinesEvent
}

/**
 * The routines: the list, the filter, and the same answers Home gives a card — through the same
 * doors. "Sí, lo he hecho" is [ReminderFiring.dismiss], which under a routine is the reset
 * (`Routines.kt`); a delete keeps its minute of undo exactly as Home's does.
 */
class RoutinesViewModel(
    private val repository: ReminderRepository,
    private val firing: ReminderFiring,
    private val store: SettingsStore,
    settings: Flow<AppSettings?>,
    val clock: Clock,
) : ViewModel() {

    private val filter = MutableStateFlow<RoutineFilter>(RoutineFilter.All)
    private val query = MutableStateFlow("")
    private val startTick = MutableStateFlow(clock.instant())
    private val events = Channel<RoutinesEvent>(Channel.BUFFERED)
    val eventFlow: Flow<RoutinesEvent> = events.receiveAsFlow()

    /** A minute pulse, alive only while the screen is: a "Sí" turns into a "No" on its own. */
    private val minutePulse = flow {
        while (true) {
            delay(60_000L - Math.floorMod(clock.millis(), 60_000L))
            emit(clock.instant())
        }
    }

    val state: StateFlow<RoutinesUiState> = combine(
        repository.open,
        settings.filterNotNull(),
        filter,
        query,
        merge(startTick, minutePulse),
    ) { reminders, current, chosen, words, _ ->
        buildRoutinesState(reminders, chosen, clock.instant(), clock.zone, current.dayStart, words, current::contactScheduleOf)
    }
        .flowOn(Dispatchers.Default)
        .catch { failure ->
            Log.e(TAG, "could not build the routines", failure)
            emit(RoutinesUiState(loaded = true, failed = true))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RoutinesUiState())

    /** How long "un rato" is on the menu's snooze offers: the person's own length. */
    val snoozeCustomMinutes: StateFlow<Int> = settings.filterNotNull().map { it.snoozeCustomMinutes }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings().snoozeCustomMinutes)

    /** The same board a card's menu and the alert read: which offers show, and which wait behind the door. */
    val snoozeBoard: StateFlow<SnoozeBoard> = settings.filterNotNull().map { snoozeBoard(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), snoozeBoard(AppSettings()))
    val snoozeTerms: StateFlow<SnoozeTerms> = settings.filterNotNull().map { it.snoozeTerms }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings().snoozeTerms)

    /** The hour a date with no time of its own means, which is what the calendar opens on. */
    val defaultTime: StateFlow<LocalTime> = settings.filterNotNull().map { it.defaultTime }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings().defaultTime)

    /** The routines down to their words and their track; see [AppSettings.compactRoutines]. */
    val compact: StateFlow<Boolean> = settings.filterNotNull().map { it.compactRoutines }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings().compactRoutines)

    /**
     * The rows showing the *opposite* of the mode: open ones while the list is folded, folded
     * ones while it is not. The exceptions to the mode rather than a state per row, exactly as
     * Home keeps them ([dev.rwilco.ui.home.HomeViewModel.flippedCards], [shownOpen]) — screen
     * state, because a routine opened out to read it is a thing somebody is doing now.
     */
    private val flipped = MutableStateFlow(emptySet<String>())
    val flippedRows: StateFlow<Set<String>> = flipped

    fun setCompact(compact: Boolean) {
        // A toggle that left yesterday's exceptions behind would be a mode that does not quite
        // do what it says.
        flipped.value = emptySet()
        viewModelScope.launch { store.update { it.copy(compactRoutines = compact) } }
    }

    /** One row in or out of step with the mode: the tap on a card, both ways. */
    fun flipRow(id: String) {
        flipped.value = if (id in flipped.value) flipped.value - id else flipped.value + id
    }

    /** One row open whatever the mode: what arriving from Home's overdue line asks for. */
    fun expandRow(id: String) {
        flipped.value = shownOpen(flipped.value, id, compact.value)
    }

    /** What the search field types; blank is not searching. */
    fun search(words: String) { query.value = words }

    /** Tapping the selected chip again clears the filter. */
    fun selectFilter(chosen: RoutineFilter) {
        filter.value = if (chosen == filter.value) RoutineFilter.All else chosen
    }

    /**
     * The swipe that says "sí, lo he hecho": the same door as every other "hecho" in the app,
     * which under a routine moves the count to now and re-arms the deadline.
     */
    fun markDone(id: String) {
        viewModelScope.launch {
            val before = repository.get(id) ?: return@launch
            val line = firing.dismiss(id, via = Door.ROUTINES)
            events.send(RoutinesEvent.Done(before, comesBack(id), line))
        }
    }

    /**
     * The routine a "lo hice otro día" is being dated for — the row itself and the hour the day
     * starts at, so the sheet can say why a day will not do before the button does
     * ([doneEarlierRefusal]). ViewModel state: it has to outlive a rotation with the sheet up.
     */
    data class Dating(val reminder: Reminder, val dayStart: LocalTime)

    private val _dating = MutableStateFlow<Dating?>(null)
    val dating: StateFlow<Dating?> = _dating

    fun askWhenDone(id: String) {
        viewModelScope.launch {
            val reminder = repository.get(id) ?: return@launch
            _dating.value = Dating(reminder, store.settings.first().dayStart)
        }
    }

    fun cancelDating() {
        _dating.value = null
    }

    /** «¿Cuándo lo haces?» being answered for [reminder]: the slots ahead of its deadline (D2). */
    data class Planning(val reminder: Reminder, val choices: List<PlanChoice>)

    private val _planning = MutableStateFlow<Planning?>(null)
    val planning: StateFlow<Planning?> = _planning

    fun askPlan(id: String) {
        viewModelScope.launch {
            val reminder = repository.get(id)?.takeIf { it.isRoutine } ?: return@launch
            val settings = store.settings.first()
            val now = clock.instant()
            val deadline = reminder.routineDeadline(clock.zone, settings.dayStart)?.takeIf { it > now }
            _planning.value = Planning(reminder, planChoices(now, clock.zone, settings.dayParts, deadline))
        }
    }

    fun cancelPlan() {
        _planning.value = null
    }

    /** The moment chosen: a plan when it is before the deadline, a put-off when it is after ([ReminderFiring.plan]). */
    fun plan(at: Instant) {
        val asked = _planning.value ?: return
        _planning.value = null
        viewModelScope.launch {
            events.send(RoutinesEvent.Planned(at, firing.plan(asked.reminder.id, at)))
        }
    }

    /**
     * "Sí — pero fue el lunes": [ReminderFiring.doneEarlier], which asks the refusal again under
     * its own lock. Said and undone exactly as a "hecho" is: the word is the same, only the day
     * is not.
     */
    fun doneEarlier(at: Instant) {
        val asked = _dating.value ?: return
        _dating.value = null
        viewModelScope.launch {
            val before = repository.get(asked.reminder.id) ?: return@launch
            val dated = firing.doneEarlier(before.id, at)
            if (dated.written) events.send(RoutinesEvent.Done(before, comesBack(before.id), dated.line))
        }
    }

    /**
     * "Lo hice a su hora": [ReminderFiring.doneOnTime], which dates the "hecho" to the deadline
     * and asks again under its own lock whether that still answers anything. Said and undone
     * exactly as a "hecho" is.
     */
    fun doneOnTime(id: String) {
        viewModelScope.launch {
            val before = repository.get(id) ?: return@launch
            val dated = firing.doneOnTime(id, via = Door.ROUTINES)
            if (dated.written) events.send(RoutinesEvent.Done(before, comesBack(id), dated.line))
        }
    }

    /** When [id] next rings, read off the row the dismissal left. */
    private suspend fun comesBack(id: String): Instant? {
        val after = repository.get(id)?.takeIf { it.status == Status.ACTIVE } ?: return null
        val current = store.settings.first()
        return nextFire(after, clock.instant(), clock.zone, current.defaultTime, current.dayStart, current.dayShape)?.moment
    }

    fun delete(id: String) {
        viewModelScope.launch {
            val reminder = repository.get(id) ?: return@launch
            val history = repository.historyAsWritten(id)
            repository.delete(id)
            val event = RoutinesEvent.Deleted(reminder, history)
            keepUndoable(event)
            events.send(event)
        }
    }

    /** The last delete, undoable for a minute whatever the snackbar does — as on Home. */
    val pendingDelete: StateFlow<RoutinesEvent.Deleted?> get() = _pendingDelete
    private val _pendingDelete = MutableStateFlow<RoutinesEvent.Deleted?>(null)
    private var pendingDeleteTimer: Job? = null

    private fun keepUndoable(removed: RoutinesEvent.Deleted) {
        pendingDeleteTimer?.cancel()
        _pendingDelete.value = removed
        pendingDeleteTimer = viewModelScope.launch {
            delay(UNDO_DELETE_MS)
            _pendingDelete.compareAndSet(removed, null)
        }
    }

    /**
     * The undo of a "hecho", dated or not: the row as it was — a "hecho" moved the count, and only
     * the whole row puts it back — and the line it wrote taken back, which the statistics would
     * otherwise count as a hecho nobody gave.
     */
    fun undoDone(event: RoutinesEvent.Done) {
        viewModelScope.launch {
            repository.restore(event.reminder)
            event.line?.let { repository.forgetLine(event.reminder.id, it) }
        }
    }

    /** The snooze the row had before, and the line this one wrote taken back. */
    fun undoSnooze(event: RoutinesEvent.Snoozed) {
        viewModelScope.launch {
            repository.restore(event.reminder)
            event.line?.let { repository.forgetLine(event.reminder.id, it, keepIfRangSince = true) }
        }
    }

    /** The row exactly as it was, and after a delete its history with it. */
    fun undo(reminder: Reminder, history: List<FiringEvent> = emptyList()) {
        _pendingDelete.value?.let { pending ->
            if (pending.reminder.id == reminder.id && _pendingDelete.compareAndSet(pending, null)) pendingDeleteTimer?.cancel()
        }
        viewModelScope.launch { repository.restore(reminder, history) }
    }

    fun togglePause(id: String, paused: Boolean) {
        viewModelScope.launch {
            val reminder = repository.get(id) ?: return@launch
            repository.setStatus(id, if (paused) Status.ACTIVE else Status.PAUSED)
            if (!paused) firing.paused(id)
            events.send(RoutinesEvent.Paused(reminder, paused = !paused))
        }
    }

    fun undoPause(event: RoutinesEvent.Paused) {
        viewModelScope.launch {
            // Back to a pause is back to its day too: see [ReminderRepository.pauseUntil].
            if (event.reminder.status == Status.PAUSED) repository.pauseUntil(event.reminder.id, event.reminder.pausedUntil)
            else repository.setStatus(event.reminder.id, event.reminder.status)
        }
    }

    private val _pausing = MutableStateFlow<PauseAsk?>(null)

    /** "Pausar hasta un día…", asked from the menu: the calendar is up while this is not null. */
    val pausing: StateFlow<PauseAsk?> = _pausing

    fun askPauseUntil(id: String) {
        viewModelScope.launch { _pausing.value = repository.get(id)?.let { PauseAsk(it, store.settings.first()) } }
    }

    fun cancelPauseUntil() {
        _pausing.value = null
    }

    fun pauseUntil(day: LocalDate) {
        val id = _pausing.value?.reminder?.id ?: return
        _pausing.value = null
        viewModelScope.launch {
            // Read again: it may have rung, or been dealt with, while the calendar was up.
            val reminder = repository.get(id)?.takeIf { it.status != Status.DONE } ?: return@launch
            repository.pauseUntil(id, day)
            firing.paused(id)
            events.send(RoutinesEvent.Paused(reminder, paused = true, until = day))
        }
    }

    /** "Posponer" from a held row: the same door the notification and the alert screen use. */
    fun snooze(id: String, snooze: SnoozeOffer) {
        viewModelScope.launch {
            val before = repository.get(id) ?: return@launch
            val line = firing.snooze(id, snooze)
            events.send(RoutinesEvent.Snoozed(before, repository.get(id)?.snoozedUntil, line = line))
        }
    }

    /** "A una fecha concreta": the same door, at a moment picked off a calendar. */
    fun snoozeUntil(id: String, until: Instant) {
        viewModelScope.launch {
            val before = repository.get(id) ?: return@launch
            val line = firing.snoozeUntil(id, until)
            events.send(RoutinesEvent.Snoozed(before, repository.get(id)?.snoozedUntil, line = line))
        }
    }

    fun cancelSnooze(id: String) {
        viewModelScope.launch {
            val before = repository.get(id) ?: return@launch
            firing.unsnooze(id)
            events.send(RoutinesEvent.Snoozed(before, null, cancelled = true))
        }
    }

    class Factory(private val app: RwilcoApplication) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            RoutinesViewModel(app.repository, app.firing, app.settingsStore, app.settings, app.clock) as T
    }
}

private const val TAG = "RoutinesViewModel"
