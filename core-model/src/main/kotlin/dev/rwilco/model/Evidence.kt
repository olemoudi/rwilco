package dev.rwilco.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * "Se marca sola cuando…": what can vouch that a routine was done (0.217.0).
 *
 * A routine's rules used to do two jobs on one card: ask ("¿lo has hecho?") and, for a place
 * marked «cuenta como hecho», count it done by itself ([TriggerRule.resets]). The second is not a
 * moment to tell somebody something — it is evidence that the deed happened — and most deeds have
 * no place at all: charging a keyboard, watering plants, calling somebody. So evidence is its own
 * list, on the routine's span ([Recurrence.Since.evidence]), and the editor gives it its own card.
 *
 * **A place that counts as done stays a rule.** Everything that watches a place — the fences, the
 * watch, the circles and their memory — reads [TriggerRule]s, and a place under a routine is
 * already exactly the evidence it should be; moving it would rewrite the watch for nothing. The
 * card shows those rules beside the evidence here, and [Voucher] is the one name for both.
 *
 * **Each one counts by itself or asks first** ([confirm], the owner's A2). Counting by itself is
 * what a place always did: the "hecho" is written and a mute card offers to take it back. Asking
 * is for a signal that is likely but not certain: a card says what was seen and a "sí" counts it,
 * dated to the moment it was seen.
 *
 * Unknown kinds are skipped on read ([TolerantEvidence]), never fatal — the same promise every
 * other list on the row makes — and every field a kind does not need is never written.
 */
@Serializable
sealed interface Evidence {
    /** Stable across edits: what a history line names it by, so a round survives a reorder. */
    val id: String

    /** True: a card asks «¿lo cuento?» before anything is written. False: counts by itself. */
    val confirm: Boolean

    /** The history's word for this kind (see [detail]); frozen, like the serial names. */
    val kindKey: String

    /** The person's own words for what this watches: a routine's text, a device's name. */
    val label: String

    /**
     * "Hacer «lavar el coche» cuenta también": another routine's "hecho" is this one's.
     * [text] is that routine's words as they were when this was written, for the rows and the
     * history once the other routine is renamed or gone; the id is what is matched.
     *
     * **One hop.** A routine counted done by another does not pass it on to a third: a chain
     * written by accident would mark half the list done from one tap, and nobody reading the
     * form of the first could see it coming.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("routine")
    data class OtherRoutine(
        override val id: String,
        val routineId: String,
        val text: String,
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        override val confirm: Boolean = false,
    ) : Evidence {
        override val kindKey: String get() = KIND_ROUTINE
        override val label: String get() = text
    }

    /**
     * "Conectado al coche al menos 10 min": a Bluetooth device the phone is paired with (B2,
     * 0.218.0). [minMinutes] 0 is the moment it connects; above that, a connection that lasted
     * that long, judged when it ends (`BluetoothLinks.kt`). [address] is what is matched; [name]
     * is the device's name when it was picked, for the rows and the history.
     *
     * Also how "Android Auto" is read (B7): Android does not tell an app in the background that the
     * phone entered car mode, but it does tell it the car's Bluetooth connected, and a car that
     * projects Android Auto is paired over Bluetooth too.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("bluetooth")
    data class Bluetooth(
        override val id: String,
        val address: String,
        val name: String,
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        val minMinutes: Int = 0,
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        override val confirm: Boolean = false,
    ) : Evidence {
        override val kindKey: String get() = KIND_BLUETOOTH
        override val label: String get() = name
    }

    /**
     * "Diez minutos en Duolingo", "abrir la app del banco" (B4, 0.219.0): an app's time on screen
     * since the last "hecho", added up, reaching [minMinutes] — 0 is opening it at all. Read after
     * the fact ([PullEvidence]), so it asks first by default: an app opened is likelier than a
     * device connected to be something other than the deed.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("app")
    data class AppUse(
        override val id: String,
        val packageName: String,
        val appName: String,
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        val minMinutes: Int = 0,
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        override val confirm: Boolean = false,
    ) : Evidence {
        override val kindKey: String get() = KIND_APP
        override val label: String get() = appName
    }

    /**
     * "Una llamada con Ana de al menos un minuto" (B5, 0.219.0): the phone's call log, in or out,
     * with one of [numbers], lasting [minSeconds]. A contact's "hablado" is the obvious one; any
     * routine can have it ("llamar al seguro"). WhatsApp and the like do not write to that log.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("call")
    data class Call(
        override val id: String,
        val numbers: List<String>,
        val name: String,
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        val minSeconds: Int = DEFAULT_CALL_SECONDS,
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        override val confirm: Boolean = false,
    ) : Evidence {
        override val kindKey: String get() = KIND_CALL
        override val label: String get() = name
    }

    /**
     * "Caminar al menos 20 min" (B8, 0.220.0): the phone's own reading of how it is moving, a
     * stretch of [movement] lasting [minMinutes], judged when it ends — the same book of sessions
     * a Bluetooth link keeps (`BluetoothLinks.kt`), so a minute standing at a crossing is not the
     * end of a walk.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("activity")
    data class Activity(
        override val id: String,
        val movement: ActivityKind,
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        val minMinutes: Int = DEFAULT_ACTIVITY_MINUTES,
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        override val confirm: Boolean = false,
    ) : Evidence {
        override val kindKey: String get() = KIND_ACTIVITY
        override val label: String get() = movement.name
    }

    companion object {
        const val KIND_ACTIVITY = "activity"
        const val DEFAULT_ACTIVITY_MINUTES = 20
        const val KIND_ROUTINE = "routine"
        const val KIND_BLUETOOTH = "bluetooth"
        const val KIND_APP = "app"
        const val KIND_CALL = "call"

        /** A call that counts: long enough to have said something. */
        const val DEFAULT_CALL_SECONDS = 60
    }
}

