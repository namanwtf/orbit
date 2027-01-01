package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpsSignalTest {
    @Test
    fun theSpeedIsLiveOnlyForAMeasuredCurrentFix() {
        // Simulating: always a live speed, whatever the GPS says.
        assertTrue(GpsSignal.speedLive(simulating = true, locationOff = true, lost = true))
        // A real trip: live only with location on and a recent fix.
        assertTrue(GpsSignal.speedLive(simulating = false, locationOff = false, lost = false))
        assertFalse(GpsSignal.speedLive(simulating = false, locationOff = false, lost = true))
        assertFalse(GpsSignal.speedLive(simulating = false, locationOff = true, lost = false))
    }

    @Test
    fun theMeterShowsTheCoastingEstimateWhileDeadReckoningButDashesOnATrueLoss() {
        // Live measured fix: shown.
        assertTrue(GpsSignal.speedShown(simulating = false, locationOff = false, lost = false, estimating = false))
        // Signal lost but still dead-reckoning (estimating): show the coasting estimate, not a dash.
        assertTrue(GpsSignal.speedShown(simulating = false, locationOff = false, lost = true, estimating = true))
        // A true loss — no fix, not even an estimated one: the dash.
        assertFalse(GpsSignal.speedShown(simulating = false, locationOff = false, lost = true, estimating = false))
        // Location switched off: nothing to show, even if a stale estimate lingers.
        assertFalse(GpsSignal.speedShown(simulating = false, locationOff = true, lost = true, estimating = true))
        // Simulating: always shown.
        assertTrue(GpsSignal.speedShown(simulating = true, locationOff = false, lost = true, estimating = false))
    }

    @Test
    fun theGpsLineReportsTheMostSpecificStateFirst() {
        assertEquals(GpsSignal.Line.NONE, GpsSignal.line(simulating = true, locationOff = true, lost = true, estimating = true))
        assertEquals(GpsSignal.Line.LOCATION_OFF, GpsSignal.line(simulating = false, locationOff = true, lost = true, estimating = true))
        // Estimating wins over lost: positions are being dead-reckoned right now.
        assertEquals(GpsSignal.Line.ESTIMATING, GpsSignal.line(simulating = false, locationOff = false, lost = true, estimating = true))
        assertEquals(GpsSignal.Line.LOST, GpsSignal.line(simulating = false, locationOff = false, lost = true, estimating = false))
        assertEquals(GpsSignal.Line.NONE, GpsSignal.line(simulating = false, locationOff = false, lost = false, estimating = false))
    }
}
