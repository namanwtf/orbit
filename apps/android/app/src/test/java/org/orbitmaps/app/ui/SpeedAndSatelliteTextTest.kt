package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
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

    private fun sig(c: Constellation, id: Int, cn0: Float, used: Boolean) = Satellite(c, id, cn0, 45f, 90f, used, null)

    @Test
    fun systemBarReadsTheSatellitesInTheFixNotTheWeakOnesInView() {
        // BeiDou: 19 used at a healthy 36 dB-Hz, 12 more in view but unused and weak (20 dB-Hz).
        val sats = List(19) { sig(Constellation.BEIDOU, it, 36f, true) } + List(12) { sig(Constellation.BEIDOU, it + 40, 20f, false) }
        val s = Satellites.systemSignal(sats)
        assertEquals(Satellites.strength(sig(Constellation.BEIDOU, 0, 36f, true)), s.strength, 0.001f)
        assertTrue("healthy, green", s.strength >= 0.6f)
        assertFalse(s.dim)
    }

    @Test
    fun systemBarWithNothingInTheFixIsLowAndDim() {
        val sats = listOf(sig(Constellation.GLONASS, 1, 24f, false), sig(Constellation.GLONASS, 2, 22f, false), sig(Constellation.GLONASS, 3, 18f, false))
        val s = Satellites.systemSignal(sats)
        // The two strongest in view (24 and 22 dB-Hz), drawn dim.
        assertEquals(((24f - 18f) / 27f + (22f - 18f) / 27f) / 2f, s.strength, 0.001f)
        assertTrue(s.dim)
        assertTrue(s.strength < 0.33f)
        assertEquals(0f, Satellites.systemSignal(emptyList()).strength, 0f)
    }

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
