package dev.rwilco.evidence

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.rwilco.RwilcoApplication
import java.util.concurrent.TimeUnit

/**
 * The slow round of evidence read after the fact (A3, 0.219.0): once an hour, every routine with
 * an app or a call as evidence is read, so the routines list does not keep saying "No" about a
 * thing already done until the moment it would have asked. The moments that matter — a question
 * about to be put, a deadline about to ring — read it themselves (`ReminderFiring`).
 */
class EvidenceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as RwilcoApplication).firing.lookForEvidence()
        return Result.success()
    }

    companion object {
        private const val NAME = "evidence"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<EvidenceWorker>(1, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(NAME)
        }
    }
}
