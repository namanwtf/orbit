package org.orbitmaps.app.nav

import org.orbitmaps.app.geo.LngLat
import uniffi.ferrostar.RouteStep
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Which way a U-turn on the route actually turns.
 *
 * The router's step only says "uturn", not to which side, so the arrow used to follow the
 * driving side alone (right in left-hand traffic). Where a road has a turning loop or a
 * flyover ramp, the route can turn back the other way (a left U-turn in India), and the arrow
 * then pointed the wrong way. The route's own line says which way it bends.
 */
object UTurnSide {
    /** How far before and after the maneuver point the line is read. */
    const val WINDOW_M = 60.0

    /** Least lateral offset of the return leg, in metres, that says a side when the bends cancel out. */
    const val MIN_OFFSET_M = 1.0

    /**
     * True when the route turns back to the left at the U-turn, false to the right, null when
     * the line does not say (too short, or it reverses onto itself). [before] is the line up to the
     * maneuver (it ends there), [after] the line from it (it starts there).
     */
    fun toLeft(before: List<LngLat>, after: List<LngLat>): Boolean? {
        if (before.size < 2 || after.size < 2) return null
        val origin = after.first()
        val kx = cos(origin.lat * PI / 180) * M_PER_DEG
        fun xy(p: LngLat) = doubleArrayOf((p.lon - origin.lon) * kx, (p.lat - origin.lat) * M_PER_DEG)
        val pin = clip(before.reversed().map(::xy)).reversed()
        val pout = clip(after.map(::xy))
        if (pin.size < 2 || pout.size < 2) return null
        val path = pin + pout.drop(1)

        // Sum of the signed bends along the line: positive is counter-clockwise (to the left).
        var sum = 0.0
        var sharpest = 0.0
        var prev: Double? = null
        for (k in 1 until path.size) {
            val dx = path[k][0] - path[k - 1][0]
            val dy = path[k][1] - path[k - 1][1]
            if (hypot(dx, dy) < 0.01) continue
            val h = atan2(dy, dx)
            prev?.let {
                var d = h - it
                while (d > PI) d -= 2 * PI
                while (d <= -PI) d += 2 * PI
                sum += d
                sharpest = maxOf(sharpest, abs(d))
            }
            prev = h
        }
        // A single bend of nearly 180° could be read either way; otherwise the bends say it.
        if (abs(sum) >= PI / 2 && sharpest < SHARPEST_TRUSTED) return sum > 0

        // The return leg's side of the line driven up to the maneuver.
        val a = pin.first()
        val p = pin.last()
        val b = pout.last()
        val ix = p[0] - a[0]
        val iy = p[1] - a[1]
        val len = hypot(ix, iy)
        if (len < 1.0) return null
        val offset = (ix * (b[1] - p[1]) - iy * (b[0] - p[0])) / len
        return if (abs(offset) >= MIN_OFFSET_M) offset > 0 else null
    }

    /**
     * The side of the U-turn that ends [current] (the step driving up to it), from its line and the
     * line of [next] (the step that starts at it). Null when either is missing or the line does not say.
     */
    fun of(current: RouteStep?, next: RouteStep?): Boolean? {
        if (current == null || next == null) return null
        return toLeft(
            current.geometry.map { LngLat(it.lng, it.lat) },
            next.geometry.map { LngLat(it.lng, it.lat) },
        )
    }

    /** The first [WINDOW_M] metres of [pts], cut at that distance. */
    private fun clip(pts: List<DoubleArray>): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        out += pts.first()
        var run = 0.0
        for (k in 1 until pts.size) {
            val a = pts[k - 1]
            val b = pts[k]
            val d = hypot(b[0] - a[0], b[1] - a[1])
            if (run + d >= WINDOW_M) {
                val f = if (d > 0) (WINDOW_M - run) / d else 0.0
                out += doubleArrayOf(a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f)
                return out
            }
            run += d
            out += b
        }
        return out
    }

    private const val M_PER_DEG = 111_320.0
    private const val SHARPEST_TRUSTED = 175.0 * PI / 180
}
