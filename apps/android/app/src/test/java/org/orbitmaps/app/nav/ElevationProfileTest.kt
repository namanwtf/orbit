package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ElevationProfileTest {
    private fun dist(n: Int, step: Double = 100.0) = DoubleArray(n) { it * step }

    @Test
    fun aSteadyClimbIsAllAscentAndNoDescent() {
        // 0,10,20,30,40 m over 400 m.
        val ele = doubleArrayOf(0.0, 10.0, 20.0, 30.0, 40.0)
        val p = ElevationProfile.of(dist(5), ele)!!
        assertEquals(40.0, p.ascentM, 1e-9)
        assertEquals(0.0, p.descentM, 1e-9)
        assertEquals(0.0, p.minM, 1e-9)
        assertEquals(40.0, p.maxM, 1e-9)
        assertEquals(40.0, p.reliefM, 1e-9)
        assertEquals(400.0, p.totalM, 1e-9)
    }

    @Test
    fun climbThenDropCountsBoth() {
        // up to 120, down to 100: net +20 but 20 up from 100→120... start 100, up to 130, down to 100.
        val ele = doubleArrayOf(100.0, 115.0, 130.0, 110.0, 100.0)
        val p = ElevationProfile.of(dist(5), ele)!!
        assertEquals(30.0, p.ascentM, 1e-9) // 100→130
        assertEquals(30.0, p.descentM, 1e-9) // 130→100
        assertEquals(100.0, p.minM, 1e-9)
        assertEquals(130.0, p.maxM, 1e-9)
    }

    @Test
    fun smallJitterBelowTheNoiseFloorIsIgnored() {
        // Oscillating ±1 m around 50: well under NOISE_M, so neither climb nor drop, and no chart (flat).
        val ele = doubleArrayOf(50.0, 51.0, 49.0, 50.5, 49.5, 50.0)
        assertEquals(0.0 to 0.0, ElevationProfile.climbAndDrop(ele))
        assertNull("a route with no real relief gets no chart", ElevationProfile.of(dist(6), ele))
    }

    @Test
    fun aRealClimbSurvivesJitterOnTopOfIt() {
        // 100 → 200 climb with 2 m dips (under NOISE_M) along the way: the climb is counted, the dips are not.
        val ele = doubleArrayOf(100.0, 105.0, 103.0, 150.0, 148.0, 200.0)
        val (asc, desc) = ElevationProfile.climbAndDrop(ele)
        assertEquals(100.0, asc, 1e-9)
        assertEquals(0.0, desc, 1e-9)
    }

    @Test
    fun deadbandDoesNotLoseAMoveThatLaterClearsIt() {
        // 0 → 2 (held, under 3) → 5: the whole 5 m is one climb from the reference 0.
        val (asc, desc) = ElevationProfile.climbAndDrop(doubleArrayOf(0.0, 2.0, 5.0))
        assertEquals(5.0, asc, 1e-9)
        assertEquals(0.0, desc, 1e-9)
    }

    @Test
    fun badInputGivesNoProfile() {
        assertNull(ElevationProfile.of(doubleArrayOf(0.0), doubleArrayOf(10.0))) // one point
        assertNull(ElevationProfile.of(dist(3), doubleArrayOf(0.0, 40.0))) // mismatched lengths
        assertNull(ElevationProfile.of(dist(2), doubleArrayOf(0.0, Double.NaN))) // non-finite
        assertNull(ElevationProfile.fromInterval(0.0, listOf(0.0, 50.0))) // non-positive interval
        assertNull(ElevationProfile.fromInterval(30.0, listOf(5.0))) // one point
    }

    @Test
    fun fromIntervalSpacesTheSamplesEvenly() {
        val p = ElevationProfile.fromInterval(30.0, listOf(0.0, 20.0, 40.0))!!
        assertEquals(listOf(0.0, 30.0, 60.0), p.samples.map { it.distanceM })
        assertEquals(40.0, p.ascentM, 1e-9)
        assertEquals(60.0, p.totalM, 1e-9)
    }

    @Test
    fun samplingCapsThePointsButKeepsTheEndsAndTheExtremes() {
        val n = 1000
        val ele = DoubleArray(n) { i ->
            // a smooth hill that peaks near the middle and dips near the end
            when {
                i == 700 -> 500.0 // the single highest point
                i == 900 -> -20.0 // the single lowest point
                else -> 100.0 + 50.0 * kotlin.math.sin(i / 80.0)
            }
        }
        val p = ElevationProfile.of(dist(n), ele)!!
        // Evenly-picked points, plus at most the two extremes.
        assertTrue("sample count is capped", p.samples.size <= ElevationProfile.MAX_SAMPLES + 2)
        assertEquals("first sample at the start", 0.0, p.samples.first().distanceM, 1e-9)
        assertEquals("last sample at the end", (n - 1) * 100.0, p.samples.last().distanceM, 1e-9)
        // Distances stay strictly increasing and in order.
        for (i in 1 until p.samples.size) {
            assertTrue("distances strictly increase", p.samples[i].distanceM > p.samples[i - 1].distanceM)
        }
        // The highest and lowest points of the whole route are represented among the samples.
        assertEquals(500.0, p.samples.maxOf { it.elevationM }, 1e-9)
        assertEquals(-20.0, p.samples.minOf { it.elevationM }, 1e-9)
        assertEquals(500.0, p.maxM, 1e-9)
        assertEquals(-20.0, p.minM, 1e-9)
    }

    @Test
    fun aShortRouteKeepsEveryPoint() {
        val ele = doubleArrayOf(0.0, 12.0, 4.0, 18.0)
        val p = ElevationProfile.of(dist(4), ele)!!
        assertEquals(4, p.samples.size)
        assertEquals(listOf(0.0, 100.0, 200.0, 300.0), p.samples.map { it.distanceM })
    }
}
