package dev.rwilco.ui.components

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.tween
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import android.os.SystemClock
import dev.rwilco.R
import dev.rwilco.ui.theme.Tokens
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.BoxWithConstraints

/**
 * Every configurator sheet: a title, scrollable content, and the one confirm button kept out
 * of the scroll so it can never sink below the fold.
 *
 * **And the height is capped, or that last part is a wish.** A bottom sheet measures its content
 * with no height limit — that is how a sheet taller than the screen can be dragged — so a
 * `weight(1f, fill = false)` inside it does nothing at all: the content took whatever it wanted
 * and the button row was placed after it, off the bottom of the screen. It held only while every
 * sheet happened to be short enough, and the day the date sheet grew a row it stopped holding.
 * Bounded here to most of the window, the weight means what it says: the row is measured first
 * and the content scrolls in what is left.
 *
 * **A fling may not throw the form away.** The content scrolls inside the sheet, and when a
 * scroll back up to the top ran out of list with speed to spare, the nested-scroll contract
 * handed what was left to the sheet — which read a downward flick as "cerrar" and took a
 * half-filled place, radius and all, with it. Nothing about that gesture said "throw this
 * away": it was somebody going back to check what they had typed. So the sheet refuses to
 * *settle* into hidden, which is the state a drag or a fling asks for; it still follows a
 * finger on the handle and springs back, and the deliberate ways out — the back gesture,
 * "Cancelar" — are programmatic and untouched. It is the same rule as Home's swipes and
 * the hold buttons: the gestures that destroy something have to mean it.
 *
 * **And it does not bounce.** A sheet that is already as far up as it goes has two things that
 * answer a swipe upwards with a spring — the content's own scroll and the sheet's drag — and
 * neither of them has anywhere to go, so the gesture got two stretches and a rebound and said
 * nothing at all. Overscroll is a way of telling somebody a list has ended; on a form whose
 * end is a button in plain sight it is noise, and repeated (which is what a hand does when a
 * screen answers a swipe with a bounce) it is a screen that looks broken. The factory is turned
 * off for the whole sheet, drag included. Nothing else changes: the refusal to settle into
 * hidden is untouched, and it is still what a downward fling meets.
 *
 * **And it slides away when it is answered** (0.133.0). Every way out used to flip the state that
 * keeps the sheet in composition, so it was there on one frame and gone on the next — the one
 * thing in the app that still popped. It could not simply `hide()`: in Material 3 `hide()` asks
 * `confirmValueChange` first, and this sheet's says no to `Hidden`, which is the refusal above.
 * So the refusal steps aside for exactly as long as somebody has *asked* to leave ([leaving]):
 * "Añadir", "Cancelar", Back and "descartar" all go through [leave], which slides the sheet out
 * and only then tells the caller. A drag or a fling never sets the flag, so it still meets a no.
 * The answer is delivered whatever becomes of the animation — a finger that catches the sheet on
 * its way down has still pressed the button — and a second tap meanwhile is not a second answer.
 * **And a tap outside does what Back does** (0.139.0). Material's scrim asks the same
 * `confirmValueChange`, so the refusal above had always covered it too: a tap on the scrim did
 * nothing at all, on twelve sheets, which is the opposite of what anybody expects. The two asks
 * arrive at the same lambda and the only thing that tells them apart is **where the finger was**:
 * a fling handed over by the sheet's own scrolling content, and a drag of its body, both start on
 * the sheet ([FROM_THE_SHEET_MS]); a tap on the scrim never touches it. So the fling that must not
 * throw a form away is refused exactly as before, and everything else leaves the way Back does —
 * the question first when there is something to throw away, and always through [leave], so it
 * slides rather than popping.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SheetScaffold(
    title: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmLabel: String = stringResource(R.string.sheet_done),
    confirmEnabled: Boolean = true,
    /**
     * Whether the sheet holds work worth a question: Back then asks before throwing it away
     * (0.68.0), as the editor behind the sheet always has for a one-letter typo. "Cancelar"
     * stays direct: it says what it does. (The scrim was named here too, and never was a way
     * out: see the last paragraph above.)
     */
    dirty: Boolean = false,
    content: @Composable () -> Unit,
) {
    // Somebody asked to leave: the one time `Hidden` is allowed. Held in a state object and read
    // by a remembered lambda, because the lambda is a key of the sheet state — a fresh one on
    // every recomposition would be a fresh sheet.
    val leaving = remember { mutableStateOf(false) }
    // When a finger was last on the sheet itself, which is what tells a drag from a tap outside.
    val touchedSheet = remember { mutableLongStateOf(0L) }
    // A tap outside asked to leave. Written by the predicate, which runs in the middle of a
    // gesture, and read back in composition where the asking and the sliding belong.
    val askedFromOutside = remember { mutableStateOf(false) }
    val mayHide = remember {
        { value: SheetValue ->
            if (value != SheetValue.Hidden || leaving.value) {
                true
            } else {
                // Nothing has touched the sheet, so this is not the fling the refusal exists for.
                if (SystemClock.uptimeMillis() - touchedSheet.longValue > FROM_THE_SHEET_MS) askedFromOutside.value = true
                false
            }
        }
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = mayHide)
    val scope = rememberCoroutineScope()
    val haptics = Tokens.haptics
    val spacing = Tokens.spacing
    val motion = Tokens.motion
    var askingToDiscard by remember { mutableStateOf(false) }

    /** Slides the sheet out, then says so. Once: a second tap while it goes is not a second answer. */
    fun leave(then: () -> Unit) {
        if (leaving.value) return
        leaving.value = true
        scope.launch {
            try {
                sheetState.hide()
            } finally {
                then()
            }
        }
    }
    /**
     * Back, or a tap outside: the question first when there is work to lose. Asking twice is
     * asking once — one Back arrives by both doors, the refusal's and the sheet's own.
     */
    fun askToLeave() {
        if (dirty) askingToDiscard = true else leave(onDismiss)
    }
    // The tap outside, answered here: the same two ways out Back has.
    LaunchedEffect(askedFromOutside.value) {
        if (!askedFromOutside.value) return@LaunchedEffect
        askedFromOutside.value = false
        if (leaving.value) return@LaunchedEffect
        askToLeave()
    }
    NoBounce {
        ModalBottomSheet(
            // Back arrives here (Material tries its own `hide()` first, which the refusal turns
            // into nothing). While the sheet is already on its way out there is nothing to ask.
            onDismissRequest = { if (!leaving.value) askToLeave() },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = MaterialTheme.shapes.extraLarge,
        ) {
            // The budget is what this slot is actually given, when it is given one; a bottom sheet
            // usually measures its content unbounded (that is how a sheet taller than the screen can
            // be dragged), and then the window minus the sheet's own furniture — the drag handle
            // above this, and the gap it leaves under the status bar — is the honest guess. Capping
            // against the whole window instead asked for more room than the sheet has and clipped
            // the confirm row all the same, only by less.
            SheetBounds(
                modifier = Modifier
                    .padding(horizontal = spacing.screen)
                    // Every touch that lands on the sheet, before its children can eat it: see
                    // the last paragraph above. Nothing is consumed here, only noted.
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent(PointerEventPass.Initial)
                                touchedSheet.longValue = SystemClock.uptimeMillis()
                            }
                        }
                    },
            ) {
                // Inside the sheet, whose window is the one Back reaches: it takes the question back.
                BackHandler(enabled = askingToDiscard) { askingToDiscard = false }
                Text(title, style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(spacing.lg))
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(spacing.lg),
                ) {
                    content()
                }
                Spacer(Modifier.height(spacing.lg))
                // **The question takes the buttons' place, not a dialog's over the sheet** (0.229.0):
                // the form stays in sight above it, which is what is being asked about.
                AnimatedContent(
                    targetState = askingToDiscard,
                    transitionSpec = { fadeIn(tween(motion.fast)) togetherWith fadeOut(tween(motion.fast)) },
                    label = "sheetAnswer",
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(bottom = spacing.md),
                ) { asking ->
                    if (asking) {
                        DiscardQuestion(onKeep = { askingToDiscard = false }, onDiscard = { leave(onDismiss) })
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                            TextButton(
                                onClick = { leave(onDismiss) },
                                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
                                modifier = Modifier.heightIn(min = Tokens.sizes.control),
                            ) {
                                Text(stringResource(R.string.sheet_cancel))
                            }
                            Button(
                                onClick = {
                                    haptics.perform(HapticFeedbackType.Confirm)
                                    leave(onConfirm)
                                },
                                enabled = confirmEnabled,
                                shape = MaterialTheme.shapes.medium,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.onSurface,
                                    contentColor = MaterialTheme.colorScheme.surface,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = Tokens.sizes.primary),
                            ) {
                                Text(confirmLabel, style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** "¿Descartar los cambios?", where the sheet's own two buttons were. */
@Composable
private fun DiscardQuestion(onKeep: () -> Unit, onDiscard: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.spacing.sm)) {
        Column(modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive }) {
            Text(stringResource(R.string.editor_discard_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.editor_discard_body), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.sm)) {
            TextButton(
                onClick = onDiscard,
                colors = ButtonDefaults.textButtonColors(contentColor = scheme.error),
                modifier = Modifier.heightIn(min = Tokens.sizes.control),
            ) { Text(stringResource(R.string.editor_discard_confirm)) }
            Button(
                onClick = onKeep,
                shape = MaterialTheme.shapes.medium,
                colors = ButtonDefaults.buttonColors(containerColor = scheme.onSurface, contentColor = scheme.surface),
                modifier = Modifier.weight(1f).heightIn(min = Tokens.sizes.primary),
            ) { Text(stringResource(R.string.editor_discard_keep), style = MaterialTheme.typography.titleMedium) }
        }
    }
}

