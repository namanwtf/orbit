package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The on-device learned rider pace ([RiderSpeedProfile]): a per-mode, per-speed-band EWMA of the
 * rider's speed against the road's planned speed, with sample rejection, clamping and a compact
 * serialized form. All on the phone, from the GPS speeds navigation already reads — no traffic feed.
 */
class RiderSpeedProfileTest {
    /** A ~50 km/h road (13.9 m/s planned) is the common baseline; 50 km/h lands in band 2 (40–60). */
    private val roadKmh = 50.0
    private val plannedMps = roadKmh / 3.6

    @Test
    fun coldStartIsNeutral() {
        assertEquals(1.0, RiderSpeedProfile.EMPTY.ratioFor(TravelMode.DRIVE, roadKmh), 1e-9)
        assertEquals(1.0, AdaptiveEta.durationScale(TravelMode.DRIVE, listOf(AdaptiveEta.Segment(1_000.0, roadKmh)), RiderSpeedProfile.EMPTY), 1e-9)
    }

    @Test
    fun theFirstSampleSetsTheBandThenLaterOnesEaseIn() {
        // Riding at 1.2x the planned speed: the first accepted sample sets the band straight to 1.2.
        val afterOne = RiderSpeedProfile.EMPTY.observe(TravelMode.DRIVE, roadKmh, plannedMps * 1.2, distanceM = 200.0, dtS = 12.0)
        assertEquals(1.2, afterOne.ratioFor(TravelMode.DRIVE, roadKmh), 1e-9)

        // A single opposite sample now only eases the band, it does not jump back.
        val afterTwo = afterOne.observe(TravelMode.DRIVE, roadKmh, plannedMps * 0.8, distanceM = 200.0, dtS = 18.0)
        assertTrue("eased below 1.2", afterTwo.ratioFor(TravelMode.DRIVE, roadKmh) < 1.2)
        assertTrue("did not jump down to 0.8", afterTwo.ratioFor(TravelMode.DRIVE, roadKmh) > 0.8)
    }

    @Test
    fun aSustainedPaceConvergesToThatRatio() {
        var p = RiderSpeedProfile.EMPTY
        repeat(100) { p = p.observe(TravelMode.DRIVE, roadKmh, plannedMps * 1.3, distanceM = 200.0, dtS = 10.0) }
        assertEquals(1.3, p.ratioFor(TravelMode.DRIVE, roadKmh), 1e-6)
    }

    @Test
    fun ratiosAreClampedToTheBand() {
        // Driving at 4x the planned speed would read 4.0; it is clamped to the ceiling.
        var fast = RiderSpeedProfile.EMPTY
        repeat(100) { fast = fast.observe(TravelMode.DRIVE, roadKmh, plannedMps * 2.0, distanceM = 200.0, dtS = 10.0) }
        assertTrue(fast.ratioFor(TravelMode.DRIVE, roadKmh) <= RiderSpeedProfile.MAX_RATIO + 1e-9)
        assertEquals(RiderSpeedProfile.MAX_RATIO, fast.ratioFor(TravelMode.DRIVE, roadKmh), 1e-6)

        // A genuine slow crawl (0.3x, still above the stop cutoff) clamps to the floor, never lower.
        var slow = RiderSpeedProfile.EMPTY
        repeat(100) { slow = slow.observe(TravelMode.DRIVE, roadKmh, plannedMps * 0.3, distanceM = 200.0, dtS = 30.0) }
        assertEquals(RiderSpeedProfile.MIN_RATIO, slow.ratioFor(TravelMode.DRIVE, roadKmh), 1e-6)
    }

    @Test
    fun stationaryAndCrawlingSamplesAreRejected() {
        // Standing at a light on a 50 km/h road: dropped, so a red light never teaches "slow".
        assertFalse(RiderSpeedProfile.accepts(roadKmh, observedMps = 0.0, distanceM = 0.0, dtS = 5.0))
        assertFalse(RiderSpeedProfile.accepts(roadKmh, observedMps = 0.4, distanceM = 2.0, dtS = 5.0))
        // Below the stop fraction of the road's speed is a crawl, not a pace.
        assertFalse(RiderSpeedProfile.accepts(roadKmh, observedMps = plannedMps * 0.1, distanceM = 20.0, dtS = 5.0))
        // A stored profile is unchanged by a rejected sample.
        val p = RiderSpeedProfile.EMPTY.observe(TravelMode.DRIVE, roadKmh, 0.0, distanceM = 0.0, dtS = 5.0)
        assertEquals(RiderSpeedProfile.EMPTY, p)
    }

