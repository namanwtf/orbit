package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Applying the learned rider pace to the shown ETA ([AdaptiveEta]): preview scaling (B), the live
 * seed (the start of [EtaCorrection]) and the rolling-speed blend (C). All on-device, no traffic data.
 */
class AdaptiveEtaTest {
    private val mode = TravelMode.DRIVE

    /** A rider who is learned to go 1.25x the planned speed on every band of this route. */
    private fun quickRider(): RiderSpeedProfile {
        var p = RiderSpeedProfile.EMPTY
        for (kmh in listOf(20.0, 30.0, 50.0, 80.0, 110.0)) {
            repeat(50) { p = p.observe(mode, kmh, kmh / 3.6 * 1.25, distanceM = 300.0, dtS = 10.0) }
        }
        return p
    }

    @Test
    fun coldProfileLeavesTheRoutersTimeUnchanged() {
        val segments = listOf(AdaptiveEta.Segment(5_000.0, 50.0), AdaptiveEta.Segment(10_000.0, 100.0))
        assertEquals(1.0, AdaptiveEta.durationScale(mode, segments, RiderSpeedProfile.EMPTY), 1e-9)
        assertEquals(1234.0, AdaptiveEta.scaledDurationS(1234.0, mode, segments, RiderSpeedProfile.EMPTY), 1e-9)
        assertEquals(1.0, AdaptiveEta.initialFactor(mode, segments, RiderSpeedProfile.EMPTY), 1e-9)
    }

    @Test
    fun aQuickRiderShortensThePreviewEta() {
        val segments = listOf(AdaptiveEta.Segment(5_000.0, 50.0), AdaptiveEta.Segment(10_000.0, 100.0))
        val scale = AdaptiveEta.durationScale(mode, segments, quickRider())
        // 1.25x the speed everywhere → 1/1.25 = 0.8 of the planned time.
        assertEquals(0.8, scale, 1e-6)
        assertEquals(800.0, AdaptiveEta.scaledDurationS(1000.0, mode, segments, quickRider()), 1e-6)
    }

    @Test
    fun theScaleIsWeightedByTimeSpentOnEachRoadClass() {
        // A slow rider only in the 30 km/h band; the route is almost all motorway, so the effect is small.
        var p = RiderSpeedProfile.EMPTY
        repeat(50) { p = p.observe(mode, 30.0, 30.0 / 3.6 * 0.6, distanceM = 150.0, dtS = 15.0) }
        val mostlyMotorway = listOf(AdaptiveEta.Segment(300.0, 30.0), AdaptiveEta.Segment(60_000.0, 100.0))
        val scale = AdaptiveEta.durationScale(mode, mostlyMotorway, p)
        assertTrue("slower than planned overall", scale > 1.0)
        assertTrue("but only a little, since the slow class is a sliver of the time", scale < 1.05)
    }

    @Test
    fun initialFactorIsClampedToTheLiveNudgeBand() {
        // A very slow city rider: the seed cannot exceed the live nudge's ceiling.
        var p = RiderSpeedProfile.EMPTY
        repeat(50) { p = p.observe(mode, 30.0, 30.0 / 3.6 * 0.5, distanceM = 150.0, dtS = 20.0) }
        val seed = AdaptiveEta.initialFactor(mode, listOf(AdaptiveEta.Segment(5_000.0, 30.0)), p)
        assertTrue(seed <= EtaCorrection.MAX_FACTOR + 1e-9)
        assertTrue(seed >= EtaCorrection.MIN_FACTOR - 1e-9)
    }

    @Test
    fun emptyOrUnusableSegmentsScaleByOne() {
        assertEquals(1.0, AdaptiveEta.durationScale(mode, emptyList(), quickRider()), 1e-9)
        assertEquals(1.0, AdaptiveEta.durationScale(mode, listOf(AdaptiveEta.Segment(0.0, 50.0), AdaptiveEta.Segment(100.0, 0.0)), quickRider()), 1e-9)
        assertEquals(-1.0, AdaptiveEta.scaledDurationS(-1.0, mode, emptyList(), quickRider()), 1e-9)
    }

    @Test
    fun blendMovesTheRemainderTowardTheRollingSpeed() {
        // Planned 600 s for 9 km left; the rider is doing 10 m/s → 900 s from speed → blended up toward it.
        val first = AdaptiveEta.blendedRemainingS(plannedRemainingS = 600.0, remainingM = 9_000.0, recentSpeedMps = 10.0, prevShownS = 0.0)
        assertTrue("above the planned 600", first > 600.0)
        assertTrue("below the raw 900", first < 900.0)
    }

    @Test
    fun blendConvergesAndIsStable() {
        // Sustained conditions: the shown value eases toward the steady blend, monotonically, without jumping.
        var shown = 0.0
        var last = Double.MAX_VALUE
        repeat(60) {
            val next = AdaptiveEta.blendedRemainingS(600.0, 9_000.0, 10.0, shown)
            if (shown > 0.0) assertTrue("no jump between fixes", kotlin.math.abs(next - shown) <= kotlin.math.abs(last))
            last = next - shown
            shown = next
        }
        val steady = (1.0 - AdaptiveEta.BLEND) * 600.0 + AdaptiveEta.BLEND * 900.0
        assertEquals(steady, shown, 1.0)
    }

    @Test
    fun aStandstillDoesNotBlowUpTheEta() {
        // Stopped at a light: the distance estimate (9000 / 0) is dropped, so the shown time is the planned one.
        assertEquals(600.0, AdaptiveEta.blendedRemainingS(600.0, 9_000.0, recentSpeedMps = 0.0, prevShownS = 0.0), 1e-9)
        assertEquals(600.0, AdaptiveEta.blendedRemainingS(600.0, 9_000.0, recentSpeedMps = 0.1, prevShownS = 0.0), 1e-9)
    }

    @Test
    fun aWildSpeedCannotDominate() {
        // An absurd rolling speed would read a near-zero remainder; it is clamped to the lower band (0.5x planned).
        val v = AdaptiveEta.blendedRemainingS(600.0, 9_000.0, recentSpeedMps = 500.0, prevShownS = 0.0)
        val floor = (1.0 - AdaptiveEta.BLEND) * 600.0 + AdaptiveEta.BLEND * (600.0 * AdaptiveEta.MIN_BAND)
        assertEquals(floor, v, 1e-9)
    }

    @Test
    fun unusablePlannedRemainderIsReturnedAsIs() {
        assertEquals(0.0, AdaptiveEta.blendedRemainingS(0.0, 9_000.0, 10.0, 0.0), 1e-9)
        assertTrue(AdaptiveEta.blendedRemainingS(Double.NaN, 9_000.0, 10.0, 0.0).isNaN())
    }
}
