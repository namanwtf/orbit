package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.nav.CarScale

/** The compass ring's size math (ui/CompassRingMetrics): hugs the car and fits inside the cleared square. */
class CompassRingMetricsTest {
    @Test
    fun theRingRadiusIsTheBoxHalfLessTheLettersInset() {
        assertEquals(116 / 2f - 12f, CompassRingMetrics.ringRadiusDp(116), 0f)
        assertEquals(CompassRingMetrics.ringRadiusDp(COMPASS_RING_DP), COMPASS_RING_DP / 2f - CompassRingMetrics.LABEL_INSET_DP, 0f)
    }

    @Test
    fun theRingEncirclesTheCarWithoutSweepingFarPastIt() {
        val r = CompassRingMetrics.ringRadiusDp(COMPASS_RING_DP)
        // Outside the largest car sprite (its half-diagonal), so it reads as a ring around the car…
        assertTrue("the ring clears the car", r >= CarScale.MAX_DP / 2f)
        // …but tucked in close: well under the old 63 dp radius that read as a band beside the car.
        assertTrue("the ring hugs the car", r < 50f)
    }

    @Test
    fun theClearedSquareHoldsTheWholeRing() {
        val half = CompassRingMetrics.keepOutHalfDp(COMPASS_RING_DP)
        // The square each way is the ring box half plus a margin, so the ring box sits inside it.
        assertEquals(COMPASS_RING_DP / 2f + CompassRingMetrics.KEEPOUT_MARGIN_DP, half, 0f)
        assertTrue("the ring box fits inside the cleared square", half >= COMPASS_RING_DP / 2f)
    }
}
