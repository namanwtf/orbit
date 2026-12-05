package org.orbitmaps.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.orbitmaps.app.nav.TravelMode

/** "Walk back" to the car walks once; the next trip is in the mode the user had (report: suspected, confirmed). */
class WalkBackModeTest {
    @Test
    fun theModeFromBeforeComesBackOnce() {
        val w = WalkBackMode()
        assertEquals(TravelMode.WALK, w.begin(TravelMode.DRIVE))
        assertEquals(TravelMode.DRIVE, w.end())
        assertNull(w.end())
    }

    @Test
    fun aModeTheUserPicksStays() {
        val w = WalkBackMode()
        w.begin(TravelMode.DRIVE)
        w.userChose()
        assertNull(w.end())
    }

    @Test
    fun alreadyWalkingChangesNothing() {
        val w = WalkBackMode()
        assertEquals(TravelMode.WALK, w.begin(TravelMode.WALK))
        assertNull(w.end())
    }
}
