package org.orbitmaps.app.location.fusion

import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.bearing
import org.orbitmaps.app.location.fusion.Scenarios.DELHI
import org.orbitmaps.app.location.fusion.Scenarios.fix
import org.orbitmaps.app.location.fusion.Scenarios.offset
import org.orbitmaps.app.location.fusion.Scenarios.towards
import java.util.Random
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Mumbai-like noisy urban-canyon drives where roads run close together: the car
 * stays on ONE road the whole time and the *shown* position must stay on it,
 * not hop to the road alongside it. Drives the whole [Positioner] pipeline as
 * the view model runs it while navigating.
 */
class RoadStabilityTest {
    private fun hint(p: LngLat, along: Double, off: Boolean = false) = Positioner.RouteHint(p, along, off)

    /** Signed metres of [shown] from the route (right of travel positive). */
    private fun lateral(route: RouteLine, shown: LngLat): Double {
        val proj = route.project(shown) ?: return 0.0
        val signed = angleDelta(route.bearingAt(proj.along, 0.0), bearing(proj.point, shown))
        return if (signed < 0) -proj.offsetM else proj.offsetM
    }

    private data class Run(val maxLateral: Double, val rmsLateral: Double, val flips: Int, val onWrongSide: Int, val n: Int) {
        override fun toString() = "maxLateral=${maxLateral.toInt()}m rms=${rmsLateral.toInt()}m flips=$flips wrongSide=$onWrongSide/$n"
    }

    /**
     * A straight dual carriageway running north; the car stays on the main
     * carriageway (the route). A neighbouring road sits [neighbourM] east. The
     * GPS has a steady multipath bias [biasM] east (towards it), ~[noiseM]
     * jitter, [accLow]–[accHigh] m accuracy, poor course (urban canyon), and an
     * outlier [outlierM] east every [outlierEvery]-th fix. Reports what the map
     * showed relative to the true road.
     */
    private fun drive(
        pos: Positioner,
        biasM: Double = 14.0,
        noiseM: Double = 8.0,
        accLow: Double = 15.0,
        accHigh: Double = 40.0,
        outlierM: Double = 48.0,
        outlierEvery: Int = 11,
        courseAccDeg: Double = 30.0,
        seed: Long = 7,
    ): Run {
        val route = Scenarios.straight(DELHI, 3_000.0, 0.0)
        val rnd = Random(seed)
        val v = 14.0
        var t = 0L
        var prevLat: Double? = null
        var maxLat = 0.0
        var sumSq = 0.0
        var flips = 0
        var wrong = 0
        var n = 0
        var along = 200.0
        for (i in 0..120) {
            val outlier = i > 0 && i % outlierEvery == 0
            val east = biasM + (if (outlier) outlierM else 0.0) + rnd.nextGaussian() * noiseM / 2
            // Multipath spikes often still report a confident accuracy, so the fix is believed and the car
            // is thrown off the line onto the neighbouring road.
            val acc = if (outlier) accLow else accLow + rnd.nextDouble() * (accHigh - accLow)
            val truth = towards(DELHI, 0.0, along)
            val p = offset(truth, east, rnd.nextGaussian() * noiseM / 2)
            // Poor course in the canyon: a wandering reading with a large stated accuracy.
            val course = (rnd.nextGaussian() * 25).let { if (it < 0) it + 360 else it }
            val shown = pos.update(
                fix(p, t, acc = acc, speed = v + rnd.nextGaussian() * 0.4, course = course, courseAcc = courseAccDeg),
                route,
                hint(truth, along),
            )
            val lat = lateral(route, shown.position)
            maxLat = maxOf(maxLat, abs(lat))
            sumSq += lat * lat
            n++
            if (abs(lat) > 12) wrong++
            prevLat?.let { if (abs(lat - it) > 15) flips++ }
            prevLat = lat
            t += 1000
            along += v
        }
        return Run(maxLat, sqrt(sumSq / n), flips, wrong, n)
    }

    @Test
    fun theShownCarStaysOnTheRoadBesideAServiceRoadUnderNoisyGps() {
        val r = drive(Positioner(), biasM = 16.0, outlierM = 50.0)
        // The true road is the route (lateral 0). A service road sits ~26 m east. The shown car must
        // stay on its road: never flung onto the far side, never flip-flopping between the two.
        assertTrue("service road: $r", r.maxLateral < 14 && r.flips == 0 && r.onWrongSide == 0)
    }

    @Test
    fun theShownCarStaysOnTheRoadWithARoadVeryCloseAlongsideUnderNoisyGps() {
        // Roads packed tight (an elevated road over a surface road, or a narrow service lane): ~18 m apart.
        val r = drive(Positioner(), biasM = 11.0, outlierM = 40.0, accLow = 12.0, accHigh = 34.0, seed = 19)
        assertTrue("tight pair: $r", r.maxLateral < 14 && r.flips == 0 && r.onWrongSide == 0)
    }
}
