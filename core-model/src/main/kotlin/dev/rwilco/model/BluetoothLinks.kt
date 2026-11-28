package dev.rwilco.model

import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.Instant

/*
 * A Bluetooth device as evidence (B2, 0.218.0): "conectado al coche al menos 10 min".
 *
 * Android tells an app about a device connecting or disconnecting even when nothing of the app is
 * running (`ACTION_ACL_CONNECTED`/`DISCONNECTED` are among the few implicit broadcasts a manifest
 * receiver still gets), and nothing else: there is no "how long has it been connected". So the
 * app keeps its own book of open links ([LinkBook]), device-only, and reads a session's length
 * when it ends.
 *
 * **A blip is not the end of a trip.** A car's Bluetooth drops for a few seconds in a tunnel or
 * when the engine restarts at a petrol station; read literally, the drive is two short sessions
 * and neither is long enough. A link that comes back within [LINK_BLIP] carries on the session it
 * broke off from.
 *
 * **A session older than [LINK_STALE] is not believed.** A disconnect the phone never heard (it was
 * off, the app was force-stopped) would otherwise make the next disconnect, days later, look like
 * a connection that lasted days.
 */

/** A link back within this long is the same session. */
val LINK_BLIP: Duration = Duration.ofMinutes(2)

/** A session that claims to be longer than this is a disconnect that was missed. */
val LINK_STALE: Duration = Duration.ofHours(24)

/** The open links and the ones that just closed, by device address, as epoch milliseconds. */
@Serializable
data class LinkBook(
    val open: Map<String, Long> = emptyMap(),
    /** A link that closed: when its session started and when it ended, for a blip to resume. */
    val closed: Map<String, ClosedLink> = emptyMap(),
)

@Serializable
data class ClosedLink(val since: Long, val at: Long)

/** [address] connected at [now]: a new session, or the one a blip broke off. */
fun LinkBook.connected(address: String, now: Instant): LinkBook {
    val key = address.uppercase()
    if (key in open) return this
    val resumed = closed[key]?.takeIf { Duration.ofMillis(now.toEpochMilli() - it.at) <= LINK_BLIP }?.since
    return copy(open = open + (key to (resumed ?: now.toEpochMilli())), closed = closed - key)
}

/** [address] disconnected at [now]: the book without it, and when its session started (null when unknown or stale). */
fun LinkBook.disconnected(address: String, now: Instant): Pair<LinkBook, Instant?> {
    val key = address.uppercase()
    val since = open[key] ?: return copy(closed = closed.prune(now)) to null
    val book = copy(open = open - key, closed = closed.prune(now) + (key to ClosedLink(since, now.toEpochMilli())))
    val start = Instant.ofEpochMilli(since).takeIf { Duration.between(it, now) <= LINK_STALE }
    return book to start
}

private fun Map<String, ClosedLink>.prune(now: Instant): Map<String, ClosedLink> =
    filterValues { Duration.ofMillis(now.toEpochMilli() - it.at) <= LINK_BLIP }

/** What a Bluetooth link said: which routine, which of its evidence, and when it was seen. */
data class Vouch(val reminderId: String, val evidenceId: String, val at: Instant)

/**
 * Which routines a link to [address] vouches for. Connecting vouches for evidence that asks for
 * no length ([Evidence.Bluetooth.minMinutes] 0); disconnecting, for evidence whose length the
 * session that started at [since] reached — dated to the disconnect, the moment the drive was
 * over. Only active routines; the firing's own gates (the quiet, done since) decide the rest.
 */
fun List<Reminder>.bluetoothVouches(address: String, connected: Boolean, since: Instant?, now: Instant): List<Vouch> =
    filter { it.status == Status.ACTIVE }.flatMap { reminder ->
        reminder.evidence.filterIsInstance<Evidence.Bluetooth>()
            .filter { it.address.equals(address, ignoreCase = true) }
            .mapNotNull { evidence ->
                val met = when {
                    evidence.minMinutes <= 0 -> connected
                    connected -> false
                    else -> since != null && Duration.between(since, now) >= Duration.ofMinutes(evidence.minMinutes.toLong())
                }
                Vouch(reminder.id, evidence.id, now).takeIf { met }
            }
    }

/** The book's key for a stretch of [movement]: the same book shape, a different file (`ActivityReceiver`). */
fun ActivityKind.bookKey(): String = "ACTIVITY:$name"

/**
 * Which routines a stretch of [movement] that began at [since] and ended at [now] vouches for:
 * the active ones whose evidence asks for that movement for no longer than the stretch lasted.
 */
fun List<Reminder>.activityVouches(movement: ActivityKind, since: Instant?, now: Instant): List<Vouch> {
    if (since == null) return emptyList()
    val lasted = Duration.between(since, now)
    return filter { it.status == Status.ACTIVE }.flatMap { reminder ->
        reminder.evidence.filterIsInstance<Evidence.Activity>()
            .filter { it.movement == movement && lasted >= Duration.ofMinutes(it.minMinutes.toLong()) }
            .map { Vouch(reminder.id, it.id, now) }
    }
}
