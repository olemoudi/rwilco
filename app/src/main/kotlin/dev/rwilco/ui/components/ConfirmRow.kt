package dev.rwilco.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import dev.rwilco.R
import dev.rwilco.ui.theme.Tokens

/**
 * "¿Quitar «casa» de todo?", asked in the row it is about (0.229.0). A panel is already a dialog,
 * and a second one over it hid the very list the question was about; the row turns into the
 * question the way it already turns into a field to be renamed.
 */
@Composable
fun ConfirmRow(title: String, body: String, confirmLabel: String, onCancel: () -> Unit, onConfirm: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    // The question is taller than the row it replaces: on the last one of a long list its buttons
    // would open under the edge.
    val inView = remember { BringIntoViewRequester() }
    LaunchedEffect(Unit) { inView.bringIntoView() }
    Column(modifier = Modifier.fillMaxWidth().bringIntoViewRequester(inView).padding(vertical = Tokens.spacing.sm)) {
        Column(modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface)
            Text(body, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.spacing.sm, Alignment.End), modifier = Modifier.fillMaxWidth()) {
            TextButton(
                onClick = onCancel,
                colors = ButtonDefaults.textButtonColors(contentColor = scheme.onSurface),
                modifier = Modifier.heightIn(min = Tokens.sizes.touch),
            ) { Text(stringResource(R.string.sheet_cancel)) }
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = scheme.error),
                modifier = Modifier.heightIn(min = Tokens.sizes.touch),
            ) { Text(confirmLabel) }
        }
    }
}
