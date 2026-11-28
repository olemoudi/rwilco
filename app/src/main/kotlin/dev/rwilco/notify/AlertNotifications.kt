package dev.rwilco.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.media.AudioAttributes
import android.util.Log
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.rwilco.R
import dev.rwilco.model.RecurrenceFrom
import dev.rwilco.model.Recurrence
import dev.rwilco.alarm.AlertActionReceiver
import dev.rwilco.alarm.ReminderScheduler
import dev.rwilco.diag.Diag
import dev.rwilco.MainActivity
import dev.rwilco.ui.alert.AlertActivity
import dev.rwilco.model.AppSettings
import dev.rwilco.model.FiringPlan
import dev.rwilco.model.tapRings
import dev.rwilco.ui.format.ringReason
import dev.rwilco.model.NetWord
import dev.rwilco.model.saysItGotAway
import dev.rwilco.model.Presence
import dev.rwilco.model.Evidence
import dev.rwilco.model.Reminder
import dev.rwilco.model.isContact
import dev.rwilco.model.isRoutine
import dev.rwilco.model.Trigger
import dev.rwilco.model.AlertSound
import dev.rwilco.model.SnoozeOffer
import dev.rwilco.model.code
import dev.rwilco.model.frozen
import dev.rwilco.model.VibrationPattern
import dev.rwilco.model.key
import dev.rwilco.model.notificationPattern
import dev.rwilco.data.ReminderEntity
import dev.rwilco.model.ReminderCodec
import dev.rwilco.ui.theme.AMBER_ARGB
import androidx.compose.ui.graphics.toArgb
import dev.rwilco.ui.theme.routineColor
import java.time.LocalTime
import java.time.Instant
import java.time.Duration
import dev.rwilco.model.DEFAULT_SNOOZE_MINUTES
import dev.rwilco.model.NOTIFICATION_SNOOZES
import dev.rwilco.ui.format.snoozeLabel
import dev.rwilco.model.notificationOffers

/**
 * How many alerts the bundle actually has: what the system lists, plus or minus what this call
 * has just posted or cancelled.
 *
 * The system's list is what it has got round to. A cancel is handed to a thread of its own and
 * is not done when the call returns, so asking straight afterwards can still be told about the
 * notification on its way out — and the summary posted for it then stayed in the shade on its
 * own, an empty line reading "1 recordatorio" over nothing. The ids this call is about are
 * therefore counted from what we did, never from what the list says about them.
 *
 * **[cancelled] is every id the call took down, not one of them** (0.65.2). [cancel] takes down
 * both of a reminder's cards and used to declare them one at a time, in two passes over a list
 * the system had not caught up with: the pass for the note subtracted the note from a list that
 * still had the ring in it, counted one, and put the summary back over a bundle that was by then
 * empty. Nothing counts the bundle again until the next reminder rings, so the line stayed there
 * — which is exactly the leftover this function was written to prevent, arriving through the
 * other door.
 */
/**
 * The alert channels this tone and rhythm no longer ring: everything under the prefix that is
 * not one of the [live] four. Pure, for the test; the deleting is [AlertNotifications.ensureChannels]'s.
 */
internal fun staleAlertChannels(existing: List<String>, live: Set<String>): List<String> =
    existing.filter { it.startsWith(AlertNotifications.ALERT_CHANNEL_PREFIX) && it !in live }

/**
 * What tapping one ring's card opens, as the card itself carries it ([AlertNotifications.post]):
 * which reminder and for which rule, held though owed nothing (the net's word), and whether the
 * tap rings ([ReminderScheduler.EXTRA_TAP_RINGS]). [postedAt] is when the card went up.
 */
internal data class CardTap(val reminderId: String, val ruleIndex: Int?, val anyway: Boolean, val rings: Boolean, val postedAt: Long, val byPlace: Boolean = false)

/**
 * What a tap on the collapsed bundle opens: every ring under it, in the order they came in, one
 * per reminder — a ring and the net's word about it are two cards about one thing, and the ring's
 * is the one to open (it is owed an answer; the word is not) — ringing if either card's tap would.
 */
internal fun bundleTaps(cards: List<CardTap>): List<CardTap> =
    cards.groupBy { it.reminderId }.values
        .map { same ->
            (same.firstOrNull { !it.anyway } ?: same.first())
                .copy(rings = same.any { it.rings }, postedAt = same.minOf { it.postedAt }, byPlace = same.any { it.byPlace })
        }
        .sortedBy { it.postedAt }

internal fun bundleChildren(listed: List<Int>, posted: Int? = null, cancelled: Set<Int> = emptySet()): Int {
    val ids = listed.toMutableSet()
    ids -= cancelled
    if (posted != null) ids += posted
    return ids.size
}

/**
 * The notification a firing leaves behind, and the channels it needs.
 *
 * A channel's sound and vibration are fixed the moment it is created and can never be changed
 * afterwards, so there is one channel per combination the app can ask for rather than one
 * channel edited in place. The `_v1` in the ids is the way out if the sound ever has to change:
 * bump it and the new channels are created alongside.
 *
 * Which is also how the vibration setting reaches a notification: the chosen rhythm is part of
 * the id, so changing it means a different channel rather than an edit Android would ignore.
 * Only the rhythm — a channel's pattern is durations and nothing else, with no way to say how
 * hard, so gentle and strong are the same notification. The strength is honoured on the
 * full-screen alert, which drives the motor itself.
 */
object AlertNotifications {

    private const val TAG = "RwilcoNotify"

    private const val GROUP = "alerts"

    /**
     * The bundle every alert joins, and the id of the one line that stands for the bundle.
     *
     * Not the same thing as [GROUP], which is the *channel* group — the heading in the system's
     * own settings. This is the shade's own bundling: five reminders that come due while
     * somebody is out should be one thing to pull down, not five things to scroll past.
     */
    private const val BUNDLE = "dev.rwilco.alerts"

    /** The routines' colour as the shade shows it: the light scheme's, which reads on either system surface. */
    private val ROUTINE_ARGB: Int = routineColor(dark = false).toArgb()
    private const val SUMMARY_ID = 1

    /** Where a ring's card keeps what its tap opens ([CardTap]), for the bundle's line to read. */
    private const val TAP_REMINDER = "dev.rwilco.tap.reminder"
    private const val TAP_RULE = "dev.rwilco.tap.rule"
    private const val TAP_ANYWAY = "dev.rwilco.tap.anyway"
    private const val TAP_RINGS = "dev.rwilco.tap.rings"
    private const val TAP_BY_PLACE = "dev.rwilco.tap.by_place"

    /**
     * How long a "hecho" somebody gave leaves its "deshacer" card: long enough to catch a thumb
     * that went where it did not mean to, gone before the card is one more thing in the shade.
     * Past it the reminder is in "Hechos", where a later undo belongs. A minute from 0.129.0, half
     * of one since 0.194.0 (the owner's: "30 segs como máximo").
     */
    const val DONE_NOTICE_MS = 30_000L

    /**
     * How long the card stays when a place counts a routine as done: the app gave that "hecho"
     * with nobody looking, so the card has to outlast a glance at the phone, not only a thumb.
     */
    private const val UNDO_NOTICE_MS = 10 * 60_000L

    /**
     * The most row a "deshacer" button will carry. Extras cross a binder with a budget for the
     * whole transaction, and one very long note with a great many rules is not worth a
     * TransactionTooLargeException: past this the card is posted without the button.
     */
    private const val MOST_UNDO_CHARS = 8_000
    // v2: every alert channel carries alarm audio attributes, silent ones included, and the
    // live alert is CATEGORY_ALARM — which is what lets Do Not Disturb tell an alarm from a chat.
    private const val VERSION = "v2"
    const val CHANNEL_MISSED = "missed_$VERSION"

