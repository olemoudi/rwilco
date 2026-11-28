package dev.rwilco.evidence

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import dev.rwilco.RwilcoApplication
import dev.rwilco.diag.Diag
import dev.rwilco.model.LinkBook
import dev.rwilco.model.ReminderCodec
import dev.rwilco.model.bluetoothVouches
import dev.rwilco.model.connected
import dev.rwilco.model.disconnected
import dev.rwilco.model.evidence
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A paired device connecting or disconnecting (B2, 0.218.0): the book of open links is written,
 * and the routines whose evidence names that device are vouched for — on connecting, the ones
 * that ask for no length; on disconnecting, the ones whose length the session reached
 * (`BluetoothLinks.kt`). The book is written for every device only while some routine names one,
 * so a phone with no such routine keeps nothing about its headphones.
 */
class BluetoothLinkReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val connected = when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> true
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> false
            else -> return
        }
        // Through IntentCompat: the typed getParcelableExtra is API 33, and this runs from 29.
        val device = androidx.core.content.IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        val address = device.address ?: return
        val app = context.applicationContext as RwilcoApplication
        val pending = goAsync()
        app.appScope.launch {
            try {
                val work = app.appScope.async { handle(context, app, address, connected) }
                work.invokeOnCompletion { failure -> if (failure != null) Log.e(TAG, "link $connected failed", failure) }
                withTimeoutOrNull(BUDGET_MS) { work.await() }
            } catch (t: Throwable) {
                // Said by invokeOnCompletion above.
            } finally {
                runCatching { pending.finish() }
            }
        }
    }

    private suspend fun handle(context: Context, app: RwilcoApplication, address: String, connected: Boolean) {
        val all = app.repository.openNow()
        val watched = all.any { reminder -> reminder.evidence.any { it is dev.rwilco.model.Evidence.Bluetooth } }
        if (!watched) {
            LinkStore.clear(context)
            return
        }
        val now = app.clock.instant()
        val since = LinkStore.update(context) { book ->
            if (connected) book.connected(address, now) to null else book.disconnected(address, now)
        }
        val vouches = all.bluetoothVouches(address, connected, since, now)
        if (vouches.isEmpty()) return
        Diag.note(TAG_DIAG, "link ${if (connected) "up" else "down"}: ${vouches.size} to vouch")
        for (vouch in vouches) app.firing.vouchBy(vouch.reminderId, vouch.evidenceId, vouch.at)
    }

    private companion object {
        const val TAG = "RwilcoEvidence"
        const val TAG_DIAG = "evidence"
        const val BUDGET_MS = 9_000L
    }
}

/** The book of open links, on this phone only: never in the vault, and nothing in it is a person's words. */
internal object LinkStore : SessionBook("bluetooth_links")

/** The stretches of walking, running and cycling still open (0.220.0), in a file of their own. */
internal object ActivityStore : SessionBook("activity_sessions")

/** A [LinkBook] kept in one SharedPreferences file, rewritten under a lock. */
internal open class SessionBook(private val file: String) {
    private val lock = Mutex()

    /** Rewrites the book under a lock and hands back what [change] said beside it. */
    suspend fun <T> update(context: Context, change: (LinkBook) -> Pair<LinkBook, T>): T = lock.withLock {
        val prefs = context.getSharedPreferences(file, Context.MODE_PRIVATE)
        val book = prefs.getString(KEY, null)
            ?.let { runCatching { ReminderCodec.json.decodeFromString(LinkBook.serializer(), it) }.getOrNull() }
            ?: LinkBook()
        val (next, said) = change(book)
        prefs.edit().putString(KEY, ReminderCodec.json.encodeToString(LinkBook.serializer(), next)).apply()
        said
    }

    fun clear(context: Context) {
        context.getSharedPreferences(file, Context.MODE_PRIVATE).edit().clear().apply()
    }

    private companion object {
        const val KEY = "book"
    }
}
