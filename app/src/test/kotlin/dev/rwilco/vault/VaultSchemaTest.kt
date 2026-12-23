package dev.rwilco.vault

import dev.rwilco.data.FiringEventEntity
import dev.rwilco.data.ReminderEntity
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.elementNames
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Guards the mistake that would make an old backup unreadable: changing what a row is without
 * saying so. The column list is frozen here per data version; touching [ReminderEntity] fails
 * this test until somebody decides, out loud, whether the change is additive (extend the list)
 * or not (bump [VAULT_SCHEMA], add a step, add a fixture). The fixtures are the other half: a
 * vault written by every data version there has been, restored through the chain as it is now.
 */
@OptIn(ExperimentalSerializationApi::class)
class VaultSchemaTest {

    @Test
    fun `the columns of a row are the ones data version 1 froze`() {
        assertEquals(FROZEN_COLUMNS, ReminderEntity.serializer().descriptor.elementNames.toList())
    }

    /** The history has travelled since 0.168.0, additively: a vault from before it has none. */
    @Test
    fun `the columns of a history line are the ones they were when it started to travel`() {
        assertEquals(FROZEN_EVENT_COLUMNS, FiringEventEntity.serializer().descriptor.elementNames.toList())
    }

    @Test
    fun `there is a migration step for every data version but the current one`() {
        assertEquals(VAULT_SCHEMA - 1, VAULT_MIGRATIONS.size)
    }

    @Test
    fun `a vault from every data version there has been restores`() {
        for (version in 1..VAULT_SCHEMA) {
            val vault = resource("/vault/v$version.vault")
            val expected = resource("/vault/v$version.snapshot.json")
            val header = VaultCrypto.header(vault)
            val key = VaultCrypto.deriveKey(TEST_PASSPHRASE, header.salt, header.iterations)
            val restored = decodeSnapshot(VaultCrypto.open(vault, key))
            assertEquals(decodeSnapshot(expected), restored, "v$version.vault does not open to v$version.snapshot.json")
            assertEquals(VAULT_SCHEMA, restored.schema)
            assertTrue(restored.reminders.isNotEmpty(), "a fixture with no reminders guards nothing")
        }
    }

    private fun resource(path: String): ByteArray {
        val stream = VaultSchemaTest::class.java.getResourceAsStream(path)
        assertNotNull(stream, "missing fixture $path — every data version needs one (see the class comment)")
        return stream!!.use { it.readBytes() }
    }

    companion object {
        const val TEST_PASSPHRASE = "rwilco-test-passphrase"

        /**
         * Data version 1: the columns of Room schema 5, in declaration order — plus the ones
         * added since by a Room migration that only ADDS, with a default that reads as what
         * every older row already meant. An additive column needs no vault version of its own:
         * a v1 snapshot restores into it as the default, which is exactly what the row was.
         */
        val FROZEN_COLUMNS = listOf(
            "id", "text", "tags", "triggers", "actions", "status", "createdAt", "updatedAt", "doneAt",
            "snoozedUntil", "lastFiredAt", "armedFor", "ruleMatch", "armedRule", "firedRules", "recurrence", "lastDealtAt",
            // Room v6: the safety net, off for everything written before it existed.
            "safetyNet", "nudgedAt",
            // Room v7: a moment dealt with before it rang; nothing older has one.
            "dealtThrough",
            // Room v8: which rule the last ring was for; older rows do not know.
            "lastFiredRule",
            // Room v10: the place a snooze waits at; older rows wait at none.
            "snoozedToPlace",
            // Room v11: the set's deadline and when the round under way runs out; older rows have neither.
            "deadline", "expiresAt",
            // Room v12: when a routine was last asked whether it had been done; older rows never were.
            "askedAt",
            "resumedAt",
            // Room v14: when the pause now standing began; older rows are not paused by it.
            "pausedAt",
            // Room v15: which kind of contact a routine is; older rows belong to nobody.
            "contactKind",
            // Room v16: how close a contact is, and what on it was set by hand; older rows follow Settings.
            "contactCloseness", "contactCadenceByHand", "contactDays", "contactWindow",
            // Room v17: a ring put off until its own rules ring it again; older rows were never put off so.
            "snoozedToRules",
            // Room v18: the moment a routine's owner said they would do it; older rows promised nothing.
            "plannedAt",
            // Room v19: the day a pause lifts itself; older pauses stand until somebody lifts them.
            "pausedUntil",
        )

        /** `firing_event` as Room v9 made it, carried in the vault since 0.168.0. */
        val FROZEN_EVENT_COLUMNS = listOf("id", "reminderId", "at", "kind", "ruleIndex", "detail")
    }
}
