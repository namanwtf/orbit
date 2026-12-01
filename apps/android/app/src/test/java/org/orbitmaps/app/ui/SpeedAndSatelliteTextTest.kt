package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.orbitmaps.app.location.Constellation
import org.orbitmaps.app.location.ConstellationCount
import org.orbitmaps.app.location.GnssSnapshot
import org.orbitmaps.app.location.Satellite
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

    private fun sat(c: Constellation, id: Int, used: Boolean, el: Float = 45f, az: Float = 90f) =
        Satellite(c, id, 35f, el, az, used, 1575.42f)

    @Test
    fun dominantIsMostUsedThenMostInView() {
        val counts = listOf(
            ConstellationCount(Constellation.GPS, inView = 9, used = 4),
            ConstellationCount(Constellation.BEIDOU, inView = 7, used = 6),
            ConstellationCount(Constellation.GALILEO, inView = 5, used = 6),
        )
        // BeiDou and Galileo tie on used; BeiDou has more in view.
        assertEquals(Constellation.BEIDOU, Satellites.dominant(counts)?.constellation)
        // None used: falls back to most in view.
        val none = listOf(ConstellationCount(Constellation.GPS, 3, 0), ConstellationCount(Constellation.NAVIC, 5, 0))
        assertEquals(Constellation.NAVIC, Satellites.dominant(none)?.constellation)
        assertNull(Satellites.dominant(emptyList()))
    }

    @Test
    fun titleNamesTheLeadingSystemOrTheHonestState() {
        val snap = GnssSnapshot(listOf(sat(Constellation.NAVIC, 1, true), sat(Constellation.NAVIC, 2, true), sat(Constellation.GPS, 3, true)))
        assertEquals("NavIC", Satellites.title(false, snap))
        assertEquals("Simulated drive — GPS is off", Satellites.title(true, snap))
        assertEquals("Looking for satellites…", Satellites.title(false, null))
        assertEquals("Looking for satellites…", Satellites.title(false, GnssSnapshot(emptyList())))
    }

    @Test
    fun positioningLineCountsFixingSatellitesAndNeverImpliesAFix() {
        assertEquals("12" to " BeiDou satellites fixing your position", Satellites.positioningLine(ConstellationCount(Constellation.BEIDOU, 14, 12)))
        assertEquals("1" to " GPS satellite fixing your position", Satellites.positioningLine(ConstellationCount(Constellation.GPS, 4, 1)))
        assertEquals("4" to " Galileo satellites in view", Satellites.positioningLine(ConstellationCount(Constellation.GALILEO, 4, 0)))
    }

    @Test
    fun globePointPutsHighSatellitesNearTheCentreAndLowOnesNearTheLimb() {
        val zenith = Satellites.globePoint(0f, 90f)
        val horizon = Satellites.globePoint(90f, 0f)
        val zr = Math.hypot(zenith.x.toDouble(), zenith.y.toDouble())
        val hr = Math.hypot(horizon.x.toDouble(), horizon.y.toDouble())
        assertTrue(zr < hr)
        assertTrue(zenith.front)
        // East is to the right, west to the left.
        assertTrue(Satellites.globePoint(90f, 20f).x > 0f)
        assertTrue(Satellites.globePoint(270f, 20f).x < 0f)
        // A low satellite in the north is on the far side of the globe.
        assertTrue(!Satellites.globePoint(0f, 5f).front)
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
