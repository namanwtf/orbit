package org.orbitmaps.app.location.roads

import org.json.JSONArray
import org.json.JSONObject
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.location.fusion.Fix
import org.orbitmaps.app.location.fusion.RouteLine

/**
 * The on-device map matching for [RoadJudge]: a Valhalla `trace_attributes`
 * request (Meili's hidden-Markov matcher over the pack's own road graph) for
 * the car's last fixes, and its answer read back as a [RoadPath]: the matched
 * shape in the direction of travel, with each edge's name, class, use,
 * whether it is a bridge or a tunnel, and what its speed limit comes from. Nothing leaves the phone.
 *
 * Pure: JSON in and out.
 */
object MatchedRoads {
    /** The trail: a point at least this far from the one before... */
    const val TRAIL_STEP_M = 10.0

    /** ...at most this many points... */
    const val TRAIL_POINTS = 20

    /** ...over at most this far back (enough to hold the slip road or the ramp the car took)... */
    const val TRAIL_SPAN_M = 400.0

    /** ...and at least this long, or no match is asked for. */
    const val TRAIL_MIN_SPAN_M = 30.0

    /** Roads farther than this from a fix are not candidates for it (a service road lies 10–30 m from its main road). */
    const val SEARCH_RADIUS_M = 45

    /** The most limit Valhalla reports as a real value; above it (or 0) it means "none tagged" or "unlimited". */
    const val MAX_LIMIT_KMH = 200

    /**
     * The points to match from the judge's window [fixes] (oldest first): the latest fix always, then
     * going back, one every [TRAIL_STEP_M], within [TRAIL_SPAN_M] and [TRAIL_POINTS]. Null when the
     * trail is shorter than [TRAIL_MIN_SPAN_M] (standing, or just started).
     */
    fun trail(fixes: List<Fix>): List<Fix>? {
        val last = fixes.lastOrNull() ?: return null
        val out = ArrayList<Fix>()
        out.add(last)
        var span = 0.0
        for (i in fixes.size - 2 downTo 0) {
            val f = fixes[i]
            val step = haversine(out.last().position, f.position)
            if (step < TRAIL_STEP_M) continue
            if (span + step > TRAIL_SPAN_M) break
            span += step
            out.add(f)
            if (out.size >= TRAIL_POINTS) break
        }
        if (out.size < 2 || span < TRAIL_MIN_SPAN_M) return null
        out.reverse()
        return out
    }

    /** The `trace_attributes` request for [trail] (oldest first) with [costing] ("auto" for a car). */
    fun request(trail: List<Fix>, costing: String = "auto"): String {
        val accuracies = trail.mapNotNull { it.accuracyM?.takeIf { a -> a > 0 } }.sorted()
        val accuracy = (accuracies.getOrNull(accuracies.size / 2) ?: RoadJudge.DEFAULT_ACCURACY_M).coerceIn(5.0, 40.0)
        return JSONObject()
            .put("costing", costing)
            .put("units", "kilometers")
            .put("shape_match", "map_snap")
            .put("shape", JSONArray().apply { trail.forEach { put(JSONObject().put("lat", it.position.lat).put("lon", it.position.lon)) } })
            .put("trace_options", JSONObject().put("search_radius", SEARCH_RADIUS_M).put("gps_accuracy", accuracy))
            .put(
                "filters",
                JSONObject().put("action", "include").put(
                    "attributes",
                    JSONArray(
                        listOf(
                            "shape", "edge.names", "edge.road_class", "edge.use", "edge.bridge", "edge.tunnel",
                            "edge.begin_shape_index", "edge.end_shape_index", "edge.length",
                            "edge.speed_limit", "edge.speed", "edge.density",
                        ),
                    ),
                ),
            )
            .toString()
    }

