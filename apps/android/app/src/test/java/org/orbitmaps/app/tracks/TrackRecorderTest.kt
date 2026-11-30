package org.orbitmaps.app.tracks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackRecorderTest {
    /** ~111 m north of the equator per 0.001 deg latitude. */
    private fun p(lat: Double, lon: Double, t: Long?) = TrackPoint(lat, lon, null, t)

    @Test
    fun keepsAPointOnlyWhenFarEnoughAndLongEnough() {
        val a = p(0.0, 0.0, 1000)
        // ~1.1 m away, 2 s later: too close.
        assertFalse(TrackFilter.keep(a, p(0.00001, 0.0, 3000)))
        // ~111 m away but only 0.5 s later: too soon.
        assertFalse(TrackFilter.keep(a, p(0.001, 0.0, 1500)))
        // ~111 m away and 2 s later: kept.
        assertTrue(TrackFilter.keep(a, p(0.001, 0.0, 3000)))
    }

    @Test
    fun withNoTimesDistanceAloneDecides() {
        val a = p(0.0, 0.0, null)
        assertFalse(TrackFilter.keep(a, p(0.00001, 0.0, null)))
        assertTrue(TrackFilter.keep(a, p(0.001, 0.0, null)))
    }

    @Test
    fun recordingThinsTheStreamAndMeasuresLength() {
        var r = Recording(RecordState.RECORDING, startedAt = 0)
        r = r.offer(p(0.0, 0.0, 0))
        r = r.offer(p(0.00001, 0.0, 500)) // dropped
        r = r.offer(p(0.001, 0.0, 2000)) // kept (~111 m, 2 s)
        r = r.offer(p(0.002, 0.0, 4000)) // kept
        assertEquals(3, r.pointCount)
        assertEquals(222.0, r.lengthM, 3.0)
    }

    @Test
    fun offerDoesNothingWhenNotRecording() {
        val stopped = Recording(RecordState.STOPPED, startedAt = 0, points = listOf(p(0.0, 0.0, 0)))
        assertEquals(stopped, stopped.offer(p(1.0, 1.0, 9999)))
    }

    @Test
    fun stoppedKeepsThePoints() {
        val r = Recording(RecordState.RECORDING, 0, listOf(p(0.0, 0.0, 0), p(0.001, 0.0, 2000)))
        val s = r.stopped()
        assertEquals(RecordState.STOPPED, s.state)
        assertEquals(2, s.pointCount)
    }
}
