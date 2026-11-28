package dev.rwilco.ui.routines

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.stringResource
import dev.rwilco.R
import dev.rwilco.model.PlanChoice
import dev.rwilco.model.PlanSlot
import dev.rwilco.ui.components.NoBounce
import dev.rwilco.ui.components.SheetBounds
import dev.rwilco.ui.format.TimeText
import dev.rwilco.ui.format.dayWord
import dev.rwilco.ui.format.rememberWords
import dev.rwilco.ui.theme.MonoStyles
import dev.rwilco.ui.theme.Tokens
import java.time.Instant
import java.time.ZoneId

/**
 * «¿Cuándo lo haces?» (D2, 0.222.0): a handful of moments ahead of the deadline, in the person's
 * own hours, and «otro momento» for the calendar. One tap answers; the line under the title says
 * what the answer will do, because a plan that quiets the questions is worth knowing about.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlanSheet(
    text: String,
    choices: List<PlanChoice>,
    zone: ZoneId,
    now: Instant,
    onPick: (Instant) -> Unit,
    onOther: () -> Unit,
    onDismiss: () -> Unit,
) {
    val spacing = Tokens.spacing
    val words = rememberWords()
    val today = now.atZone(zone).toLocalDate()
    NoBounce {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = MaterialTheme.shapes.extraLarge,
        ) {
            SheetBounds(
                modifier = Modifier
                    .padding(horizontal = spacing.screen)
                    .navigationBarsPadding()
                    .padding(bottom = spacing.xl),
            ) {
                Text(stringResource(R.string.routines_plan_title), style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = stringResource(R.string.routines_plan_sheet_hint, text),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = spacing.xs),
                )
                Spacer(Modifier.height(spacing.lg))
                Column(
                    verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                ) {
                    for (choice in choices) {
                        val here = choice.at.atZone(zone)
                        PlanRow(
                            label = stringResource(choice.slot.labelRes),
                            moment = dayWord(words, here.toLocalDate(), today) + " " + TimeText.time(here.toLocalTime(), words.is24h, words.locale),
                            onClick = { onPick(choice.at) },
                        )
                    }
                    PlanRow(label = stringResource(R.string.routines_plan_other), moment = null, onClick = onOther)
                }
            }
        }
    }
}

@Composable
private fun PlanRow(label: String, moment: String?, onClick: () -> Unit) {
    val haptics = Tokens.haptics
    val spacing = Tokens.spacing
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = {
            haptics.perform(HapticFeedbackType.Confirm)
            onClick()
        },
        shape = MaterialTheme.shapes.medium,
        color = scheme.surfaceContainerHigh,
        border = BorderStroke(Tokens.strokes.edge, scheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = Tokens.sizes.primary)
                .padding(horizontal = spacing.lg, vertical = spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            if (moment != null) Text(moment, style = MonoStyles.label, color = scheme.onSurfaceVariant)
        }
    }
}

private val PlanSlot.labelRes: Int
    get() = when (this) {
        PlanSlot.THIS_AFTERNOON -> R.string.plan_this_afternoon
        PlanSlot.TONIGHT -> R.string.plan_tonight
        PlanSlot.TOMORROW_MORNING -> R.string.plan_tomorrow_morning
        PlanSlot.TOMORROW_AFTERNOON -> R.string.plan_tomorrow_afternoon
        PlanSlot.SATURDAY_MORNING -> R.string.plan_saturday_morning
        PlanSlot.SUNDAY_MORNING -> R.string.plan_sunday_morning
    }
