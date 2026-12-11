package dev.rwilco.ui.alert

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import dev.rwilco.R
import dev.rwilco.model.until
import dev.rwilco.model.Actionable
import dev.rwilco.model.actionablesIn
import dev.rwilco.model.SnoozeBoard
import dev.rwilco.model.SnoozeOffer
import dev.rwilco.model.SnoozeTerms
import dev.rwilco.model.AppSettings
import dev.rwilco.model.snoozeBoard
import dev.rwilco.model.snoozeTerms
import dev.rwilco.model.standingAt
import dev.rwilco.ui.components.SnoozeMoreSheet
import dev.rwilco.model.kind
import dev.rwilco.ui.components.GuardIndicator
import dev.rwilco.ui.components.GuardedAction
import dev.rwilco.ui.components.TagLabel
import dev.rwilco.ui.components.TriggerKeycap
import dev.rwilco.ui.components.guarded
import dev.rwilco.ui.components.lampGlow
import dev.rwilco.ui.components.rememberPressGuard
import dev.rwilco.ui.format.currentLocale
import dev.rwilco.ui.format.triggerLine
import dev.rwilco.ui.theme.Tokens
import dev.rwilco.ui.theme.routineColor
import dev.rwilco.ui.theme.Tracking
import dev.rwilco.ui.theme.icon
import dev.rwilco.model.DEFAULT_SNOOZE_MINUTES
import dev.rwilco.ui.components.SnoozeOffers
import dev.rwilco.ui.format.rememberWords
import dev.rwilco.ui.format.TimeText
import dev.rwilco.ui.format.dayWord
import dev.rwilco.ui.format.recurrenceLabel
import dev.rwilco.ui.components.MomentSheet
import dev.rwilco.model.SnoozePlace
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.rwilco.ui.format.join
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** How many rows the words may add over "Ver": each one is room taken from the words themselves. */
private const val ALERT_ACTIONABLES = 2

