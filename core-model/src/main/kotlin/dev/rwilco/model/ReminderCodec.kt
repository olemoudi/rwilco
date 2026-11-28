package dev.rwilco.model

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray

/**
 * The on-disk JSON for the parts of a reminder that Room stores as text columns, and for the
 * settings blob. Reading is lenient by construction: a build that meets JSON from a newer build
 * keeps everything it understands and drops the rest, never the whole row.
 */
object ReminderCodec {

    val json: Json = Json {
        classDiscriminator = "type"
        ignoreUnknownKeys = true
        encodeDefaults = true
        // An enum name this build has no member for reads as the property's default rather
        // than throwing: the settings are decoded all at once, and a theme or a stacking mode
        // from a newer build must not cost the saved places and every preset with it.
        coerceInputValues = true
    }

    private val strings = ListSerializer(String.serializer())
    private val rules = ListSerializer(TriggerRule.serializer())
    private val conditions = ListSerializer(Condition.serializer())

    fun encodeTags(tags: List<String>): String = json.encodeToString(strings, tags)

    fun decodeTags(raw: String): List<String> =
        runCatching { json.decodeFromString(strings, raw) }.getOrDefault(emptyList())

    fun encodeRules(value: List<TriggerRule>): String = json.encodeToString(rules, value)

    /** One trigger on its own: the place a snooze waits for. */
    fun encodeTrigger(trigger: Trigger): String = json.encodeToString(Trigger.serializer(), trigger)

    /** Null for anything this build cannot read, which for a snooze means "not put off": it rings. */
    fun decodeTrigger(raw: String?): Trigger? =
        raw?.let { runCatching { json.decodeFromString(Trigger.serializer(), it) }.getOrNull() }

    /** The set's deadline, on its own. */
    fun encodeDeadline(deadline: Deadline): String = json.encodeToString(Deadline.serializer(), deadline)

    /** Null for anything this build cannot read, which for a deadline means "none": the set waits as it always did. */
    fun decodeDeadline(raw: String?): Deadline? =
        raw?.let { runCatching { json.decodeFromString(Deadline.serializer(), it) }.getOrNull() }

    /**
     * Element by element, so a rule of a kind this build does not know (or a corrupt one) is
     * skipped and the reminder survives with the rules it can still honour.
     *
     * Two shapes live in this column: a rule, and — from the builds before conditions existed —
     * a bare trigger. The `trigger` key is what tells them apart.
     */
    fun decodeRules(raw: String): List<TriggerRule> {
        val array = runCatching { json.parseToJsonElement(raw).jsonArray }.getOrElse { return emptyList() }
        return array.mapNotNull { element ->
            runCatching {
                val obj = element as? JsonObject
                if (obj != null && obj.containsKey("trigger")) decodeRule(obj)
                else TriggerRule(json.decodeFromJsonElement(Trigger.serializer(), element))
            }.getOrNull()
        }
    }

    /**
     * A condition this build does not understand is dropped rather than taking the rule with it.
     * That errs towards ringing too often, which is the right way round for a reminder: the
     * failure somebody notices is the one that never arrives.
     */
    private fun decodeRule(obj: JsonObject): TriggerRule {
        val trigger = json.decodeFromJsonElement(Trigger.serializer(), obj.getValue("trigger"))
        val kept = (obj["conditions"] as? JsonArray).orEmpty().mapNotNull { element ->
            runCatching { json.decodeFromJsonElement(Condition.serializer(), element) }.getOrNull()
        }
        // Written only when true (see TriggerRule.resets); anything unreadable is the rule that asks.
        val resets = runCatching { (obj["resets"] as? JsonPrimitive)?.booleanOrNull }.getOrNull() ?: false
        // The same for asking first (0.217.0): unreadable is counting by itself, which is what it did.
        val confirm = runCatching { (obj["confirm"] as? JsonPrimitive)?.booleanOrNull }.getOrNull() ?: false
        return TriggerRule(trigger, kept, resets = resets, confirm = confirm)
    }

    fun encodeActions(actions: Set<Action>): String = json.encodeToString(strings, actions.map { it.name })