    /**
     * The safety net's channel: the quietest thing the app has. IMPORTANCE_LOW, so it does not
     * peek over what somebody is doing — it is a word about something that already happened,
     * and if it interrupted anything it would be the alarm it is trying not to be.
     */
    const val CHANNEL_NET = "net_$VERSION"

    /**
     * The "deshacer" card a "hecho" from the shade leaves (0.194.0): IMPORTANCE_MIN, which is the
     * shade's own "minimizar" — one line at the bottom, nothing in the status bar. The owner asked
     * for it minimized and almost wordless; the cost is that "Deshacer" is behind expanding the line.
     */
    const val CHANNEL_DONE = "done_$VERSION"

    /**
     * A routine's questions — "¿has movido el coche?" — an ordinary notification on a channel
     * of its own: the phone's own notification sound, no screen, nothing pinned. A question is
     * not an alarm, and a routine's alarm is its deadline, on the alert channels like any other.
     */
    const val CHANNEL_ASK = "ask_$VERSION"

    /**
     * A contact whose turn has come. **Mute by construction**: no tone, no buzz, and it cannot be
     * given one later, because a channel's sound is fixed the moment it is made. Its id sits
     * outside [ALERT_CHANNEL_PREFIX] on purpose, so the tone sweep never touches it and muting it
     * is not the "a reminder channel is muted" fault Home's strip is about.
     */
    const val CHANNEL_CONTACT = "contact_$VERSION"

    /**
     * Every channel the app can ring on, and only those: made from the settings, and the ones
     * this tone and rhythm no longer ring deleted.
     *
     * **Both tones, not one.** A reminder marked "insistente" rings with [AppSettings.insistentSound]
     * when there is one, so the channels of both it and the ordinary tone are live — swept with
     * one of them in hand, whichever rang last would delete the other's.
     *
     * The sweep is this function's alone. A card going out makes the one channel it needs
     * ([ensureAlertChannel]) and sweeps nothing, because a ring knows only the tone it is
     * ringing with; this is called from the launch and from every settings change, which are
     * the moments the whole set is actually known.
     */
    fun ensureChannels(
        context: Context,
        vibration: VibrationPattern = VibrationPattern(),
        chosen: AlertSound = AlertSound.System,
        insistent: AlertSound? = null,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        // A channel's tone is played by the system, and one of our own copies lives where the
        // system cannot reach. The grant does not survive a reboot, so it is re-done here rather
        // than once when the sound was chosen. See SoundStore.
        val tones = listOfNotNull(chosen, insistent).distinct()
        for (tone in tones) Sounds.uri(context, tone)?.let { SoundStore.grantToSystem(context, it) }
        ensureQuietChannels(context)
        // With notification-policy access granted the channels are made to bypass Do Not
        // Disturb outright; without it the alarm attributes below are what get them through.
        val bypass = manager.isNotificationPolicyAccessGranted
        val live = mutableSetOf<String>()
        for (tone in tones) {
            for (sound in listOf(false, true)) {
                for (vibrate in listOf(false, true)) {
                    val channel = alertChannel(context, sound, vibrate, vibration, tone, bypass)
                    manager.createNotificationChannel(channel)
                    live += channel.id
                }
            }
        }
        // **The ones nobody rings any more go** (0.67.0). A channel is made per tone, rhythm
        // and DND grant and was kept for ever, so one muted by hand under an old tone stood in
        // the phone's list for good — and counted as "a reminder channel is muted" on Home, a
        // red strip nothing could clear. Only the ones these tones and this rhythm ring are
        // kept; a muted one among them is a real problem, and the fix row can name it.
        for (stale in staleAlertChannels(manager.notificationChannels.map { it.id }, live)) {
            manager.deleteNotificationChannel(stale)
        }
    }

