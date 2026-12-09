package org.orbitmaps.app.places

import org.json.JSONArray
import org.json.JSONObject
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.search.IndexedPlace
import org.orbitmaps.app.search.PlaceExtra
import org.orbitmaps.app.search.PlaceIndex
import java.io.IOException
import java.util.Locale

/**
 * A small question about a place whose map data lacks a useful detail. Only details a region's search
 * index carries (index v3: opening hours, wheelchair, cuisine, address line; see search/PlaceExtra) can be
 * seen to be missing, so only those are asked; [kinds] are the index kinds the question makes sense for.
 */
enum class QuestionType(val key: String, val title: String, val prep: String, val cardLine: String, val ask: String, val missing: String, val kinds: Set<String>) {
    OPENING_HOURS(
        "hours", "Opening hours", "of", "Know the opening hours?", "When is it open?",
        "The map has no opening hours for this place.", setOf("food", "shop", "fuel"),
    ),
    WHEELCHAIR(
        "wheelchair", "Wheelchair access", "at", "Is it wheelchair accessible?", "Can someone in a wheelchair get in?",
        "The map does not say whether this place is wheelchair accessible.", setOf("food", "shop", "hotel", "hospital", "mall"),
    ),
    CUISINE(
        "cuisine", "Food served", "at", "Know what food they serve?", "What food do they serve?",
        "The map does not say what food this place serves.", setOf("food"),
    ),
    ADDRESS(
        "address", "Address", "of", "Know the address?", "What is the address?",
        "The map has no address for this place.", setOf("food", "shop", "hotel"),
    ),
    ;

    companion object {
        fun ofKey(key: String?): QuestionType? = entries.firstOrNull { it.key == key }
    }
}

/** A place as the index holds it: its main name, kind and position. */
data class QuestionPlace(val name: String, val kind: String, val lat: Double, val lon: Double) {
    /** Identifies the place on this phone ("already asked"): kind, position to ~1 m and name. */
    val key: String
        get() = "$kind|${String.format(Locale.ROOT, "%.5f", lat)}|${String.format(Locale.ROOT, "%.5f", lon)}|${name.trim().lowercase(Locale.ROOT)}"
}

/** The questions still open about [place], [distanceM] from where the list was made (NaN: not known). */
data class PlaceQuestions(val place: QuestionPlace, val types: List<QuestionType>, val distanceM: Double = Double.NaN)

enum class WheelchairAccess(val tag: String, val label: String, val hint: String) {
    YES("yes", "Yes", "Step-free way in, and the main rooms are usable"),
    LIMITED("limited", "Partly", "A step or two, a narrow door, or only part of it"),
    NO("no", "No", "Steps, or no room for a wheelchair"),
    ;

    companion object {
        fun ofTag(tag: String?): WheelchairAccess? = entries.firstOrNull { it.tag == tag }
    }
}

/** What the user answered. Kept on the phone until they tap Send. */
sealed interface MapAnswer {
    val type: QuestionType

    /** Opening hours picked as days (0 Monday … 6 Sunday) and one opening time, in minutes of the day. */
    data class Hours(val days: Set<Int>, val openMin: Int, val closeMin: Int, val allDay: Boolean = false) : MapAnswer {
        override val type get() = QuestionType.OPENING_HOURS
    }

    /** Opening hours written in the user's own words. */
    data class HoursText(val text: String) : MapAnswer {
        override val type get() = QuestionType.OPENING_HOURS
    }

    data class Wheelchair(val access: WheelchairAccess) : MapAnswer {
        override val type get() = QuestionType.WHEELCHAIR
    }

    data class Cuisine(val text: String) : MapAnswer {
        override val type get() = QuestionType.CUISINE
    }

    data class Address(val houseNumber: String, val street: String) : MapAnswer {
        override val type get() = QuestionType.ADDRESS
    }
}

/** An answer waiting on this phone to be sent as an OpenStreetMap note. */
data class QueuedAnswer(val id: Long, val place: QuestionPlace, val answer: MapAnswer, val atMs: Long)

