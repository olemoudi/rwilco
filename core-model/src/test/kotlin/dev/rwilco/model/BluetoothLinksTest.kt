package dev.rwilco.model

import dev.rwilco.model.Fixtures.now
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Duration

/** "Conectado al coche al menos 10 min": the book of open links and what a link vouches for (B2). */
class BluetoothLinksTest {

    private val car = "AA:BB:CC:DD:EE:FF"
    private fun min(n: Long) = Duration.ofMinutes(n)

    private fun routine(id: String, vararg evidence: Evidence, status: Status = Status.ACTIVE) = Reminder(
        id = id,
        text = id,
        recurrence = Recurrence.Since(3, RecurrenceUnit.WEEKS, evidence = evidence.toList()),
        createdAt = now.minus(Duration.ofDays(30)),
        updatedAt = now.minus(Duration.ofDays(30)),
        status = status,
    )

    @Test
    fun `a session is read from its connect to its disconnect, whatever case the address comes in`() {
        val book = LinkBook().connected(car.lowercase(), now)
        val (after, since) = book.disconnected(car, now + min(25))
        assertEquals(now, since)
        assertEquals(emptyMap<String, Long>(), after.open)
    }

    @Test
    fun `connecting twice keeps the first moment`() {
        val book = LinkBook().connected(car, now).connected(car, now + min(5))
        assertEquals(now, book.disconnected(car, now + min(20)).second)
    }

    @Test
    fun `a blip carries the session on, and a longer gap starts a new one`() {
        val (dropped, _) = LinkBook().connected(car, now).disconnected(car, now + min(8))
        val resumed = dropped.connected(car, now + min(9))
        assertEquals(now, resumed.disconnected(car, now + min(20)).second)
        val fresh = dropped.connected(car, now + min(15))
        assertEquals(now + min(15), fresh.disconnected(car, now + min(20)).second)
    }

    @Test
    fun `a disconnect with nothing open, or a session older than a day, says nothing about its length`() {
        assertNull(LinkBook().disconnected(car, now).second)
        assertNull(LinkBook().connected(car, now).disconnected(car, now + Duration.ofHours(25)).second)
    }

    @Test
    fun `closed links are forgotten once they can no longer be resumed`() {
        val (dropped, _) = LinkBook().connected(car, now).disconnected(car, now)
        val (later, _) = dropped.disconnected("11:22:33:44:55:66", now + min(10))
        assertEquals(emptyMap<String, ClosedLink>(), later.closed)
    }

    @Test
    fun `what a link vouches for`() {
        val onConnect = Evidence.Bluetooth("e0", car, "Coche")
        val tenMinutes = Evidence.Bluetooth("e10", car.lowercase(), "Coche", minMinutes = 10)
        val other = Evidence.Bluetooth("x", "11:22:33:44:55:66", "Cascos")
        val routines = listOf(
            routine("a", onConnect, other),
            routine("b", tenMinutes),
            routine("paused", onConnect, status = Status.PAUSED),
        )
        assertEquals(listOf(Vouch("a", "e0", now)), routines.bluetoothVouches(car, connected = true, since = null, now = now))
        // On the way out: long enough, too short, unknown.
        assertEquals(listOf(Vouch("b", "e10", now)), routines.bluetoothVouches(car, connected = false, since = now - min(12), now = now))
        assertEquals(emptyList<Vouch>(), routines.bluetoothVouches(car, connected = false, since = now - min(9), now = now))
        assertEquals(emptyList<Vouch>(), routines.bluetoothVouches(car, connected = false, since = null, now = now))
    }

    @Test
    fun `a device survives the column and its length is not written when it is zero`() {
        val since = Recurrence.Since(3, RecurrenceUnit.WEEKS, evidence = listOf(Evidence.Bluetooth("e0", car, "Coche")))
        val written = ReminderCodec.encodeRecurrence(since)
        assertEquals(since, ReminderCodec.decodeRecurrence(written))
        assertEquals(false, "minMinutes" in written)
        assertEquals(Evidence.KIND_BLUETOOTH, evidenceWordOf(Evidence.Bluetooth("e0", car, "Coche").detail())?.kind)
        assertEquals(true, Evidence.Bluetooth("e0", car, "Coche").withConfirm(true).confirm)
    }

    @Test
    fun `a stretch of walking long enough vouches for the routines that ask for walking`() {
        val walk = Evidence.Activity("w", ActivityKind.WALKING, minMinutes = 20)
        val run = Evidence.Activity("r", ActivityKind.RUNNING)
        val routines = listOf(routine("a", walk), routine("b", run), routine("paused", walk, status = Status.PAUSED))
        assertEquals(listOf(Vouch("a", "w", now)), routines.activityVouches(ActivityKind.WALKING, now - min(25), now))
        assertEquals(emptyList<Vouch>(), routines.activityVouches(ActivityKind.WALKING, now - min(15), now))
        assertEquals(emptyList<Vouch>(), routines.activityVouches(ActivityKind.WALKING, null, now))
        // A pause at a crossing is a blip: the walk carries on.
        val key = ActivityKind.WALKING.bookKey()
        val (stopped, _) = LinkBook().connected(key, now - min(25)).disconnected(key, now - min(10))
        assertEquals(now - min(25), stopped.connected(key, now - min(9)).disconnected(key, now).second)
        val written = ReminderCodec.encodeRecurrence(Recurrence.Since(1, RecurrenceUnit.DAYS, evidence = listOf(walk)))
        assertEquals(listOf<Evidence>(walk), (ReminderCodec.decodeRecurrence(written) as Recurrence.Since).evidence)
        assertEquals(true, walk.withConfirm(true).confirm)
    }
}
