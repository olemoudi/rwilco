package dev.rwilco.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import dev.rwilco.R
import dev.rwilco.model.FiringEvent
import dev.rwilco.model.Evidence
import dev.rwilco.model.EvidenceWord
import dev.rwilco.model.FiringKind
import dev.rwilco.model.evidenceWordOf
import dev.rwilco.model.ON_TIME_DETAIL
import dev.rwilco.ui.format.SnoozeWord
import dev.rwilco.ui.format.TimeText
import dev.rwilco.ui.format.dayWord
import dev.rwilco.ui.format.rememberWords
import dev.rwilco.ui.format.snoozeWordOf
import dev.rwilco.ui.theme.MonoStyles
import dev.rwilco.ui.theme.Tokens
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import dev.rwilco.model.Presence
import dev.rwilco.model.snoozeDetailOf
import dev.rwilco.model.nextTimeDoorOf
import dev.rwilco.ui.format.nextTimePhrase

/**
 * What has happened to this reminder, newest first, in the words the app uses for it: *ayer
 * 09:00 · sonó*, *ayer 09:04 · hecho*, *hoy 20:45 · pospuesto hasta las 22:45*.
 *
 * The row keeps one of each stamp and the diagnostics ring keeps a week of everything, so
 * "¿sonó ayer?" — the question under half the reports from the phone — had no answer a person
 * could find. This is that answer, on the reminder itself, where somebody looking for it looks.
 */
@Composable
fun HistoryList(history: List<FiringEvent>, today: LocalDate, zone: ZoneId) {
    val words = rememberWords()
    val spacing = Tokens.spacing
    Column {
        for (event in history) {
            val at = event.at.atZone(zone)
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = spacing.xs)) {
                Text(
                    text = dayWord(words, at.toLocalDate(), today) + " " + TimeText.time(at.toLocalTime(), words.is24h, words.locale),
                    style = MonoStyles.date,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(Tokens.sizes.historyStamp),
                )
                Spacer(Modifier.width(spacing.md))
                Text(
                    text = eventWords(event, today, zone),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** A reset by evidence, said by its kind (0.217.0); a kind this build has no words for says only that it watched. */
@Composable
private fun evidenceResetWords(word: EvidenceWord): String = when (word.kind) {
    Evidence.KIND_ROUTINE -> stringResource(R.string.history_reset_routine, word.label)
    Evidence.KIND_BLUETOOTH -> stringResource(R.string.history_reset_bluetooth, word.label)
    Evidence.KIND_APP -> stringResource(R.string.history_reset_app, word.label)
    Evidence.KIND_CALL -> stringResource(R.string.history_reset_call, word.label)
    Evidence.KIND_ACTIVITY -> stringResource(
        R.string.history_reset_activity,
        dev.rwilco.model.ActivityKind.entries.firstOrNull { it.name == word.label }?.let { stringResource(activityWord(it)).lowercase() } ?: word.label,
    )
    else -> stringResource(R.string.history_reset_evidence)
}

@Composable
private fun eventWords(event: FiringEvent, today: LocalDate, zone: ZoneId): String {
    val words = rememberWords()
    return when (event.kind) {
        FiringKind.RANG -> stringResource(R.string.history_rang)
        FiringKind.MISSED -> stringResource(R.string.history_missed)
        FiringKind.NET -> stringResource(R.string.history_net)
        FiringKind.DEALT -> stringResource(if (event.detail == ON_TIME_DETAIL) R.string.history_dealt_on_time else R.string.history_dealt)
        FiringKind.SKIPPED -> stringResource(R.string.history_skipped)
        FiringKind.UNTICKED -> stringResource(R.string.history_unticked)
        FiringKind.LAPSED -> stringResource(R.string.history_lapsed)
        FiringKind.ASKED -> stringResource(R.string.history_asked)
        FiringKind.UNRESET -> stringResource(R.string.history_unreset)
        FiringKind.DECLINED -> stringResource(R.string.history_declined)
        FiringKind.PLANNED -> event.detail?.toLongOrNull()?.let { millis ->
            val at = java.time.Instant.ofEpochMilli(millis).atZone(zone)
            stringResource(R.string.history_planned, dayWord(words, at.toLocalDate(), today) + " " + TimeText.time(at.toLocalTime(), words.is24h, words.locale))
        } ?: stringResource(R.string.history_planned, "")
        FiringKind.RESET -> {
            // The doorway that counted it as done, in the person's own word for the place — or,
            // since 0.217.0, the evidence that did, in the words it was written with.
            val place = event.detail?.let(::snoozeDetailOf)
            val evidence = evidenceWordOf(event.detail)
            when {
                evidence != null -> evidenceResetWords(evidence)
                place == null -> stringResource(R.string.history_reset)
                place.first == Presence.INSIDE -> stringResource(R.string.history_reset_arrive, place.second)
                else -> stringResource(R.string.history_reset_leave, place.second)
            }
        }
        FiringKind.VISITED -> {
            val place = event.detail?.let(::snoozeDetailOf)
            val evidence = evidenceWordOf(event.detail)
            when {
                evidence?.kind == Evidence.KIND_ROUTINE -> stringResource(R.string.history_visit_routine, evidence.label)
                place == null -> stringResource(R.string.history_visit)
                place.first == Presence.INSIDE -> stringResource(R.string.history_visit_arrive, place.second)
                else -> stringResource(R.string.history_visit_leave, place.second)
            }
        }
        FiringKind.SNOOZED -> when (snoozeWordOf(event.detail)) {
            // A routine answered "todavía no" is filed as a snooze because there is nothing else
            // to file it as — but nothing was postponed, and this line used to say there was.
            SnoozeWord.NOT_YET -> stringResource(R.string.history_not_yet)
            // "Until" is the part worth saying: which offer it was matters less than when it came back.
            SnoozeWord.UNTIL_PLACE -> {
                val place = event.detail?.let(::snoozeDetailOf)
                stringResource(
                    R.string.history_snoozed_until,
                    stringResource(
                        if (place?.first == Presence.INSIDE) R.string.snooze_until_arrive else R.string.snooze_until_leave,
                        place?.second.orEmpty(),
                    ),
                )
            }
            SnoozeWord.UNTIL_NEXT_TIME -> stringResource(
                R.string.history_snoozed_until,
                nextTimePhrase(words, event.detail?.let(::nextTimeDoorOf)),
            )
            SnoozeWord.UNTIL_MOMENT -> {
                val until = Instant.parse(event.detail).atZone(zone)
                stringResource(
                    R.string.history_snoozed_until,
                    dayWord(words, until.toLocalDate(), today) + " " + TimeText.time(until.toLocalTime(), words.is24h, words.locale),
                )
            }
            SnoozeWord.PLAIN -> stringResource(R.string.history_snoozed)
        }
    }
}