/**
 * "Help improve the map": which questions a place has, how an answer reads as an OpenStreetMap note, and
 * the answers queue's file format. Plain Kotlin, unit-tested; the sending is [MapAnswerSender].
 *
 * An answer goes out as one anonymous, public OpenStreetMap note ([MapNotes.request]) at the place's
 * position, with a plain text that says which place, what was answered, the tag a mapper could add, and a
 * link to the spot on openstreetmap.org. The region files keep no OpenStreetMap ids, so the place is named
 * and pointed at, not linked by id. Nothing is edited on the map: mappers read the note and decide.
 */
object MapQuestions {
    /** "Nearby" is this far from the user (or the map's centre). */
    const val RADIUS_M = 1_000.0

    /** At most this many places are listed nearby. */
    const val MAX_PLACES = 40

    /** At most this many answers wait on the phone. */
    const val MAX_QUEUE = 100

    /** At most this many answered or dismissed questions are remembered (the oldest are forgotten first). */
    const val MAX_ASKED = 3_000

    const val MAX_TEXT = 200

    /** Every kind some question is about. */
    val KINDS: Set<String> = QuestionType.entries.flatMapTo(HashSet()) { it.kinds }

    /** Quick picks for the food question. */
    val CUISINE_PICKS = listOf("Indian", "Chinese", "Pizza", "Burger", "Coffee", "Sandwich", "Ice cream", "Italian", "Kebab", "Bakery")

    /**
     * The details [extra] lacks that a place of [kind] should have, in asking order. A place from Overture
     * (not in OpenStreetMap) has none: a note could not point at it.
     */
    fun missing(kind: String, extra: PlaceExtra?): List<QuestionType> {
        if (extra?.overture == true) return emptyList()
        return QuestionType.entries.filter { t ->
            kind in t.kinds && when (t) {
                QuestionType.OPENING_HOURS -> extra?.hours == null
                QuestionType.WHEELCHAIR -> extra?.wheelchair == null
                QuestionType.CUISINE -> extra?.cuisine == null
                QuestionType.ADDRESS -> extra?.address == null
            }
        }
    }

    fun askedKey(place: QuestionPlace, type: QuestionType): String = "${type.key}#${place.key}"

    fun placeOf(p: IndexedPlace): QuestionPlace = QuestionPlace(p.place.name, p.place.kind, p.place.lat, p.place.lon)

    /**
     * The open questions about [p], or null when there are none: the index must carry details
     * ([carriesDetails], index v3), or a missing one cannot be told from one never kept.
     */
    fun of(p: IndexedPlace, carriesDetails: Boolean, asked: Set<String>): PlaceQuestions? {
        if (!carriesDetails) return null
        val place = placeOf(p)
        val open = missing(p.place.kind, p.extra).filter { askedKey(place, it) !in asked }
        return if (open.isEmpty()) null else PlaceQuestions(place, open, p.place.distanceM)
    }

    /** The open questions of the places of several indexes ([lists], each with its [carriesDetails]), nearest first, each place once. */
    fun around(lists: List<Pair<List<IndexedPlace>, Boolean>>, asked: Set<String>, limit: Int = MAX_PLACES): List<PlaceQuestions> {
        val seen = HashSet<String>()
        val out = ArrayList<PlaceQuestions>()
        for ((places, carries) in lists) {
            for (p in places) {
                val q = of(p, carries, asked) ?: continue
                if (seen.add(q.place.key)) out += q
            }
        }
        out.sortBy { it.distanceM.takeUnless { d -> d.isNaN() } ?: Double.MAX_VALUE }
        return out.take(limit)
    }

    /**
     * The open questions about the place named [name] of [kind] at [lon], [lat] (a place card's place), from
     * the first of [indexes] that holds it; null for a place no index holds (a dropped pin, an online result).
     */
    fun forPlace(indexes: List<PlaceIndex>, name: String, kind: String?, lon: Double, lat: Double, asked: Set<String>): PlaceQuestions? {
        if (kind == null || kind !in KINDS) return null
        for (idx in indexes) {
            val p = idx.placeAt(name, kind, lon, lat) ?: continue
            return of(p, idx.carriesDetails, asked)
        }
        return null
    }

