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

    private fun snapshot(used: Int, unused: Int, cn0: Float) = GnssSnapshot(
        List(used) { Satellite(Constellation.GPS, it + 1, cn0, 45f, 90f, true, null) } +
            List(unused) { Satellite(Constellation.BEIDOU, it + 40, cn0, 45f, 90f, false, null) },
    )

    @Test
    fun titleIsAPlainSignalQualityWordOrTheHonestState() {
        // Five satellites at a strong C/N0: top level.
        assertEquals("Strong signal", Satellites.title(false, snapshot(5, 2, 42f)))
        // Four satellites in the fix cap the level at three.
        assertEquals("Good signal", Satellites.title(false, snapshot(4, 0, 42f)))
        assertEquals("Fair signal", Satellites.title(false, snapshot(2, 3, 35f)))
        assertEquals("Weak signal", Satellites.title(false, snapshot(1, 3, 35f)))
        // In view but none used yet.
        assertEquals("Getting a fix…", Satellites.title(false, snapshot(0, 6, 35f)))
        assertEquals("Simulated drive — GPS is off", Satellites.title(true, snapshot(5, 0, 42f)))
        assertEquals("Finding satellites…", Satellites.title(false, null))
        assertEquals("Finding satellites…", Satellites.title(false, GnssSnapshot(emptyList())))
    }

    @Test
    fun titleNeverNamesASystem() {
        val snap = GnssSnapshot(listOf(sat(Constellation.NAVIC, 1, true), sat(Constellation.NAVIC, 2, true), sat(Constellation.GPS, 3, true)))
        val t = Satellites.title(false, snap)
        assertTrue(Constellation.values().none { t.contains(it.label) })
    }

    @Test
    fun positioningLineCountsFixingSatellitesAndNeverImpliesAFix() {
        assertEquals("12" to " satellites fixing your position", Satellites.positioningLine(12, 14))
        assertEquals("1" to " satellite fixing your position", Satellites.positioningLine(1, 4))
        // None in the fix yet: count those in view instead.
        assertEquals("4" to " satellites in view", Satellites.positioningLine(0, 4))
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
