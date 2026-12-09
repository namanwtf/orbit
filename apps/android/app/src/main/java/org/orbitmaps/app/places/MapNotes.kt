package org.orbitmaps.app.places

import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.orbitmaps.app.privacy.OnlinePurpose
import org.orbitmaps.app.settings.OnlineAccess
import java.io.IOException
import java.util.Locale

/** What kind of problem a map report is about. */
enum class ProblemType(val label: String, val hint: String) {
    MISSING_PLACE("Missing place", "A shop, building or spot that is not on the map"),
    WRONG_NAME("Wrong name", "The name or spelling is wrong"),
    WRONG_LOCATION("Wrong location", "It is in the wrong spot"),
    ROAD_PROBLEM("Road closed or missing", "A road that is closed, new or not on the map"),
    OTHER("Other", "Anything else about the map here"),
}

/** A report as the user wrote it: the point it is about, the kind of problem and a free text. */
data class NoteDraft(val type: ProblemType, val details: String, val lat: Double, val lon: Double, val placeName: String? = null)

/** Exactly one request: where it goes, and every byte of what it carries. */
data class NoteRequest(val url: String, val userAgent: String, val form: List<Pair<String, String>>) {
    /** The request for OkHttp: a form POST with the User-Agent, and nothing else added. */
    fun toOkHttp(): Request {
        val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
        return Request.Builder().url(url).header("User-Agent", userAgent).tag(OnlinePurpose::class.java, OnlinePurpose.MAP_REPORT).post(body).build()
    }
}

/**
 * Anonymous OpenStreetMap notes: the "Report a problem" feature. Plain Kotlin, unit-tested.
 *
 * A note is a public, anonymous comment on the map (openstreetmap.org/note): anyone can read it, and the
 * mappers who look after the area fix the data. One POST to `api.openstreetmap.org/api/0.6/notes` with
 * three form fields (lat, lon, text), no account, no login, no cookies, the neutral User-Agent
 * ([OnlineAccess.NEUTRAL_USER_AGENT]: not the version, not the device), and nothing else: [request] is the only place the request is built
 * (for reports and for the answers of "Help improve the map", places/MapQuestions), and [preview] shows the user those very fields
 * before it is sent.
 */
object MapNotes {
    const val ENDPOINT = "https://api.openstreetmap.org/api/0.6/notes"
    const val USER_AGENT = OnlineAccess.NEUTRAL_USER_AGENT
    const val MAX_DETAILS = 1000
    private const val MAX_QUEUE = 20

    fun cleanDetails(details: String): String = details.replace(Regex("\\s+"), " ").trim().take(MAX_DETAILS)

    /** The note's text: the type, the user's words, and the name of the place when the report is about one. */
    fun text(d: NoteDraft): String {
        val details = cleanDetails(d.details)
        val head = if (details.isEmpty()) d.type.label else "${d.type.label}: $details"
        val place = d.placeName?.trim()?.takeIf { it.isNotEmpty() }
        return if (place == null) head else "$head\nPlace on the map: ${place.take(120)}"
    }

    /** A report needs a point on the map and, for anything but a missing place, some words about it. */
    fun problem(d: NoteDraft): String? = when {
        !d.lat.isFinite() || !d.lon.isFinite() || d.lat !in -90.0..90.0 || d.lon !in -180.0..180.0 -> "There is no place on the map to report."
        d.type != ProblemType.MISSING_PLACE && cleanDetails(d.details).length < 3 -> "Say what is wrong, in a few words."
        d.type == ProblemType.MISSING_PLACE && cleanDetails(d.details).length < 3 -> "Say what is missing, in a few words."
        else -> null
    }

    fun coordinate(v: Double): String = String.format(Locale.ROOT, "%.6f", v)

    fun request(d: NoteDraft): NoteRequest = request(d.lat, d.lon, text(d))

    /** The same note request for a point and a text already written (an answer of places/MapQuestions). */
    fun request(lat: Double, lon: Double, text: String): NoteRequest = NoteRequest(
        ENDPOINT,
        USER_AGENT,
        listOf("lat" to coordinate(lat), "lon" to coordinate(lon), "text" to text),
    )

    /** What the sheet shows before Send: where it goes and the exact fields. */
    fun preview(d: NoteDraft): List<Pair<String, String>> = listOf(
        "Goes to" to "api.openstreetmap.org (OpenStreetMap)",
        "Latitude" to coordinate(d.lat),
        "Longitude" to coordinate(d.lon),
        "Text" to text(d),
    )

    const val PUBLIC_NOTICE = "This is a public, anonymous OpenStreetMap note. Anyone can read it on openstreetmap.org. " +
        "No account, name, device or app details are sent: only the place, this text and your phone's IP address, as with any web request."

    const val PRIVATE_MODE_NOTICE = "Private mode is on, so Orbit sends nothing. Reports go to OpenStreetMap, a public website. Turn Private mode off in Settings to report a problem."

    const val PRIVATE_MODE_WAITING = "Private mode is on, so the reports stay on this phone. Turn Private mode off in Settings to send them."

    /** The note's id in the server's answer (XML: <id>123</id>), or null. */
    fun noteId(body: String): Long? = Regex("<id>\\s*(\\d+)\\s*</id>").find(body)?.groupValues?.get(1)?.toLongOrNull()

