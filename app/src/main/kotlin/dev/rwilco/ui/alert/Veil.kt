package dev.rwilco.ui.alert

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTag
import dev.rwilco.R
import dev.rwilco.ui.theme.Tokens

/** Test hook: the covered words, which a tap uncovers. */
const val VEIL_TAG = "alert-veil"

/**
 * How long each bar is, as a share of the line: a paragraph's ragged edge. The same for every
 * reminder, so the shape of the bars says nothing about the words under them — not their length,
 * not how many lines they take.
 */
private val BAR_WIDTHS = floatArrayOf(1f, 0.82f, 0.56f)

/**
 * The reminder's words, covered (the privacy guard, 0.226.0): bars where the words would be and
 * "toca para leer" under them, and the whole block is the tap that uncovers them. Nothing of the
 * text is drawn, measured or handed to a screen reader — a blur would have been prettier, and it
 * is a no-op on Android 10 and 11, which is to say not a cover at all.
 *
 * [bars] 0 is the line alone, for a strip that has no room for more.
 */
@Composable
fun VeiledWords(onUnveil: () -> Unit, modifier: Modifier = Modifier, bars: Int = BAR_WIDTHS.size) {
    val scheme = MaterialTheme.colorScheme
    val spacing = Tokens.spacing
    val haptics = Tokens.haptics
    val tapWord = stringResource(R.string.alert_veil_tap)
    val hidden = stringResource(R.string.alert_veil_description)
    val uncover = {
        haptics.perform(HapticFeedbackType.ContextClick)
        onUnveil()
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(spacing.sm, Alignment.CenterVertically),
        modifier = modifier
            .heightIn(min = Tokens.sizes.touch)
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button, onClickLabel = tapWord, onClick = uncover)
            // Said as what it is, never as what it says: TalkBack reading the words aloud is the
            // person beside you hearing them instead of seeing them. (The click above is outside
            // this, so it survives the clearing.)
            .clearAndSetSemantics {
                contentDescription = hidden
                testTag = VEIL_TAG
            }
            .padding(vertical = spacing.sm),
    ) {
        for (index in 0 until bars) {
            Box(
                Modifier
                    .fillMaxWidth(BAR_WIDTHS[index % BAR_WIDTHS.size])
                    .height(Tokens.sizes.veilBar)
                    .clip(MaterialTheme.shapes.small)
                    .background(scheme.surfaceContainerHighest),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Outlined.Visibility,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(Tokens.sizes.glyphSmall),
            )
            Spacer(Modifier.width(spacing.xs))
            Text(text = tapWord, style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
        }
    }
}

/**
 * Something on the alert that would tell the words away — "suena por: al llegar a la clínica",
 * "Llamar al 912…" — kept in its place, so nothing moves when the words are uncovered, and
 * neither drawn nor read out while they are covered.
 */
fun Modifier.coveredWhile(veiled: Boolean): Modifier =
    if (veiled) this.alpha(0f).clearAndSetSemantics {} else this