    /**
     * The matched path of a `trace_attributes` answer that asked for its shape ([request]); null when
     * there is none (no road matched, an error body, a shape of one point).
     */
    fun parse(json: String?, id: String = "match"): RoadPath? {
        if (json.isNullOrBlank()) return null
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val shape = root.optString("shape").takeIf { it.isNotEmpty() } ?: return null
        val points = runCatching { decodePolyline(shape, 6) }.getOrNull() ?: return null
        // Repeated points (a match that ends on a node twice) say nothing and break bearings.
        val line = ArrayList<LngLat>(points.size)
        val keep = ArrayList<Int>(points.size)
        for ((i, p) in points.withIndex()) {
            if (line.isNotEmpty() && haversine(line.last(), p) < 0.05) {
                keep.add(line.size - 1)
                continue
            }
            keep.add(line.size)
            line.add(p)
        }
        if (line.size < 2) return null
        val cum = cumulative(line)
        val edges = root.optJSONArray("edges") ?: JSONArray()
        val parts = ArrayList<RoadPart>()
        for (i in 0 until edges.length()) {
            val e = edges.optJSONObject(i) ?: continue
            val b = e.optInt("begin_shape_index", -1)
            val end = e.optInt("end_shape_index", -1)
            if (b !in keep.indices || end !in keep.indices || end < b) continue
            val names = e.optJSONArray("names")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty()
            parts.add(
                RoadPart(
                    startM = cum[keep[b]],
                    endM = cum[keep[end]],
                    name = names.firstOrNull().orEmpty(),
                    roadClass = e.optString("road_class").takeIf { it.isNotEmpty() },
                    use = e.optString("use").takeIf { it.isNotEmpty() },
                    bridge = e.optBoolean("bridge", false),
                    tunnel = e.optBoolean("tunnel", false),
                    limitKmh = e.optInt("speed_limit", 0).takeIf { it in 1..MAX_LIMIT_KMH },
                    expectedKmh = e.optDouble("speed", Double.NaN).takeIf { it.isFinite() && it > 0 },
                    density = if (e.has("density")) e.optInt("density", -1).takeIf { it in 0..15 } else null,
                ),
            )
        }
        return RoadPath(id, RouteLine(line, cum), onRoute = false, parts = parts)
    }

    /** Google's encoded polyline format at [precision] digits (Valhalla's shapes use 6). */
    fun decodePolyline(encoded: String, precision: Int = 6): List<LngLat> {
        val factor = Math.pow(10.0, precision.toDouble())
        val out = ArrayList<LngLat>()
        var i = 0
        var lat = 0L
        var lon = 0L
        while (i < encoded.length) {
            var shift = 0
            var result = 0L
            var b: Int
            do {
                b = encoded[i++].code - 63
                result = result or ((b and 0x1f).toLong() shl shift)
                shift += 5
            } while (b >= 0x20)
            lat += if (result and 1L != 0L) (result shr 1).inv() else result shr 1
            shift = 0
            result = 0L
            do {
                b = encoded[i++].code - 63
                result = result or ((b and 0x1f).toLong() shl shift)
                shift += 5
            } while (b >= 0x20)
            lon += if (result and 1L != 0L) (result shr 1).inv() else result shr 1
            out.add(LngLat(lon / factor, lat / factor))
        }
        return out
    }

    /** The inverse of [decodePolyline] (tests build answers with it). */
    fun encodePolyline(points: List<LngLat>, precision: Int = 6): String {
        val factor = Math.pow(10.0, precision.toDouble())
        val sb = StringBuilder()
        var pLat = 0L
        var pLon = 0L
        for (p in points) {
            val lat = Math.round(p.lat * factor)
            val lon = Math.round(p.lon * factor)
            encodeValue(lat - pLat, sb)
            encodeValue(lon - pLon, sb)
            pLat = lat
            pLon = lon
        }
        return sb.toString()
    }

    private fun encodeValue(v: Long, sb: StringBuilder) {
        var x = if (v < 0) (v shl 1).inv() else v shl 1
        while (x >= 0x20) {
            sb.append(((0x20 or (x and 0x1f).toInt()) + 63).toChar())
            x = x shr 5
        }
        sb.append((x.toInt() + 63).toChar())
    }
}
