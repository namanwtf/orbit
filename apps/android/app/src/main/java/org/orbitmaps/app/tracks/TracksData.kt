package org.orbitmaps.app.tracks

import org.json.JSONArray
import org.json.JSONObject
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine

/**
 * One recorded or imported point: a position, an optional elevation (metres)
 * and an optional time (epoch ms). Elevation and time are optional because an
 * imported GPX or KML track may carry neither. [segStart] marks the first point
 * of a new segment: nothing was recorded between the point before it and this
 * one (Orbit was closed, or the position jumped), so the two are not joined:
 * not on the map, not in the length, and a GPX export starts a new `<trkseg>`.
 */
data class TrackPoint(
    val lat: Double,
    val lon: Double,
    val ele: Double? = null,
    val timeMs: Long? = null,
    val segStart: Boolean = false,
) {
    val position: LngLat get() = LngLat(lon, lat)
}

/**
 * A track: an ordered list of points with a name and the time it was made.
 * Length is derived from the points, so it never goes stale.
 */
data class Track(
    val id: String,
    val name: String,
    val createdAt: Long,
    val points: List<TrackPoint>,
) {
    /** Total ground distance along the points (m), great-circle between each pair, not across a gap between segments. */
    val lengthM: Double get() = TrackSegments.lengthM(points)

    /** [west, south, east, north] over the points, or null for none. */
    val bounds: List<Double>?
        get() {
            if (points.isEmpty()) return null
            var w = Double.POSITIVE_INFINITY
            var s = Double.POSITIVE_INFINITY
            var e = Double.NEGATIVE_INFINITY
            var n = Double.NEGATIVE_INFINITY
            for (p in points) {
                if (p.lon < w) w = p.lon
                if (p.lon > e) e = p.lon
                if (p.lat < s) s = p.lat
                if (p.lat > n) n = p.lat
            }
            return listOf(w, s, e, n)
        }

    val line: List<LngLat> get() = points.map { it.position }

    /** The points split into the lines drawn on the map (none across a gap). */
    val segments: List<List<LngLat>> get() = TrackSegments.lines(points)
}

/** Segments of a point list, split where a point has [TrackPoint.segStart]. Pure; unit-tested. */
object TrackSegments {
    /** Ground distance (m) along [points], leaving out the step into each segment start. */
    fun lengthM(points: List<TrackPoint>): Double {
        var sum = 0.0
        for (i in 1 until points.size) {
            if (points[i].segStart) continue
            sum += haversine(points[i - 1].position, points[i].position)
        }
        return sum
    }

    /** The points as runs of consecutive points, one per segment (the first point always opens one). */
    fun split(points: List<TrackPoint>): List<List<TrackPoint>> {
        if (points.isEmpty()) return emptyList()
        val out = ArrayList<List<TrackPoint>>()
        var current = ArrayList<TrackPoint>()
        for (p in points) {
            if (p.segStart && current.isNotEmpty()) {
                out += current
                current = ArrayList()
            }
            current += p
        }
        out += current
        return out
    }

    /** Each segment's line, for the map. */
    fun lines(points: List<TrackPoint>): List<List<LngLat>> = split(points).map { seg -> seg.map { it.position } }
}

/**
 * Every track Orbit keeps, newest first. Kept only on the phone (see
 * [TracksStore]): nothing is synced or sent.
 */
data class TracksData(val tracks: List<Track> = emptyList())

/** Pure edits of [TracksData]; the caller persists the result. */
object TrackEdits {
    const val MAX_NAME = 120
    const val UNNAMED = "Track"

    /** Adds [track] at the top (newest first); an entry with the same id is replaced. */
    fun add(data: TracksData, track: Track): TracksData =
        data.copy(tracks = listOf(track) + data.tracks.filter { it.id != track.id })

    fun remove(data: TracksData, id: String): TracksData = data.copy(tracks = data.tracks.filter { it.id != id })

    /** What [addImported] did: the new data, how many tracks were new, and the track to show. */
    data class Imported(val data: TracksData, val added: Int, val shownId: String?)