    /**
     * The channels that do not change with the tone: the missed one, the net's, and the
     * questions'. Their own function because they are the only ones a card outside the ring
     * needs, and [ensureChannels] **deletes every alert channel this tone and rhythm do not
     * ring** — so a question asked with the default tone in hand would take the four channels
     * the person's own tone rings and put four default ones in their place.
     */
    fun ensureQuietChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannelGroup(
            NotificationChannelGroup(GROUP, context.getString(R.string.notif_group_alerts)),
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_MISSED, context.getString(R.string.notif_channel_missed), NotificationManager.IMPORTANCE_DEFAULT).apply {
                group = GROUP
                description = context.getString(R.string.notif_channel_missed_description)
                setSound(null, null)
                enableVibration(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_NET, context.getString(R.string.notif_channel_net), NotificationManager.IMPORTANCE_LOW).apply {
                group = GROUP
                description = context.getString(R.string.notif_channel_net_description)
                setSound(null, null)
                enableVibration(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_DONE, context.getString(R.string.notif_channel_done), NotificationManager.IMPORTANCE_MIN).apply {
                group = GROUP
                description = context.getString(R.string.notif_channel_done_description)
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
        // The phone's own notification sound and buzz, deliberately: a question is a notification
        // and nothing more, and the person's own quiet hours make it silent (see [ask]).
        manager.createNotificationChannel(
            // DEFAULT rather than the net's LOW: a contact should be seen once as it arrives.
            // LOW never peeks, and a contact nobody sees is a contact that does not happen. No
            // tone and no buzz, which is where "discreet" actually lives.
            NotificationChannel(CHANNEL_CONTACT, context.getString(R.string.notif_channel_contact), NotificationManager.IMPORTANCE_DEFAULT).apply {
                group = GROUP
                description = context.getString(R.string.notif_channel_contact_description)
                setSound(null, null)
                enableVibration(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ASK, context.getString(R.string.notif_channel_ask), NotificationManager.IMPORTANCE_DEFAULT).apply {
                group = GROUP
                description = context.getString(R.string.notif_channel_ask_description)
            },
        )
    }

    /**
     * The one alert channel a card is about to go out on, made if this process has not made it
     * yet; its id. **Made, never swept**: a ring knows the tone it is ringing with and nothing
     * about the other one, so sweeping from here would delete the insistent tone's channels on
     * every ordinary ring and the ordinary tone's on every insistent one. The set is reconciled
     * where it is known, in [ensureChannels].
     */
    private fun ensureAlertChannel(
        context: Context,
        sound: Boolean,
        vibrate: Boolean,
        vibration: VibrationPattern,
        chosen: AlertSound,
        bypass: Boolean,
    ): String {
        ensureQuietChannels(context)
        val manager = context.getSystemService(NotificationManager::class.java)
            ?: return channelId(sound, vibrate, vibration, chosen, bypass)
        Sounds.uri(context, chosen)?.let { SoundStore.grantToSystem(context, it) }
        val channel = alertChannel(context, sound, vibrate, vibration, chosen, bypass)
        manager.createNotificationChannel(channel)
        return channel.id
    }

    /**
     * A routine's question, in the shade: «¿He hecho «mover el coche»?», how long it has been
     * and how long is left, and two answers — "sí, ahora", which is the same door "hecho" goes
     * through, and "todavía no", which takes the card down and writes nothing. Silent outside
     * the hours somebody is up ([awake]); tapping the card opens the routines. See Prompt.kt.
     */
    fun ask(context: Context, reminder: Reminder, elapsed: Duration, dueIn: Duration?, awake: Boolean, planned: Boolean = false) {
        ensureQuietChannels(context)
        val ago = context.getString(R.string.countdown_ago, spanWords(context, elapsed))
        val due = dueIn?.let { left ->
            if (left.isNegative) context.getString(R.string.routines_overdue, context.getString(R.string.countdown_ago, spanWords(context, left.abs())))
            else context.getString(R.string.routines_due, context.getString(R.string.countdown_in, spanWords(context, left)))
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_ASK)
            .setSmallIcon(R.drawable.ic_notification)
            // At the moment somebody promised (D2): the promise is the question.
            .setContentTitle(context.getString(if (planned) R.string.notif_plan_question else R.string.notif_routine_question, reminder.text))
            .setContentText(listOfNotNull(ago, due).joinToString(context.getString(R.string.common_separator)))
            .setContentIntent(routinesIntent(context, askNotificationId(reminder.id), reminder.id))
            .setAutoCancel(true)
            .setSilent(!awake)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            // In the app's bundle with the rings: five routines asking were five loose cards.
            .setGroup(BUNDLE)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setColor(ROUTINE_ARGB)
            .addAction(0, context.getString(R.string.notif_ask_yes), actionIntent(context, reminder.id, AlertActionReceiver.ACTION_DONE, null))
            .addAction(0, context.getString(R.string.notif_ask_later), actionIntent(context, reminder.id, AlertActionReceiver.ACTION_LATER, null))
            // «¿Cuándo?» (D2): the routines, with the plan sheet open on this one.
            .addAction(0, context.getString(R.string.notif_ask_when), planIntent(context, reminder.id))
        if (reminder.tags.isNotEmpty()) builder.setSubText(reminder.tags.joinToString(context.getString(R.string.common_separator)))
        runCatching { NotificationManagerCompat.from(context).notify(askNotificationId(reminder.id), builder.build()) }
    }

    /**
     * A contact whose turn has come: «¿Has llamado a Ana?», how long it has been, and two answers
     * — "hablado", through the same "hecho" door every other surface uses
     * ([AlertActionReceiver.ACTION_DONE], so the minute's undo card comes with it), and "posponer 1
     * semana" ([AlertActionReceiver.ACTION_PUT_OFF_WEEK]). Never a sound, never the screen.
     *
     * [nudge] is the safety net's word the next day about a telling nobody answered: the same card
     * under "ICYMI:", posted over the telling's own rather than beside it — two cards asking the
     * one question would be the nagging the net is not. On the ring's id, so [cancel] takes it down.
     */
    fun contact(context: Context, reminder: Reminder, elapsed: Duration, nudge: Boolean = false) {
        ensureQuietChannels(context)
        val question = context.getString(R.string.notif_contact_title, reminder.text)
        val builder = NotificationCompat.Builder(context, CHANNEL_CONTACT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (nudge) context.getString(R.string.notif_net_prefix, question) else question)
            .setContentText(context.getString(R.string.countdown_ago, spanWords(context, elapsed)))
            .setContentIntent(routinesIntent(context, notificationId(reminder.id), reminder.id))
            .setAutoCancel(true)
            // Mute at the card as well as at the channel: the two together are the promise.
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setGroup(BUNDLE)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setColor(ROUTINE_ARGB)
            .addAction(0, context.getString(R.string.notif_contact_done), actionIntent(context, reminder.id, AlertActionReceiver.ACTION_DONE, null))
            .addAction(0, context.getString(R.string.notif_contact_put_off), actionIntent(context, reminder.id, AlertActionReceiver.ACTION_PUT_OFF_WEEK, null))
        if (reminder.tags.isNotEmpty()) builder.setSubText(reminder.tags.joinToString(context.getString(R.string.common_separator)))
        runCatching { NotificationManagerCompat.from(context).notify(notificationId(reminder.id), builder.build()) }
    }

    /**
     * A routine counted as done by a place, said in the shade without a sound — on the net's
     * channel, the quietest there is — with "deshacer", because a thing the app did on its own
     * has to be visible and reversible. [previous] is where the count goes back to.
     *
     * It is the one notice that also carries "confirmar como hecha", and that button does nothing
     * but take the card away. The app acted on its own here, so the card is a question; a card
     * whose only button undoes the thing leaves agreeing with it as a swipe, which is the same
     * gesture as ignoring it. Saying yes deserves a button of its own, and it goes first.
     */
    fun resetNotice(
        context: Context,
        reminder: Reminder,
        /** What counted it, in words: [placeWords], [evidenceWords], or the round's `notif_reset_all`. */
        said: String,
        previous: Instant?,
        line: Long? = null,
    ) {
        val undo = Intent(context, AlertActionReceiver::class.java)
            .setAction(AlertActionReceiver.ACTION_UNDO_RESET)
            .setData(ReminderScheduler.reminderUri(reminder.id))
            .putExtra(AlertActionReceiver.EXTRA_PREVIOUS, previous?.toEpochMilli() ?: -1L)
            // The reset's own line in the history, so the undo can see whether anything counted
            // the routine as done after it (0.156.0).
            .putExtra(AlertActionReceiver.EXTRA_LINE, line ?: -1L)
        undoableNotice(
            context,
            reminder,
            undo,
            context.getString(R.string.notif_reset_title, reminder.text),
            said,
            UNDO_NOTICE_MS,
            confirm = true,
        )
    }

    /** A place that counted a routine as done, in words: the side of the line and its name. */
    fun placeWords(context: Context, place: Trigger.Location): String =
        context.getString(if (place.presence == Presence.INSIDE) R.string.notif_reset_arrive else R.string.notif_reset_leave, place.label)

    /** A piece of evidence that counted a routine as done, in words (0.217.0). */
    fun evidenceWords(context: Context, evidence: Evidence): String = when (evidence) {
        is Evidence.OtherRoutine -> context.getString(R.string.notif_reset_routine, evidence.text)
        is Evidence.Bluetooth -> context.getString(R.string.notif_reset_bluetooth, evidence.name)
        is Evidence.AppUse -> context.getString(R.string.notif_reset_app, evidence.appName)
        is Evidence.Call -> context.getString(R.string.notif_reset_call, evidence.name)
        is Evidence.Activity -> context.getString(
            when (evidence.movement) {
                dev.rwilco.model.ActivityKind.WALKING -> R.string.notif_reset_walking
                dev.rwilco.model.ActivityKind.RUNNING -> R.string.notif_reset_running
                dev.rwilco.model.ActivityKind.CYCLING -> R.string.notif_reset_cycling
            },
        )
    }

    /**
     * Evidence that asks first ([Evidence.confirm], [TriggerRule.confirm], 0.217.0): «¿Lo cuento
     * como hecho?», what was seen, and two answers. Nothing is written until one of them is
     * given — «sí» counts it, dated to [at], the moment it was seen; «no» writes only that it was
     * declined. A card nobody answers changes nothing, so the routine goes on as it would have:
     * on the question channel, like a routine's question, silent outside waking hours.
     */
    fun confirmEvidence(context: Context, reminder: Reminder, said: String, detail: String, ruleIndex: Int?, at: Instant, awake: Boolean) {
        ensureQuietChannels(context)
        fun answer(action: String) = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, AlertActionReceiver::class.java)
                .setAction(action)
                .setData(ReminderScheduler.reminderUri(reminder.id))
                .putExtra(AlertActionReceiver.EXTRA_DETAIL, detail)
                .putExtra(AlertActionReceiver.EXTRA_RULE, ruleIndex ?: -1)
                .putExtra(AlertActionReceiver.EXTRA_AT, at.toEpochMilli()),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_ASK)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notif_vouch_title, reminder.text))
            .setContentText(said)
            .setContentIntent(routinesIntent(context, evidenceNotificationId(reminder.id), reminder.id))
            .setAutoCancel(true)
            .setSilent(!awake)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setGroup(BUNDLE)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setColor(ROUTINE_ARGB)
            .addAction(0, context.getString(R.string.notif_vouch_yes), answer(AlertActionReceiver.ACTION_CONFIRM_EVIDENCE))
            .addAction(0, context.getString(R.string.notif_vouch_no), answer(AlertActionReceiver.ACTION_DECLINE_EVIDENCE))
        runCatching { NotificationManagerCompat.from(context).notify(evidenceNotificationId(reminder.id), builder.build()) }
    }

    fun cancelEvidence(context: Context, reminderId: String) {
        runCatching { NotificationManagerCompat.from(context).cancel(evidenceNotificationId(reminderId)) }
    }

    /**
     * A "hecho" given from the shade, where there is no snackbar to take it back with, said back
     * with "deshacer", for half a minute, on one line ([CHANNEL_DONE]).
     *
     * It used to be a routine's alone, on the reasoning that what a routine's "hecho" moves is a
     * count; but a mis-tapped button in the shade finishes a one-off just as thoroughly (Home and
     * the routines screen have their snackbars, the launcher refuses to mark anything done at all).
     *
     * **A minute, then it goes by itself** ([DONE_NOTICE_MS], 0.129.0). The owner took the card off
     * the alert in 0.126.0 and off the shade in 0.128.0 — a card saying "Hecho" after the thing just
     * told "Hecho" repeats the answer — and brought it back as a minute's grace: long enough for
     * the thumb that went wrong, gone before it is one more thing in the shade. **The alert screen
     * gave it up again in 0.162.0**, at his word: its "Hecho" is a hold, not a tap.
     *
     * [row] is the row as it stood a moment before, carried in the button: a "hecho" writes nine
     * columns in one statement and the anchor is one of them, so the whole row is the only honest
     * undo — the same one Home's own puts back. A row too long to carry is posted without the
     * button rather than risking the binder: the word still lands, and "Hechos" still has it.
     *
     * **Minimized, and the title is all it says** (0.194.0, the owner's call): no line under it and
     * no tags. That took with it "la cuenta sigue desde que venció" under a "lo hice a su hora"
     * (0.157.0); the button somebody pressed already said that.
     */
    fun doneNotice(context: Context, reminder: Reminder, row: ReminderEntity?) {
        val snapshot = row
            ?.let { runCatching { ReminderCodec.json.encodeToString(ReminderEntity.serializer(), it) }.getOrNull() }
            ?.takeIf { it.length <= MOST_UNDO_CHARS }
        val undo = snapshot?.let {
            Intent(context, AlertActionReceiver::class.java)
                .setAction(AlertActionReceiver.ACTION_UNDO_DONE)
                .setData(ReminderScheduler.reminderUri(reminder.id))
                .putExtra(AlertActionReceiver.EXTRA_ROW, it)
        }
        // «Hecha: Ana» is a word about a chore; somebody spoken to is said as that, and a plain
        // reminder is neither a chore whose count restarts nor a person.
        val title = when {
            reminder.isContact -> context.getString(R.string.notif_contact_done_title, reminder.text)
            reminder.isRoutine -> context.getString(R.string.notif_done_title, reminder.text)
            else -> context.getString(R.string.notif_done_title_plain, reminder.text)
        }
        undoableNotice(context, reminder, undo, title, body = null, DONE_NOTICE_MS, minimized = true)
    }

    /**
     * The mute card with "deshacer" on the net's channel; [undo] is what the button does, and it
     * goes after [timeoutMs]. [confirm] puts a do-nothing "confirmar como hecha" before it, for a
     * card about something the app did without being asked; see [resetNotice]. [minimized] is the
     * shade's "hecho": one line on [CHANNEL_DONE], out of the bundle and without the tags — in the
     * bundle it would sit among the ringing cards, which Android never minimizes.
     */
    private fun undoableNotice(
        context: Context,
        reminder: Reminder,
        undo: Intent?,
        title: String,
        body: String?,
        timeoutMs: Long,
        confirm: Boolean = false,
        minimized: Boolean = false,
    ) {
        ensureQuietChannels(context)
        val builder = NotificationCompat.Builder(context, if (minimized) CHANNEL_DONE else CHANNEL_NET)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            // A routine's home is its list; anything else is its own form, which is where
            // somebody who did not mean to tick it off is going anyway.
            .setContentIntent(
                if (reminder.isRoutine) routinesIntent(context, resetNotificationId(reminder.id), reminder.id)
                else editorIntent(context, resetNotificationId(reminder.id), reminder.id),
            )
            .setAutoCancel(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            // Gone by itself: it used to stay until it was swiped, which for a card that says
            // "done" is a card saying nothing anybody still needs. How soon is the caller's — half
            // a minute for a "hecho" somebody gave, longer for one a place gave with nobody looking.
            .setTimeoutAfter(timeoutMs)
            .setColor(if (reminder.isRoutine) ROUTINE_ARGB else AMBER_ARGB)
        if (confirm) {
            builder.addAction(
                0,
                context.getString(R.string.notif_reset_confirm),
                actionIntent(context, reminder.id, AlertActionReceiver.ACTION_CONFIRM_RESET, null),
            )
        }
        if (undo != null) {
            builder.addAction(
                0,
                context.getString(R.string.common_undo),
                PendingIntent.getBroadcast(context, 0, undo, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
            )
        }
        if (!minimized) {
            builder.setGroup(BUNDLE).setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            if (reminder.tags.isNotEmpty()) builder.setSubText(reminder.tags.joinToString(context.getString(R.string.common_separator)))
        }
        runCatching { NotificationManagerCompat.from(context).notify(resetNotificationId(reminder.id), builder.build()) }
    }

    /** The reminder's own form, for a card whose answer is to change the thing: [requestCode] tells them apart. */
    private fun editorIntent(context: Context, requestCode: Int, id: String): PendingIntent = PendingIntent.getActivity(
        context,
        requestCode,
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_DESTINATION, MainActivity.reminderDestination(id)),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** "Todavía no": the question goes, and nothing is written. */
    fun cancelAsk(context: Context, reminderId: String) {
        runCatching { NotificationManagerCompat.from(context).cancel(askNotificationId(reminderId)) }
    }

    fun cancelReset(context: Context, reminderId: String) {
        runCatching { NotificationManagerCompat.from(context).cancel(resetNotificationId(reminderId)) }
    }

    /**
     * The routines screen with [focus] in view, for a card about one of them; [requestCode]
     * tells the cards' intents apart.
     */
    private fun routinesIntent(context: Context, requestCode: Int, focus: String): PendingIntent = PendingIntent.getActivity(
        context,
        requestCode,
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_DESTINATION, MainActivity.routineDestination(focus)),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** The routines, with the plan sheet open on [id] (D2). Its own request code, or it would be the card's body. */
    private fun planIntent(context: Context, id: String): PendingIntent = PendingIntent.getActivity(
        context,
        ("plan:$id").hashCode(),
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_DESTINATION, MainActivity.routinePlanDestination(id)),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** "10 d 3 h" · "2 h 14 min" · "5 min": the same words the cards use, off the clock. */
    private fun spanWords(context: Context, span: Duration): String {
        val days = span.toDays()
        val hours = span.toHours() % 24
        val minutes = span.toMinutes() % 60
        return when {
            days > 0 && hours > 0 -> context.getString(R.string.countdown_days, days) + " " + context.getString(R.string.countdown_hours, hours)
            days > 0 -> context.getString(R.string.countdown_days, days)
            hours > 0 && minutes > 0 -> context.getString(R.string.countdown_hours, hours) + " " + context.getString(R.string.countdown_minutes, minutes)
            hours > 0 -> context.getString(R.string.countdown_hours, hours)
            else -> context.getString(R.string.countdown_minutes, minutes)
        }
    }

    fun post(
        context: Context,
        reminder: Reminder,
        plan: FiringPlan,
        late: Instant?,
        fullScreen: Boolean = plan.fullScreen,
        vibration: VibrationPattern = VibrationPattern(),
        chosen: AlertSound = AlertSound.System,
        ruleIndex: Int? = null,
        /** The hour a bare date rings at, which is the one thing the reason line cannot read off the rule. */
        defaultTime: LocalTime = AppSettings().defaultTime,
        /** Where a day starts, which is where a routine's plazo lands: its card says when it ran out. */
        dayStart: LocalTime = AppSettings().dayStart,
        /** The two snooze offers the buttons carry (three actions is the cap, and "hecho" is one), and how long the custom one is. */
        snoozes: List<SnoozeOffer> = AppSettings().notificationOffers,
        customMinutes: Int = DEFAULT_SNOOZE_MINUTES,
        /**
         * The safety net's word about a reminder that got away, and which way it got away: the
         * same card, on the quietest channel there is, saying so in its own line. Never a
         * screen, never a sound, never pinned — everything that makes an alarm an alarm is
         * exactly what this is not.
         */
        nudge: NetWord? = null,
        /** The moment that word is about, which its clock counts up from. */
        nudgeAbout: Instant? = null,
        /** Set off by a place, which the night does not hush ([dev.rwilco.model.ringsByPlace]): the screen it opens is told. */
        byPlace: Boolean = false,
    ) {
        // A file that will not open right now plays as the system tone (Sounds.uri), and the
        // channel has to be NAMED for the tone it will actually carry: a channel's sound is
        // fixed the moment it is created, so one made under the file's own key while the file
        // was away would keep the system tone for ever, card back in or not.
        val effective = if (chosen is AlertSound.Custom && !Sounds.readable(context, Uri.parse(chosen.uri))) AlertSound.System else chosen
        // **The card rings, whether or not a screen is meant to** (0.163.0): a full-screen ring
        // used to go out on a silent card, and when Android did not open the screen — twice in a
        // day on the owner's phone, locked, with nothing in the report to say why — nothing rang
        // at all. The screen, when it comes, takes the noise over and quiets this card ([quiet]).
        val soundHere = plan.notificationSound
        val vibrateHere = plan.notificationVibrate
        val bypass = context.getSystemService(NotificationManager::class.java)?.isNotificationPolicyAccessGranted == true
        // The channel this card goes out on, made here if the process has not made it yet — a
        // ring can be the first thing a fresh process does. Only the one it needs, never the
        // whole set: see [ensureAlertChannel].
        val quiet = when {
            nudge != null -> CHANNEL_NET
            late != null -> CHANNEL_MISSED
            else -> null
        }
        if (quiet != null) ensureQuietChannels(context)
        val channel = quiet ?: ensureAlertChannel(context, soundHere, vibrateHere, vibration, effective, bypass)
        // **Every card about a reminder opens the alert screen**, whichever of them it is.
        // The net's two words used to go elsewhere — "never rang" to the form, "still waiting"
        // to Home — for one good reason: that screen holds a reminder only while it is owed an
        // answer, and neither of those is, so the tap would have flashed and done nothing.
        // [ReminderScheduler.EXTRA_ANYWAY] is that reason answered rather than worked around:
        // the note says out loud that its reminder is not owed an answer, the screen holds it
        // until one is given here, and it arrives silent. What it costs is the one door Home
        // was: taking a wait at a place *back* without answering is still Home's long-press
        // menu ("quitar el posponer").
        // A tap, not a ring: the noise the card was about is usually spent — see
        // [ReminderScheduler.EXTRA_TAPPED]. The full-screen intent below is the other half of
        // that. **Except the ring of an insistent full screen** ([tapRings], 0.162.0), whose noise
        // is not over until it is answered: its card opens the alarm, "Silenciar" first. Never
        // the missed card or the net's, which are about a ring and not the ring itself.
        val tap = activityIntent(
            context,
            reminder.id,
            ruleIndex,
            anyway = nudge != null,
            tapped = true,
            rings = late == null && nudge == null && plan.tapRings,
            byPlace = byPlace && nudge == null,
        )
        // **Why it rang**, in the words the form used when it was written — not the reminder's
        // own text again, which the title already carries and which said nothing twice. The
        // sentence is the editor's own, minus the words themselves (`reminderSummary`) — except
        // on a routine, whose rules never ring: its card says the plazo and when it ran out
        // (`routineRingReason`, 0.159.0).
        val reason = reminder.ringReason(context, defaultTime, dayStart)
        // **A note from the net says so in the first two words** (0.75.0). Its card carries the
        // reminder's own text, on a channel with no sound and no screen, and in a shade full of
        // cards that is indistinguishable from the alarm it is about — the line that says which
        // it is (`setSubText`) sits beside the app's name, in the smallest type the system has,
        // and is the first thing dropped when the row is narrow. So the words themselves are
        // marked: "ICYMI: sacar la basura" is legible collapsed, expanded, and in a bundle.
        // Only for the words that mean something got away ([saysItGotAway]) — a reminder still
        // waiting at its place has not been missed.
        // A routine's card asks rather than states: "¿Has hecho «mover el coche»?" is the whole
        // of what its ring is for, and in a shade full of reminders it is what tells the two
        // apart at a glance (the full-screen alert says so in its own colour; see AlertScreen).
        // The net's prefix goes in front of it rather than instead of it: "ICYMI" is about the
        // ring that got away, the question is what the ring was for, and a routine's one word
        // from the net is the last thing it will say about that ring — it should say both.
        val words = if (reminder.isRoutine) context.getString(R.string.notif_routine_question, reminder.text) else reminder.text
        // And the one word the net has that is not about a ring at all: a reminder whose hours and
        // whose moments never meet has not got away — it cannot arrive. That is a different
        // sentence, and it has to be a different first word, or the card the app is most sure
        // about is the one that reads like every other.
        val title = when {
            nudge?.saysItGotAway == true -> context.getString(R.string.notif_net_prefix, words)
            nudge == NetWord.CANNOT_RING -> context.getString(R.string.notif_net_prefix_cannot, words)
            else -> words
        }
        // **A swipe is not a "hecho"** (2026-11-04), and under «desde el hecho» that is the
        // difference between the count starting and not: said on the card where it is swiped.
        val swipeNote = context.getString(R.string.notif_swipe_not_done)
            .takeIf { nudge == null && late == null && !reminder.isRoutine && (reminder.recurrence as? Recurrence.After)?.from == RecurrenceFrom.DEALT }
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            // Swiped away, it is written in the diagnostic log; it answers nothing.
            .setDeleteIntent(actionIntent(context, reminder.id, AlertActionReceiver.ACTION_SWIPED, null))
            // Expanded, the card shows the words whole and the reason under them (0.67.0). The
            // title is one ellipsised line collapsed *and* expanded, and the big text was the
            // reason alone, so a long reminder could never be read in full from the shade —
            // the one surface most of them are answered on.
            .setStyle(NotificationCompat.BigTextStyle().bigText(listOfNotNull(title, reason.ifBlank { null }, swipeNote).joinToString("\n")))
            .setContentIntent(tap)
            .setAutoCancel(false)
            .setOnlyAlertOnce(false)
            // The amber, which is the app's one word for "this is what fires next" — said here
            // on the glyph and on the line that carries the app's name, which is all of a
            // notification the system lets an app colour. A routine's ring wears the routines'
            // own, as its full screen does.
            .setColor(if (reminder.isRoutine) ROUTINE_ARGB else AMBER_ARGB)
            .setGroup(BUNDLE)
            // The children make the noise and the summary never does. Without this the bundle
            // announces itself as well, which is the same alarm twice.
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            // What its tap opens, said again where the bundle's own line can read it: a tap on
            // the collapsed bundle opens every ring under it ([bundleTaps]), and a PendingIntent
            // cannot be read back.
            .addExtras(
                Bundle().apply {
                    putString(TAP_REMINDER, reminder.id)
                    putInt(TAP_RULE, ruleIndex ?: -1)
                    putBoolean(TAP_ANYWAY, nudge != null)
                    putBoolean(TAP_RINGS, late == null && nudge == null && plan.tapRings)
                    putBoolean(TAP_BY_PLACE, byPlace && nudge == null)
                },
            )
            // When it rang, said outright. On a missed one it counts up instead — "this should
            // have reached you an hour and ten minutes ago" is the whole point of the missed
            // notification, and a bare timestamp makes somebody work it out.
            .setShowWhen(true)
            // A net's word counts up from the ring it is about — "hace un día" is the whole of
            // what it has to say, and a bare timestamp makes somebody work it out.
            .setWhen((late ?: nudgeAbout ?: Instant.now()).toEpochMilli())
            .setUsesChronometer(late != null || nudge != null)
            // An alarm to the system, not a reminder: Do Not Disturb lets alarms through by
            // default and holds reminders back by default, and this is the one that must arrive.
            .setCategory(if (late != null || nudge != null) NotificationCompat.CATEGORY_REMINDER else NotificationCompat.CATEGORY_ALARM)
            .setPriority(
                when {
                    nudge != null -> NotificationCompat.PRIORITY_LOW
                    late != null -> NotificationCompat.PRIORITY_DEFAULT
                    else -> NotificationCompat.PRIORITY_HIGH
                },
            )
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .addAction(0, context.getString(R.string.alert_done), actionIntent(context, reminder.id, AlertActionReceiver.ACTION_DONE, null))
        // **A routine's second button is "a su hora"** (0.157.0, the owner's): "Hecho" is now, and
        // the card is most often answered after the fact — due at nine, done at nine, said at
        // seven — which moved the count to seven for good. It takes the second snooze's place,
        // because three is the cap; the offers behind the first are on the alert screen. A card
        // left in the shade past a whole span is refused when pressed, and says so
        // ([AlertActionReceiver]), since what a card shows is fixed when it goes out.
        val onTime = reminder.isRoutine && !reminder.isContact
        if (onTime) builder.addAction(0, context.getString(R.string.notif_done_on_time), actionIntent(context, reminder.id, AlertActionReceiver.ACTION_DONE_ON_TIME, null))
        // Three is what a notification shows, so two more — and which two depends on what this
        // card is. **A word from the net about a reminder that cannot arrive has nothing to
        // postpone**: its hours and its moments never meet, or its moment came and went while a
        // fence was shut, and ten minutes more of the same is the one answer that cannot help
        // either of them. What they need is the form. One still waiting at a place needs the wait
        // lifted, which until now was only in Home's long-press menu — the tap opened a screen
        // where none of the offers undid the wait. Everything else gets the snoozes, which two
        // being a setting; the rest of the offers are on the alert screen, which the banner opens.
        when (nudge) {
            NetWord.CANNOT_RING, NetWord.NEVER_RANG -> builder.addAction(
                0,
                context.getString(R.string.notif_net_fix),
                editorIntent(context, nudgeNotificationId(reminder.id), reminder.id),
            )
            NetWord.WAITING -> builder.addAction(
                0,
                context.getString(R.string.home_cancel_snooze),
                actionIntent(context, reminder.id, AlertActionReceiver.ACTION_UNSNOOZE, null),
            )
            NetWord.LET_GO, null -> for (snooze in snoozes.take(if (onTime) NOTIFICATION_SNOOZES - 1 else NOTIFICATION_SNOOZES)) {
                builder.addAction(
                    0,
                    snoozeLabel(context, snooze, customMinutes),
                    // The key is frozen as the label is drawn: a card outlives the setting it was
                    // built from, and a button must go on doing what it says. See [frozen].
                    actionIntent(context, reminder.id, AlertActionReceiver.ACTION_SNOOZE, snooze.frozen(customMinutes)),
                )
            }
        }
        // Collapsed, a notification shows one line under the title, and the reason is what that
        // line is for. The tags are the reminder's own filing and go beside the app's name, where
        // a label belongs — and give it up to a word the net or a missed ring has to say, which
        // is about this arrival rather than about the reminder.
        if (reason.isNotBlank()) builder.setContentText(reason)
        if (reminder.tags.isNotEmpty()) builder.setSubText(reminder.tags.joinToString(context.getString(R.string.common_separator)))
        when {
            nudge == NetWord.LET_GO -> builder.setSubText(context.getString(R.string.notif_net_subtext))
            // The other way one gets away, and a different thing to be told: this one never
            // reached you at all, because its moment came while something was shut.
            nudge == NetWord.NEVER_RANG -> builder.setSubText(context.getString(R.string.notif_net_subtext_never))
            // And the one the app can prove: not late, not waiting — never. Its card used to say
            // nothing at all here, which made the only reminder the app is certain about the one
            // it explained least.
            nudge == NetWord.CANNOT_RING -> builder.setSubText(context.getString(R.string.notif_net_subtext_cannot))
            // Not away at all: put off until a place whose crossing has been a long time
            // coming. Which way it waits decides the sentence, and the label is the person's
            // own word for the place ("here" included).
            nudge == NetWord.WAITING -> {
                val door = reminder.snoozedToPlace
                val waitingRes = if (door?.presence == Presence.INSIDE) R.string.notif_net_subtext_waiting_arrive else R.string.notif_net_subtext_waiting_leave
                builder.setSubText(context.getString(waitingRes, door?.label.orEmpty()))
            }
            late != null -> builder.setSubText(context.getString(R.string.alert_missed_subtext))
        }
        // A full-screen alert is a request, not a promise: the system may refuse it (since
        // Android 14 it is for calls and alarms unless the person says otherwise), and then this
        // is simply a heads-up notification with the same buttons. [fullScreen] is the caller's
        // own decision on top of that — see AlertPresenter: an app open in front of somebody
        // gets the banner and nothing else.
        if (fullScreen && late == null && nudge == null) {
            builder.setFullScreenIntent(activityIntent(context, reminder.id, ruleIndex, byPlace = byPlace), true)
        }
        // "Hasta que reciba caso" means what it says: this one cannot be flicked away in the
        // half-asleep swipe that clears the shade. Everything else stays swipeable, because
        // most reminders are read and let go and pinning those would be nagging.
        if (plan.insistent && late == null && nudge == null) builder.setOngoing(true)
        // The net's word is a card of its own: on the ring's id it REPLACED the alert it is
        // about — a pinned, insistent alarm card turned into a low-priority note, with the sound
        // still coming back for it.
        val id = if (nudge != null) nudgeNotificationId(reminder.id) else notificationId(reminder.id)
        // **A card that would not go out has to be a card somebody can find out about.** Every
        // other way this path fails names itself in the report; a bare catch here was the one
        // route by which a firing spent its moment and vanished with nothing written down
        // anywhere — the row says it rang, the shade is empty, and the log is the only witness
        // and is gone by morning.
        runCatching {
            NotificationManagerCompat.from(context).notify(id, builder.build())
            syncSummary(context, posted = id)
        }.onFailure {
            Log.e(TAG, "could not post the card for ${reminder.id}", it)
            Diag.note("show", "r=${reminder.id.take(8)} notify FAILED ${it::class.simpleName}")
        }
    }

    /**
     * Both cards a reminder can have in the shade: the ring, and the net's word about it.
     *
     * **Both are declared to one pass over the bundle**, never one pass each: see
     * [bundleChildren] for what the second pass used to leave behind.
     */
    fun cancel(context: Context, reminderId: String) {
        runCatching {
            val manager = NotificationManagerCompat.from(context)
            val ids = setOf(notificationId(reminderId), nudgeNotificationId(reminderId))
            ids.forEach(manager::cancel)
            syncSummary(context, cancelled = ids)
            // A routine's question and the word about a reset are cards of their own, outside
            // the bundle: a "hecho" answers the question as surely as its own button does.
            manager.cancel(askNotificationId(reminderId))
            manager.cancel(resetNotificationId(reminderId))
            manager.cancel(evidenceNotificationId(reminderId))
        }
    }

    /**
     * The ring's card, made quiet where it stands: the alert screen has come up and taken the
     * noise over (0.163.0). See [FiringPlan.notificationSound] for why the card rings at all.
     *
     * The card as it was posted, on the silent channel, and nothing else about it changed: Android
     * stops a notification's sound and buzz the moment it is updated to one that has none. Only
     * once ([Notification.Builder.setOnlyAlertOnce]), and **without its full-screen intent**:
     * posted again with it, the system could bring the screen up over itself, and a screen
     * started again rings again. A card already quiet, or no longer there, is left alone.
     */
    fun quiet(context: Context, reminderId: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val id = notificationId(reminderId)
        runCatching {
            val posted = manager.activeNotifications.firstOrNull { it.id == id && it.tag == null }?.notification ?: return
            val silent = ensureAlertChannel(context, sound = false, vibrate = false, VibrationPattern(), AlertSound.System, manager.isNotificationPolicyAccessGranted)
            if (posted.channelId == silent) return
            val quieted = Notification.Builder.recoverBuilder(context, posted)
                .setChannelId(silent)
                .setOnlyAlertOnce(true)
                .setFullScreenIntent(null, false)
                .build()
            manager.notify(id, quieted)
            Diag.note("ring", "r=${reminderId.take(8)} card quieted")
        }.onFailure { Log.w(TAG, "could not quiet the card for $reminderId", it) }
    }

    /**
     * The bundle counted against nothing of our own: whatever the system says is there now.
     *
     * For the line already stuck in somebody's shade. [syncSummary] takes an empty bundle's
     * summary down, but only something posting or cancelling calls it — so a leftover sat there
     * until the next reminder rang, which on a quiet week is days. Run at launch, off the main
     * thread; with real alerts under it the summary is simply re-posted saying the truth.
     */
    fun sweepSummary(context: Context) {
        runCatching { syncSummary(context) }
    }

    /**
     * The one line that stands for the bundle, kept saying the truth about what is under it.
     *
     * **It is taken down only when there is nothing left**, and that is not a style choice:
     * cancelling a group's summary takes the group's surviving children with it. Pulling it at
     * "fewer than two", which is the reading that sounds right, cleared the shade of the alert
     * somebody still had to deal with — found by [NotificationBundleTest], which now holds the
     * door shut.
     *
     * A single child under a summary is not a problem to solve either: Android draws that group
     * as the child alone. So the rule is the simple one — say how many there are while there are
     * any — and the count comes from what is actually posted, since a notification can go by
     * being swiped as well as by [cancel], corrected for what this call has just changed
     * ([bundleChildren]).
     *
     * Which makes a summary standing over an empty bundle the one state that is *visible* and
     * wrong: while a child is there the group is drawn as the child, so the line is only ever
     * seen when it has nothing to stand for.
     */
    private fun syncSummary(context: Context, posted: Int? = null, cancelled: Set<Int> = emptySet()) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val listed = manager.activeNotifications.filter { it.id != SUMMARY_ID && it.notification.group == BUNDLE }.map { it.id }
        val children = bundleChildren(listed, posted, cancelled)
        if (children == 0) {
            NotificationManagerCompat.from(context).cancel(SUMMARY_ID)
            return
        }
        val summary = NotificationCompat.Builder(context, CHANNEL_MISSED)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(AMBER_ARGB)
            .setContentTitle(context.resources.getQuantityString(R.plurals.notif_summary, children, children))
            .setGroup(BUNDLE)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        // **A tap on the collapsed bundle opens all of it** (0.197.0, the owner's ask): the alert
        // screen with every ring under it, as if they had come in together — and so as Settings →
        // Avisos says several at once are shown. The system hands that tap to this line's
        // intent (the chevron still expands the group); with none, there was nothing of ours to open. Only while a ring is among them: a
        // bundle of questions and notes keeps the system's own tap. [posted] is always a ring —
        // [post] is the one caller that puts a card up — and may not be listed yet.
        // Never auto-cancel: taking this line down takes the cards under it with it.
        val rings = posted != null || manager.activeNotifications.any {
            it.id !in cancelled && it.notification.group == BUNDLE && it.notification.extras.getString(TAP_REMINDER) != null
        }
        if (rings) summary.setContentIntent(bundleIntent(context))
        NotificationManagerCompat.from(context).notify(SUMMARY_ID, summary.build())
    }

    /**
     * What a tap on the collapsed bundle opens, read off the shade at the moment of the tap
     * rather than when the line was last posted: a card swiped away since is not on the screen.
     * Empty when the system will not say — the screen then has nothing to show and goes.
     */
    internal fun bundleTaps(context: Context): List<CardTap> = runCatching {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return@runCatching emptyList()
        bundleTaps(
            manager.activeNotifications.filter { it.notification.group == BUNDLE }.mapNotNull { card ->
                val extras = card.notification.extras
                val id = extras.getString(TAP_REMINDER) ?: return@mapNotNull null
                CardTap(
                    reminderId = id,
                    ruleIndex = extras.getInt(TAP_RULE, -1).takeIf { it >= 0 },
                    anyway = extras.getBoolean(TAP_ANYWAY, false),
                    rings = extras.getBoolean(TAP_RINGS, false),
                    postedAt = card.postTime,
                    byPlace = extras.getBoolean(TAP_BY_PLACE, false),
                )
            },
        )
    }.getOrDefault(emptyList())

    /** The start one card's tap makes ([activityIntent]), for the bundle to make for each of its cards. */
    internal fun tapIntent(context: Context, tap: CardTap): Intent =
        alertIntent(context, tap.reminderId, tap.ruleIndex, anyway = tap.anyway, tapped = true, rings = tap.rings, byPlace = tap.byPlace)

    private fun bundleIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, AlertActivity::class.java)
            .setData(ReminderScheduler.bundleUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun notificationId(reminderId: String): Int = reminderId.hashCode()

    /** The safety net's card, beside the ring's rather than over it. */
    fun nudgeNotificationId(reminderId: String): Int = ("net:$reminderId").hashCode()

    /** A routine's question, and the word about a reset by a place: two more cards of their own. */
    fun askNotificationId(reminderId: String): Int = ("ask:$reminderId").hashCode()

    fun resetNotificationId(reminderId: String): Int = ("reset:$reminderId").hashCode()

    fun evidenceNotificationId(reminderId: String): Int = ("vouch:$reminderId").hashCode()

    /**
     * Which of our cards are in the shade right now, by id — what Home's "esperando respuesta"
     * card asks, for the answers that are written nowhere else (see `Waiting.kt`). Our own
     * notifications only; no permission, and nothing about anybody else's.
     *
     * Empty if the system will not say, which is the right way to be wrong here: the row's own
     * word still puts an unanswered ring on Home.
     */
    fun openCards(context: Context): Set<Int> = runCatching {
        context.getSystemService(NotificationManager::class.java)
            ?.activeNotifications
            ?.map { it.id }
            ?.toSet()
            .orEmpty()
    }.getOrDefault(emptySet())

    /**
     * Whether one of [open] is a card about this reminder that is waiting for an answer: the
     * ring, the net's word about it, or a routine's question.
     *
     * **Not [resetNotificationId]**, which is the "hecha · deshacer" notice and the one about a
     * place having counted a routine as done. Those are about something already done and go by
     * themselves after their minute; a red row on Home saying an answer is owed for a thing the
     * app has just ticked off is the opposite of what happened.
     */
    fun cardOpen(open: Set<Int>, reminderId: String): Boolean = open.isNotEmpty() &&
        (notificationId(reminderId) in open || nudgeNotificationId(reminderId) in open || askNotificationId(reminderId) in open)

    private fun channelId(sound: Boolean, vibrate: Boolean, vibration: VibrationPattern, chosen: AlertSound, bypass: Boolean): String {
        // Each part only belongs in the id of a channel it can actually change: a silent channel
        // would otherwise get one id per tone nobody is going to hear, and a still one per
        // rhythm nobody is going to feel. Bypassing Do Not Disturb is fixed at creation like
        // the rest, so it is part of the id too: granting the access makes new channels.
        val tone = if (sound) "_${chosen.key}" else ""
        val rhythm = if (vibrate) "_${vibration.rhythm.name.first().lowercase()}" else ""
        val dnd = if (bypass) "_dnd" else ""
        return "alert_${VERSION}_s${if (sound) 1 else 0}_v${if (vibrate) 1 else 0}$tone$rhythm$dnd"
    }

    /** The one id prefix every alert channel shares, for the Settings card's mute check. */
    const val ALERT_CHANNEL_PREFIX = "alert_"

    private fun alertChannel(context: Context, sound: Boolean, vibrate: Boolean, vibration: VibrationPattern, chosen: AlertSound, bypass: Boolean): NotificationChannel {
        val nameRes = when {
            sound && vibrate -> R.string.notif_channel_sound_vibrate
            sound -> R.string.notif_channel_sound
            vibrate -> R.string.notif_channel_vibrate
            else -> R.string.notif_channel_quiet
        }
        // Alarm usage on purpose, on every one of them: somebody who ticked "Sonido" means to
        // hear it, and a notification tone at notification volume is exactly what a phone
        // face-down on a table swallows. The silent channels carry the same attributes with no
        // tone — that is what makes their buzz an alarm's buzz to Do Not Disturb and to the
        // ringer switch, rather than a notification's, which both of them drop first.
        val alarm = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        return NotificationChannel(channelId(sound, vibrate, vibration, chosen, bypass), context.getString(nameRes), NotificationManager.IMPORTANCE_HIGH).apply {
            group = GROUP
            setSound(if (sound) Sounds.uri(context, chosen) else null, alarm)
            if (bypass) setBypassDnd(true)
            enableVibration(vibrate)
            if (vibrate) vibrationPattern = notificationPattern(vibration).toLongArray()
        }
    }


    /**
     * The alert screen, for the ring and for the net's word about it alike.
     *
     * The rule rides as an extra: not part of the identity, refreshed by FLAG_UPDATE_CURRENT.
     * [anyway] is the net's card saying that its reminder is not owed an answer and that the
     * screen should hold it regardless; see [ReminderScheduler.EXTRA_ANYWAY]. [tapped] is a
     * person opening the card rather than the moment arriving, and the whole of what it buys is
     * silence; see [ReminderScheduler.EXTRA_TAPPED] — unless [rings] says this card's alarm is not
     * over yet ([ReminderScheduler.EXTRA_TAP_RINGS]). It is not in the request code: one card per
     * reminder carries a content intent, and FLAG_UPDATE_CURRENT gives it the last card's word.
     *
     * Both are in the request code as well as in the extras, because extras are not part of a
     * PendingIntent's identity and the request code is. The content intent and the full-screen
     * intent of one card are two different starts — one is read, the other rings — and built
     * under the same code they would have been one PendingIntent, with FLAG_UPDATE_CURRENT
     * quietly making both of them the last one built.
     */
    private fun activityIntent(
        context: Context,
        reminderId: String,
        ruleIndex: Int?,
        anyway: Boolean = false,
        tapped: Boolean = false,
        rings: Boolean = false,
        byPlace: Boolean = false,
    ): PendingIntent = PendingIntent.getActivity(
        context,
        (if (anyway) 1 else 0) or (if (tapped) 2 else 0),
        alertIntent(context, reminderId, ruleIndex, anyway, tapped, rings, byPlace),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun alertIntent(
        context: Context,
        reminderId: String,
        ruleIndex: Int?,
        anyway: Boolean,
        tapped: Boolean,
        rings: Boolean,
        byPlace: Boolean = false,
    ): Intent = Intent(context, AlertActivity::class.java)
        .setData(ReminderScheduler.reminderUri(reminderId))
        .apply {
            if (ruleIndex != null) putExtra(ReminderScheduler.EXTRA_RULE, ruleIndex)
            if (anyway) putExtra(ReminderScheduler.EXTRA_ANYWAY, true)
            if (tapped) putExtra(ReminderScheduler.EXTRA_TAPPED, true)
            if (rings) putExtra(ReminderScheduler.EXTRA_TAP_RINGS, true)
            if (byPlace) putExtra(ReminderScheduler.EXTRA_BY_PLACE, true)
        }
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun actionIntent(context: Context, reminderId: String, action: String, snooze: SnoozeOffer?): PendingIntent {
        val intent = Intent(context, AlertActionReceiver::class.java)
            .setAction(action)
            // The action is part of what tells two PendingIntents apart; the data is what tells
            // two reminders apart. Both, or "Hecho" on one reminder finishes another.
            .setData(ReminderScheduler.reminderUri(reminderId))
        // The key, which says what the offer is: one of the person's own may be gone from Settings
        // by the time this button is pressed, and the button still has to do what it says.
        if (snooze != null) intent.putExtra(AlertActionReceiver.EXTRA_SNOOZE, snooze.key)
        return PendingIntent.getBroadcast(
            context,
            // Which snooze it is lives in an extra, and extras are NOT part of what makes two
            // PendingIntents the same — two snooze buttons on one notification would be one
            // PendingIntent, and FLAG_UPDATE_CURRENT would quietly make both of them the last
            // one built. The request code is part of the identity, so it carries the difference:
            // a number that is the offer's own ([SnoozeOffer.code]), never its place on the card.
            snooze?.code ?: 0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
