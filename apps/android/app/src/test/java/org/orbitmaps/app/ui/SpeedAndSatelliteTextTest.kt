package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.junit.Test

/** The pure helpers behind the rich satellite panel and the speed cluster. */
class SpeedAndSatelliteTextTest {
    // ---- Satellite panel / summary text -------------------------------------

    @Test
    fun systemsLineJoinsPresentSystemsInOrder() {
        assertEquals(
            "NavIC · GPS · Galileo · BeiDou · GLONASS",
            Satellites.systemsLine(listOf("NavIC", "GPS", "Galileo", "BeiDou", "GLONASS")),
        )
        assertEquals("GPS", Satellites.systemsLine(listOf("GPS")))
        assertEquals("", Satellites.systemsLine(emptyList()))
    }

    @Test
    fun usingSummaryNamesNavicOnlyWhenItContributes() {
        // NavIC overhead and in the fix: the trust cue is appended.
        assertEquals("Using 17 of 24 satellites · 5 NavIC", Satellites.usingSummary(17, 24, 5))
        // No NavIC contributing: never implied (the honest-cue rule).
        assertEquals("Using 8 of 11 satellites", Satellites.usingSummary(8, 11, 0))
    }

    // ---- Speed circle: arc fraction, cap, trip average, distance left --------------------

    @Test
    fun arcCapIsTheLimitWhenKnownElseAnOpenRoadMax() {
        assertEquals(50, SpeedCluster.speedCap(50, imperial = false))
        assertEquals(65, SpeedCluster.speedCap(65, imperial = true))
        // No limit: a sensible per-unit maximum so the arc still means something.
        assertEquals(130, SpeedCluster.speedCap(null, imperial = false))
        assertEquals(80, SpeedCluster.speedCap(null, imperial = true))
        // A degenerate zero limit falls back to the open-road max, never a zero cap.
        assertEquals(130, SpeedCluster.speedCap(0, imperial = false))
    }

    @Test
    fun arcFractionFillsWithSpeedAndCapsAtTheLimit() {
        assertEquals(0f, SpeedCluster.arcFraction(0, 50), 1e-6f)
        assertEquals(0.5f, SpeedCluster.arcFraction(25, 50), 1e-6f)
        assertEquals(1f, SpeedCluster.arcFraction(50, 50), 1e-6f)
        // Over the cap never overfills the ring.
        assertEquals(1f, SpeedCluster.arcFraction(72, 50), 1e-6f)
        // A guard against a bad cap.
        assertEquals(0f, SpeedCluster.arcFraction(40, 0), 1e-6f)
    }

    @Test
    fun averageSpeedIsTheTripDistanceOverTheTripTime() {
        // 10 km in 10 minutes = 60 km/h.
        assertEquals(60.0 / 3.6, SpeedCluster.averageMps(10_000.0, 600.0)!!, 1e-9)
        assertEquals("60", SpeedCluster.averageText(10_000.0, 600.0, Units(UnitSystem.METRIC)))
        assertEquals("37", SpeedCluster.averageText(10_000.0, 600.0, Units(UnitSystem.IMPERIAL)))
    }

    @Test
    fun averageSpeedHasNothingToSayAtTheStartOfATrip() {
        // Just started, standing still, or a bad value: a dash, never a division by zero.
        assertNull(SpeedCluster.averageMps(0.0, 0.0))
        assertNull(SpeedCluster.averageMps(50.0, 2.0))
        assertNull(SpeedCluster.averageMps(0.0, 600.0))
        assertNull(SpeedCluster.averageMps(Double.NaN, 600.0))
        assertNull(SpeedCluster.averageMps(1_000.0, Double.POSITIVE_INFINITY))
        assertEquals("—", SpeedCluster.averageText(0.0, 0.0, Units(UnitSystem.METRIC)))
    }

    @Test
    fun remainingDistanceIsRouteLengthMinusTravelledAndNeverNegative() {
        assertEquals(7_500.0, SpeedCluster.remainingM(10_000.0, 2_500.0)!!, 1e-9)
        assertEquals(0.0, SpeedCluster.remainingM(10_000.0, 10_400.0)!!, 1e-9)
        assertNull(SpeedCluster.remainingM(null, 100.0))
        assertNull(SpeedCluster.remainingM(10_000.0, null))
        assertNull(SpeedCluster.remainingM(Double.NaN, 100.0))
    }
}
