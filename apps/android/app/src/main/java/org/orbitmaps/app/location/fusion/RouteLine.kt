package org.orbitmaps.app.location.fusion

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.bearing
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.geo.pointAlong
import uniffi.ferrostar.Route
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot

/** The nearest point of a route line to a position. */
data class Projection(val along: Double, val offsetM: Double, val point: LngLat)

/**
 * A route's geometry for positioning: windowed projection (so a route that
 * comes back along the same road, or a U-turn, does not snap to the wrong
 * pass), points and bearings along it, and where its steps end (the
 * maneuver points, which dead reckoning never crosses).
 *
 * Distances are metres along the geometry ([cum]), the units `RouteInfo`
 * and the camera use.
 */
class RouteLine(val line: List<LngLat>, val cum: DoubleArray, stepEnds: DoubleArray = DoubleArray(0)) {
    val length: Double = cum.lastOrNull() ?: 0.0

    /** Along-route distance of each step's end, ascending. */
    val stepEnds: DoubleArray = stepEnds.sortedArray()

    fun pointAt(d: Double): LngLat = pointAlong(line, cum, d.coerceIn(0.0, length)).first

    /** Bearing of the road ahead at [d]: towards the point [lookAheadM] further on, so small kinks do not swing it. */
    fun bearingAt(d: Double, lookAheadM: Double = LOOK_AHEAD_M): Double {
        val at = d.coerceIn(0.0, length)
        val (here, seg) = pointAlong(line, cum, at)
        if (at + lookAheadM > length) return seg
        val ahead = pointAlong(line, cum, at + lookAheadM).first
        return if (ahead == here) seg else bearing(here, ahead)
    }

    /** End of the step [d] is on (the next maneuver point), or the route end. */
    fun nextStepEnd(d: Double): Double {
        for (e in stepEnds) if (e > d + 0.5) return e
        return length
    }

    /**
     * Nearest point of the line to [p]. With [near], only the part of the
     * line within [windowM] of that along-distance is searched; without it
     * (first fix, after a reset), the whole line.
     */
    fun project(p: LngLat, near: Double? = null, windowM: Double = DEFAULT_WINDOW_M): Projection? {
        if (line.size < 2) return null
        var from = 0
        var to = line.size - 1
        if (near != null) {
            from = (vertexAtOrBefore(near - windowM)).coerceAtLeast(0)
            to = (vertexAtOrBefore(near + windowM) + 1).coerceAtMost(line.size - 1)
        }
        val kx = 111_320.0 * cos(p.lat * PI / 180)
        val ky = 110_540.0
        var bestOff = Double.POSITIVE_INFINITY
        var bestAt = 0.0
        var bestPoint = line[from]
        for (i in from until to) {
            val a = line[i]
            val b = line[i + 1]
            val ax = (a.lon - p.lon) * kx
            val ay = (a.lat - p.lat) * ky
            val dx = (b.lon - a.lon) * kx
            val dy = (b.lat - a.lat) * ky
            val len2 = dx * dx + dy * dy
            val t = if (len2 > 0) (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0) else 0.0
            val off = hypot(ax + t * dx, ay + t * dy)
            if (off < bestOff) {
                bestOff = off
                bestAt = cum[i] + t * (cum[i + 1] - cum[i])
                bestPoint = LngLat(a.lon + (b.lon - a.lon) * t, a.lat + (b.lat - a.lat) * t)
            }
        }
        if (!bestOff.isFinite()) return null
        return Projection(bestAt, bestOff, bestPoint)
    }

    /** Index of the last vertex at or before along-distance [d] (0 before the start). */
    private fun vertexAtOrBefore(d: Double): Int {
        if (d <= 0) return 0
        var lo = 0
        var hi = cum.size - 1
        if (d >= cum[hi]) return hi
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (cum[mid] <= d) lo = mid else hi = mid
        }
        return lo
    }

    companion object {
        const val LOOK_AHEAD_M = 30.0
        const val DEFAULT_WINDOW_M = 300.0

        /** Geometry and step ends of a Ferrostar route. */
        fun of(route: Route): RouteLine {
            val line = route.geometry.map { LngLat(it.lng, it.lat) }
            return of(line, cumulative(line), route)
        }

        /** As [of], reusing a line and its cumulative distances computed already (`RouteInfo`). */
        fun of(line: List<LngLat>, cum: DoubleArray, route: Route): RouteLine {
            val total = cum.lastOrNull() ?: 0.0
            val ends = DoubleArray(route.steps.size)
            var acc = 0.0
            route.steps.forEachIndexed { i, s ->
                for (k in 1 until s.geometry.size) {
                    val a = s.geometry[k - 1]
                    val b = s.geometry[k]
                    acc += haversine(LngLat(a.lng, a.lat), LngLat(b.lng, b.lat))
                }
                ends[i] = acc
            }
            // Step geometries concatenate to the route's; rescale any rounding onto its length.
            if (acc > 0 && total > 0) for (i in ends.indices) ends[i] = ends[i] * total / acc
            return RouteLine(line, cum, ends)
        }
    }
}
