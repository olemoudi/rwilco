package dev.rwilco.evidence

import android.Manifest
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog
import androidx.core.content.ContextCompat
import dev.rwilco.model.CallMark
import dev.rwilco.model.Evidence
import dev.rwilco.model.UsageMark
import dev.rwilco.model.callReachedAt
import dev.rwilco.model.foregroundSpans
import dev.rwilco.model.usageReachedAt
import java.time.Duration
import java.time.Instant

/**
 * What the phone itself can say after the fact (A3, B4, B5; 0.219.0): an app's time on screen,
 * from the usage log, and calls, from the call log. Each answers null when the phone will not
 * say — no usage access, no call-log permission — which is the same as having nothing to say:
 * the routine goes on asking and ringing as it would have. The decisions are `PullEvidence.kt`'s.
 */
class PhoneRecords(private val context: Context) {

    /** When [evidence] was met since [from], or null: not met, not a kind read here, or not readable. */
    fun reachedAt(evidence: Evidence, from: Instant, now: Instant): Instant? = runCatching {
        when (evidence) {
            is Evidence.AppUse -> usage(evidence.packageName, from, now)
                ?.let { usageReachedAt(foregroundSpans(it, now), from, Duration.ofMinutes(evidence.minMinutes.toLong())) }
            is Evidence.Call -> calls(from)?.let { callReachedAt(it, evidence.numbers, from, evidence.minSeconds) }
            else -> null
        }
    }.getOrNull()

    /**
     * The package's comings and goings on screen. Read from a little before [from], so a
     * session already open at the last "hecho" is seen from its start and clipped there.
     */
    private fun usage(packageName: String, from: Instant, now: Instant): List<UsageMark>? {
        val stats = context.getSystemService(UsageStatsManager::class.java) ?: return null
        val events = stats.queryEvents(from.minus(USAGE_LEAD).toEpochMilli(), now.toEpochMilli()) ?: return null
        val marks = mutableListOf<UsageMark>()
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.packageName != packageName) continue
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> marks += UsageMark(Instant.ofEpochMilli(event.timeStamp), resumed = true)
                UsageEvents.Event.ACTIVITY_PAUSED -> marks += UsageMark(Instant.ofEpochMilli(event.timeStamp), resumed = false)
            }
        }
        return marks
    }

    /** Calls answered or made since [from], with their numbers; null without the permission. */
    private fun calls(from: Instant): List<CallMark>? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) return null
        val columns = arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.DURATION)
        val cursor = context.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            columns,
            "${CallLog.Calls.DATE} >= ? AND ${CallLog.Calls.DURATION} > 0",
            arrayOf(from.toEpochMilli().toString()),
            "${CallLog.Calls.DATE} ASC",
        ) ?: return null
        return cursor.use {
            val calls = mutableListOf<CallMark>()
            while (it.moveToNext()) {
                val number = it.getString(0) ?: continue
                calls += CallMark(number, Instant.ofEpochMilli(it.getLong(1)), it.getLong(2))
            }
            calls
        }
    }

    private companion object {
        val USAGE_LEAD: Duration = Duration.ofHours(6)
    }
}
