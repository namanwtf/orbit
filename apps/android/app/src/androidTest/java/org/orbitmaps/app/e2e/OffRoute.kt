package org.orbitmaps.app.e2e

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.pointAlong
import org.orbitmaps.app.geo.projectOnLine
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** One GPS fix the test feeds to the device: where, heading (degrees, null = unknown) and speed (m/s). */
data class TestFix(val position: LngLat, val bearing: Double?, val speedMps: Double)

/**
 * A drive that leaves the route: fixes along the route up to [departAtM], then
 * straight away from it (a wrong turn) for [awayM]. Planned from the route
 * geometry alone, so it works in any region and on either driving side.
 */
data class OffRoutePlan(
    val onRoute: List<TestFix>,
    val away: List<TestFix>,
    val departAtM: Double,
    /** Degrees added to the route's bearing at the departure point: +90 = to the right. */
    val turnDeg: Double,
    /** Length (m) of the straight drive away from the route. */
    val awayM: Double,
    /** Smallest distance (m) from the route of the away fixes past the first [OffRoute.GRACE_M]. */
    val minOffsetM: Double,
)

object OffRoute {
    /** Ferrostar counts a fix more than this far from the route as off route (NavigationEngine.controllerConfig). */
    const val DEVIATION_M = 50.0

    /** The first metres of the wrong turn may still be within [DEVIATION_M] of the route. */
    const val GRACE_M = 90.0

    /** Every away fix past [GRACE_M] must be at least this far from the route. */
    const val MIN_OFFSET_M = 70.0

    /** Destination of a point [distanceM] from [from] heading [bearingDeg] (local flat-earth step; fine for < 1 km). */
    fun offset(from: LngLat, bearingDeg: Double, distanceM: Double): LngLat {
        val a = bearingDeg * PI / 180
        val dLat = distanceM * cos(a) / 110_540.0
        val dLon = distanceM * sin(a) / (111_320.0 * cos(from.lat * PI / 180))
        return LngLat(from.lon + dLon, from.lat + dLat)
    }

    /** Fixes one second apart along [line] from [fromM] to [toM] at [speedMps]. */
    fun along(line: List<LngLat>, fromM: Double, toM: Double, speedMps: Double): List<TestFix> {
        if (line.size < 2 || toM <= fromM) return emptyList()
        val cum = cumulative(line)
        val end = toM.coerceAtMost(cum.last())
        val out = ArrayList<TestFix>()
        var d = fromM.coerceAtLeast(0.0)
        while (d <= end) {
            val (p, b) = pointAlong(line, cum, d)
            out.add(TestFix(p, b, speedMps))
            d += speedMps
        }
        return out
    }

    /** Fixes one second apart in a straight line from [from] heading [bearingDeg] for [distanceM]. */
    fun straight(from: LngLat, bearingDeg: Double, distanceM: Double, speedMps: Double): List<TestFix> {
        val n = (distanceM / speedMps).toInt().coerceAtLeast(1)
        return (1..n).map { i -> TestFix(offset(from, bearingDeg, i * speedMps), (bearingDeg + 360) % 360, speedMps) }
    }

    /** Distance (m) from [p] to the polyline [line]. */
    fun distanceTo(line: List<LngLat>, p: LngLat): Double = projectOnLine(line, cumulative(line), p).first

    /**
     * The first wrong turn, trying departure points [departures] (m along the
     * route) and right then left, whose away part stays clear of the route
     * (route bends can bring a straight line back to it). Null when the
     * route is too short or too twisted for any of them.
     */
    fun plan(
        line: List<LngLat>,
        speedMps: Double = 12.0,
        awayM: Double = 300.0,
        departures: List<Double> = listOf(250.0, 450.0, 700.0, 1000.0),
    ): OffRoutePlan? {
        if (line.size < 2) return null
        val cum = cumulative(line)
        for (at in departures) {
            // Leave enough route after the turn for a reroute to make sense.
            if (at + 300.0 > cum.last()) continue
            val (start, routeBearing) = pointAlong(line, cum, at)
            for (turn in listOf(90.0, -90.0)) {
                val away = straight(start, routeBearing + turn, awayM, speedMps)
                val checked = away.filterIndexed { i, _ -> (i + 1) * speedMps > GRACE_M }
                if (checked.isEmpty()) continue
                val minOff = checked.minOf { projectOnLine(line, cum, it.position).first }
                if (minOff >= MIN_OFFSET_M) {
                    return OffRoutePlan(along(line, 0.0, at, speedMps), away, at, turn, awayM, minOff)
                }
            }
        }
        return null
    }
}