    /** The open questions about the places within [RADIUS_M] of [at] in [indexes], nearest first. */
    fun nearby(indexes: List<PlaceIndex>, at: LngLat, asked: Set<String>): List<PlaceQuestions> =
        around(indexes.map { it.placesAround(at, RADIUS_M, KINDS, SCAN_LIMIT) to it.carriesDetails }, asked)

    /** Places of the question kinds looked at around a point (a busy market street has hundreds). */
    private const val SCAN_LIMIT = 1_500

    // ---- Opening hours ----------------------------------------------------------------------------

    private val OSM_DAYS = listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su")
    val DAY_NAMES = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
    val DAY_SHORT = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

    /** Runs of consecutive days, Monday first: {0,1,2,4} → [0..2, 4..4]. */
    private fun runs(days: Set<Int>): List<IntRange> {
        val sorted = days.filter { it in 0..6 }.sorted()
        val out = ArrayList<IntRange>()
        var start = -1
        var prev = -1
        for (d in sorted) {
            if (start < 0) start = d else if (d != prev + 1) {
                out += start..prev
                start = d
            }
            prev = d
        }
        if (start >= 0) out += start..prev
        return out
    }

    /** OpenStreetMap's weekday syntax: {0..4} → "Mo-Fr", {0..4, 6} → "Mo-Fr,Su", {0, 2} → "Mo,We". */
    fun osmDays(days: Set<Int>): String = runs(days).joinToString(",") { r ->
        when (r.last - r.first) {
            0 -> OSM_DAYS[r.first]
            1 -> "${OSM_DAYS[r.first]},${OSM_DAYS[r.last]}"
            else -> "${OSM_DAYS[r.first]}-${OSM_DAYS[r.last]}"
        }
    }

    /** The days in words: "Every day", "Monday to Friday and Sunday", "Monday and Wednesday". */
    fun humanDays(days: Set<Int>): String {
        val rs = runs(days)
        if (rs.size == 1 && rs[0].first == 0 && rs[0].last == 6) return "Every day"
        val parts = rs.flatMap { r ->
            when (r.last - r.first) {
                0 -> listOf(DAY_NAMES[r.first])
                1 -> listOf(DAY_NAMES[r.first], DAY_NAMES[r.last])
                else -> listOf("${DAY_NAMES[r.first]} to ${DAY_NAMES[r.last]}")
            }
        }
        return when (parts.size) {
            0 -> ""
            1 -> parts[0]
            else -> parts.dropLast(1).joinToString(", ") + " and " + parts.last()
        }
    }

    /** 540 → "09:00"; the end of the day is "24:00". */
    fun hhmm(minutes: Int): String {
        val m = minutes.coerceIn(0, 24 * 60)
        return String.format(Locale.ROOT, "%02d:%02d", m / 60, m % 60)
    }

    /** The opening_hours value: "Mo-Fr 09:00-18:00", "24/7", "Sa,Su 00:00-24:00"; closing past midnight is "18:00-02:00". */
    fun osmHours(a: MapAnswer.Hours): String {
        val days = osmDays(a.days)
        if (a.allDay) return if ((0..6).all { it in a.days }) "24/7" else "$days 00:00-24:00"
        val close = if (a.closeMin == 0) 24 * 60 else a.closeMin
        return "$days ${hhmm(a.openMin)}-${hhmm(close)}"
    }

    // ---- Answers as text ---------------------------------------------------------------------------

    fun clean(text: String): String = text.replace(Regex("\\s+"), " ").trim().take(MAX_TEXT)

