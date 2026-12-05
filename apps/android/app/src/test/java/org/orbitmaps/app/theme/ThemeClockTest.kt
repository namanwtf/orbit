package org.orbitmaps.app.theme

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The theme clock sleeps while the app is in the background and idle (battery; report: suspected, confirmed). */
class ThemeClockTest {
    @Test
    fun runsOnlyWhileTheMapCanBeSeen() {
        assertTrue(ThemeClock.runs(foreground = true, navigating = false, freeDriving = false))
        assertTrue(ThemeClock.runs(foreground = false, navigating = true, freeDriving = false))
        assertTrue(ThemeClock.runs(foreground = false, navigating = false, freeDriving = true))
        assertFalse(ThemeClock.runs(foreground = false, navigating = false, freeDriving = false))
    }
}
