package dev.rwilco.evidence

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import dev.rwilco.model.ActivityKind
import dev.rwilco.model.Evidence
import dev.rwilco.model.Reminder
import dev.rwilco.model.Status
import dev.rwilco.model.evidence
import dev.rwilco.notify.hasUsageAccess

/**
 * What of the evidence that costs battery to watch the active routines actually need (0.224.0,
 * the battery audit): the hourly read only where the phone will answer it, the activity kinds
 * asked for, and whether any routine names a Bluetooth device at all.
 */
data class EvidenceNeeds(val pulled: Boolean, val kinds: Set<ActivityKind>, val bluetooth: Boolean) {
    companion object {
        fun of(context: Context, reminders: List<Reminder>): EvidenceNeeds {
            val evidence = reminders.filter { it.status == Status.ACTIVE }.flatMap { it.evidence }
            val usage = evidence.any { it is Evidence.AppUse } && context.hasUsageAccess()
            val calls = evidence.any { it is Evidence.Call } &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED
            return EvidenceNeeds(
                pulled = usage || calls,
                kinds = ActivityWatch.wanted(reminders),
                bluetooth = evidence.any { it is Evidence.Bluetooth },
            )
        }

        /** The link receiver on or off, written only when it changes; the book of links goes with it. */
        fun listenToBluetooth(context: Context, on: Boolean) {
            val component = ComponentName(context, BluetoothLinkReceiver::class.java)
            val wanted = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            val manager = context.packageManager
            if (manager.getComponentEnabledSetting(component) == wanted) return
            manager.setComponentEnabledSetting(component, wanted, PackageManager.DONT_KILL_APP)
            if (!on) LinkStore.clear(context)
        }
    }
}
