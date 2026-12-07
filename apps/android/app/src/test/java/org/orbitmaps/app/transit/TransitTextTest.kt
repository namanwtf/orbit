package org.orbitmaps.app.transit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.transit.PackFormatException
import org.orbitmaps.transit.PackTimeZoneException
import org.orbitmaps.transit.UnsupportedPackVersionException
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

class TransitTextTest {
    private val nairobi = ZoneId.of("Africa/Nairobi")
    private fun at(d: Int, h: Int, m: Int, zone: ZoneId = nairobi) = LocalDateTime.of(2026, 3, d, h, m).atZone(zone).toEpochSecond()

    @Test
    fun timesAfterMidnightCarryADayMarker() {
        val now = at(2, 23, 50)
        assertEquals("", TransitText.dayMarker(at(2, 23, 59), now, nairobi))
        assertEquals("+1", TransitText.dayMarker(at(3, 0, 5), now, nairobi))
        assertEquals("+2", TransitText.dayMarker(at(4, 0, 5), now, nairobi))
        assertEquals("-1", TransitText.dayMarker(at(1, 23, 0), now, nairobi))
        val clock: (Long) -> String = { "T" }
        assertEquals("T +1", TransitText.time(at(3, 0, 5), now, nairobi, clock))
        assertEquals("T", TransitText.time(at(2, 23, 55), now, nairobi, clock))
        // The day is the region's: 22:30 UTC on the 2nd is already the 3rd in Nairobi.
        val utcEvening = at(2, 22, 30, ZoneId.of("UTC"))
        assertEquals("+1", TransitText.dayMarker(utcEvening, at(2, 12, 0), nairobi))
    }

    @Test
    fun theRegionsZoneIsNamedOnlyWhenThePhoneKeepsAnotherTime() {
        val t = at(2, 8, 0)
        assertNull(TransitText.zoneLabel(nairobi, nairobi, t))
        // Another zone name with the same offset at that time: the clock reads the same, nothing to say.
        assertNull(TransitText.zoneLabel(nairobi, ZoneId.of("Europe/Moscow"), t))
        val label = TransitText.zoneLabel(nairobi, ZoneId.of("Europe/Berlin"), t)
        assertTrue(label, label == "EAT" || label == "UTC+3")
        val india = TransitText.zoneLabel(ZoneId.of("Asia/Kolkata"), ZoneId.of("UTC"), t)
        assertTrue(india, india == "IST" || india == "UTC+5:30")
        assertEquals("UTC-3", TransitText.zoneLabel(ZoneId.of("-03:00"), nairobi, t))
        assertEquals("UTC+5:45", TransitText.zoneLabel(ZoneId.of("+05:45"), nairobi, t))
    }

    @Test
    fun noStopInReachSaysWhichEnd() {
        assertEquals("No stop within 1 km of the start.", TransitText.noStopNear(false, true, "1 km"))
        assertEquals("No stop within 1 km of the destination.", TransitText.noStopNear(true, false, "1 km"))
        assertEquals("No stop within 1 km of the start or the destination.", TransitText.noStopNear(false, false, "1 km"))
        assertNull(TransitText.noStopNear(true, true, "1 km"))
        assertEquals("1 km", TransitText.reach(Units(UnitSystem.METRIC, "NL", locale = Locale.ROOT), 1000.0))
        assertEquals("0.6 mi", TransitText.reach(Units(UnitSystem.IMPERIAL, "US", locale = Locale.US), 1000.0))
    }

    @Test
    fun loadFailuresNeverAskForTheSameDownloadWhenItCannotHelp() {
        val newer = TransitText.loadFailure(UnsupportedPackVersionException(2, 1))
        assertEquals(TransitText.NEEDS_APP_UPDATE, newer.reason)
        assertEquals(FailAction.NONE, newer.action)
        val older = TransitText.loadFailure(UnsupportedPackVersionException(0, 1))
        assertEquals(TransitText.NEEDS_PACK_UPDATE, older.reason)
        assertEquals(FailAction.CHECK_FOR_UPDATE, older.action)
        val noZone = TransitText.loadFailure(PackTimeZoneException(null, false, "none"))
        assertEquals(TransitText.NO_TIME_ZONE, noZone.reason)
        assertEquals(FailAction.CHECK_FOR_UPDATE, noZone.action)
        val newZone = TransitText.loadFailure(PackTimeZoneException("America/Ciudad_Juarez", true, "unknown"))
        assertTrue(newZone.reason.contains("America/Ciudad_Juarez"))
        assertEquals(FailAction.NONE, newZone.action)
        assertEquals(FailAction.NONE, TransitText.loadFailure(OutOfMemoryError()).action)
        assertEquals(TransitText.TOO_LARGE, TransitText.loadFailure(OutOfMemoryError()).reason)
        val damaged = TransitText.loadFailure(PackFormatException("section 'STOP' is corrupt"))
        assertEquals(TransitController.READ_FAILED, damaged.reason)
        assertEquals(FailAction.TRY_AGAIN, damaged.action)
        for (f in listOf(newer, older, noZone, newZone)) assertFalse(f.reason, f.reason.contains("Download it again"))
    }
}