    /** Unknown action names are dropped, in case a newer build added one. */
    fun decodeActions(raw: String): Set<Action> {
        val names = runCatching { json.decodeFromString(strings, raw) }.getOrDefault(emptyList())
        return names.mapNotNullTo(LinkedHashSet()) { name -> Action.entries.firstOrNull { it.name == name } }
    }

    fun encodeRecurrence(recurrence: Recurrence): String = json.encodeToString(Recurrence.serializer(), recurrence)

    /** A recurrence this build does not understand is no recurrence: it stops rather than guesses. */
    fun decodeRecurrence(raw: String): Recurrence =
        runCatching { json.decodeFromString(Recurrence.serializer(), raw) }.getOrDefault(Recurrence.None)

    fun encodeSettings(settings: AppSettings): String = json.encodeToString(AppSettings.serializer(), settings)

    /** A blob that does not parse yields the defaults rather than a crash on launch. */
    fun decodeSettings(raw: String): AppSettings = decodeSettingsOrNull(raw) ?: AppSettings()

    /** The same, saying so when it does not parse: the store keeps such a blob aside before it is written over. */
    fun decodeSettingsOrNull(raw: String): AppSettings? =
        runCatching { json.decodeFromString(AppSettings.serializer(), raw) }.getOrNull()

    /**
     * Whether writing back what [raw] read as ([read], from [decodeSettingsOrNull]) would lose
     * something for good: the whole blob, when it did not read, or an element one of the tolerant
     * lists dropped (`TolerantList`). What the store keeps aside before it writes over it.
     */
    fun settingsLostOnRead(raw: String, read: AppSettings?): Boolean {
        if (read == null) return true
        val written = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return true
        fun count(name: String) = (written[name] as? JsonArray)?.size ?: 0
        return count("presets") > read.presets.size || count("savedPlaces") > read.savedPlaces.size ||
            count("savedWindows") > read.savedWindows.size
    }

    /**
     * Whether [raw] holds anything only a person puts there: a place or a window kept, a preset,
     * words hidden, a tag dressed, a snooze of their own. What a blob reset to the factory never
     * has, whatever the app has written into it since by itself (the version last seen, a
     * milestone, a snooze counted) — and so what the vault refuses to copy over one that had it
     * (`settingsWentBare`, 0.172.0). Read off the JSON as written rather than decoded, so a blob
     * this build cannot decode still says what it carries; null when it is not JSON at all.
     */
    fun settingsHoldTheirOwn(raw: String): Boolean? {
        val written = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
        return OWN_SETTINGS.any { ((written[it] as? JsonArray)?.size ?: 0) > 0 }
    }

    /** The lists in the settings only a person fills; see [settingsHoldTheirOwn]. */
    private val OWN_SETTINGS = listOf("savedPlaces", "savedWindows", "presets", "hiddenTexts", "tagPrefs", "customSnoozes")

    fun encodePlaceWatch(state: PlaceWatchState): String = json.encodeToString(PlaceWatchState.serializer(), state)

    /** Losing the watch's memory costs one baseline check, never a crash. */
    fun decodePlaceWatch(raw: String): PlaceWatchState =
        runCatching { json.decodeFromString(PlaceWatchState.serializer(), raw) }.getOrDefault(PlaceWatchState())

    fun encodeDiagLog(log: DiagLog): String = json.encodeToString(DiagLog.serializer(), log)

    /** The app's own account of itself is the one thing here nobody would miss; losing it costs nothing. */
    fun decodeDiagLog(raw: String): DiagLog =
        runCatching { json.decodeFromString(DiagLog.serializer(), raw) }.getOrDefault(DiagLog())

    fun encodeWatchLog(log: WatchLog): String = json.encodeToString(WatchLog.serializer(), log)

    /** A log that will not parse is a log worth losing; nothing depends on it but the reading. */
    fun decodeWatchLog(raw: String): WatchLog =
        runCatching { json.decodeFromString(WatchLog.serializer(), raw) }.getOrDefault(WatchLog())
}
