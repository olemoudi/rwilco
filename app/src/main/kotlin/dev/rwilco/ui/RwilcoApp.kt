package dev.rwilco.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.rwilco.model.Closeness
import dev.rwilco.model.ContactKind
import dev.rwilco.model.LinkReading
import dev.rwilco.model.Recurrence
import dev.rwilco.model.ReminderLinks
import dev.rwilco.MainActivity
import dev.rwilco.R
import dev.rwilco.RwilcoApplication
import dev.rwilco.diag.collectDiagnostics
import dev.rwilco.diag.report
import dev.rwilco.ui.components.HoldOverlay
import dev.rwilco.ui.components.HoldOverlayState
import dev.rwilco.ui.components.LocalHoldOverlay
import dev.rwilco.ui.components.LocalSnackbar
import dev.rwilco.ui.components.rememberSnackbarController
import dev.rwilco.ui.done.DoneScreen
import dev.rwilco.ui.done.DoneViewModel
import dev.rwilco.ui.guide.GuideScreen
import dev.rwilco.ui.routines.RoutinesScreen
import dev.rwilco.ui.routines.RoutinesViewModel
import dev.rwilco.ui.editor.EditorScreen
import dev.rwilco.ui.editor.EditorViewModel
import dev.rwilco.ui.editor.linkFormJson
import dev.rwilco.ui.home.HomeScreen
import dev.rwilco.ui.home.HomeViewModel
import dev.rwilco.ui.home.JustDeleted
import dev.rwilco.ui.home.JustSaved
import dev.rwilco.ui.settings.BackupScreen
import dev.rwilco.ui.settings.BackupViewModel
import dev.rwilco.ui.settings.DiagnosticsScreen
import dev.rwilco.ui.settings.SettingsScreen
import dev.rwilco.ui.settings.SettingsViewModel
import dev.rwilco.ui.settings.WatchLogScreen
import dev.rwilco.ui.settings.WhatsNewSheet
import dev.rwilco.ui.theme.Tokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.rwilco.Destinations