    /**
     * The food answer as a cuisine value when it is a plain list of words ("North Indian, Chinese" →
     * "north_indian;chinese"), at most three; null for anything else, so no odd value is suggested.
     */
    fun cuisineTag(text: String): String? {
        val parts = clean(text).lowercase(Locale.ROOT).split(Regex("\\s*(?:[,;/&+]|\\band\\b)\\s*")).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.size > 3) return null
        val values = parts.map { it.replace(Regex("[\\s-]+"), "_") }
        if (values.any { !it.matches(Regex("[a-z]+(?:_[a-z]+)*")) }) return null
        return values.distinct().joinToString(";")
    }

    /** What was answered, in words. */
    fun said(a: MapAnswer): String = when (a) {
        is MapAnswer.Hours ->
            if (a.allDay) "${humanDays(a.days)}, open 24 hours" else "${humanDays(a.days)}, ${hhmm(a.openMin)} to ${hhmm(if (a.closeMin == 0) 24 * 60 else a.closeMin)}"
        is MapAnswer.HoursText -> clean(a.text)
        is MapAnswer.Wheelchair -> "${a.access.label} (${a.access.hint.replaceFirstChar { it.lowercase(Locale.ROOT) }})"
        is MapAnswer.Cuisine -> clean(a.text)
        is MapAnswer.Address -> listOf(clean(a.houseNumber), clean(a.street)).filter { it.isNotEmpty() }.joinToString(", ")
    }

    /** The tags a mapper could add, as key and value: none for words that are not a tag value. */
    fun tags(a: MapAnswer): List<Pair<String, String>> = when (a) {
        is MapAnswer.Hours -> listOf("opening_hours" to osmHours(a))
        is MapAnswer.HoursText -> emptyList()
        is MapAnswer.Wheelchair -> listOf("wheelchair" to a.access.tag)
        is MapAnswer.Cuisine -> listOfNotNull(cuisineTag(a.text)?.let { "cuisine" to it })
        is MapAnswer.Address -> listOfNotNull(
            clean(a.houseNumber).takeIf { it.isNotEmpty() }?.let { "addr:housenumber" to it },
            clean(a.street).takeIf { it.isNotEmpty() }?.let { "addr:street" to it },
        )
    }

    /** Why the answer cannot be saved yet, or null. */
    fun problem(a: MapAnswer): String? = when (a) {
        is MapAnswer.Hours -> when {
            a.days.none { it in 0..6 } -> "Pick the days it is open."
            !a.allDay && a.openMin !in 0 until 24 * 60 -> "Pick the opening time."
            !a.allDay && a.closeMin !in 0..24 * 60 -> "Pick the closing time."
            !a.allDay && a.openMin == a.closeMin % (24 * 60) -> "It opens and closes at the same time. Pick Open 24 hours if it never closes."
            else -> null
        }
        is MapAnswer.HoursText -> if (clean(a.text).length < 3) "Write the opening hours, in a few words." else null
        is MapAnswer.Wheelchair -> null
        is MapAnswer.Cuisine -> if (clean(a.text).length < 2) "Say what food they serve." else null
        is MapAnswer.Address -> if (clean(a.houseNumber).isEmpty() && clean(a.street).isEmpty()) "Give the house number or the street." else null
    }

    /** A link to the place's spot on openstreetmap.org. */
    fun mapLink(place: QuestionPlace): String {
        val lat = MapNotes.coordinate(place.lat)
        val lon = MapNotes.coordinate(place.lon)
        return "https://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=19/$lat/$lon"
    }

    /**
     * The note's text, for example:
     *
     *     Opening hours of Cafe Nova (Food): Monday to Friday, 09:00 to 18:00
     *     Suggested tag: opening_hours=Mo-Fr 09:00-18:00
     *     The map has no opening hours for this place. Answered in the Orbit app; please check before you change the map.
     *     https://www.openstreetmap.org/?mlat=…&mlon=…#map=19/…/…
     */
    fun noteText(place: QuestionPlace, a: MapAnswer): String {
        val kind = PlaceIndex.KIND_LABEL[place.kind]
        val name = clean(place.name).take(120)
        val head = "${a.type.title} ${a.type.prep} $name${kind?.let { " ($it)" } ?: ""}: ${said(a)}"
        val tags = tags(a)
        val tagLine = when (tags.size) {
            0 -> null
            1 -> "Suggested tag: ${tags[0].first}=${tags[0].second}"
            else -> "Suggested tags: " + tags.joinToString(", ") { "${it.first}=${it.second}" }
        }
        return listOfNotNull(
            head,
            tagLine,
            "${a.type.missing} Answered in the Orbit app; please check before you change the map.",
            mapLink(place),
        ).joinToString("\n")
    }

    fun request(q: QueuedAnswer): NoteRequest = MapNotes.request(q.place.lat, q.place.lon, noteText(q.place, q.answer))

    /** What is shown before Send: where it goes and the exact fields of the one request. */
    fun preview(place: QuestionPlace, a: MapAnswer): List<Pair<String, String>> = listOf(
        "Goes to" to "api.openstreetmap.org (OpenStreetMap)",
        "Latitude" to MapNotes.coordinate(place.lat),
        "Longitude" to MapNotes.coordinate(place.lon),
        "Text" to noteText(place, a),
    )

    const val PRIVATE_MODE_WAITING = "Private mode is on, so the answers stay on this phone. Turn Private mode off in Settings to send them."

    const val PUBLIC_NOTICE = "Each answer becomes a public, anonymous OpenStreetMap note at the place, which anyone can read on openstreetmap.org " +
        "and mappers use to update the map. No account, name, device or app details are sent: only the place, the text shown and your phone's IP address, as with any web request."

    // ---- Storage -----------------------------------------------------------------------------------

    fun queueToJson(items: List<QueuedAnswer>): String = JSONArray().apply {
        items.forEach { q ->
            val o = JSONObject().put("id", q.id).put("at", q.atMs)
                .put("name", q.place.name).put("kind", q.place.kind).put("lat", q.place.lat).put("lon", q.place.lon)
                .put("type", q.answer.type.key)
            when (val a = q.answer) {
                is MapAnswer.Hours -> o.put("form", "hours").put("days", JSONArray(a.days.sorted())).put("open", a.openMin).put("close", a.closeMin).put("allDay", a.allDay)
                is MapAnswer.HoursText -> o.put("form", "hours_text").put("text", a.text)
                is MapAnswer.Wheelchair -> o.put("form", "wheelchair").put("access", a.access.tag)
                is MapAnswer.Cuisine -> o.put("form", "cuisine").put("text", a.text)
                is MapAnswer.Address -> o.put("form", "address").put("house", a.houseNumber).put("street", a.street)
            }
            put(o)
        }
    }.toString()

    fun queueFromJson(json: String?): List<QueuedAnswer> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                runCatching {
                    val answer: MapAnswer = when (o.getString("form")) {
                        "hours" -> {
                            val d = o.getJSONArray("days")
                            MapAnswer.Hours((0 until d.length()).map { d.getInt(it) }.toSet(), o.getInt("open"), o.getInt("close"), o.optBoolean("allDay"))
                        }
                        "hours_text" -> MapAnswer.HoursText(o.getString("text"))
                        "wheelchair" -> MapAnswer.Wheelchair(WheelchairAccess.ofTag(o.getString("access")) ?: return@mapNotNull null)
                        "cuisine" -> MapAnswer.Cuisine(o.getString("text"))
                        "address" -> MapAnswer.Address(o.optString("house"), o.optString("street"))
                        else -> return@mapNotNull null
                    }
                    QueuedAnswer(o.getLong("id"), QuestionPlace(o.getString("name"), o.getString("kind"), o.getDouble("lat"), o.getDouble("lon")), answer, o.optLong("at"))
                }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    fun askedToJson(keys: List<String>): String = JSONArray(keys).toString()

    fun askedFromJson(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }
        }.getOrDefault(emptyList())
    }

    /** [keys] with [key] added last (once), the oldest dropped past [MAX_ASKED]. */
    fun withAsked(keys: List<String>, key: String): List<String> = (keys.filter { it != key } + key).takeLast(MAX_ASKED)
}

