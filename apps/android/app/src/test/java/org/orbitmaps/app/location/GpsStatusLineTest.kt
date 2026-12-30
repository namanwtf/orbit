package org.orbitmaps.app.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The No GPS bar's GPS status line in plain words (location/GpsStatusLine). */
class GpsStatusLineTest {
    private val min = 60_000L
    private val t0 = 10_000_000L

    @Test
    fun searchingSinceOrbitOpenedWithSatellites() {
        val sky = GpsStatusLine.Sky(seen = 9, used = 0, strongestDbHz = 22.4f)
        assertEquals(
            "GPS: searching 3 min · no GPS fix since Orbit opened · 9 satellites seen, 0 used · strongest 22 dB-Hz",
            GpsStatusLine.text(gpsOn = true, requestSinceMs = t0, lastFixAtMs = null, sky = sky, nowMs = t0 + 3 * min + 20_000L),
        )
    }

    @Test
    fun searchingCountsFromTheLastFixWhenItCameLater() {
        val line = GpsStatusLine.text(true, requestSinceMs = t0, lastFixAtMs = t0 + 10 * min, sky = GpsStatusLine.Sky(1, 0, null), nowMs = t0 + 26 * min)
        assertEquals("GPS: searching 16 min · last GPS fix 16 min ago · 1 satellite seen, 0 used", line)
    }

    @Test
    fun offNotRunningAndNoReport() {
        assertEquals(GpsStatusLine.OFF, GpsStatusLine.text(false, t0, null, null, t0))
        assertEquals(GpsStatusLine.NOT_RUNNING, GpsStatusLine.text(true, null, null, null, t0))
        assertEquals("GPS: searching under 1 min · no GPS fix since Orbit opened · no satellite report yet", GpsStatusLine.text(true, t0, null, null, t0 + 30_000L))
        assertEquals(GpsStatusLine.NONE_SEEN, GpsStatusLine.skyText(GpsStatusLine.Sky(0, 0, null)))
    }

    @Test
    fun durations() {
        assertEquals("under 1 min", GpsStatusLine.duration(59_999L))
        assertEquals("1 min", GpsStatusLine.duration(min))
        assertEquals("2 h", GpsStatusLine.duration(120 * min))
        assertEquals("16 h 5 min", GpsStatusLine.duration(965 * min))
        assertEquals("under 1 min", GpsStatusLine.duration(-5L))
    }

    @Test
    fun theSkyFromASnapshot() {
        val s = GnssSnapshot(
            listOf(
                Satellite(Constellation.GPS, 3, 18f, 40f, 10f, usedInFix = false, carrierMHz = null),
                Satellite(Constellation.NAVIC, 5, 31.6f, 60f, 200f, usedInFix = true, carrierMHz = null),
                Satellite(Constellation.GALILEO, 11, 0f, 5f, 300f, usedInFix = false, carrierMHz = null),
            ),
        )
        assertEquals(GpsStatusLine.Sky(seen = 3, used = 1, strongestDbHz = 31.6f), GpsStatusLine.sky(s))
        assertEquals(GpsStatusLine.Sky(0, 0, null), GpsStatusLine.sky(GnssSnapshot(emptyList())))
    }

    @Test
    fun theNextChangeIsTheNextWholeMinute() {
        assertNull(GpsStatusLine.msUntilNextChange(null, null, t0))
        assertEquals(40_000L, GpsStatusLine.msUntilNextChange(t0, null, t0 + 3 * min + 20_000L))
        // The search counts from the later of the two; the fix's age turns at its own minute.
        assertEquals(15_000L, GpsStatusLine.msUntilNextChange(t0, t0 + 45_000L, t0 + 90_000L))
    }
}
