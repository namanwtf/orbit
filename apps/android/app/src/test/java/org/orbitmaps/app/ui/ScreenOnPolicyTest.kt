package org.orbitmaps.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenOnPolicyTest {
    @Test
    fun onWhileGuiding() {
        assertTrue(ScreenOnPolicy.keepOn(navActive = true, arrived = false, freeDrive = false))
        assertTrue(ScreenOnPolicy.keepOn(navActive = false, arrived = false, freeDrive = true))
    }

    @Test
    fun releasedOnTheArrivalScreen() {
        // Arrived, the card waits for Done: the phone's own screen timeout applies again, so a phone
        // left in the mount does not keep its screen lit until someone comes back to tap Done.
        assertFalse(ScreenOnPolicy.keepOn(navActive = true, arrived = true, freeDrive = false))
    }

    @Test
    fun offWhileBrowsing() {
        assertFalse(ScreenOnPolicy.keepOn(navActive = false, arrived = false, freeDrive = false))
    }
}