    /**
     * Adds imported [tracks] like [add], except one already on the phone with the same name and
     * points (the same file opened twice): that one is not added again, and is shown instead.
     */
    fun addImported(data: TracksData, tracks: List<Track>): Imported {
        var acc = data
        var added = 0
        var shown: String? = null
        for (t in tracks) {
            val same = acc.tracks.firstOrNull { sameContent(it, t) }
            if (same == null) {
                acc = add(acc, t)
                added++
            }
            if (shown == null) shown = (same ?: t).id
        }
        return Imported(acc, added, shown)
    }

    /** The same track content: name and every point (position, elevation, time, segment breaks). */
    fun sameContent(a: Track, b: Track): Boolean =
        a.name == b.name && a.points.size == b.points.size && a.points == b.points

    fun rename(data: TracksData, id: String, name: String): TracksData {
        val clean = cleanName(name)
        return data.copy(tracks = data.tracks.map { if (it.id == id) it.copy(name = clean) else it })
    }

    fun cleanName(name: String): String = name.trim().take(MAX_NAME).ifEmpty { UNNAMED }

    fun valid(lat: Double, lon: Double): Boolean =
        lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0
}

/**
 * The tracks file format (version 1):
 *
 * ```json
 * {"version": 1,
 *  "tracks": [{"id": "…", "name": "Morning drive", "createdAt": 1764300000000,
 *              "points": [{"lat": 52.37, "lon": 4.89, "ele": 3.1, "t": 1764300000000}]}]}
 * ```
 *
 * A point that starts a new segment carries `"seg": true` (left out otherwise,
 * so a file written before segments reads as one segment).
 *
 * Reading is lenient: a point with a bad position is skipped, a track with no
 * usable point is dropped, missing `ele`/`t` are left null, and fields a newer
 * version adds are ignored.
 */
object TracksJson {
    const val VERSION = 1

    fun encode(d: TracksData): String {
        val tracks = JSONArray()
        for (t in d.tracks) {
            val points = encodePoints(t.points)
            tracks.put(
                JSONObject()
                    .put("id", t.id)
                    .put("name", t.name)
                    .put("createdAt", t.createdAt)
                    .put("points", points),
            )
        }
        return JSONObject().put("version", VERSION).put("tracks", tracks).toString()
    }

    /** Throws on a file that is not a tracks object at all (truncated, garbage). */
    fun decode(text: String): TracksData {
        val o = JSONObject(text)
        if (!o.has("tracks")) throw IllegalArgumentException("not a tracks file")
        val out = ArrayList<Track>()
        val ids = HashSet<String>()
        val arr = o.optJSONArray("tracks") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            val points = points(e.optJSONArray("points"))
            if (points.isEmpty()) continue
            var id = e.optString("id", "").ifEmpty { "t$i" }
            while (!ids.add(id)) id += "_"
            out += Track(
                id = id,
                name = e.optString("name", "").trim().take(TrackEdits.MAX_NAME).ifEmpty { TrackEdits.UNNAMED },
                createdAt = e.optLong("createdAt", 0L),
                points = points,
            )
        }
        return TracksData(out)
    }

    /** The points as a JSON array (also used for the recording in progress, tracks/RecordingStore). */
    internal fun encodePoints(list: List<TrackPoint>): JSONArray {
        val points = JSONArray()
        for (p in list) {
            val o = JSONObject().put("lat", p.lat).put("lon", p.lon)
            if (p.ele != null && p.ele.isFinite()) o.put("ele", p.ele)
            if (p.timeMs != null) o.put("t", p.timeMs)
            if (p.segStart) o.put("seg", true)
            points.put(o)
        }
        return points
    }

    internal fun points(a: JSONArray?): List<TrackPoint> {
        if (a == null) return emptyList()
        val out = ArrayList<TrackPoint>(a.length())
        for (i in 0 until a.length()) {
            val e = a.optJSONObject(i) ?: continue
            val lat = e.optDouble("lat", Double.NaN)
            val lon = e.optDouble("lon", Double.NaN)
            if (!TrackEdits.valid(lat, lon)) continue
            val ele = if (e.isNull("ele")) null else e.optDouble("ele", Double.NaN).takeIf { it.isFinite() }
            val t = if (e.has("t") && !e.isNull("t")) e.optLong("t", 0L) else null
            // A segment start means something only after a kept point.
            out += TrackPoint(lat, lon, ele, t, segStart = out.isNotEmpty() && e.optBoolean("seg", false))
        }
        return out
    }
}
