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
}
