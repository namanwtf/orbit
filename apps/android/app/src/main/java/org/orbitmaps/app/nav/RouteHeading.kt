package org.orbitmaps.app.nav

import org.orbitmaps.app.geo.LngLat
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos

/**
 * Which way the route runs at a distance along it, worked out on the route's own polyline
 * (`RouteInfo.line` / `RouteInfo.cum`, the line drawn on the map) without allocating, so it can
 * run on every display frame.
 *
 * The car lies along the road at its own point: [car], the direction over a stretch centred on
 * it ([CAR_HALF_M] each way). That is the straight line between the stretch's two ends, so each
 * piece of road in it counts by its length: a short sideways jog in the drawn line (a few metres
 * long, shifting it by a lane or so) turns it by no more than that shift across the whole
 * stretch, a few degrees, where a stretch of a few metres pointed the car along the jog itself,
 * crooked on a straight road. On a straight it is the road's bearing exactly; at a corner (a
 * vertex of the polyline) it turns steadily one way from the road in to the road out over that
 * stretch, centred on the corner, and never past either; round a curve it is the curve's own
 * direction. The camera looks over a longer stretch ([chord] with a wider half), so the map turns
 * more gently than the car.
 */
object RouteHeading {
    /**
     * The car's heading is the route's direction from this far behind its point to this far ahead (m):
     * long enough that a jog of up to ~3 m in the line turns the car by under ~6°, short enough that
     * it starts into a corner only a few car lengths before it.
     */
    const val CAR_HALF_M = 15.0

    private const val RAD = PI / 180

    /** The car's heading at [s] metres along [line]: the route's direction there ([CAR_HALF_M] each way). */
    fun car(line: List<LngLat>, cum: DoubleArray, s: Double): Double = chord(line, cum, s, CAR_HALF_M)

    /**
     * The route's direction from [half] metres before [s] to [half] metres after it (degrees from
     * north, 0..360). Where those two points meet (the turning point of a U-turn) or the route has
     * no length, the bearing of the segment [s] lies on.
     */
    fun chord(line: List<LngLat>, cum: DoubleArray, s: Double, half: Double): Double {
        if (line.size < 2 || cum.size != line.size) return 0.0
        val len = cum[cum.size - 1]
        val a = (s - half).coerceIn(0.0, len)
        val b = (s + half).coerceIn(0.0, len)
        val i = segmentAt(cum, a)
        val j = segmentAt(cum, b)
        val ta = fraction(cum, i, a)
        val tb = fraction(cum, j, b)
        val p0 = line[i]
        val p1 = line[i + 1]
        val q0 = line[j]
        val q1 = line[j + 1]
        val aLon = p0.lon + (p1.lon - p0.lon) * ta
        val aLat = p0.lat + (p1.lat - p0.lat) * ta
        val bLon = q0.lon + (q1.lon - q0.lon) * tb
        val bLat = q0.lat + (q1.lat - q0.lat) * tb
        val dx = (bLon - aLon) * cos(aLat * RAD)
        val dy = bLat - aLat
        if (abs(dx) + abs(dy) < 1e-12) return segment(line, cum, s)
        return (atan2(dx, dy) / RAD + 360) % 360
    }

    /** The bearing of the segment of [line] that [s] lies on (the next one with a length, at a repeated point). */
    fun segment(line: List<LngLat>, cum: DoubleArray, s: Double): Double {
        if (line.size < 2 || cum.size != line.size) return 0.0
        val i = segmentAt(cum, s.coerceIn(0.0, cum[cum.size - 1]))
        var k = i
        while (k < line.size - 1 && cum[k + 1] - cum[k] <= 0.0) k++
        if (k >= line.size - 1) {
            k = i
            while (k > 0 && cum[k + 1] - cum[k] <= 0.0) k--
        }
        val a = line[k]
        val b = line[k + 1]
        val dx = (b.lon - a.lon) * cos(a.lat * RAD)
        val dy = b.lat - a.lat
        if (abs(dx) + abs(dy) < 1e-12) return 0.0
        return (atan2(dx, dy) / RAD + 360) % 360
    }

    /** The point [s] metres along [line] into [out] (longitude, latitude), as `geo.pointAlong` places it. */
    fun pointAt(line: List<LngLat>, cum: DoubleArray, s: Double, out: DoubleArray) {
        if (line.isEmpty()) {
            out[0] = 0.0
            out[1] = 0.0
            return
        }
        if (line.size == 1 || cum.size != line.size) {
            out[0] = line[0].lon
            out[1] = line[0].lat
            return
        }
        val d = s.coerceIn(0.0, cum[cum.size - 1])
        val i = segmentAt(cum, d)
        val t = fraction(cum, i, d)
        val a = line[i]
        val b = line[i + 1]
        out[0] = a.lon + (b.lon - a.lon) * t
        out[1] = a.lat + (b.lat - a.lat) * t
    }

    /** Index i of the segment (i, i + 1) that holds [d]; the first or last segment past either end. */
    private fun segmentAt(cum: DoubleArray, d: Double): Int {
        var lo = 0
        var hi = cum.size - 1
        if (d <= cum[0]) return 0
        if (d >= cum[hi]) return hi - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (cum[mid] <= d) lo = mid else hi = mid
        }
        return lo
    }

    private fun fraction(cum: DoubleArray, i: Int, d: Double): Double {
        val seg = cum[i + 1] - cum[i]
        return if (seg > 0) ((d - cum[i]) / seg).coerceIn(0.0, 1.0) else 0.0
    }
}