    @Test
    fun gpsGlitchesAndTeleportsAreRejected() {
        assertFalse("absurd speed", RiderSpeedProfile.accepts(roadKmh, observedMps = 120.0, distanceM = 400.0, dtS = 3.0))
        assertFalse("teleport vs road", RiderSpeedProfile.accepts(roadKmh, observedMps = plannedMps * 4.0, distanceM = 400.0, dtS = 3.0))
        assertFalse("too little distance", RiderSpeedProfile.accepts(roadKmh, observedMps = plannedMps, distanceM = 1.0, dtS = 5.0))
        assertFalse("too little time", RiderSpeedProfile.accepts(roadKmh, observedMps = plannedMps, distanceM = 50.0, dtS = 0.2))
        assertFalse("no expected speed", RiderSpeedProfile.accepts(0.0, observedMps = plannedMps, distanceM = 50.0, dtS = 5.0))
        assertFalse("not finite", RiderSpeedProfile.accepts(Double.NaN, observedMps = plannedMps, distanceM = 50.0, dtS = 5.0))
    }

    @Test
    fun aNormalPaceSampleIsAccepted() {
        assertTrue(RiderSpeedProfile.accepts(roadKmh, observedMps = plannedMps, distanceM = 50.0, dtS = 4.0))
        // Walking at its own pace (≈1.4 m/s on a ≈5 km/h path) is a valid sample, not a "stop".
        assertTrue(RiderSpeedProfile.accepts(5.0, observedMps = 1.4, distanceM = 15.0, dtS = 10.0))
    }

    @Test
    fun bandsAreSplitByExpectedSpeed() {
        assertEquals(0, RiderSpeedProfile.bandOf(20.0))
        assertEquals(1, RiderSpeedProfile.bandOf(30.0))
        assertEquals(2, RiderSpeedProfile.bandOf(50.0))
        assertEquals(3, RiderSpeedProfile.bandOf(80.0))
        assertEquals(4, RiderSpeedProfile.bandOf(110.0))
    }

    @Test
    fun modesAndBandsAreLearnedApart() {
        var p = RiderSpeedProfile.EMPTY
        // Quick on the motorway by car, slow on city streets by scooter.
        p = p.observe(TravelMode.DRIVE, 100.0, 100.0 / 3.6 * 1.1, distanceM = 400.0, dtS = 12.0)
        p = p.observe(TravelMode.TWO_WHEELER, 30.0, 30.0 / 3.6 * 0.7, distanceM = 100.0, dtS = 15.0)
        assertEquals(1.1, p.ratioFor(TravelMode.DRIVE, 100.0), 1e-9)
        assertEquals(0.7, p.ratioFor(TravelMode.TWO_WHEELER, 30.0), 1e-9)
        // No bleed across modes or bands.
        assertEquals(1.0, p.ratioFor(TravelMode.TWO_WHEELER, 100.0), 1e-9)
        assertEquals(1.0, p.ratioFor(TravelMode.DRIVE, 30.0), 1e-9)
    }

    @Test
    fun serializeThenParseRoundTrips() {
        var p = RiderSpeedProfile.EMPTY
        p = p.observe(TravelMode.DRIVE, 100.0, 100.0 / 3.6 * 1.1, distanceM = 400.0, dtS = 12.0)
        p = p.observe(TravelMode.DRIVE, 50.0, 50.0 / 3.6 * 0.9, distanceM = 200.0, dtS = 16.0)
        p = p.observe(TravelMode.TWO_WHEELER, 30.0, 30.0 / 3.6 * 0.8, distanceM = 100.0, dtS = 15.0)
        val restored = RiderSpeedProfile.parse(p.serialize())
        assertEquals(p.ratioFor(TravelMode.DRIVE, 100.0), restored.ratioFor(TravelMode.DRIVE, 100.0), 1e-4)
        assertEquals(p.ratioFor(TravelMode.DRIVE, 50.0), restored.ratioFor(TravelMode.DRIVE, 50.0), 1e-4)
        assertEquals(p.ratioFor(TravelMode.TWO_WHEELER, 30.0), restored.ratioFor(TravelMode.TWO_WHEELER, 30.0), 1e-4)
        assertNotEquals("", p.serialize())
    }

    @Test
    fun parseToleratesMissingAndDamagedValues() {
        assertEquals(RiderSpeedProfile.EMPTY, RiderSpeedProfile.parse(null))
        assertEquals(RiderSpeedProfile.EMPTY, RiderSpeedProfile.parse(""))
        assertEquals(RiderSpeedProfile.EMPTY, RiderSpeedProfile.parse("garbage;;NOPE:x=y@z"))
        // A stored ratio beyond the band is clamped back on read, so a corrupt file can never over-correct.
        val clamped = RiderSpeedProfile.parse("DRIVE:2=9.9@3")
        assertEquals(RiderSpeedProfile.MAX_RATIO, clamped.ratioFor(TravelMode.DRIVE, 50.0), 1e-9)
    }
}
