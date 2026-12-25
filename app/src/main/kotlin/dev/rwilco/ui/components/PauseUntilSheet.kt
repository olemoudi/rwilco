package dev.rwilco.ui.components

import dev.rwilco.model.Status
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import dev.rwilco.R
import dev.rwilco.model.AppSettings
import dev.rwilco.model.Reminder
import dev.rwilco.model.dayShape
import dev.rwilco.model.isRoutine
import dev.rwilco.model.pauseLeavesNothing
import dev.rwilco.ui.components.calendar.MonthCalendar
import dev.rwilco.ui.editor.sheets.rememberDate
import dev.rwilco.ui.format.dayWord
import dev.rwilco.ui.format.rememberWords
import java.time.LocalDate
import java.time.ZonedDateTime

/** What "pausar hasta un día" is being asked about, and the settings the answer is judged with. */
data class PauseAsk(val reminder: Reminder, val settings: AppSettings)

/**
 * "Pausar hasta un día…": a calendar and nothing else. No hour, because the day picked is the
 * first whole day the reminder rings again ([dev.rwilco.model.pauseEndsOn]) — and the sentence
 * under the grid says so, since "hasta el viernes" on its own can be read either way. Tomorrow is
 * the earliest answer: today is what "posponer" is for.
 */
@Composable
fun PauseUntilSheet(
    reminder: Reminder,
    settings: AppSettings,
    now: ZonedDateTime,
    onConfirm: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val today = now.toLocalDate()
    val tomorrow = today.plusDays(1)
    val opensOn = remember { reminder.pausedUntil?.takeIf { it >= tomorrow } ?: tomorrow }
    var day by rememberDate(opensOn)
    val leavesNothing = remember(day) {
        reminder.pauseLeavesNothing(day, now.toInstant(), now.zone, settings.defaultTime, settings.dayStart, settings.dayShape)
    }
    SheetScaffold(
        title = stringResource(R.string.pause_until_title),
        onDismiss = onDismiss,
        onConfirm = { onConfirm(day) },
        confirmLabel = stringResource(if (reminder.status == Status.PAUSED) R.string.pause_until_change else R.string.card_pause),
    ) {
        MonthCalendar(selected = day, today = today, onSelect = { day = it }, minDate = tomorrow)
        Text(
            text = stringResource(
                if (reminder.isRoutine) R.string.pause_until_reads_routine else R.string.pause_until_reads,
                dayWord(rememberWords(), day, today),
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (leavesNothing) {
            Text(
                text = stringResource(R.string.pause_until_leaves_nothing),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
