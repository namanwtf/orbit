package org.orbitmaps.app.map

import org.orbitmaps.app.geo.LngLat
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Rounds the corners of a route-derived polyline so the drawn ribbon, the
 * turn arrows and the route-level stretches read as smooth curves instead of
 * a chain of straight segments meeting at visible kinks.
 *
 * The route geometry is a polyline: a gentle road curve is stored as several
 * short straight segments, and the joints between them show as facets.
 * `line-join:round` in the style only rounds the stroke where two segments
 * meet; it cannot invent the curve between the vertices. This pass adds the
 * missing curve by interpolating extra points through the existing ones.
 *
 * ### Algorithm — centripetal Catmull-Rom
 *
 * A centripetal Catmull-Rom spline is fitted through the points and sampled
 * between them. Unlike corner-cutting (Chaikin), the spline passes *through*
 * every original vertex, so the smoothed line still sits on the road at each
 * sampled point and never pulls inside a bend. The centripetal
 * parameterisation (alpha = 1/2) is the variant that does not self-intersect
 * or overshoot on uneven spacing, so tight vertices stay well-behaved.
 *
 * ### Adaptive and capped — this runs once, never per frame
 *
 * Smoothing is done once, when the route geometry is built (off the main
 * thread, with the rest of the route's GeoJSON), never per frame, and the
 * number of added points is bounded so the GeoJSON stays small on a long
 * route:
 *
 *  - A segment is subdivided only when a joint at either end bends by more
 *    than [FLAT_DEG] (a straight run is left alone) and the segment is at
 *    least [MIN_SEG_M] long (a near-duplicate or very short segment would
 *    only add points without a visible curve).
 *  - A joint sharper than [SHARP_DEG] is a real corner — a junction or a
 *    turn — and is kept crisp: a segment touching it is not subdivided, so
 *    the line still follows the corner instead of rounding it away.
 *  - The points added to one segment grow with the bend, up to [MAX_PER_SEG];
 *    the points added to the whole route are capped at [MAX_ADDED] (scaled
 *    down evenly when a very detailed route would exceed it).
 *
 * ### Drawing only — navigation metres are preserved
 *
 * The returned [Result.cum] keeps the input's cumulative metre at every
 * original vertex (added points get a metre interpolated between their
 * neighbours). So the total length is unchanged and every metre-addressed
 * thing built on the line — the level runs, the speed-colour stops, the
 * clipped stretches and the turn-arrow sections — lands in exactly the same
 * place on the smoothed line as on the raw one. The raw line and its metres
 * stay the source for snapping, progress and the camera; only the drawn
 * geometry is smoothed.
 *
 * Pure Kotlin (only kotlin.math), unit-tested.
 */
object RouteSmoothing {
    /** The smoothed line and a cumulative-metre array of the same length (see the class note on metres). */
    class Result(val line: List<LngLat>, val cum: DoubleArray)

    /** A joint that bends less than this (degrees) is effectively straight: nothing to round. */
    const val FLAT_DEG = 3.0

    /** A joint sharper than this (degrees) is a real corner and is kept crisp, not rounded. */
    const val SHARP_DEG = 60.0

    /** Added points aim to leave no residual kink larger than this (degrees) between output segments. */
    const val TARGET_DEG = 12.0

    /** A segment shorter than this (metres) is never subdivided: too short to show a facet. */
    const val MIN_SEG_M = 12.0

    /** At most this many points are added to any one segment. */
    const val MAX_PER_SEG = 6

    /** Hard ceiling on the points added to a whole route, so the GeoJSON cannot bloat. */
    const val MAX_ADDED = 400

    private const val RAD = Math.PI / 180.0

    /**
     * [line] with its corners rounded (see the class note), and a parallel
     * cumulative-metre array. [cum] is the line's cumulative metres
     * ([org.orbitmaps.app.geo.cumulative]). Returns the input unchanged (in a
     * fresh [Result]) when there is nothing to smooth: fewer than three
     * points, or [cum] not matching [line].
     */
    fun smooth(line: List<LngLat>, cum: DoubleArray): Result {
        val n = line.size
        if (n < 3 || cum.size != n) return Result(line, cum)

        // Turn angle (degrees, 0 = straight) at each vertex; 0 at the two ends.
        val bendAt = DoubleArray(n)
        for (i in 1 until n - 1) bendAt[i] = turnDegrees(line[i - 1], line[i], line[i + 1])

        // Points to add to each segment, before the route-wide cap.
        val add = IntArray(n - 1)
        var total = 0
        for (i in 0 until n - 1) {
            val bend = maxOf(bendAt[i], bendAt[i + 1])
            val segLen = cum[i + 1] - cum[i]
            val m = when {
                bend < FLAT_DEG -> 0
                bend >= SHARP_DEG -> 0
                segLen < MIN_SEG_M -> 0
                else -> (bend / TARGET_DEG).roundToInt().coerceIn(1, MAX_PER_SEG)
            }
            add[i] = m
            total += m
        }
        if (total == 0) return Result(line, cum)

        // Cap the route's added points, scaling each segment down evenly.
        if (total > MAX_ADDED) {
            val k = MAX_ADDED.toDouble() / total
            total = 0
            for (i in add.indices) {
                add[i] = (add[i] * k).toInt().coerceAtMost(MAX_PER_SEG)
                total += add[i]
            }
            if (total == 0) return Result(line, cum)
        }

        val outLine = ArrayList<LngLat>(n + total)
        val outCum = ArrayList<Double>(n + total)
        outLine.add(line[0])
        outCum.add(cum[0])
        for (i in 0 until n - 1) {
            val m = add[i]
            if (m > 0) {
                val p0 = line[(i - 1).coerceAtLeast(0)]
                val p1 = line[i]
                val p2 = line[i + 1]
                val p3 = line[(i + 2).coerceAtMost(n - 1)]
                val samples = catmullRom(p0, p1, p2, p3, m, reflectStart = i == 0, reflectEnd = i + 2 > n - 1)
                val d0 = cum[i]
                val dSeg = cum[i + 1] - cum[i]
                for (j in samples.indices) {
                    outLine.add(samples[j])
                    outCum.add(d0 + dSeg * (j + 1) / (m + 1))
                }
            }
            outLine.add(line[i + 1])
            outCum.add(cum[i + 1])
        }
        return Result(outLine, outCum.toDoubleArray())
    }

    /** Turn angle at [v] (degrees, 0 = straight, 180 = reversal), in a local metre frame; 0 if a leg is degenerate. */
    private fun turnDegrees(a: LngLat, v: LngLat, b: LngLat): Double {
        val kx = 111_320.0 * cos(v.lat * RAD)
        val ky = 110_540.0
        val ax = wrapLon(a.lon - v.lon) * kx
        val ay = (a.lat - v.lat) * ky
        val bx = wrapLon(b.lon - v.lon) * kx
        val by = (b.lat - v.lat) * ky
        // Incoming direction is v - a = -(a - v); outgoing is b - v.
        val d1x = -ax
        val d1y = -ay
        if (hypot(d1x, d1y) < 1e-6 || hypot(bx, by) < 1e-6) return 0.0
        val cross = d1x * by - d1y * bx
        val dot = d1x * bx + d1y * by
        return abs(atan2(cross, dot)) / RAD
    }

    /**
     * [m] points strictly between [p1] and [p2] on the centripetal Catmull-Rom
     * spline through [p0]..[p3], in a local metre frame around [p1]. At the
     * line's ends the missing neighbour is reflected ([reflectStart],
     * [reflectEnd]) so the end has a natural tangent. Each point is clamped to
     * its segment's span (no backtracking) and to a bounded offset from the
     * chord (overshoot control).
     */
    private fun catmullRom(
        p0: LngLat,
        p1: LngLat,
        p2: LngLat,
        p3: LngLat,
        m: Int,
        reflectStart: Boolean,
        reflectEnd: Boolean,
    ): List<LngLat> {
        val kx = 111_320.0 * cos(p1.lat * RAD)
        val ky = 110_540.0
        val lon1 = p1.lon
        val lat1 = p1.lat
        fun x(p: LngLat) = wrapLon(p.lon - lon1) * kx
        fun y(p: LngLat) = (p.lat - lat1) * ky

        val x1 = 0.0
        val y1 = 0.0
        val x2 = x(p2)
        val y2 = y(p2)
        // Reflected phantom neighbours at the ends: 2*P1 - P2 and 2*P2 - P1.
        val x0 = if (reflectStart) 2 * x1 - x2 else x(p0)
        val y0 = if (reflectStart) 2 * y1 - y2 else y(p0)
        val x3 = if (reflectEnd) 2 * x2 - x1 else x(p3)
        val y3 = if (reflectEnd) 2 * y2 - y1 else y(p3)

        // Centripetal knots (alpha = 1/2), each leg floored so a repeated point can't divide by zero.
        val t0 = 0.0
        val t1 = t0 + knot(x1 - x0, y1 - y0)
        val t2 = t1 + knot(x2 - x1, y2 - y1)
        val t3 = t2 + knot(x3 - x2, y3 - y2)

        val chord = hypot(x2 - x1, y2 - y1)
        val ux = if (chord > 0) (x2 - x1) / chord else 1.0
        val uy = if (chord > 0) (y2 - y1) / chord else 0.0
        val maxPerp = chord * OVERSHOOT_FRAC

        val out = ArrayList<LngLat>(m)
        for (j in 1..m) {
            val u = j.toDouble() / (m + 1)
            val t = t1 + u * (t2 - t1)
            val a1x = lerp(x0, x1, t0, t1, t); val a1y = lerp(y0, y1, t0, t1, t)
            val a2x = lerp(x1, x2, t1, t2, t); val a2y = lerp(y1, y2, t1, t2, t)
            val a3x = lerp(x2, x3, t2, t3, t); val a3y = lerp(y2, y3, t2, t3, t)
            val b1x = lerp(a1x, a2x, t0, t2, t); val b1y = lerp(a1y, a2y, t0, t2, t)
            val b2x = lerp(a2x, a3x, t1, t3, t); val b2y = lerp(a2y, a3y, t1, t3, t)
            var cx = lerp(b1x, b2x, t1, t2, t)
            var cy = lerp(b1y, b2y, t1, t2, t)
            // Decompose onto the chord and clamp: along stays within the segment, offset stays bounded.
            val along = (cx * ux + cy * uy).coerceIn(0.0, chord)
            val perp = (cx * uy - cy * ux).coerceIn(-maxPerp, maxPerp)
            cx = along * ux + perp * uy
            cy = along * uy - perp * ux
            out.add(LngLat(wrapLon(lon1 + cx / kx), lat1 + cy / ky))
        }
        return out
    }

    /** How far past the chord's ends a sampled point may sit, as a share of the chord length. */
    private const val OVERSHOOT_FRAC = 0.5

    /** One centripetal knot step: distance^(1/2), floored so a zero leg does not stall the spline. */
    private fun knot(dx: Double, dy: Double): Double = sqrt(hypot(dx, dy)).coerceAtLeast(1e-4)

    /** Linear blend from [a] at [ta] to [b] at [tb], evaluated at [t] (no-op when the knots coincide). */
    private fun lerp(a: Double, b: Double, ta: Double, tb: Double, t: Double): Double {
        if (tb <= ta) return a
        val f = (t - ta) / (tb - ta)
        return a + (b - a) * f
    }

    /** A longitude delta wrapped to (-180, 180], so a leg across the anti-meridian keeps its true, short length. */
    private fun wrapLon(dLon: Double): Double {
        var d = dLon
        while (d > 180.0) d -= 360.0
        while (d <= -180.0) d += 360.0
        return d
    }
}