/**
 * A column no taller than the sheet can show: the budget is what this slot is actually given,
 * when it is given one; a bottom sheet usually measures its content unbounded (that is how a
 * sheet taller than the screen can be dragged), and then the window minus the sheet's own
 * furniture — the drag handle above this, and the gap it leaves under the status bar — is the
 * honest guess. Capping against the whole window instead asked for more room than the sheet has
 * and clipped the confirm row all the same, only by less. Inside it a `weight(1f, fill = false)`
 * means what it says, which is what lets a scrolling part give way to a row that must not.
 *
 * Shared (0.93.0) with the two sheets that are not a form — the kind picker and [PickSheet] —
 * which took whatever height their rows added up to, and at a large font scale or on a phone
 * on its side had their last rows off the bottom with no gesture to reach them.
 */
@Composable
fun SheetBounds(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints {
        val budget = if (constraints.hasBoundedHeight) maxHeight else LocalConfiguration.current.screenHeightDp.dp - SHEET_CHROME
        Column(modifier = modifier.heightIn(max = budget), content = content)
    }
}

/**
 * A sheet that answers a swipe with nothing rather than with a spring; see [SheetScaffold]'s
 * note on the bounce for why. Wrap the whole `ModalBottomSheet`, not its content: the sheet's
 * own drag has an overscroll effect of its own, and it is the louder of the two.
 */
@Composable
fun NoBounce(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalOverscrollFactory provides null, content = content)

/** The drag handle above the content, plus the gap the sheet leaves under the status bar. */
private val SHEET_CHROME = 96.dp

/**
 * How long after a finger has been on the sheet an ask to hide still counts as that finger's.
 * A fling handed over by the content settles the moment it lifts, so this only has to cover the
 * hand-over; long enough to be sure, short enough that a tap outside right after a scroll is
 * still answered on the second try.
 */
private const val FROM_THE_SHEET_MS = 700L