/**
 * The lamp at full brightness. The reminder's words as big as they fit, and one button the
 * thumb cannot miss. In phase 1 it is reached only as a preview; phase 2 hosts the same
 * composable in the activity a full-screen intent launches.
 *
 * **Every answer on it is guarded** (0.66.0, [rememberPressGuard]): for a second after the
 * screen shows nothing but Silence takes a touch, and after that "Hecho", the snoozes and
 * "Ver" answer only to a finger kept on them — the ring at the top fills, the
 * tick comes up, and the answer is given when the finger lifts. The screen is what comes up
 * under a hand reaching into a pocket, and its answers are the kind that cannot be taken
 * back; the preview keeps the guard because it is a preview of exactly that.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AlertScreen(
    content: AlertContent,
    preview: Boolean,
    onDone: () -> Unit,
    /**
     * "Lo hice a su hora" on a routine (0.157.0): the "hecho" dated to its deadline
     * ([AlertContent.onTimeAt]). Drawn only while there is such a moment; null draws nothing.
     */
    onDoneOnTime: (() -> Unit)? = null,
    /** Reminders ringing behind this one, shown the instant it is answered. */
    waiting: Int = 0,
    onSnooze: (SnoozeOffer) -> Unit,
    onView: () -> Unit,
    /**
     * The number or the link in the words, acted on (0.135.0): held like every other answer, and
     * **not** an answer — the reminder stays exactly where it is, because ringing somebody is how
     * a thing gets done and not the same as having done it. Null draws no such row.
     */
    onAct: ((Actionable) -> Unit)? = null,
    /** How long the custom offer is, for its label. */
    customMinutes: Int = DEFAULT_SNOOZE_MINUTES,
    /**
     * Which offers are on the screen and which wait behind "a otro momento" (0.137.0): the
     * person's own choice, and every one of them by default. [terms] is what each offer's moment
     * is worked out from, for the list that says when it would come back.
     */
    board: SnoozeBoard = snoozeBoard(AppSettings()),
    terms: SnoozeTerms = AppSettings().snoozeTerms,
    /** The place answers this phone can give: "al llegar a casa", "al salir de aquí". */
    places: List<SnoozePlace> = emptyList(),
    onSnoozeToPlace: (SnoozePlace) -> Unit = {},
    /** "A una fecha concreta", last among the offers; null where there is nothing to write to. */
    onSnoozeUntil: ((Instant) -> Unit)? = null,
    /**
     * Whether there is a noise going on that will still be going when a thumb arrives — a buzz
     * or the insistent tone, never a single one that has already stopped. While there is, the
     * one big button silences instead of dismissing; see the button itself, and
     * [dev.rwilco.model.asksToBeSilenced] for which noises count.
     */
    ringing: Boolean = false,
    onSilence: () -> Unit = {},
    /**
     * Whether somebody chose to see this — a card or a note tapped — rather than the screen
     * taking over. The guard keeps its hold and skips its countdown; see [rememberPressGuard].
     */
    openedOnPurpose: Boolean = false,
    /**
     * The way back to the reminders this one was taken out of, or null when there is nowhere to
     * go back to. Set only for a strip opened out of the stack ([AlertStackScreen]'s "Ver").
     */
    onBack: (() -> Unit)? = null,
    /**
     * How many of this reminder's own rings a snooze until a moment would swallow
     * ([dev.rwilco.model.ringsSkippedUntil]): said while a long one is held (2026-11-04).
     */
    skipped: (Instant) -> Int = { 0 },
    /**
     * The words are covered until tapped (the privacy guard, 0.226.0, [AppSettings.alertPrivacy]):
     * bars in their place, the trigger line and the words' own actions kept out of sight, and no
     * answer taken until [onUnveil] — Silence excepted. See [VeiledWords].
     */
    veiled: Boolean = false,
    onUnveil: () -> Unit = {},
) {
    // One answer per reminder: the lambda handed down is rebuilt on every frame, and the counts
    // and the sheet's rows are remembered against it.
    val skippedHere = remember(content) { skipped }
    val scheme = MaterialTheme.colorScheme
    val spacing = Tokens.spacing
    val haptics = Tokens.haptics
    val locale = currentLocale()
    // A new reminder on the same screen is a new guard: the thumb that answered the last one
    // is still where this one's "Hecho" is.
    val guard = rememberPressGuard(content, openedOnPurpose = openedOnPurpose, veiled = veiled)
    // The calendar behind "posponer · a una fecha", which is the one offer that asks a second
    // question rather than writing a length.
    // Kept across a rotation, as the same two flags are on Home and the routines: turning the
    // phone with the list open is not an answer to it.
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var choosingMore by rememberSaveable { mutableStateOf(false) }
    // As the board stands now: one of the person's own that names a part of today ("esta tarde")
    // is not held out once that has gone. Read once for the alert — one that runs out while the
    // screen is up and is pressed anyway still puts the reminder off (ReminderFiring.snoozeBy).
    val standing = remember(board, terms) { board.standingAt(Instant.now(), ZoneId.systemDefault(), terms) }
    // **A routine does not ring in amber.** Amber is what fires next, and a routine's ring is
    // not an appointment arriving but a span running out — a different thing to wake up to, and
    // the one the phone shows least often. So the lamp and the word above it wear the routines'
    // own colour, which is where the eye lands first on a screen that takes over.
    val accent = if (content.routine) routineColor() else scheme.primary
    // Covered, a tap anywhere uncovers — except on the big button while it is "Silenciar".
    val exemption = remember { UncoverExemption() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .uncoverOnAnyTap(veiled, spare = ringing, exemption = exemption, onUnveil = onUnveil)
            .background(scheme.background)
            .lampGlow(accent, intensity = 1f)
            // The cutout too (0.94.0): the eyebrow sat under a punch-hole on a phone on its side.
            .safeDrawingPadding(),
    ) {
        // A traversal group, so the bottom control can come first to a screen reader: it was
        // the last node after up to nine snooze offers, on a screen whose whole point is that
        // one answer (0.94.0).
        Column(modifier = Modifier.fillMaxSize().padding(spacing.screen).semantics { isTraversalGroup = true }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // **The way back to the others.** A strip opened out of the stack is a *look*
                // at one reminder, not an answer to it, so getting out of it again costs
                // nothing: a plain tap, like the back gesture that does the same thing. It is
                // up here, away from the buttons at the bottom that do mean something.
                if (onBack != null) {
                    IconButton(onClick = { haptics.perform(HapticFeedbackType.ContextClick); onBack() }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                    Spacer(Modifier.width(spacing.xs))
                }
                // And it says which it is in as many letters: a rehearsal says so, a routine
                // says so, and everything else is the app's own name.
                val eyebrow = stringResource(
                    when {
                        preview -> R.string.alert_preview_label
                        content.routine -> R.string.alert_routine_label
                        else -> R.string.app_name
                    },
                )
                Text(
                    text = eyebrow.uppercase(locale),
                    style = MaterialTheme.typography.labelMedium.copy(letterSpacing = Tracking.eyebrow, fontWeight = FontWeight.SemiBold),
                    color = accent,
                    // Read as the word, not spelt out: capitals are for the eye.
                    modifier = Modifier.weight(1f).semantics { contentDescription = eyebrow },
                )
                if (waiting > 0) {
                    Text(
                        text = pluralStringResource(R.plurals.alert_waiting, waiting, waiting),
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = spacing.sm),
                    )
                }
                content.trigger?.let { trigger ->
                    TriggerKeycap(family = content.family, icon = trigger.kind.icon, contentDescription = null)
                }
            }
            // A routine rings for its plazo and for nothing else: its rules ask, they never
            // ring, and "suena por: a las 09:00" on its alert named a question as the reason.
            if (content.routine) {
                Spacer(Modifier.height(spacing.sm))
                Text(
                    text = stringResource(R.string.alert_routine_span, recurrenceLabel(rememberWords(), content.recurrence, content.today).replaceFirstChar { it.lowercase(currentLocale()) }),
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.coveredWhile(veiled),
                )
            } else content.trigger?.let { trigger ->
                val line = triggerLine(trigger, content.today, content.defaultTime)
                Spacer(Modifier.height(spacing.sm))
                // "Al llegar a la clínica" says as much as the words do.
                Text(
                    text = stringResource(R.string.alert_fired_by, join(line.primary, line.secondary)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.coveredWhile(veiled),
                )
            }
            // Where the guard reports: the countdown, the filling ring, the tick. Up here and
            // not around the button, because the hand holding the button is over the button.
            Spacer(Modifier.height(spacing.md))
            GuardIndicator(guard, modifier = Modifier.fillMaxWidth())
            // **The words are what gives.** They used to sit between two weighted spacers,
            // which centres them beautifully and lets everything below overflow: seven snooze
            // offers (five, once) plus a six-line reminder at a large font scale pushed "Hecho"
            // — the one answer this screen exists to take — off the bottom of a ringing alarm,
            // with no scroll to reach it. Weighted, this block is measured with whatever is
            // left once the buttons have had theirs, and the auto-sizing text steps down into
            // it; the centring is kept by the arrangement rather than by the spacers.
            //
            // **Covered, the whole block is the tap that uncovers it** (0.226.0): the tags with
            // the words, because "médico" under a hidden sentence is most of the sentence.
            Crossfade(
                targetState = veiled,
                animationSpec = tween(Tokens.motion.medium),
                label = "alertVeil",
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) { covered ->
                if (covered) {
                    VeiledWords(onUnveil = onUnveil, modifier = Modifier.fillMaxSize())
                } else {
                    Column(verticalArrangement = Arrangement.Center, modifier = Modifier.fillMaxSize()) {
                        BasicText(
                            text = content.text.ifBlank { stringResource(R.string.alert_empty_text) },
                            style = MaterialTheme.typography.displayMedium.copy(color = scheme.onBackground),
                            autoSize = TextAutoSize.StepBased(minFontSize = 28.sp, maxFontSize = 56.sp, stepSize = 2.sp),
                            maxLines = 6,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (content.tags.isNotEmpty()) {
                            Spacer(Modifier.height(spacing.lg))
                            Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                                for (tag in content.tags.take(3)) TagLabel(tag)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(spacing.lg))
            // On a routine the honest answer to "¿has movido el coche?" at three in the morning
            // is "todavía no", and that is what the offers are: the same write, the right word.
            Text(
                text = stringResource(if (content.routine) R.string.alert_not_yet else R.string.alert_snooze),
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(spacing.sm))
            // Every answer, each its own tap target and none of them a chip a thumb has to aim
            // at. They sit clear of the Done button, because the two mean opposite things and a
            // half-awake hand should not be able to confuse them.
            // Worked out once per board and per reminder, not per frame: a week of a reminder's
            // moments is a walk, and the screen is reused when the next one in the stack comes up.
            val skips = remember(standing, terms, content) {
                val at = Instant.now()
                standing.shown.associateWith { offer -> offer.until(at, ZoneId.systemDefault(), terms)?.let(skippedHere) ?: 0 }
            }
            SnoozeOffers(
                skipsOf = { skips[it] ?: 0 },
                offers = standing.shown,
                customMinutes = customMinutes,
                onPick = onSnooze,
                places = if (board.placesShown) places else emptyList(),
                onPickPlace = onSnoozeToPlace,
                // Held like the rest, and then it asks its question: the list of every other
                // answer comes up over the alert, which by then has stopped being an alarm and
                // become a form. The calendar is its first row — this button *was* "a una fecha".
                onMore = onSnoozeUntil?.let { { choosingMore = true } },
                // First on a routine: "ten minutes" is not an answer to a three-week plazo, and
                // the door with the calendar behind it is the one that is.
                moreFirst = content.routine,
                guard = guard,
            )
            Spacer(Modifier.height(spacing.lg))
            // "Ver" goes ABOVE "Hecho", not under it. The bottom of the screen is where the
            // thumb lands, and it belongs to the one answer this screen is asking for — an
            // alarm answered half awake must not be able to hand somebody the edit form
            // instead. Which is exactly what it did.
            // What the words themselves offer, over "Ver" and as quiet as it is: "Llamar al 912
            // 345 678" on the ring of "llamar al dentista" is the whole reason it rang. Two at
            // most — every row here is taken from the words above it, which are the point.
            if (onAct != null) {
                val actionables = remember(content.text) { actionablesIn(content.text, limit = ALERT_ACTIONABLES) }
                for (actionable in actionables) {
                    val label = when (actionable) {
                        is Actionable.Phone -> stringResource(R.string.menu_call, actionable.raw)
                        is Actionable.Link -> stringResource(R.string.menu_open_link, actionable.host)
                    }
                    val glyph = if (actionable is Actionable.Phone) Icons.Outlined.Call else Icons.AutoMirrored.Outlined.OpenInNew
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = Tokens.sizes.touch)
                            // The number or the host is a piece of the words: covered with them.
                            .coveredWhile(veiled)
                            .clip(MaterialTheme.shapes.medium)
                            .guarded(guard, GuardedAction(icon = glyph, holding = label), onConfirmed = { onAct(actionable) }),
                    ) {
                        Text(text = label, style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
                    }
                    // Eight dp between targets, as everywhere else on this screen: three rows
                    // flush against each other, and against "Ver", is a thumb's width of screen
                    // where a slip lands on the wrong one.
                    Spacer(Modifier.height(spacing.sm))
                }
            }
            val viewLabel = stringResource(if (preview) R.string.alert_close_preview else R.string.alert_view)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Tokens.sizes.touch)
                    .clip(MaterialTheme.shapes.medium)
                    .then(
                        // "Cerrar la vista previa" is a control of the preview, not an answer
                        // to a reminder: a plain tap (0.68.0). "Hecho" and the snoozes keep
                        // the guard, because showing the real gesture is what the preview is for.
                        if (preview) Modifier.clickable(role = Role.Button, onClick = onView)
                        else Modifier.guarded(guard, GuardedAction(icon = Icons.AutoMirrored.Outlined.OpenInNew, holding = viewLabel), onConfirmed = onView),
                    ),
            ) {
                Text(text = viewLabel, style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(spacing.sm))
            // **"Hecho", counted from when it was due** (0.157.0). As quiet as "Ver" and held like
            // it, and next to the big button because it is the same answer: a thumb that lands
            // on this one instead has still said "hecho". Only where it means something — a
            // routine past its deadline and not a whole span past it.
            val onTimeAt = content.onTimeAt
            if (onDoneOnTime != null && onTimeAt != null) {
                val due = onTimeAt.atZone(ZoneId.systemDefault())
                val words = rememberWords()
                val onTimeLabel = stringResource(
                    R.string.alert_done_on_time,
                    dayWord(words, due.toLocalDate(), content.today) + " " + TimeText.time(due.toLocalTime(), words.is24h, words.locale),
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = Tokens.sizes.touch)
                        .clip(MaterialTheme.shapes.medium)
                        .guarded(guard, GuardedAction(icon = Icons.Outlined.History, holding = onTimeLabel), onConfirmed = onDoneOnTime),
                ) {
                    Text(text = onTimeLabel, style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(spacing.sm))
            }
            // **While it is ringing, the big button is "Silenciar" and not "Hecho".**
            //
            // The one place a thumb lands on a screen that woke somebody up should not be the
            // one that files the reminder away. Half awake, with the phone buzzing, "make it
            // stop" and "I have done that" are the same reflex and only one of them is true —
            // and a reminder dismissed without being read is gone for good. So the noise is
            // answered first, on its own button, and the screen stays exactly as it was: the
            // words, the snoozes and "Ver" all still there to decide with.
            //
            // **Only where there is still a noise to make that mistake with.** A plain "sonido"
            // says its tone once and stops after a second or two; the step used to stand for
            // the whole minute after it, holding "hecho" out of reach in a silent room, which
            // is a step somebody pays for and gets nothing back from. See [asksToBeSilenced].
            //
            // One button and not two, so nothing moves under the thumb: it changes colour,
            // glyph and word in place — red container to the plain white "Hecho" — and that
            // change is the whole of the feedback that the tap did something. Two buttons
            // stacked would put "Hecho" where the eye already is and make the silence a step
            // somebody skips.
            //
            // **And it is the one thing on the screen that is still a tap.** Silencing confirms
            // nothing and can be reflexive; "Hecho" cannot, so it is a hold like everything
            // else here (see [rememberPressGuard]).
            val silencing = ringing
            val fill by animateColorAsState(
                targetValue = if (silencing) scheme.errorContainer else scheme.onBackground,
                animationSpec = tween(Tokens.motion.medium),
                label = "alertPrimaryFill",
            )
            val ink by animateColorAsState(
                targetValue = if (silencing) scheme.onErrorContainer else scheme.background,
                animationSpec = tween(Tokens.motion.medium),
                label = "alertPrimaryInk",
            )
            val doneLabel = stringResource(R.string.alert_done)
            Surface(
                shape = MaterialTheme.shapes.large,
                color = fill,
                contentColor = ink,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Tokens.sizes.primary)
                    .sparedFromUncover(exemption)
                    .semantics { traversalIndex = -1f }
                    .clip(MaterialTheme.shapes.large)
                    .then(
                        if (silencing) {
                            Modifier.clickable(role = Role.Button) {
                                haptics.perform(HapticFeedbackType.ContextClick)
                                onSilence()
                            }
                        } else {
                            Modifier.guarded(guard, GuardedAction(icon = Icons.Filled.Check, holding = doneLabel), onConfirmed = onDone)
                        },
                    ),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth().padding(ButtonDefaults.ContentPadding),
                ) {
                    Icon(if (silencing) Icons.AutoMirrored.Filled.VolumeOff else Icons.Filled.Check, contentDescription = null)
                    Spacer(Modifier.width(spacing.sm))
                    Text(
                        text = if (silencing) stringResource(R.string.alert_silence) else doneLabel,
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
            }
            Spacer(Modifier.height(spacing.sm))
        }
        if (choosingMore && onSnoozeUntil != null) {
            SnoozeMoreSheet(
                board = board,
                terms = terms,
                now = ZonedDateTime.now(),
                onPick = { snooze -> choosingMore = false; onSnooze(snooze) },
                onPickDate = { choosingMore = false; pickingDate = true },
                onDismiss = { choosingMore = false },
                places = places,
                onPickPlace = { place -> choosingMore = false; onSnoozeToPlace(place) },
                skipped = skippedHere,
            )
        }
        if (pickingDate && onSnoozeUntil != null) {
            MomentSheet(
                now = ZonedDateTime.now(),
                defaultTime = content.defaultTime,
                onConfirm = { until -> pickingDate = false; onSnoozeUntil(until) },
                onDismiss = { pickingDate = false },
            )
        }
    }
}
