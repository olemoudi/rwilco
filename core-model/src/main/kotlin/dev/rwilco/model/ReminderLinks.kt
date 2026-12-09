package dev.rwilco.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.net.URLDecoder
import java.util.Base64
import java.util.Locale

/*
 * `rwilco://new?r=…`: a reminder handed to the app as a link (0.225.0), so another app, a web page
 * or a QR code can offer one. The protocol is written down for other apps in
 * `docs/link-protocol.md`; this is the pure half of it.
 *
 * **The payload is the model's own JSON** (the owner's call, 2026-12-09): the same shapes and the
 * same frozen discriminators `ReminderCodec` stores, so every arrangement the editor can make is
 * one a link can carry, and nothing here has to grow when the model does.
 *
 * **A link never writes anything by itself** (the owner's call, the same day). It opens the editor
 * with the form filled in, and Guardar is the person's: any page, QR or app can hand one over, and
 * an alarm somebody never saw being set is the thing a reminders app must not do.
 */

/** The version of the payload this build writes and reads; a link from a later one is refused, never guessed at. */
const val LINK_VERSION = 1

/**
 * What a link carries: a reminder's shape and nothing that happened to one. Every field is
 * optional; [actions] left out means what the phone's own settings give a new reminder (or a new
 * routine, when [recurrence] is a `since`).
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class LinkedReminder(
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val v: Int = LINK_VERSION,
    val text: String = "",
    val tags: List<String> = emptyList(),
    val rules: List<TriggerRule> = emptyList(),
    val match: RuleMatch = RuleMatch.ANY,
    val actions: Set<Action>? = null,
    val recurrence: Recurrence = Recurrence.None,
    val deadline: Deadline? = null,
)

/** What reading a link came to. */
sealed interface LinkReading {
    /** [partial]: something in it this build could not read was left out, so the form is not all the link said. */
    data class Read(val reminder: LinkedReminder, val partial: Boolean = false) : LinkReading

    /** Written by a later build: refused whole, the way a vault from a newer version is. */
    data class TooNew(val version: Int) : LinkReading

    data object Unreadable : LinkReading
}

object ReminderLinks {
    const val SCHEME = "rwilco"
    const val HOST = "new"
    const val PARAM = "r"

    /** Longer than any reminder anybody writes, and short enough that a link cannot be a way of choking the app. */
    const val MAX_LENGTH = 32_000

    private val json = Json {
        classDiscriminator = "type"
        ignoreUnknownKeys = true
        // Compact: a link travels in a QR code and a chat, and every default left out is room.
        encodeDefaults = false
        explicitNulls = false
    }

    private val PREFIX = "$SCHEME://$HOST"

    /** Whether [uri] is one of these at all: `rwilco://new`, with or without a query. */
    fun isLink(uri: String?): Boolean {
        if (uri == null || !uri.regionMatches(0, PREFIX, 0, PREFIX.length, ignoreCase = true)) return false
        return uri.length == PREFIX.length || uri[PREFIX.length] in "/?#"
    }

    /**
     * [reminder] as a link. Base64url, not the JSON percent-encoded: it is shorter, and it
     * survives the apps that mangle a `{` or a `"` in a link they are passing on.
     *
     * A countdown goes without its start: "dentro de media hora" sent on means half an hour from
     * when it is saved at the other end, the same reason a preset never keeps one.
     */
    fun write(reminder: LinkedReminder): String {
        val shape = reminder.copy(v = LINK_VERSION, rules = clearCountdowns(reminder.rules))
        val body = json.encodeToString(LinkedReminder.serializer(), shape)
        return "$PREFIX?$PARAM=" + Base64.getUrlEncoder().withoutPadding().encodeToString(body.toByteArray(Charsets.UTF_8))
    }

