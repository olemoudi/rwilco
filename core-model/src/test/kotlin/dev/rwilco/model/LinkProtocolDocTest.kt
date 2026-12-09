package dev.rwilco.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.net.URLEncoder

/**
 * `docs/link-protocol.md` is what other apps build their links from, so every example in it has
 * to be one this build reads whole: each JSON block, sent as JSON, and the link printed under it,
 * which must be the same reminder. A doc that drifts from the code fails here, not on somebody's
 * phone.
 */
class LinkProtocolDocTest {

    private val doc = File("../docs/link-protocol.md").readText()

    // The examples name the person's "Home" by its label alone.
    private val places = listOf(SavedPlace("Home", 40.43, -3.67, 80, id = "p-home"))

    private fun whole(uri: String): LinkedReminder {
        val reading = ReminderLinks.read(uri, places)
        assertTrue(reading is LinkReading.Read, "$uri: $reading")
        reading as LinkReading.Read
        assertFalse(reading.partial, "$uri was only partly read")
        return reading.reminder
    }

    @Test
    fun `every example payload reads whole, and its link is the same reminder`() {
        val examples = Regex("```json\\n(.*?)\\n```\\n\\n```\\n(rwilco://new\\?r=\\S+)\\n```", RegexOption.DOT_MATCHES_ALL).findAll(doc).toList()
        assertEquals(16, examples.size, "the examples section changed: update this count on purpose")
        for (example in examples) {
            val (json, link) = example.destructured
            val fromJson = whole("rwilco://new?r=" + URLEncoder.encode(json, "UTF-8"))
            assertTrue(fromJson.text.isNotBlank(), json)
            assertEquals(fromJson, whole(link), json)
        }
    }

    @Test
    fun `every link in the doc opens`() {
        val links = Regex("rwilco://new\\?r=[A-Za-z0-9_-]+").findAll(doc).map { it.value }.toSet()
        assertTrue(links.size >= 17)
        links.forEach { whole(it) }
    }
}
