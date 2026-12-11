package org.orbitmaps.app.location.roads

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.lanes.RoadRuns
import org.orbitmaps.app.location.fusion.RouteLine
import org.orbitmaps.app.map.LevelRun
import org.orbitmaps.app.map.RouteLevel
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * What one stretch of a [RoadPath] is, from [startM] to [endM] metres along it:
 * its name, Valhalla's class and use of the road, and its level (a bridge, a
 * tunnel, else the ground). A matched road also carries what its speed limit
 * is worked out from: the posted limit, the expected speed and the road density.
 */
data class RoadPart(
    val startM: Double,
    val endM: Double,
    val name: String = "",
    val roadClass: String? = null,
    val use: String? = null,
    val bridge: Boolean = false,
    val tunnel: Boolean = false,
    /** Posted limit in km/h (OSM `maxspeed`), null where none is tagged or not known. */
    val limitKmh: Int? = null,
    /** Valhalla's expected speed on the road, km/h (an input of the estimated limit). */
    val expectedKmh: Double? = null,
    /** Valhalla's relative road density (0-15, `edge.density`), null when not reported. */
    val density: Int? = null,
) {
    /**
     * A road where a sustained 70 km/h is unlikely: a service road, a residential
     * street, a lane, a car park aisle. A main road (motorway to tertiary) is not,
     * even where it crawls in traffic.
     */
    val slow: Boolean get() = roadClass in SLOW_CLASSES || use in SLOW_USES

    companion object {
        val SLOW_CLASSES = setOf("residential", "service_other", "service", "living_street")
        val SLOW_USES = setOf("service_road", "driveway", "alley", "parking_aisle", "living_street", "drive_through", "culdesac", "track")
    }
}

/**
 * Where a fix lies against a [RoadPath]: [along] the path (negative before
 * its start, past its length beyond its end, see [RoadPath.measure]), its
 * distance from it ([offsetM]; [signedM] positive to the right of the way the
 * path runs), the nearest point and the path's bearing there.
 */
data class Measure(val along: Double, val offsetM: Double, val signedM: Double, val point: LngLat, val bearing: Double)

/**
 * One road the car may be on, as a path in the direction of travel: the route
 * being navigated, or the way the on-device map matching says the last fixes
 * went (a slip road onto a service road, a ramp up a flyover). A path is
 * connected by construction (the route is; a match follows the road graph), so
 * two paths that share where the car was a moment ago differ only by where it
 * may have turned off: the car can only be on the other one through a real
 * connection, never by a jump sideways ([RoadJudge]).
 *
 * Pure: geometry and attributes, no Android types.
 */
