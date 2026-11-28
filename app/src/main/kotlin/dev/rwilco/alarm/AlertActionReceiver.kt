package dev.rwilco.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import dev.rwilco.R
import dev.rwilco.RwilcoApplication
import dev.rwilco.model.FiringKind
import dev.rwilco.data.ReminderEntity
import dev.rwilco.model.LATER_DETAIL
import dev.rwilco.model.ReminderCodec
import dev.rwilco.notify.AlertNotifications
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The "Hecho" and "Posponer" buttons on the notification. */
class AlertActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = ReminderScheduler.reminderIdOf(intent) ?: return
        val app = context.applicationContext as RwilcoApplication
        // The card goes at the tap, not when the "hecho" gets the lock: a tap waiting behind
        // another door left the button there to be tapped again, and the second "hecho" — the
        // ring already answered — spent the next moment as done ahead of time.
        if (intent.action == ACTION_DONE) AlertNotifications.cancel(context, id)
        val pending = goAsync()
        app.appScope.launch {
            try {
                // The wait is bounded by the broadcast's own budget, as AlarmReceiver's is: past it
                // the system finishes the receiver itself, and a finish() of ours on top throws.
                // The answer is not: a tap queued behind another door holding the lock was
                // cancelled at the budget, and the "hecho" somebody gave was simply not written.
                val work = app.appScope.async {
                    when (intent.action) {
                        // Every "hecho" from the shade leaves a minute's undo card (0.129.0): the
                        // notice is posted by the firing itself, which is where the row it would
                        // be taken back to is read (ReminderFiring.dismiss).
                        ACTION_DONE -> app.firing.dismiss(id, notice = true, via = Door.SHADE)
                        // "A su hora" on a routine's card: the same "hecho", dated to its deadline.
                        // A card is fixed when it goes out and this one may have sat in the shade
                        // for longer than a span, when that answer would leave the routine owed at
                        // once; refused then, and said, or the button would do nothing at all.
                        ACTION_DONE_ON_TIME -> if (!app.firing.doneOnTime(id, notice = true, via = Door.SHADE).written && app.repository.get(id) != null) {
                            withContext(Dispatchers.Main) { Toast.makeText(context, R.string.routines_done_on_time_refused, Toast.LENGTH_LONG).show() }
                        }
                        ACTION_UNDO_DONE -> {
                            val row = intent.getStringExtra(EXTRA_ROW)
                                ?.let { runCatching { ReminderCodec.json.decodeFromString(ReminderEntity.serializer(), it) }.getOrNull() }
                            if (row != null) app.firing.undoDismiss(id, row)
                        }
                        ACTION_PUT_OFF_WEEK -> app.firing.putOffContact(id)
                        // "Quitar el posponer" on the net's word about a wait at a place: the one
                        // answer that card needs, and until now the only door to it was Home's
                        // long-press menu. The card goes with the wait it was about.
                        ACTION_UNSNOOZE -> {
                            AlertNotifications.cancel(context, id)
                            app.firing.unsnooze(id)
                        }
                        // By the key the button carries: one of the app's names or one of the
                        // person's own. What nothing can read is ten minutes, never nothing —
                        // that is the firing's to decide ([ReminderFiring.snoozeBy]).
                        ACTION_SNOOZE -> app.firing.snoozeBy(id, intent.getStringExtra(EXTRA_SNOOZE))
                        // "Todavía no" to a routine's question: the card goes and the count does
                        // not move — but the answer is written down, or "todavía no" and "never
                        // saw the card" were the same nothing in the history.
                        ACTION_LATER -> {
                            AlertNotifications.cancelAsk(context, id)
                            app.repository.record(id, FiringKind.SNOOZED, detail = LATER_DETAIL)
                        }
                        ACTION_UNDO_RESET -> app.firing.undoReset(
                            id,
                            intent.getLongExtra(EXTRA_PREVIOUS, -1L).takeIf { it >= 0 }?.let(Instant::ofEpochMilli),
                            intent.getLongExtra(EXTRA_LINE, -1L).takeIf { it >= 0 },
                        )
                        // "Confirmar como hecha": the card goes and nothing is written. The reset
                        // is already done and already in the history; what this answers is the
                        // card itself, so that saying yes to the app's own word is a button and
                        // not a swipe next to the one button that would undo it.
                        ACTION_CONFIRM_RESET -> AlertNotifications.cancelReset(context, id)
                        // «Sí, cuéntalo» / «No» on evidence that asked first (0.217.0).
                        ACTION_CONFIRM_EVIDENCE -> intent.getStringExtra(EXTRA_DETAIL)?.let { detail ->
                            app.firing.confirmVouch(id, detail, intent.getIntExtra(EXTRA_RULE, -1).takeIf { it >= 0 }, Instant.ofEpochMilli(intent.getLongExtra(EXTRA_AT, 0L)))
                        }
                        ACTION_DECLINE_EVIDENCE -> intent.getStringExtra(EXTRA_DETAIL)?.let { detail ->
                            app.firing.declineVouch(id, detail, intent.getIntExtra(EXTRA_RULE, -1).takeIf { it >= 0 })
                        }
                        // A ring's card swiped away. Not an answer, and it never was; written
                        // down so a diagnostic report can say why "desde el hecho" counted on.
                        ACTION_SWIPED -> app.firing.swiped(id)
                    }
                }
                work.invokeOnCompletion { failure -> if (failure != null) Log.e("RwilcoAlarms", "action ${intent.action} on $id failed", failure) }
                val done = withTimeoutOrNull(BUDGET_MS) { work.await() }
                if (done == null) Log.e("RwilcoAlarms", "action ${intent.action} on $id outlasted its broadcast; it goes on")
            } catch (t: Throwable) {
                // Said by invokeOnCompletion above.
            } finally {
                runCatching { pending.finish() }
            }
        }
    }

    companion object {
        const val ACTION_DONE = "dev.rwilco.alert.DONE"
        const val ACTION_SNOOZE = "dev.rwilco.alert.SNOOZE"
        /** "A su hora" on a routine's card: done, counted from when it was due. */
        const val ACTION_DONE_ON_TIME = "dev.rwilco.alert.DONE_ON_TIME"
        /** "Posponer 1 semana" on a contact's card: back for the same weekday's window next week. */
        const val ACTION_PUT_OFF_WEEK = "dev.rwilco.alert.PUT_OFF_WEEK"
        /** "Todavía no" on a routine's question. */
        const val ACTION_LATER = "dev.rwilco.alert.LATER"
        /** "Quitar el posponer" on the net's word about a reminder waiting at a place. */
        const val ACTION_UNSNOOZE = "dev.rwilco.alert.UNSNOOZE"
        /** "Deshacer" on a routine counted as done by a place; [EXTRA_PREVIOUS] is where the count goes back to. */
        const val ACTION_UNDO_RESET = "dev.rwilco.alert.UNDO_RESET"
        /** "Confirmar como hecha" on that same card: it takes the card away and nothing else. */
        const val ACTION_CONFIRM_RESET = "dev.rwilco.alert.CONFIRM_RESET"
        /** "Deshacer" on a "hecho"; [EXTRA_ROW] is the row as it stood the moment before it. */
        const val ACTION_UNDO_DONE = "dev.rwilco.alert.UNDO_DONE"
        /** «Sí, cuéntalo» on evidence that asks first; [EXTRA_DETAIL], [EXTRA_RULE] and [EXTRA_AT] say what was seen. */
        const val ACTION_CONFIRM_EVIDENCE = "dev.rwilco.alert.CONFIRM_EVIDENCE"
        /** «No» on that same card. */
        const val ACTION_DECLINE_EVIDENCE = "dev.rwilco.alert.DECLINE_EVIDENCE"
        /** A ring's card swiped out of the shade: its delete intent, which answers nothing. */
        const val ACTION_SWIPED = "dev.rwilco.alert.SWIPED"
        const val EXTRA_SNOOZE = "snooze"
        const val EXTRA_PREVIOUS = "previous"
        const val EXTRA_LINE = "line"
        const val EXTRA_DETAIL = "detail"
        const val EXTRA_RULE = "rule"
        const val EXTRA_AT = "at"
        const val EXTRA_ROW = "row"
        private const val BUDGET_MS = 9_000L
    }
}
