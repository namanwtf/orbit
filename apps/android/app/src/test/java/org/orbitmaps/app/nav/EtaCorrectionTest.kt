package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The display-only ETA self-correction ([EtaCorrection]): a congestion factor read from the car's
 * actual pace against the route's planned pace, damped, bounded, warmed up and decayed near the end.
 * A route planned at 20 m/s (10 000 m in 500 s) is the baseline throughout.
 */
class EtaCorrectionTest {
    private val lengthM = 10_000.0
    private val durationS = 500.0 // planned 20 m/s

    @Test
    fun freeFlowKeepsTheRoutersOwnTime() {
        // Driven at the planned pace: factor stays 1, the shown time is unchanged.
        val f = EtaCorrection.smoothed(1.0, lengthM, durationS, drivenM = 1_000.0, elapsedS = 50.0)
        assertEquals(1.0, f, 1e-9)
        assertEquals(600.0, EtaCorrection.correctedRemainingS(600.0, f, remainingM = 9_000.0, routeLengthM = lengthM), 1e-9)
    }

    @Test
    fun warmUpShowsNoCorrection() {
        // Too little driven AND too little time: held at the previous factor (1.0) however slow the pace reads.
        val f = EtaCorrection.smoothed(1.0, lengthM, durationS, drivenM = 200.0, elapsedS = 40.0)
        assertEquals(1.0, f, 1e-9)
    }

    @Test
    fun halfSpeedGrowsTheEtaButEasesRatherThanJumping() {
        // Observed 10 m/s against a planned 20: the reading is 2.0, but one fix only eases a sixth of the way.
        val afterOne = EtaCorrection.smoothed(1.0, lengthM, durationS, drivenM = 1_000.0, elapsedS = 100.0)
        assertTrue("eased above 1", afterOne > 1.0)
        assertTrue("did not jump to 2x", afterOne < 1.3)
        assertEquals(1.0 + EtaCorrection.ALPHA * (2.0 - 1.0), afterOne, 1e-9)

        // Sustained, it converges toward the 2.0 reading (within the bounds), never overshooting it.
        var f = 1.0
        repeat(100) { f = EtaCorrection.smoothed(f, lengthM, durationS, drivenM = 1_000.0, elapsedS = 100.0) }
        assertEquals(2.0, f, 0.01)
        assertTrue(f <= EtaCorrection.MAX_FACTOR)
    }

    @Test
    fun aVerySlowCrawlIsClampedToTheUpperBound() {
        // Observed ~1 m/s against planned 20 would read 20x; it is clamped, and the eased factor never passes MAX.
        var f = 1.0
        repeat(200) { f = EtaCorrection.smoothed(f, lengthM, durationS, drivenM = 1_000.0, elapsedS = 1_000.0) }
        assertEquals(EtaCorrection.MAX_FACTOR, f, 1e-6)
        assertTrue(f <= EtaCorrection.MAX_FACTOR)
    }

    @Test
    fun movingFasterThanPlannedIsClampedToTheLowerBound() {
        // Observed 40 m/s against planned 20 reads 0.5; clamped up to the floor, so the ETA is never cut too far.
        var f = 1.0
        repeat(200) { f = EtaCorrection.smoothed(f, lengthM, durationS, drivenM = 4_000.0, elapsedS = 100.0) }
        assertEquals(EtaCorrection.MIN_FACTOR, f, 1e-6)
        assertTrue(f >= EtaCorrection.MIN_FACTOR)
    }

    @Test
    fun unusableInputsHoldThePreviousFactor() {
        assertEquals(1.3, EtaCorrection.smoothed(1.3, 0.0, durationS, 1_000.0, 100.0), 1e-9)
        assertEquals(1.3, EtaCorrection.smoothed(1.3, lengthM, 0.0, 1_000.0, 100.0), 1e-9)
        assertEquals(1.3, EtaCorrection.smoothed(1.3, lengthM, durationS, 0.0, 100.0), 1e-9)
        assertEquals(1.3, EtaCorrection.smoothed(1.3, lengthM, durationS, 1_000.0, 0.0), 1e-9)
    }

    @Test
    fun theCorrectionIsFullEarlyAndDecaysToNothingAtArrival() {
        val factor = 2.0
        // Full strength while plenty of the route is left (through the first three quarters).
        assertEquals(2.0, EtaCorrection.displayFactor(factor, remainingM = lengthM, routeLengthM = lengthM), 1e-9)
        assertEquals(2.0, EtaCorrection.displayFactor(factor, remainingM = 2_500.0, routeLengthM = lengthM), 1e-9)
        // Then it tapers linearly over the final quarter…
        assertEquals(1.5, EtaCorrection.displayFactor(factor, remainingM = 1_250.0, routeLengthM = lengthM), 1e-9)
        // …down to no change at the destination.
        assertEquals(1.0, EtaCorrection.displayFactor(factor, remainingM = 0.0, routeLengthM = lengthM), 1e-9)
    }

    @Test
    fun correctedRemainingScalesByTheDisplayFactor() {
        // Mid-route, full strength: 600 s shown as 1 200 s.
        assertEquals(1_200.0, EtaCorrection.correctedRemainingS(600.0, 2.0, remainingM = 5_000.0, routeLengthM = lengthM), 1e-9)
        // Near the end, the same factor is faded: 60 s shown as 75 s (strength 0.25).
        assertEquals(75.0, EtaCorrection.correctedRemainingS(60.0, 2.0, remainingM = 625.0, routeLengthM = lengthM), 1e-9)
        // No usable route length, or no time left: the raw value is returned.
        assertEquals(600.0, EtaCorrection.correctedRemainingS(600.0, 2.0, remainingM = 5_000.0, routeLengthM = 0.0), 1e-9)
        assertEquals(0.0, EtaCorrection.correctedRemainingS(0.0, 2.0, remainingM = 5_000.0, routeLengthM = lengthM), 1e-9)
    }
}
