package org.orbitmaps.app.location.fusion

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import java.util.Random

/** Synthetic routes and fix sequences for the positioning tests (no device, no GPS). */
object Scenarios {
    /** Amsterdam (right-hand traffic, dense data). */
    val AMSTERDAM = LngLat(4.9, 52.37)

    /** Delhi NCR (left-hand traffic, sparse data). */
    val DELHI = LngLat(77.21, 28.61)

    /** Metres per degree on the sphere `haversine` uses. */
    private const val M_PER_DEG = 6_371_008.8 * PI / 180

    /** [p] moved [eastM] east and [northM] north (local flat approximation, on the same sphere as `haversine`). */
    fun offset(p: LngLat, eastM: Double, northM: Double): LngLat =
        LngLat(p.lon + eastM / (M_PER_DEG * cos(p.lat * PI / 180)), p.lat + northM / M_PER_DEG)

    /** [p] moved [m] metres towards [bearingDeg]. */
    fun towards(p: LngLat, bearingDeg: Double, m: Double): LngLat {
        val r = bearingDeg * PI / 180
        return offset(p, m * sin(r), m * cos(r))
    }

    private fun line(points: List<LngLat>, stepEnds: DoubleArray = DoubleArray(0)): RouteLine = RouteLine(points, cumulative(points), stepEnds)

    /** A straight road from [start] towards [bearingDeg], a vertex every 50 m, one step. */
    fun straight(start: LngLat = AMSTERDAM, lengthM: Double = 3_000.0, bearingDeg: Double = 0.0): RouteLine {
        val n = (lengthM / 50).toInt()
        val pts = (0..n).map { towards(start, bearingDeg, it * 50.0) }
        return line(pts, doubleArrayOf(cumulative(pts).last()))
    }

    /** North for [legM], then a right turn east for [legM]: two steps, the first ending at the turn. */
    fun lShaped(start: LngLat = AMSTERDAM, legM: Double = 1_000.0): RouteLine {
        val n = (legM / 50).toInt()
        val north = (0..n).map { towards(start, 0.0, it * 50.0) }
        val corner = north.last()
        val east = (1..n).map { towards(corner, 90.0, it * 50.0) }
        val pts = north + east
        val cum = cumulative(pts)
        return RouteLine(pts, cum, doubleArrayOf(cum[n], cum.last()))
    }

    /** Up a road and back down the same road (a turnaround route): two passes over the same points. */
    fun outAndBack(start: LngLat = AMSTERDAM, legM: Double = 500.0): RouteLine {
        val n = (legM / 50).toInt()
        val up = (0..n).map { towards(start, 0.0, it * 50.0) }
        val down = (n - 1 downTo 0).map { towards(start, 0.0, it * 50.0) }
        val pts = up + down
        val cum = cumulative(pts)
        return RouteLine(pts, cum, doubleArrayOf(cum[n], cum.last()))
    }

    fun fix(
        p: LngLat,
        t: Long,
        acc: Double? = 5.0,
        speed: Double? = null,
        course: Double? = null,
        courseAcc: Double? = null,
        estimated: Boolean = false,
    ) = Fix(p, t, acc, speed, course, courseAcc, estimated)

    /** Deterministic noise: a point within about [radiusM] of [p]. */
    fun jitter(rnd: Random, p: LngLat, radiusM: Double): LngLat =
        offset(p, rnd.nextGaussian() * radiusM / 2, rnd.nextGaussian() * radiusM / 2)
}