    /**
     * The reminder [uri] hands over. A place given by its label alone (no `lat`) is the saved
     * place of that name in [places]; one with no such place is left out, like anything else
     * this build cannot read, and the reading says so ([LinkReading.Read.partial]).
     */
    fun read(uri: String, places: List<SavedPlace> = emptyList()): LinkReading {
        if (uri.length > MAX_LENGTH || !isLink(uri)) return LinkReading.Unreadable
        // No payload at all is a blank reminder: `rwilco://new` is "a new one, please".
        val raw = rawParamOf(uri) ?: return LinkReading.Read(LinkedReminder())
        // The charset by name: the overload taking a Charset is API 33, and the app runs from 29.
        val param = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrNull() ?: return LinkReading.Unreadable
        val body = payloadOf(param) ?: return LinkReading.Unreadable
        val tree = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return LinkReading.Unreadable
        val version = (tree["v"] as? JsonPrimitive)?.intOrNull ?: LINK_VERSION
        if (version > LINK_VERSION) return LinkReading.TooNew(version)
        val filled = tree.withPlaces(places) as JsonObject
        // All of it, or the pieces: a whole reading is what the link said, and a reading put
        // together element by element (the codec's own tolerance) is the most of it this build
        // can honour — said, so nobody saves it thinking it is the whole thing.
        val whole = runCatching { json.decodeFromJsonElement(LinkedReminder.serializer(), filled) }.getOrNull()
        if (whole != null) return LinkReading.Read(whole.settled(), partial = evidenceLost(filled, whole))
        return LinkReading.Read(pieces(filled).settled(), partial = true)
    }

    /**
     * The `r` parameter as it stands in the link, still percent-encoded; null when there is none.
     * Decoded the way a form is (`+` is a space), which is what both `URLEncoder` and
     * `encodeURIComponent` produce something readable for.
     */
    private fun rawParamOf(uri: String): String? {
        val query = uri.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return null
        return query.split('&').firstOrNull { it.substringBefore('=') == PARAM }?.substringAfter('=', "")
    }

    /** The JSON itself, or the base64url of it: a `{` says which. */
    private fun payloadOf(param: String): String? {
        val trimmed = param.trim()
        if (trimmed.startsWith("{")) return trimmed
        return runCatching { String(Base64.getUrlDecoder().decode(trimmed), Charsets.UTF_8) }.getOrNull()
    }

    private fun LinkedReminder.settled(): LinkedReminder = copy(rules = clearCountdowns(rules))

    /**
     * The one loss a whole reading does not notice: a routine's evidence is read element by
     * element wherever it is read ([TolerantEvidence]), so an unknown kind goes without a word.
     */
    private fun evidenceLost(tree: JsonObject, read: LinkedReminder): Boolean {
        val sent = ((tree["recurrence"] as? JsonObject)?.get("evidence") as? JsonArray)?.size ?: 0
        val kept = (read.recurrence as? Recurrence.Since)?.evidence?.size ?: 0
        return kept < sent
    }

    /** Field by field, through the codec's tolerant reads: what is unreadable is left out and the rest is kept. */
    private fun pieces(tree: JsonObject): LinkedReminder = LinkedReminder(
        text = tree.string("text").orEmpty(),
        tags = (tree["tags"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty(),
        rules = tree["rules"]?.let { ReminderCodec.decodeRules(it.toString()) }.orEmpty(),
        match = tree.string("match")?.let { name -> RuleMatch.entries.firstOrNull { it.name == name } } ?: RuleMatch.ANY,
        actions = tree["actions"]?.let { ReminderCodec.decodeActions(it.toString()) },
        recurrence = tree["recurrence"]?.let { ReminderCodec.decodeRecurrence(it.toString()) } ?: Recurrence.None,
        deadline = ReminderCodec.decodeDeadline(tree["deadline"]?.toString()),
    )

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** The JSON with every place named only by its label given that saved place's circle. */
    private fun JsonElement.withPlaces(places: List<SavedPlace>): JsonElement = when (this) {
        is JsonArray -> JsonArray(map { it.withPlaces(places) })
        is JsonObject -> {
            val inner = JsonObject(mapValues { (_, value) -> value.withPlaces(places) })
            val type = string("type")
            val label = string("label")
            val place = if ((type == "location" || type == "at_place") && "lat" !in this && label != null) places.named(label) else null
            if (place == null) inner
            else JsonObject(
                inner + buildMap {
                    put("lat", JsonPrimitive(place.lat))
                    put("lng", JsonPrimitive(place.lng))
                    // A radius the link names is the link's; the place's own is the default.
                    if ("radiusM" !in inner) put("radiusM", JsonPrimitive(place.radiusM))
                    if (place.id.isNotBlank()) put("placeId", JsonPrimitive(place.id))
                    put("label", JsonPrimitive(place.label))
                },
            )
        }
        else -> this
    }

    private fun List<SavedPlace>.named(label: String): SavedPlace? {
        val wanted = label.trim().lowercase(Locale.ROOT)
        return firstOrNull { it.label.trim().lowercase(Locale.ROOT) == wanted }
    }
}
