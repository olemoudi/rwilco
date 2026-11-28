package dev.rwilco.evidence

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionRequest
import com.google.android.gms.location.ActivityTransitionResult
import com.google.android.gms.location.DetectedActivity
import dev.rwilco.RwilcoApplication
import dev.rwilco.diag.Diag
import dev.rwilco.model.ActivityKind
import dev.rwilco.model.Evidence
import dev.rwilco.model.Reminder
import dev.rwilco.model.Status
import dev.rwilco.model.activityVouches
import dev.rwilco.model.bookKey
import dev.rwilco.model.connected
import dev.rwilco.model.disconnected
import dev.rwilco.model.evidence
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Walking, running or cycling as evidence (B8, 0.220.0), through Play Services' activity
 * transitions: the phone's own low-power reading, delivered as "started walking" / "stopped
 * walking". **Registered only while some active routine asks for one of them, and only for those
 * kinds** — nothing is asked of the sensors otherwise — and re-registered from the launch and from
 * every change of the routines (`RwilcoApplication`), which also covers a reboot: the process that
 * the boot receiver starts runs the same sync.
 */
object ActivityWatch {
    private const val TAG = "RwilcoEvidence"

    /** The kinds of movement the active routines ask for. */
    fun wanted(reminders: List<Reminder>): Set<ActivityKind> =
        reminders.filter { it.status == Status.ACTIVE }
            .flatMap { reminder -> reminder.evidence.filterIsInstance<Evidence.Activity>().map { it.movement } }
            .toSet()

    @SuppressLint("MissingPermission")
    fun sync(context: Context, kinds: Set<ActivityKind>) {
        val client = ActivityRecognition.getClient(context)
        val intent = pendingIntent(context)
        if (kinds.isEmpty() || !granted(context)) {
            runCatching { client.removeActivityTransitionUpdates(intent) }
            ActivityStore.clear(context)
            return
        }
        val transitions = kinds.flatMap { kind ->
            listOf(ActivityTransition.ACTIVITY_TRANSITION_ENTER, ActivityTransition.ACTIVITY_TRANSITION_EXIT).map { edge ->
                ActivityTransition.Builder().setActivityType(kind.detected).setActivityTransition(edge).build()
            }
        }
        runCatching {
            client.requestActivityTransitionUpdates(ActivityTransitionRequest(transitions), intent)
                .addOnFailureListener { Log.e(TAG, "activity transitions refused", it) }
        }.onFailure { Log.e(TAG, "activity transitions failed", it) }
        Diag.note("evidence", "activity watch: ${kinds.joinToString(",")}")
    }

    fun granted(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    // Mutable: Play Services fills the result in.
    private fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, ActivityReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )

    val ActivityKind.detected: Int
        get() = when (this) {
            ActivityKind.WALKING -> DetectedActivity.WALKING
            ActivityKind.RUNNING -> DetectedActivity.RUNNING
            ActivityKind.CYCLING -> DetectedActivity.ON_BICYCLE
        }

    fun kindOf(detected: Int): ActivityKind? = ActivityKind.entries.firstOrNull { it.detected == detected }
}

/**
 * A stretch of movement starting or ending: the session book is written ([ActivityStore], the
 * same blip and staleness rules a Bluetooth link has) and an ending vouches for the routines whose
 * length it reached, dated to when it ended.
 */
class ActivityReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!ActivityTransitionResult.hasResult(intent)) return
        val result = ActivityTransitionResult.extractResult(intent) ?: return
        val app = context.applicationContext as RwilcoApplication
        val pending = goAsync()
        app.appScope.launch {
            try {
                val work = app.appScope.async {
                    val now = app.clock.instant()
                    val nowNanos = SystemClock.elapsedRealtimeNanos()
                    for (event in result.transitionEvents.sortedBy { it.elapsedRealTimeNanos }) {
                        val kind = ActivityWatch.kindOf(event.activityType) ?: continue
                        // The event's own moment: the elapsed clock, turned into the wall clock.
                        val at = now.minus(Duration.ofNanos((nowNanos - event.elapsedRealTimeNanos).coerceAtLeast(0)))
                        val started = event.transitionType == ActivityTransition.ACTIVITY_TRANSITION_ENTER
                        val since: Instant? = ActivityStore.update(context) { book ->
                            if (started) book.connected(kind.bookKey(), at) to null else book.disconnected(kind.bookKey(), at)
                        }
                        if (started) continue
                        val vouches = app.repository.allNow().activityVouches(kind, since, at)
                        if (vouches.isNotEmpty()) Diag.note("evidence", "$kind ended: ${vouches.size} to vouch")
                        for (vouch in vouches) app.firing.vouchBy(vouch.reminderId, vouch.evidenceId, vouch.at)
                    }
                }
                work.invokeOnCompletion { failure -> if (failure != null) Log.e("RwilcoEvidence", "activity transition failed", failure) }
                withTimeoutOrNull(9_000L) { work.await() }
            } catch (t: Throwable) {
                // Said by invokeOnCompletion above.
            } finally {
                runCatching { pending.finish() }
            }
        }
    }
}