/** The evidence list, read element by element: a kind a build has no word for is dropped, not the routine. */
object TolerantEvidence : TolerantList<Evidence>(Evidence.serializer())

/** Toggled: the other reading of [Evidence.confirm]. */
fun Evidence.withConfirm(confirm: Boolean): Evidence = when (this) {
    is Evidence.OtherRoutine -> copy(confirm = confirm)
    is Evidence.Bluetooth -> copy(confirm = confirm)
    is Evidence.AppUse -> copy(confirm = confirm)
    is Evidence.Call -> copy(confirm = confirm)
    is Evidence.Activity -> copy(confirm = confirm)
}

/** How the phone can tell it is being moved: the three a deed is likely to be. */
@Serializable
enum class ActivityKind { WALKING, RUNNING, CYCLING }

/** The evidence a routine carries; empty for anything that is not one. */
val Reminder.evidence: List<Evidence> get() = if (isRoutine) (recurrence as? Recurrence.Since)?.evidence.orEmpty() else emptyList()

/** The routines whose evidence names [routineId]: who a "hecho" on it is passed on to. */
fun List<Reminder>.vouchedBy(routineId: String): List<Pair<Reminder, Evidence.OtherRoutine>> =
    mapNotNull { reminder ->
        if (reminder.id == routineId || reminder.status != Status.ACTIVE) return@mapNotNull null
        reminder.evidence.filterIsInstance<Evidence.OtherRoutine>().firstOrNull { it.routineId == routineId }?.let { reminder to it }
    }

/**
 * The history's word for a piece of evidence: `ev:<id>:<kind>:<label>`. The id is what a round
 * is matched by; the kind and the label are what the line says once the evidence is gone.
 */
fun Evidence.detail(): String = "$EVIDENCE_PREFIX$id:$kindKey:$label"

/** A history detail read back: which evidence, of what kind, in whose words. */
data class EvidenceWord(val id: String, val kind: String, val label: String)

/** The detail's parts, or null for a detail that is not evidence (a doorway, a moment). */
fun evidenceWordOf(detail: String?): EvidenceWord? {
    if (detail == null || !detail.startsWith(EVIDENCE_PREFIX)) return null
    val parts = detail.removePrefix(EVIDENCE_PREFIX).split(':', limit = 3)
    if (parts.size < 3 || parts[0].isEmpty()) return null
    return EvidenceWord(parts[0], parts[1], parts[2])
}

private const val EVIDENCE_PREFIX = "ev:"
