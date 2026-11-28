package dev.rwilco.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.stringResource
import dev.rwilco.R
import dev.rwilco.model.Evidence
import dev.rwilco.model.TriggerRule
import dev.rwilco.model.resetsRoutine
import dev.rwilco.ui.components.NoBounce
import dev.rwilco.ui.components.PresetChip
import dev.rwilco.ui.components.SheetBounds
import dev.rwilco.ui.theme.Tokens
import dev.rwilco.ui.theme.routineColor
import java.time.LocalDate
import java.time.LocalTime

/**
 * «Se marca sola cuando…» (0.217.0, `Evidence.kt`): everything that can count a routine as done
 * without a tap — its places marked «cuenta como hecho», which are rules and keep their indices
 * in [rules], and its other evidence. The «cualquiera / todas en X» choice sits over the list
 * once there are two things to combine, because it changes what the list means.
 *
 * Each row says how far it is trusted. A place says it in its own row and changes it in its own
 * sheet (`TrustChoice`); a piece of evidence with no sheet of its own changes it with the chip.
 */
@Composable
internal fun EvidenceSection(
    rules: List<TriggerRule>,
    evidence: List<Evidence>,
    allWithin: Int?,
    onAllWithin: (Int?) -> Unit,
    today: LocalDate,
    defaultTime: LocalTime,
    onAdd: () -> Unit,
    onEditRule: (Int) -> Unit,
    onRemoveRule: (Int) -> Unit,
    onAddCondition: (Int) -> Unit,
    onEditCondition: (Int, Int) -> Unit,
    onRemoveCondition: (Int, Int) -> Unit,
    onEvidenceConfirm: (String, Boolean) -> Unit,
    onRemoveEvidence: (String) -> Unit,
) {
    val spacing = Tokens.spacing
    val places = rules.indices.filter { rules[it].resetsRoutine }
    Column {
        if (places.size + evidence.size > 1) AllPlacesChoice(allWithin, onAllWithin)
        if (places.isEmpty() && evidence.isEmpty()) {
            Text(
                text = stringResource(R.string.editor_evidence_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = spacing.sm),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            for (index in places) {
                TriggerEditRow(
                    rule = rules[index],
                    today = today,
                    defaultTime = defaultTime,
                    warning = null,
                    onEdit = { onEditRule(index) },
                    onRemove = { onRemoveRule(index) },
                    onAddCondition = { onAddCondition(index) },
                    onEditCondition = { conditionIndex -> onEditCondition(index, conditionIndex) },
                    onRemoveCondition = { conditionIndex -> onRemoveCondition(index, conditionIndex) },
                )
            }
            for (piece in evidence) {
                EvidenceRow(piece, onConfirm = { onEvidenceConfirm(piece.id, it) }, onRemove = { onRemoveEvidence(piece.id) })
            }
        }
        if (places.isNotEmpty() || evidence.isNotEmpty()) Spacer(Modifier.height(spacing.sm))
        OutlinedButton(
            onClick = onAdd,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(Tokens.strokes.control, MaterialTheme.colorScheme.outline),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = Tokens.sizes.control),
        ) {
            Icon(Icons.Outlined.Add, contentDescription = null)
            Spacer(Modifier.width(spacing.sm))
            Text(text = stringResource(R.string.editor_evidence_add), style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** One piece of evidence that is not a place: what it watches, and the chip that says how far it is trusted. */
@Composable
private fun EvidenceRow(evidence: Evidence, onConfirm: (Boolean) -> Unit, onRemove: () -> Unit) {
    val spacing = Tokens.spacing
    val title = evidenceTitle(evidence)
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(Tokens.strokes.control, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = spacing.md, top = spacing.sm, bottom = spacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                EvidenceKeycap(evidenceIcon(evidence), tint = evidenceTint(evidence))
                Spacer(Modifier.width(spacing.md))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onRemove) {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = stringResource(R.string.evidence_remove_named, title),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                modifier = Modifier.padding(top = spacing.xs, end = spacing.md),
            ) {
                PresetChip(label = stringResource(R.string.evidence_trust_alone), selected = !evidence.confirm, onClick = { onConfirm(false) })
                PresetChip(label = stringResource(R.string.evidence_trust_ask), selected = evidence.confirm, onClick = { onConfirm(true) })
            }
        }
    }
}

@Composable
private fun EvidenceKeycap(icon: ImageVector, tint: androidx.compose.ui.graphics.Color) {
    val size = Tokens.sizes.keycap
    Box(
        modifier = Modifier
            .size(size)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(Tokens.sizes.glyph))
    }
}

/** What a piece of evidence watches, in a row's words. */
@Composable
internal fun evidenceTitle(evidence: Evidence): String = when (evidence) {
    is Evidence.OtherRoutine -> stringResource(R.string.evidence_routine_row, evidence.text)
}

private fun evidenceIcon(evidence: Evidence): ImageVector = when (evidence) {
    is Evidence.OtherRoutine -> Icons.Outlined.Repeat
}

/** Another routine wears the routines' own colour; the rest stay neutral, as the app's own things do. */
@Composable
private fun evidenceTint(evidence: Evidence): androidx.compose.ui.graphics.Color = when (evidence) {
    is Evidence.OtherRoutine -> routineColor()
}

/** «¿Qué la marca hecha?»: the kinds of evidence a routine can be given. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EvidenceKindSheet(onPlace: () -> Unit, onRoutine: () -> Unit, onDismiss: () -> Unit) {
    PickerSheet(title = stringResource(R.string.evidence_sheet_title), onDismiss = onDismiss) {
        PickerRow(Icons.Outlined.Place, stringResource(R.string.evidence_kind_place), stringResource(R.string.evidence_kind_place_hint), onPlace)
        PickerRow(Icons.Outlined.Repeat, stringResource(R.string.evidence_kind_routine), stringResource(R.string.evidence_kind_routine_hint), onRoutine)
    }
}

/** «¿Qué rutina cuenta también?»: the other routines, by their words. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RoutinePickerSheet(routines: List<RoutineChoice>, onPick: (RoutineChoice) -> Unit, onDismiss: () -> Unit) {
    PickerSheet(title = stringResource(R.string.evidence_routine_sheet_title), onDismiss = onDismiss) {
        if (routines.isEmpty()) {
            Text(
                text = stringResource(R.string.evidence_routine_none),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        for (routine in routines) PickerRow(Icons.Outlined.Repeat, routine.text, null) { onPick(routine) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickerSheet(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val spacing = Tokens.spacing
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
                Text(text = title, style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(spacing.lg))
                Column(
                    verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                ) { content() }
            }
        }
    }
}

@Composable
private fun PickerRow(icon: ImageVector, title: String, hint: String?, onClick: () -> Unit) {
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
            EvidenceKeycap(icon, tint = scheme.onSurfaceVariant)
            Spacer(Modifier.width(spacing.md))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
    }
}
