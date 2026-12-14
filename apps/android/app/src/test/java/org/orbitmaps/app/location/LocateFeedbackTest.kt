package org.orbitmaps.app.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "Show my position" with no position says why (report F8). */
class LocateFeedbackTest {
    @Test
    fun eachCaseHasItsMessage() {
        // The system can still ask: its question is the answer.
        assertNull(LocateFeedback.message(hasPermission = false, canAsk = true, gpsOn = true))
        assertEquals(LocateFeedback.BLOCKED, LocateFeedback.message(hasPermission = false, canAsk = false, gpsOn = true))
        assertEquals(LocateFeedback.GPS_OFF, LocateFeedback.message(hasPermission = true, canAsk = true, gpsOn = false))
        assertEquals(LocateFeedback.SEARCHING, LocateFeedback.message(hasPermission = true, canAsk = true, gpsOn = true))
    }

    @Test
    fun anOldPositionSaysHowOldItIs() {
        val twoHours = 2 * 60 * 60 * 1_000L
        assertEquals(
            "Showing where you were 2 h ago. Waiting for GPS — indoors it may take a while; near a window or outside it is quicker.",
            LocateFeedback.stale(twoHours, gpsOn = true),
        )
        assertEquals(
            "Showing where you were 3 min ago. Location is turned off on this phone. Turn it on to see where you are now.",
            LocateFeedback.stale(3 * 60_000L + 10_000L, gpsOn = false),
        )
    }
}
