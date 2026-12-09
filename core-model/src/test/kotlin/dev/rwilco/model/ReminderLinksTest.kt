package dev.rwilco.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.URLEncoder
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Base64

class ReminderLinksTest {

    private fun plain(json: String) = "rwilco://new?r=" + URLEncoder.encode(json, "UTF-8")

    private fun read(uri: String, places: List<SavedPlace> = emptyList()): LinkReading.Read {
        val reading = ReminderLinks.read(uri, places)
        assertTrue(reading is LinkReading.Read, "expected a reading, got $reading")
        return reading as LinkReading.Read
    }

    private val casa = SavedPlace("Casa", 40.43, -3.67, 80, id = "p-casa")

    @Test
    fun `everything the editor can make survives a round trip`() {
        val routine = LinkedReminder(
            text = "Mover el coche",
            tags = listOf("coche"),
            rules = listOf(
                TriggerRule(Trigger.Location(40.5, -3.6, 150, Presence.OUTSIDE, "Garaje", onCrossing = true, dwellMinutes = 5), listOf(Condition.Moving()), resets = true),
                TriggerRule(Trigger.TimeOfDay(LocalTime.of(20, 0), setOf(DayOfWeek.SATURDAY))),
            ),
            match = RuleMatch.ANY,
            actions = setOf(Action.NOTIFICATION, Action.SOUND_UNTIL_ANSWERED),
            recurrence = Recurrence.Since(
                3, RecurrenceUnit.WEEKS, RecurrenceHour.At(LocalTime.of(10, 0)),
                evidence = listOf(Evidence.Bluetooth("e1", "AA:BB:CC:DD:EE:FF", "Coche", minMinutes = 10)),
                idealAmount = 2,
            ),
        )
        val set = LinkedReminder(
            text = "Comprar pan",
            rules = listOf(
                TriggerRule(Trigger.Location(40.43, -3.67, 50, Presence.INSIDE, "Panadería")),
                TriggerRule(Trigger.Interval(LocalTime.of(9, 0), LocalTime.of(14, 0), setOf(DayOfWeek.MONDAY))),
            ),
            match = RuleMatch.TOGETHER,
            recurrence = Recurrence.Calendar(Trigger.Repeat(LocalDate.of(2026, 12, 1), 1, RepeatUnit.MONTH, LocalTime.of(9, 0), monthly = MonthlyOn.Nth(-1, DayOfWeek.FRIDAY))),
            deadline = Deadline.Window(LocalTime.of(9, 0), LocalTime.of(14, 0)),
        )
        for (reminder in listOf(routine, set)) {
            assertEquals(LinkReading.Read(reminder), ReminderLinks.read(ReminderLinks.write(reminder)))
        }
    }

    @Test
    fun `what is written is base64url, compact, and says its version`() {
        val link = ReminderLinks.write(LinkedReminder(text = "Hola"))
        assertTrue(link.startsWith("rwilco://new?r="))
        val payload = link.substringAfter("r=")
        assertFalse(payload.any { it in "+/=" }, payload)
        assertEquals("""{"v":1,"text":"Hola"}""", String(Base64.getUrlDecoder().decode(payload)))
    }

    @Test
    fun `a countdown travels as a length, never as the moment it started`() {
        val started = TriggerRule(Trigger.Countdown(30, Instant.parse("2026-12-09T10:00:00Z")))
        val link = ReminderLinks.write(LinkedReminder(rules = listOf(started)))
        assertEquals(listOf(TriggerRule(Trigger.Countdown(30))), read(link).reminder.rules)
        // And one sent with a start is read without it: a link describes a shape, not a past.
        val sent = plain("""{"rules":[{"trigger":{"type":"countdown","minutes":30,"startedAt":"2026-12-09T10:00:00Z"}}]}""")
        assertEquals(listOf(TriggerRule(Trigger.Countdown(30))), read(sent).reminder.rules)
    }

    @Test
    fun `plain JSON works too, encoded either way a URL encoder does it`() {
        val json = """{"text":"Llamar a +34 600","rules":[{"trigger":{"type":"at_date_time","at":"2026-12-24T10:00"}}]}"""
        val expected = LinkedReminder(text = "Llamar a +34 600", rules = listOf(TriggerRule(Trigger.AtDateTime(LocalDateTime.of(2026, 12, 24, 10, 0)))))
        // java.net.URLEncoder: a space is '+', a '+' is %2B.
        assertEquals(expected, read(plain(json)).reminder)
        // encodeURIComponent: a space is %20.
        assertEquals(expected, read("rwilco://new?r=" + json.replace("%", "%25").replace(" ", "%20").replace("+", "%2B").replace("\"", "%22")).reminder)
    }

    @Test
    fun `every field may be left out, and actions left out are the phone's to decide`() {
        assertEquals(LinkReading.Read(LinkedReminder(text = "Algo")), ReminderLinks.read(plain("""{"text":"Algo"}""")))
        assertEquals(null, read(plain("""{"text":"Algo"}""")).reminder.actions)
        assertEquals(LinkReading.Read(LinkedReminder()), ReminderLinks.read("rwilco://new"))
        assertEquals(LinkReading.Read(LinkedReminder()), ReminderLinks.read("rwilco://new/?other=1"))
    }