/** Where the answers and the questions already asked are kept: a preferences file on the phone (places/MapQuestionsAndroid). */
interface AnswerStore {
    fun readQueue(): String?
    fun writeQueue(json: String)
    fun readAsked(): String?
    fun writeAsked(json: String)
}

/**
 * The answers of "Help improve the map": saved on the phone ([save]), reviewed and deleted ([discard]), and
 * sent only when the user taps Send ([sendAll]): one OpenStreetMap note per answer, through the same request
 * and HTTP client as "Report a problem" (so each is listed in Went online as a map report). Nothing runs by
 * itself and nothing is retried in the background. In Private mode ([privateMode]) nothing is sent.
 * A question answered or dismissed is not asked again ([asked]).
 */
class MapAnswerSender(
    private val transport: NoteTransport,
    private val store: AnswerStore,
    private val privateMode: () -> Boolean = { false },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()

    fun queued(): List<QueuedAnswer> = synchronized(lock) { MapQuestions.queueFromJson(store.readQueue()) }

    fun asked(): Set<String> = synchronized(lock) { MapQuestions.askedFromJson(store.readAsked()).toHashSet() }

    /** The questions of [types] about [place] not yet answered or dismissed. */
    fun open(place: QuestionPlace, types: List<QuestionType>): List<QuestionType> {
        val asked = asked()
        return types.filter { MapQuestions.askedKey(place, it) !in asked }
    }

    private fun markAsked(place: QuestionPlace, type: QuestionType) {
        store.writeAsked(MapQuestions.askedToJson(MapQuestions.withAsked(MapQuestions.askedFromJson(store.readAsked()), MapQuestions.askedKey(place, type))))
    }

    /** Keeps [answer] on the phone to send later; null when saved, else why not. */
    fun save(place: QuestionPlace, answer: MapAnswer): String? = synchronized(lock) {
        MapQuestions.problem(answer)?.let { return it }
        val items = MapQuestions.queueFromJson(store.readQueue())
        if (items.size >= MapQuestions.MAX_QUEUE) return "${MapQuestions.MAX_QUEUE} answers are waiting. Send or delete some first."
        val now = clock()
        val id = maxOf(now, (items.maxOfOrNull { it.id } ?: 0L) + 1)
        store.writeQueue(MapQuestions.queueToJson(items + QueuedAnswer(id, place, answer, now)))
        markAsked(place, answer.type)
        null
    }

    /** "Don't ask again": the question is not shown again, and nothing is saved or sent. */
    fun dismiss(place: QuestionPlace, type: QuestionType) = synchronized(lock) { markAsked(place, type) }

    /** Deletes a waiting answer unsent (its question stays answered). */
    fun discard(id: Long) = synchronized(lock) { store.writeQueue(MapQuestions.queueToJson(MapQuestions.queueFromJson(store.readQueue()).filter { it.id != id })) }

    fun discardAll() = synchronized(lock) { store.writeQueue(MapQuestions.queueToJson(emptyList())) }

    /** One try for every waiting answer, oldest first; stops at the first that cannot reach the server. */
    fun sendAll(): QueueResult {
        if (privateMode()) return QueueResult(0, queued().size, MapQuestions.PRIVATE_MODE_WAITING)
        var sent = 0
        var message: String? = null
        for (q in queued()) {
            val code = try {
                transport.post(MapQuestions.request(q)).code
            } catch (_: IOException) {
                -1
            }
            when {
                code in 200..299 -> {
                    sent++
                    discard(q.id)
                }
                code < 0 || code == 429 || code >= 500 -> {
                    message = "No connection yet. The answers stay on this phone."
                    break
                }
                else -> {
                    // An answer the server will never take is dropped rather than retried forever.
                    discard(q.id)
                    message = "OpenStreetMap did not take an answer (HTTP $code). It was removed."
                }
            }
        }
        return QueueResult(sent, queued().size, message)
    }
}
