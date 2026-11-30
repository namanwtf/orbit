package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** The pure helpers behind the rich satellite panel and the speed cluster. */
class SpeedAndSatelliteTextTest {
    // ---- Satellite table / summary text -------------------------------------

    @Test
    fun mhzIsOneDecimalOrDashWhenUnknown() {
        assertEquals("1575.4", Satellites.mhz(1575.42f))
        assertEquals("1176.5", Satellites.mhz(1176.46f))
        assertEquals("1602.0", Satellites.mhz(1602f))
        // The chip did not report a carrier frequency for this satellite.
        assertEquals("—", Satellites.mhz(null))
    }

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

    // ---- Speed cluster: arc fraction, cap, elapsed clock --------------------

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
    fun elapsedReadsAsAClock() {
        assertEquals("0:00", SpeedCluster.elapsed(0.0))
        assertEquals("0:09", SpeedCluster.elapsed(9.0))
        assertEquals("12:34", SpeedCluster.elapsed(754.0))
        assertEquals("59:59", SpeedCluster.elapsed(3599.0))
        assertEquals("1:00:00", SpeedCluster.elapsed(3600.0))
        assertEquals("1:01:05", SpeedCluster.elapsed(3665.0))
        // Never negative.
        assertEquals("0:00", SpeedCluster.elapsed(-5.0))
    }
}