class RoadPath(
    /** Stable for the life of the path: "route" for the route, else the match it came from. */
    val id: String,
    val line: RouteLine,
    /** This is the route being navigated (no other path is). */
    val onRoute: Boolean,
    parts: List<RoadPart> = emptyList(),
) {
    val parts: List<RoadPart> = parts.sortedBy { it.startM }
    val length: Double get() = line.length

    /** The part at [along] (clamped onto the path), null when the path describes none. */
    fun partAt(along: Double): RoadPart? {
        if (parts.isEmpty()) return null
        val at = along.coerceIn(0.0, length)
        var lo = 0
        var hi = parts.size - 1
        var found: RoadPart? = null
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val p = parts[mid]
            if (p.startM <= at) {
                found = p
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return found
    }

    /**
     * Where [p] lies against the path; with [near], only within [windowM] of
     * that along-distance (a long route). A fix beyond either end, within
     * [EXTEND_M] of it, is measured against the path carried on straight from
     * that end: a match ends at the fix it was asked for, and the car has driven
     * on since; a new route starts where the car was, and the fixes before lie
     * behind it. Null for a path with no geometry.
     */
    fun measure(p: LngLat, near: Double? = null, windowM: Double = RouteLine.DEFAULT_WINDOW_M): Measure? {
        val proj = line.project(p, near, windowM) ?: return null
        if (length > 0 && proj.along >= length - END_EPS_M) {
            ray(p, line.pointAt(length), line.bearingAt(length, 0.0), length, forward = true)?.let { return it }
        }
        if (length > 0 && proj.along <= END_EPS_M) {
            ray(p, line.pointAt(0.0), line.bearingAt(0.0, 0.0), 0.0, forward = false)?.let { return it }
        }
        val b = line.bearingAt(proj.along, 0.0)
        val side = lateral(proj.point, b, p)
        val signed = if (side < 0) -proj.offsetM else proj.offsetM
        return Measure(proj.along, proj.offsetM, signed, proj.point, line.bearingAt(proj.along, BEARING_AHEAD_M))
    }

    /** [p] against the straight carrying on of the path from [origin] (bearing [b]), when it lies along it within [EXTEND_M]. */
    private fun ray(p: LngLat, origin: LngLat, b: Double, at: Double, forward: Boolean): Measure? {
        val (e, n) = local(origin, p)
        val r = b * PI / 180
        val t = e * sin(r) + n * cos(r)
        val side = e * cos(r) - n * sin(r)
        val beyond = if (forward) t else -t
        if (beyond <= 0 || beyond > EXTEND_M) return null
        val point = offsetBy(origin, t * sin(r), t * cos(r))
        return Measure(at + t, abs(side), side, point, b)
    }

    companion object {
        /** A fix up to this far beyond either end is measured against the path carried on straight. */
        const val EXTEND_M = 250.0

        /** The bearing used for the course evidence: towards a point this far ahead, as the road bends there. */
        const val BEARING_AHEAD_M = 15.0

        private const val END_EPS_M = 0.5
        private const val M_PER_DEG = 6_371_008.8 * PI / 180

        /** The route as a path: its bridges and tunnels from [levels] (map/RouteLevels), its roads from [roads] when known. */
        fun ofRoute(line: RouteLine, levels: List<LevelRun> = emptyList(), roads: List<RoadPart> = emptyList()): RoadPath {
            // Cut where either the road or the level changes: each piece is one road on one level.
            val cuts = sortedSetOf(0.0, line.length)
            for (r in roads) {
                cuts.add(r.startM.coerceIn(0.0, line.length))
                cuts.add(r.endM.coerceIn(0.0, line.length))
            }
            for (l in levels) {
                cuts.add(l.start.coerceIn(0.0, line.length))
                cuts.add(l.end.coerceIn(0.0, line.length))
            }
            val parts = ArrayList<RoadPart>()
            val at = cuts.toList()
            for (i in 0 until at.size - 1) {
                val a = at[i]
                val b = at[i + 1]
                if (b - a < 0.01) continue
                val mid = (a + b) / 2
                val road = roads.firstOrNull { mid >= it.startM && mid <= it.endM }
                val level = levels.firstOrNull { mid >= it.start && mid <= it.end }
                val bridge = level?.bridge == true
                val tunnel = level?.level == RouteLevel.TUNNEL
                if (road == null && !bridge && !tunnel) continue
                parts.add((road ?: RoadPart(a, b)).copy(startM = a, endM = b, bridge = bridge, tunnel = tunnel))
            }
            return RoadPath(ROUTE_ID, line, onRoute = true, parts = parts)
        }

        /** The route's roads ([RoadRuns], by geometry index) in metres along a line with cumulative metres [cum]; empty when they do not fit it. */
        fun roadParts(runs: RoadRuns?, cum: DoubleArray): List<RoadPart> {
            if (runs == null || runs.lastIndex != cum.size - 1) return emptyList()
            return runs.runs.mapNotNull { r ->
                if (r.beginIndex !in cum.indices || r.endIndex !in cum.indices || r.endIndex < r.beginIndex) return@mapNotNull null
                RoadPart(cum[r.beginIndex], cum[r.endIndex], roadClass = r.roadClass, use = r.use)
            }
        }

        const val ROUTE_ID = "route"

        /** A path through [points] (tests, a match's shape). */
        fun of(id: String, points: List<LngLat>, onRoute: Boolean = false, parts: List<RoadPart> = emptyList()): RoadPath =
            RoadPath(id, RouteLine(points, cumulative(points)), onRoute, parts)

        /** East and north metres of [p] from [o] (local flat approximation). */
        internal fun local(o: LngLat, p: LngLat): Pair<Double, Double> =
            (p.lon - o.lon) * M_PER_DEG * cos(o.lat * PI / 180) to (p.lat - o.lat) * M_PER_DEG

        /** Positive when [p] lies to the right of a road through [o] with bearing [b]. */
        internal fun lateral(o: LngLat, b: Double, p: LngLat): Double {
            val (e, n) = local(o, p)
            val r = b * PI / 180
            return e * cos(r) - n * sin(r)
        }

        internal fun offsetBy(p: LngLat, eastM: Double, northM: Double): LngLat =
            LngLat(p.lon + eastM / (M_PER_DEG * cos(p.lat * PI / 180)), p.lat + northM / M_PER_DEG)
    }
}