    @Test
    fun `only rwilco new is a link`() {
        assertTrue(ReminderLinks.isLink("rwilco://new"))
        assertTrue(ReminderLinks.isLink("RWILCO://new?r=e30"))
        assertFalse(ReminderLinks.isLink("rwilco://newer?r=e30"))
        assertFalse(ReminderLinks.isLink("rwilco://nudge/abc"))
        assertFalse(ReminderLinks.isLink("https://new"))
        assertFalse(ReminderLinks.isLink(null))
        assertEquals(LinkReading.Unreadable, ReminderLinks.read("rwilco://nudge/abc"))
    }

    @Test
    fun `a link from a later version is refused whole`() {
        assertEquals(LinkReading.TooNew(2), ReminderLinks.read(plain("""{"v":2,"text":"Futuro"}""")))
    }

    @Test
    fun `what is not a reminder at all is unreadable`() {
        assertEquals(LinkReading.Unreadable, ReminderLinks.read("rwilco://new?r=not-base64-json!"))
        assertEquals(LinkReading.Unreadable, ReminderLinks.read(plain("[1,2]")))
        assertEquals(LinkReading.Unreadable, ReminderLinks.read(plain("{broken")))
        assertEquals(LinkReading.Unreadable, ReminderLinks.read("rwilco://new?r=%zz"))
        assertEquals(LinkReading.Unreadable, ReminderLinks.read("rwilco://new?r=" + "A".repeat(ReminderLinks.MAX_LENGTH)))
    }

    @Test
    fun `what this build cannot read is left out, and the reading says so`() {
        val json = """{"text":"Mixto","match":"ALL","rules":[
            {"trigger":{"type":"teleport","to":"Marte"}},
            {"trigger":{"type":"time_of_day","time":"09:00"},"conditions":[{"type":"moon_phase"},{"type":"on_days","days":["MONDAY"]}]}
        ],"actions":["NOTIFICATION","HOLOGRAM"]}"""
        val reading = read(plain(json))
        assertTrue(reading.partial)
        assertEquals(
            LinkedReminder(
                text = "Mixto",
                match = RuleMatch.ALL,
                rules = listOf(TriggerRule(Trigger.TimeOfDay(LocalTime.of(9, 0)), listOf(Condition.OnDays(setOf(DayOfWeek.MONDAY))))),
                actions = setOf(Action.NOTIFICATION),
            ),
            reading.reminder,
        )
    }

    @Test
    fun `an unknown kind of evidence is noticed too`() {
        val json = """{"text":"Regar","recurrence":{"type":"since","amount":4,"unit":"DAYS","evidence":[
            {"type":"app","id":"a","packageName":"com.example.plants","appName":"Plantas"},
            {"type":"soil_sensor","id":"b"}
        ]}}"""
        val reading = read(plain(json))
        assertTrue(reading.partial)
        assertEquals(listOf(Evidence.AppUse("a", "com.example.plants", "Plantas")), (reading.reminder.recurrence as Recurrence.Since).evidence)
    }

    @Test
    fun `a place named by its label alone is the saved place of that name`() {
        val json = """{"text":"Regar","rules":[{"trigger":{"type":"location","label":"casa","transition":"ENTER"}},
            {"trigger":{"type":"time_of_day","time":"09:00"},"conditions":[{"type":"at_place","label":"CASA","radiusM":200}]}]}"""
        val reading = read(plain(json), listOf(casa))
        assertFalse(reading.partial)
        assertEquals(
            listOf(
                TriggerRule(Trigger.Location(40.43, -3.67, 80, Presence.INSIDE, "Casa", placeId = "p-casa")),
                TriggerRule(Trigger.TimeOfDay(LocalTime.of(9, 0)), listOf(Condition.AtPlace(40.43, -3.67, 200, "Casa", placeId = "p-casa"))),
            ),
            reading.reminder.rules,
        )
    }

    @Test
    fun `a label with no saved place behind it costs that rule, and is said`() {
        val json = """{"text":"Pan","rules":[{"trigger":{"type":"location","label":"Panadería","transition":"ENTER"}},{"trigger":{"type":"time_of_day","time":"09:00"}}]}"""
        val reading = read(plain(json), listOf(casa))
        assertTrue(reading.partial)
        assertEquals(listOf(TriggerRule(Trigger.TimeOfDay(LocalTime.of(9, 0)))), reading.reminder.rules)
    }

    @Test
    fun `a place with its own coordinates is taken as it is, label and all`() {
        val json = """{"rules":[{"trigger":{"type":"location","lat":1.5,"lng":2.5,"radiusM":100,"label":"Casa","transition":"EXIT","onCrossing":true}}]}"""
        assertEquals(
            listOf(TriggerRule(Trigger.Location(1.5, 2.5, 100, Presence.OUTSIDE, "Casa", onCrossing = true))),
            read(plain(json), listOf(casa)).reminder.rules,
        )
    }
}
