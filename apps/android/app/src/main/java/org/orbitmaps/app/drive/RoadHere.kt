package org.orbitmaps.app.drive

import org.json.JSONArray
import org.json.JSONObject
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.guidance.RoadContext
import org.orbitmaps.app.guidance.RouteGuidance
import org.orbitmaps.app.location.roads.MatchedRoads
import org.orbitmaps.app.location.roads.RoadPath
import org.orbitmaps.app.nav.SpeedLimit
import kotlin.math.roundToInt

/**
 * The road the car is on, with no route: its name, its posted limit and its
 * class, from an on-device Valhalla `trace_attributes` call that matches the
 * last few positions onto the pack's roads. No network, nothing sent.
 */
data class RoadHere(
    val name: String,
    /** Posted limit in km/h (OSM `maxspeed`), null where none is tagged. */
    val limitKmh: Int?,
    /** Valhalla's expected speed on the edge, km/h: the input of the estimated limit. */
    val expectedKmh: Double?,
    /** Valhalla's class of the matched edge ("motorway", "trunk", …, "service_other"). */
    val roadClass: String?,
    val ramp: Boolean,
    /** Valhalla's use of the matched edge ("road", "ramp", "living_street", …). */
    val use: String? = null,
    /** Valhalla's relative road density on the matched edge (0-15, `edge.density`); null when not reported. */
    val density: Int? = null,
    /**
     * The whole matched path the car came along (location/roads/MatchedRoads), when the answer has its
     * shape: what tells this road from a parallel one by where the car came from (location/roads/RoadJudge).
     */
    val path: RoadPath? = null,
) {
    /** The posted limit as the sign reads in [speedUnit] ("km/h" or "mph"); mph is rounded to 5 like US signs. */
    fun limit(speedUnit: String): SpeedLimit? {
        val kmh = limitKmh ?: return null
        return if (speedUnit == "mph") SpeedLimit(((kmh / 1.609344) / 5).roundToInt() * 5, "mph") else SpeedLimit(kmh, "km/h")
    }

    /**
     * The estimated limit where none is posted: the country's default for the class
     * of this road, the one under the car (not guessed from its speed), and built-up
     * or not from Valhalla's road density on it (the same switch that gives the edge
     * its urban speeds), else from its expected speed. Null when too unsure to show.
     */
    fun estimatedLimit(country: String): SpeedLimit? =
        RouteGuidance.inferLimit(country, RoadContext.fromValhalla(roadClass, use), expectedKmh, ramp, RoadContext.urbanByDensity(density))

    companion object {
        val NONE = RoadHere("", null, null, null, false)

        /** The most limit Valhalla reports as a real value; above it (or 0) it means "none tagged" or "unlimited". */
        private const val MAX_LIMIT_KMH = 200

        /**
         * The `trace_attributes` request for [trail] (oldest first, at least two points):
         * map matching with a short search radius, only the attributes read here.
         */
        fun request(trail: List<LngLat>, costing: String = "auto", accuracyM: Double = 15.0): String = JSONObject()
            .put("costing", costing)
            .put("units", "kilometers")
            .put("shape_match", "map_snap")
            .put(
                "shape",
                JSONArray().apply { trail.forEach { put(JSONObject().put("lat", it.lat).put("lon", it.lon)) } },
            )
            .put(
                "trace_options",
                JSONObject().put("search_radius", 40).put("gps_accuracy", accuracyM.coerceIn(5.0, 50.0)),
            )
            .put(
                "filters",
                JSONObject().put("action", "include").put(
                    "attributes",
                    JSONArray(
                        listOf(
                            "edge.names", "edge.speed_limit", "edge.speed", "edge.road_class", "edge.use", "edge.length", "edge.density",
                            "shape", "edge.bridge", "edge.tunnel", "edge.begin_shape_index", "edge.end_shape_index",
                        ),
                    ),
                ),
            )
            .toString()

        /**
         * The road of the last edge of a `trace_attributes` answer (the one under the car);
         * null when the answer has no edges (no road matched, an error body).
         */
        fun parse(json: String?): RoadHere? {
            if (json.isNullOrBlank()) return null
            val edges = runCatching { JSONObject(json).optJSONArray("edges") }.getOrNull() ?: return null
            // A tiny trailing edge (the shape ends at a junction node) says little: use the last real one.
            var pick: JSONObject? = null
            for (i in edges.length() - 1 downTo 0) {
                val e = edges.optJSONObject(i) ?: continue
                if (pick == null) pick = e
                if (e.optDouble("length", 1.0) >= 0.01) {
                    pick = e
                    break
                }
            }
            val e = pick ?: return null
            val names = e.optJSONArray("names")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty()
            val limit = e.optInt("speed_limit", 0).takeIf { it in 1..MAX_LIMIT_KMH }
            return RoadHere(
                name = names.firstOrNull().orEmpty(),
                limitKmh = limit,
                expectedKmh = e.optDouble("speed", Double.NaN).takeIf { it.isFinite() && it > 0 },
                roadClass = e.optString("road_class").takeIf { it.isNotEmpty() },
                ramp = e.optString("use") == "ramp",
                use = e.optString("use").takeIf { it.isNotEmpty() },
                density = if (e.has("density")) e.optInt("density", -1).takeIf { it in 0..15 } else null,
                path = MatchedRoads.parse(json),
            )
        }
    }
}

/**
 * The last few positions of the car, spaced so that map matching has a
 * direction to work with: a new point is kept once it is [MIN_STEP_M] from the
 * previous one; at most [MAX_POINTS] are held. [shape] is non-null once the
 * trail covers [MIN_SPAN_M].
 */
class RoadTrail {
    private val points = ArrayDeque<LngLat>()

    fun reset() = points.clear()

    fun add(p: LngLat) {
        val last = points.lastOrNull()
        if (last != null && haversine(last, p) < MIN_STEP_M) return
        points.addLast(p)
        while (points.size > MAX_POINTS) points.removeFirst()
    }

    /** The trail, oldest first, or null while it is too short to match. */
    fun shape(): List<LngLat>? {
        if (points.size < 2) return null
        return if (haversine(points.first(), points.last()) >= MIN_SPAN_M) points.toList() else null
    }

    companion object {
        const val MIN_STEP_M = 12.0
        const val MIN_SPAN_M = 25.0
        /** About 130 m of road: enough for the match to see where the car came from (a slip road, a ramp). */
        const val MAX_POINTS = 12
    }
}