@Composable
fun RwilcoApp(
    app: RwilcoApplication,
    requestedDestination: String? = null,
    onDestinationConsumed: () -> Unit = {},
    /** When the app was last opened; see MainActivity.openedAt. */
    openedAt: Long = 0L,
) {
    val navController = rememberNavController()
    val snackbarHost = remember { SnackbarHostState() }
    val snackbar = rememberSnackbarController(snackbarHost)
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val diagnosticsCopied = stringResource(R.string.home_diagnostics_copied)
    val diagnosticsFailed = stringResource(R.string.home_diagnostics_failed)
    val linkPartialMessage = stringResource(R.string.link_partial)
    val linkTooNewMessage = stringResource(R.string.link_too_new)
    val linkUnreadableMessage = stringResource(R.string.link_unreadable)
    val motion = Tokens.motion
    // What a held button dims the screen with. At the root because that is what it covers.
    val holdOverlay = remember { HoldOverlayState() }

    // A launcher shortcut for a pinned preset: Home does the writing, so it is handed to Home
    // rather than navigated to, and the stack is popped back to Home if the app was elsewhere.
    var requestedPreset by remember { mutableStateOf<String?>(null) }
    // The "Dictar" shortcut, handed to Home the same way: the sheet opens over it.
    var requestedDictation by remember { mutableStateOf(false) }
    /** The reminder a save just wrote, until Home has taken somebody to it. */
    var justSaved by remember { mutableStateOf<JustSaved?>(null) }
    /** The reminder the editor just deleted, until Home has put its undo row up. */
    var justDeleted by remember { mutableStateOf<JustDeleted?>(null) }
    // **A door in from outside opens over Home, whatever was open** (0.93.0). Each of these used
    // to navigate on top of the current screen, so a notification tapped from the editor put
    // Settings over somebody's half-written reminder, and a second vault notice tapped from the
    // Backup screen built Home → Backup → Settings → Backup, with a phantom Settings to walk
    // back through. The stack is popped to Home first, as the preset shortcut always did.
    LaunchedEffect(requestedDestination) {
        val reminderId = MainActivity.reminderIdIn(requestedDestination)
        val sharedText = Destinations.sharedTextIn(requestedDestination)
        val presetId = Destinations.presetIdIn(requestedDestination)
        val link = Destinations.linkIn(requestedDestination)
        fun <T : Any> open(route: T) = navController.navigate(route) {
            popUpTo(Routes.Home) { inclusive = false }
            launchSingleTop = true
        }
        when {
            requestedDestination == Destinations.NEW -> {
                open(Routes.Editor())
                onDestinationConsumed()
            }
            presetId != null -> {
                navController.popBackStack(Routes.Home, inclusive = false)
                requestedPreset = presetId
                onDestinationConsumed()
            }
            requestedDestination == Destinations.DICTATE -> {
                navController.popBackStack(Routes.Home, inclusive = false)
                requestedDictation = true
                onDestinationConsumed()
            }
            sharedText != null -> {
                open(Routes.Editor(sharedText = sharedText))
                onDestinationConsumed()
            }
            // A rwilco://new link (0.225.0): the editor, filled in, and nothing written until
            // Guardar. Read off the main thread against the saved places — a place can be named
            // by its label alone — and in the screen's own scope: consuming the destination
            // restarts this effect, which would cancel a read still under way.
            link != null -> {
                scope.launch {
                    val current = app.settings.filterNotNull().first()
                    val reading = withContext(Dispatchers.Default) { ReminderLinks.read(link, current.savedPlaces) }
                    // Back on the main thread by name: a NavController may only be touched from
                    // there, and what a read resumes on is the composition's dispatcher, which is
                    // not the main thread everywhere (the Compose test clock's is not, and a
                    // navigation from a worker left a back-stack entry that crashed the
                    // activity's destruction).
                    withContext(Dispatchers.Main) {
                        when (reading) {
                            is LinkReading.Read -> {
                                val linked = reading.reminder
                                val actions = linked.actions ?: if (linked.recurrence is Recurrence.Since) current.routineActions else current.defaultActions
                                open(Routes.Editor(spokenForm = linkFormJson(linked, actions, app.clock.instant())))
                                if (reading.partial) snackbar.show(linkPartialMessage)
                            }
                            is LinkReading.TooNew -> snackbar.show(linkTooNewMessage)
                            LinkReading.Unreadable -> snackbar.show(linkUnreadableMessage)
                        }
                    }
                }
                onDestinationConsumed()
            }
            requestedDestination == MainActivity.DESTINATION_SETTINGS -> {
                open(Routes.Settings)
                onDestinationConsumed()
            }
            requestedDestination == MainActivity.DESTINATION_ROUTINES -> {
                open(Routes.Routines())
                onDestinationConsumed()
            }
            requestedDestination == MainActivity.DESTINATION_DONE -> {
                open(Routes.Done)
                onDestinationConsumed()
            }
            // An overdue routine's own launcher shortcut: the list, with that one in view.
            MainActivity.routineIdIn(requestedDestination) != null -> {
                open(Routes.Routines(MainActivity.routineIdIn(requestedDestination), plan = MainActivity.routinePlanIn(requestedDestination)))
                onDestinationConsumed()
            }
            requestedDestination == MainActivity.DESTINATION_BACKUP -> {
                // Settings underneath, so "back" from the backup lands where it lives.
                open(Routes.Settings)
                navController.navigate(Routes.Backup) { launchSingleTop = true }
                onDestinationConsumed()
            }
            requestedDestination == MainActivity.DESTINATION_WATCH_LOG -> {
                // The watch's notices name a number; this is the log it came from (0.93.0). They
                // used to land on the Settings index, with the log two folds and a tap away.
                open(Routes.Settings)
                navController.navigate(Routes.WatchLog) { launchSingleTop = true }
                onDestinationConsumed()
            }
            reminderId != null -> {
                open(Routes.Editor(reminderId))
                onDestinationConsumed()
            }
        }
    }

    CompositionLocalProvider(LocalSnackbar provides snackbar, LocalHoldOverlay provides holdOverlay, LocalClock provides app.clock) {
        Box(Modifier.fillMaxSize()) {
            NavHost(
                navController = navController,
                startDestination = Routes.Home,
                // A short rise-and-fade: screens arrive from the thumb's side of the phone.
                enterTransition = { fadeIn(tween(motion.medium)) + slideInVertically(tween(motion.medium, easing = motion.emphasized)) { it / 16 } },
                exitTransition = { fadeOut(tween(motion.fast)) },
                popEnterTransition = { fadeIn(tween(motion.medium)) },
                popExitTransition = { fadeOut(tween(motion.fast)) + slideOutVertically(tween(motion.medium, easing = motion.emphasized)) { it / 16 } },
            ) {
                composable<Routes.Home> {
                    HomeScreen(
                        viewModel = viewModel(factory = HomeViewModel.Factory(app)),
                        openedAt = openedAt,
                        justSaved = justSaved,
                        onJustSavedShown = { justSaved = null },
                        justDeleted = justDeleted,
                        onJustDeletedShown = { justDeleted = null },
                        requestedPreset = requestedPreset,
                        onPresetConsumed = { requestedPreset = null },
                        requestedDictation = requestedDictation,
                        onDictationConsumed = { requestedDictation = false },
                        onNewFromWords = { text -> navController.navigateOnce(Routes.Editor(sharedText = text)) },
                        onNewFromForm = { form -> navController.navigateOnce(Routes.Editor(spokenForm = form)) },
                        onEditFromVoice = { id, text, form ->
                            navController.navigateOnce(Routes.Editor(reminderId = id, sharedText = text.takeIf { form == null }, spokenForm = form))
                        },
                        onNew = { navController.navigateOnce(Routes.Editor()) },
                        onNewFromPreset = { id -> navController.navigateOnce(Routes.Editor(fromPresetId = id)) },
                        onEditPreset = { id -> navController.navigateOnce(Routes.Editor(editPresetId = id)) },
                        onNewPreset = { navController.navigateOnce(Routes.Editor(newPreset = true)) },
                        onOpen = { id -> navController.navigateOnce(Routes.Editor(id)) },
                        onClone = { id -> navController.navigateOnce(Routes.Editor(cloneOfId = id)) },
                        onKeepAsPreset = { id -> navController.navigateOnce(Routes.Editor(cloneOfId = id, newPreset = true)) },
                        onDoneList = { navController.navigateOnce(Routes.Done) },
                        onRoutines = { focus -> navController.navigateOnce(Routes.Routines(focus)) },
                        onSettings = { navController.navigateOnce(Routes.Settings) },
                        onGuide = { navController.navigateOnce(Routes.Guide) },
                        // Built here rather than in the ViewModel: a report is a snapshot of the
                        // whole app — permissions, settings, the alarm log, the place watch —
                        // and Home's ViewModel knows about none of that. Collected fresh on
                        // every tap, because the reason for tapping is always something that
                        // just happened.
                        onDiagnostics = {
                            scope.launch {
                                val report = runCatching { app.collectDiagnostics().report() }.getOrNull()
                                if (report == null) {
                                    snackbar.show(diagnosticsFailed)
                                } else {
                                    clipboard.setText(AnnotatedString(report))
                                    snackbar.show(diagnosticsCopied)
                                }
                            }
                        },
                    )
                }
                composable<Routes.Editor> { entry ->
                    val route = entry.toRoute<Routes.Editor>()
                    val presetDeletedMessage = stringResource(R.string.preset_deleted)
                    val undoLabel = stringResource(R.string.common_undo)
                    EditorScreen(
                        viewModel = viewModel(
                            key = "editor/${route.reminderId}/${route.fromPresetId}/${route.cloneOfId}/${route.editPresetId}/${route.newPreset}/${route.sharedText}/${route.routine}/${route.contactKind}/${route.contactCloseness}/${route.spokenForm.hashCode()}",
                            factory = EditorViewModel.Factory(
                                app, route.reminderId, route.fromPresetId, route.cloneOfId, route.editPresetId, route.newPreset, route.sharedText, route.routine,
                                ContactKind.entries.firstOrNull { it.name == route.contactKind },
                                Closeness.entries.firstOrNull { it.name == route.contactCloseness },
                                route.spokenForm,
                            ),
                        ),
                        onClose = { navController.popBackStack() },
                        // Held here rather than in either screen's ViewModel: the editor's dies
                        // with it, and Home's is a different scope that the editor cannot reach.
                        onSaved = { id, created -> justSaved = JustSaved(id, created) },
                        // The editor's scope dies with the screen; the undo outlives it. Handed
                        // to Home (0.93.0), which says it in the snackbar and keeps the row for a
                        // minute — one delete, one undo, through the same door a card's takes.
                        onDeleted = { reminder, history -> justDeleted = JustDeleted(reminder, history) },
                        onPresetDeleted = { preset, index ->
                            snackbar.show(presetDeletedMessage, undoLabel) {
                                // Back where it was, and never twice: the order is what the
                                // popularity sort falls back on, and the launcher's shortcuts follow it.
                                app.appScope.launch {
                                    app.settingsStore.update {
                                        if (it.presets.any { p -> p.id == preset.id }) it
                                        else it.copy(presets = it.presets.toMutableList().apply { add(index.coerceIn(0, size), preset) })
                                    }
                                }
                            }
                        },
                    )
                }
                composable<Routes.Done> {
                    DoneScreen(
                        viewModel = viewModel(factory = DoneViewModel.Factory(app)),
                        clock = app.clock,
                        onBack = { navController.popBackStack() },
                        onOpen = { id -> navController.navigateOnce(Routes.Editor(id)) },
                    )
                }
                composable<Routes.Routines> { entry ->
                    RoutinesScreen(
                        viewModel = viewModel(factory = RoutinesViewModel.Factory(app)),
                        clock = app.clock,
                        focus = entry.toRoute<Routes.Routines>().focus,
                        planFocus = entry.toRoute<Routes.Routines>().plan,
                        onBack = { navController.popBackStack() },
                        onOpen = { id -> navController.navigateOnce(Routes.Editor(id)) },
                        onNew = { kind, closeness ->
                            navController.navigateOnce(
                                if (kind == null) Routes.Editor(routine = true)
                                else Routes.Editor(contactKind = kind.name, contactCloseness = closeness?.name),
                            )
                        },
                        onClone = { id -> navController.navigateOnce(Routes.Editor(cloneOfId = id)) },
                        onKeepAsPreset = { id -> navController.navigateOnce(Routes.Editor(cloneOfId = id, newPreset = true)) },
                    )
                }
                composable<Routes.Settings> {
                    SettingsScreen(
                        viewModel = viewModel(factory = SettingsViewModel.Factory(app)),
                        onBack = { navController.popBackStack() },
                        onWatchLog = { navController.navigateOnce(Routes.WatchLog) },
                        onBackup = { navController.navigateOnce(Routes.Backup) },
                        onDiagnostics = { navController.navigateOnce(Routes.Diagnostics) },
                        onGuide = { navController.navigateOnce(Routes.Guide) },
                    )
                }
                composable<Routes.Diagnostics> {
                    DiagnosticsScreen(app = app, onBack = { navController.popBackStack() })
                }
                composable<Routes.Guide> {
                    GuideScreen(onBack = { navController.popBackStack() })
                }
                composable<Routes.Backup> {
                    BackupScreen(
                        viewModel = viewModel(factory = BackupViewModel.Factory(app)),
                        onBack = { navController.popBackStack() },
                    )
                }
                composable<Routes.WatchLog> {
                    WatchLogScreen(
                        viewModel = viewModel(factory = SettingsViewModel.Factory(app)),
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            // At the top, where nothing is. At the bottom it landed squarely on "Nuevo" — the
            // one button every screen puts in the thumb's way on purpose — so the price of
            // being told a reminder was deleted was not being able to write the next one for
            // five seconds. An undo is a thing to read, not a thing to reach for: the reaching
            // is the button underneath it.
            SnackbarHost(
                hostState = snackbarHost,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = Tokens.spacing.sm),
            )
            // Last, so it dims everything: the screens, the snackbar and the sheets alike.
            HoldOverlay(holdOverlay)
            val settings by app.settings.collectAsStateWithLifecycle()
            settings?.let { current ->
                WhatsNewSheet(
                    lastSeenVersionCode = current.lastSeenVersionCode,
                    onSeen = { seen -> app.appScope.launch { app.settingsStore.update { it.copy(lastSeenVersionCode = seen) } } },
                )
                // Last of all, and over everything: the one thing somebody should read before
                // they trust an alarm to this. Once per launch until it is turned off for good.
                if (!current.disclaimerRead && !Disclaimer.readThisRun) {
                    DisclaimerDialog(
                        onRead = { Disclaimer.readThisRun = true },
                        onNeverAgain = {
                            Disclaimer.readThisRun = true
                            app.appScope.launch { app.settingsStore.update { it.copy(disclaimerRead = true) } }
                        },
                    )
                }
            }
        }
    }
}

/**
 * A tap's navigation, and only the first of two: a second tap landing while the first screen
 * is still on its way in used to push a second editor, and Back then showed a copy of the form
 * that had just been left (0.93.0). While a screen is arriving the one leaving is no longer
 * RESUMED, which is the whole test. `launchSingleTop` alone would not do — a card tapped and
 * then "Nuevo" are two different routes on the same double tap.
 */
private fun <T : Any> NavHostController.navigateOnce(route: T) {
    if (currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED) navigate(route)
}
