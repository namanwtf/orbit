package org.orbitmaps.app.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

class CruiseCadenceTest {
    private val t = CruiseTuning.NORMAL
    private val origin = LngLat(10.0, 50.0)

    /** [m] metres east of [origin]. */
    private fun east(m: Double) = LngLat(origin.lon + m / (111_195.0 * Math.cos(Math.toRadians(origin.lat))), origin.lat)

    private fun sample(at: LngLat, heading: Double? = 90.0, timeMs: Long) = CruiseCadence.Sample(at, heading, timeMs)

    @Test
    fun theFirstSampleWithAHeadingIsAlwaysDue() {
        assertTrue(CruiseCadence.due(null, sample(origin, 90.0, 0L), t))
    }

    @Test
    fun noHeadingIsNeverDue() {
        assertFalse(CruiseCadence.due(null, sample(origin, null, 0L), t))
        val far = sample(east(10_000.0), null, 1_000_000L)
        assertFalse(CruiseCadence.due(sample(origin, 90.0, 0L), far, t))
    }

    @Test
    fun theRateLimitBlocksARecomputeThatIsTooSoon() {
        val last = sample(origin, 90.0, 0L)
        // Far enough to move-trigger, but within the minimum interval: held off.
        val soon = sample(east(1_000.0), 90.0, t.minIntervalMs - 1)
        assertFalse(CruiseCadence.due(last, soon, t))
        val later = sample(east(1_000.0), 90.0, t.minIntervalMs)
        assertTrue(CruiseCadence.due(last, later, t))
    }

    @Test
    fun drivingFarEnoughIsDue() {
        val last = sample(origin, 90.0, 0L)
        val time = t.minIntervalMs + 1
        assertFalse(CruiseCadence.due(last, sample(east(t.recomputeM - 10.0), 90.0, time), t))
        assertTrue(CruiseCadence.due(last, sample(east(t.recomputeM + 10.0), 90.0, time), t))
    }

    @Test
    fun turningFarEnoughIsDueEvenWithoutMoving() {
        val last = sample(origin, 90.0, 0L)
        val time = t.minIntervalMs + 1
        assertFalse(CruiseCadence.due(last, sample(origin, 90.0 + t.recomputeTurnDeg - 2.0, time), t))
        assertTrue(CruiseCadence.due(last, sample(origin, 90.0 + t.recomputeTurnDeg + 2.0, time), t))
    }

    @Test
    fun batterySaverWidensTheThresholds() {
        val last = sample(origin, 90.0, 0L)
        // A move and an interval that recompute on mains power, but not in battery saver.
        val now = sample(east(120.0), 90.0, 3_000L)
        assertTrue(CruiseCadence.due(last, now, CruiseTuning.NORMAL))
        assertFalse(CruiseCadence.due(last, now, CruiseTuning.SAVER))
    }

    @Test
    fun saverTuningIsLeanerThanNormal() {
        assertTrue(CruiseTuning.SAVER.recomputeM > CruiseTuning.NORMAL.recomputeM)
        assertTrue(CruiseTuning.SAVER.minIntervalMs > CruiseTuning.NORMAL.minIntervalMs)
        assertTrue(CruiseTuning.SAVER.maxEssentials < CruiseTuning.NORMAL.maxEssentials)
        assertTrue(CruiseTuning.SAVER.exitRangeM <= CruiseTuning.NORMAL.exitRangeM)
        assertEquals(CruiseTuning.SAVER, CruiseTuning.of(batterySaver = true))
        assertEquals(CruiseTuning.NORMAL, CruiseTuning.of(batterySaver = false))
    }
}