    fun noteUrl(id: Long): String = "https://www.openstreetmap.org/note/$id"

    /** Reports waiting to be sent: kept on this phone only until the user taps Send. */
    data class Queued(val id: Long, val draft: NoteDraft, val queuedAtMs: Long)

    fun queueToJson(items: List<Queued>): String = JSONArray().apply {
        items.forEach { q ->
            put(
                JSONObject().put("id", q.id).put("type", q.draft.type.name).put("details", q.draft.details)
                    .put("lat", q.draft.lat).put("lon", q.draft.lon).put("place", q.draft.placeName ?: JSONObject.NULL).put("at", q.queuedAtMs),
            )
        }
    }.toString()

    fun queueFromJson(json: String?): List<Queued> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val a = JSONArray(json)
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val type = ProblemType.entries.firstOrNull { it.name == o.optString("type") } ?: return@mapNotNull null
                Queued(
                    o.getLong("id"),
                    NoteDraft(type, o.optString("details"), o.getDouble("lat"), o.getDouble("lon"), if (o.isNull("place")) null else o.optString("place")),
                    o.optLong("at"),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun withQueued(items: List<Queued>, add: Queued): List<Queued> = (items + add).takeLast(MAX_QUEUE)
}

/** The server's answer. */
data class NoteResponse(val code: Int, val body: String)

fun interface NoteTransport {
    /** Make the one request; throws [IOException] when the server cannot be reached. */
    fun post(request: NoteRequest): NoteResponse
}

sealed interface SendOutcome {
    /** Sent; [noteId] is the public note's number when the server told. */
    data class Sent(val noteId: Long?) : SendOutcome

    /** Not sent: no connection (or the server is busy). Kept on the phone; the user sends it later. */
    data object Saved : SendOutcome

    /** The server refused it or the report is not valid. */
    data class Rejected(val message: String) : SendOutcome
}

data class QueueResult(val sent: Int, val remaining: Int, val message: String?)

interface NoteStore {
    fun read(): String?
    fun write(json: String)
}

/**
 * Sends reports and keeps the ones that could not be sent. Nothing here runs by itself: [send] is the
 * user tapping Send, [sendQueued] the user tapping "Send now" on the reports waiting. There is no
 * background retry. In Private mode ([privateMode]) neither makes a request: a report is refused and
 * the waiting ones stay on the phone.
 */
class NoteSender(
    private val transport: NoteTransport,
    private val store: NoteStore,
    private val privateMode: () -> Boolean = { false },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun queued(): List<MapNotes.Queued> = MapNotes.queueFromJson(store.read())

    private fun save(items: List<MapNotes.Queued>) = store.write(MapNotes.queueToJson(items))

    fun send(draft: NoteDraft): SendOutcome {
        if (privateMode()) return SendOutcome.Rejected(MapNotes.PRIVATE_MODE_NOTICE)
        MapNotes.problem(draft)?.let { return SendOutcome.Rejected(it) }
        return when (val r = attempt(draft)) {
            is Attempt.Done -> SendOutcome.Sent(r.noteId)
            Attempt.Retryable -> {
                val now = clock()
                val items = queued()
                // The id is the time, made unique (two reports in the same millisecond).
                val id = maxOf(now, (items.maxOfOrNull { it.id } ?: 0L) + 1)
                save(MapNotes.withQueued(items, MapNotes.Queued(id, draft, now)))
                SendOutcome.Saved
            }
            is Attempt.Refused -> SendOutcome.Rejected(r.message)
        }
    }

    /** One try for every waiting report, oldest first; stops at the first one that cannot be reached. */
    fun sendQueued(): QueueResult {
        if (privateMode()) return QueueResult(0, queued().size, MapNotes.PRIVATE_MODE_WAITING)
        var items = queued()
        var sent = 0
        var message: String? = null
        for (q in items.toList()) {
            when (val r = attempt(q.draft)) {
                is Attempt.Done -> {
                    sent++
                    items = items.filter { it.id != q.id }
                    save(items)
                }
                Attempt.Retryable -> {
                    message = "No connection yet. The reports stay on this phone."
                    break
                }
                is Attempt.Refused -> {
                    // A report the server will never take is dropped rather than retried forever.
                    items = items.filter { it.id != q.id }
                    save(items)
                    message = r.message
                }
            }
        }
        return QueueResult(sent, items.size, message)
    }

    fun discard(id: Long) = save(queued().filter { it.id != id })

    /** Deletes every waiting report from the phone, unsent. */
    fun discardAll() = save(emptyList())

    private sealed interface Attempt {
        data class Done(val noteId: Long?) : Attempt
        data object Retryable : Attempt
        data class Refused(val message: String) : Attempt
    }

    private fun attempt(d: NoteDraft): Attempt = try {
        val r = transport.post(MapNotes.request(d))
        when {
            r.code in 200..299 -> Attempt.Done(MapNotes.noteId(r.body))
            r.code == 429 || r.code >= 500 -> Attempt.Retryable
            else -> Attempt.Refused("OpenStreetMap did not take the report (HTTP ${r.code}).")
        }
    } catch (_: IOException) {
        Attempt.Retryable
    }
}
