package org.orbitmaps.app.features

import org.json.JSONObject
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.geo.projectOnLine

/** A row of a pack's features index: {"v":1,"items":[[kind,lon,lat,label,extra]...]}. */
data class RoadFeature(val kind: String, val position: LngLat, val label: String, val extra: String) {
    /** Enforced limit for speed cameras ("maxspeed=50" in extra), km/h. */
    val cameraLimit: Int? get() = Regex("maxspeed=(\\d+)").find(extra)?.groupValues?.get(1)?.toIntOrNull()
}

/** A feature matched onto the route: [at] is its distance along the route (m). */
data class RouteFeature(val feature: RoadFeature, val at: Double)

/**
 * Speed cameras, tolls, services and exits along a route; car parks near the
 * destination. Port of apps/web/src/nav/roadFeatures.ts.
 */
class RoadFeatures(val all: List<RoadFeature>) {

    data class Matched(val ahead: List<RouteFeature>, val parking: List<Pair<RoadFeature, Double>>)

    fun matchRoute(line: List<LngLat>): Matched {
        if (line.size < 2) return Matched(emptyList(), emptyList())
        val cum = cumulative(line)
        val length = cum.last()
        val minX = line.minOf { it.lon } - PAD
        val maxX = line.maxOf { it.lon } + PAD
        val minY = line.minOf { it.lat } - PAD
        val maxY = line.maxOf { it.lat } + PAD
        val dest = line.last()
        val ahead = ArrayList<RouteFeature>()
        val parking = ArrayList<Pair<RoadFeature, Double>>()
        for (f in all) {
            val p = f.position
            if (f.kind == "parking") {
                val d = haversine(dest, p)
                if (d <= PARKING_RADIUS_M) parking.add(f to d)
                continue
            }
            val max = MATCH_M[f.kind] ?: continue
            if (p.lon < minX || p.lon > maxX || p.lat < minY || p.lat > maxY) continue
            val (offset, at) = projectOnLine(line, cum, p)
            if (offset <= max && at > 5 && at < length - 5) ahead.add(RouteFeature(f, at))
        }
        ahead.sortBy { it.at }
        // Two nodes for one toll plaza / camera pair within 60 m: keep one.
        val deduped = ahead.filterIndexed { i, f ->
            (0 until i).none { j -> ahead[j].feature.kind == f.feature.kind && kotlin.math.abs(ahead[j].at - f.at) < 60 }
        }
        parking.sortBy { it.second }
        return Matched(deduped, parking.take(5))
    }

    companion object {
        private const val PAD = 0.003 // ~300 m
        private const val PARKING_RADIUS_M = 800.0

        /** How far from the route line a feature may be and still count as "on" it. */
        private val MATCH_M = mapOf("camera" to 30.0, "toll" to 45.0, "exit" to 25.0, "services" to 150.0, "rest_area" to 150.0)

        val EMPTY = RoadFeatures(emptyList())

        fun parse(json: String): RoadFeatures {
            val items = JSONObject(json).getJSONArray("items")
            val list = ArrayList<RoadFeature>(items.length())
            for (i in 0 until items.length()) {
                val r = items.optJSONArray(i) ?: continue
                if (r.length() < 3) continue
                list.add(RoadFeature(r.optString(0), LngLat(r.optDouble(1), r.optDouble(2)), r.optString(3), r.optString(4)))
            }
            return RoadFeatures(list)
        }

        /** Next feature of [kinds] within [range] m ahead of [travelled] m. */
        fun next(ahead: List<RouteFeature>, travelled: Double, kinds: Set<String>, range: Double): RouteFeature? =
            ahead.firstOrNull { it.at > travelled && it.at - travelled <= range && it.feature.kind in kinds }
    }
}
