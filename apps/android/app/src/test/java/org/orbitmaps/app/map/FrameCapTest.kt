package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Test
import org.orbitmaps.app.nav.TravelMode

/** The map's frame cap per screen state (map/FrameCap). */
class FrameCapTest {
    private fun cap(navigating: Boolean = false, mode: TravelMode = TravelMode.DRIVE, freeDrive: Boolean = false, compact: Boolean = false, saver: Boolean = false) =
        FrameCap.maxFps(navigating, mode, freeDrive, compact, saver)

    @Test
    fun freeDriveDrawsAtTheCarTripsCapNotBrowsings() {
        // The free drive's follow camera glides without a pause while the car moves, so the cap is
        // its frame rate: 30 like a car trip (was browsing's 60), 20 in battery saver (was 30).
        assertEquals(30, cap(freeDrive = true))
        assertEquals(20, cap(freeDrive = true, saver = true))
        assertEquals(cap(navigating = true, mode = TravelMode.DRIVE), cap(freeDrive = true))
        // Whatever mode the trip planner was left on: a free drive is a drive.
        assertEquals(30, cap(freeDrive = true, mode = TravelMode.WALK))
    }

    @Test
    fun browsingAndTripsKeepTheirCaps() {
        assertEquals(60, cap())
        assertEquals(30, cap(saver = true))
        assertEquals(30, cap(navigating = true, mode = TravelMode.DRIVE))
        assertEquals(30, cap(navigating = true, mode = TravelMode.TWO_WHEELER))
        assertEquals(20, cap(navigating = true, mode = TravelMode.BIKE))
        assertEquals(15, cap(navigating = true, mode = TravelMode.WALK))
        assertEquals(20, cap(navigating = true, mode = TravelMode.DRIVE, saver = true))
        assertEquals(10, cap(navigating = true, mode = TravelMode.WALK, saver = true))
    }

    @Test
    fun theMiniMapWindowNeverDrawsFasterThan30() {
        assertEquals(30, cap(navigating = true, compact = true))
        assertEquals(20, cap(navigating = true, compact = true, saver = true))
        assertEquals(15, cap(navigating = true, mode = TravelMode.WALK, compact = true))
    }
}
