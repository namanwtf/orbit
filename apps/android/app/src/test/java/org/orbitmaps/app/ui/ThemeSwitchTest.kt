package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.map.MapTheme

class ThemeSwitchTest {
    @Test
    fun panelsKeepTheHeldThemeUntilTheMapHasDrawn() {
        assertEquals(MapTheme.DAY, ThemeSwitch.ui(wanted = MapTheme.NIGHT, held = MapTheme.DAY))
        assertEquals(MapTheme.NIGHT, ThemeSwitch.ui(wanted = MapTheme.NIGHT, held = null))
    }

    @Test
    fun onlyARealSwitchOverADrawnVisibleMapIsHeld() {
        assertTrue(ThemeSwitch.holds(MapTheme.DAY, MapTheme.NIGHT, mapReady = true, mapOnScreen = true))
        // First style of the session: nothing to hold.
        assertFalse(ThemeSwitch.holds(null, MapTheme.NIGHT, mapReady = false, mapOnScreen = true))
        // Same theme (a region or glyph change reloads in place): no hold.
        assertFalse(ThemeSwitch.holds(MapTheme.DAY, MapTheme.DAY, mapReady = true, mapOnScreen = true))
        // No map drawn yet, or a full page over it: the panels switch at once.
        assertFalse(ThemeSwitch.holds(MapTheme.DAY, MapTheme.NIGHT, mapReady = false, mapOnScreen = true))
        assertFalse(ThemeSwitch.holds(MapTheme.DAY, MapTheme.NIGHT, mapReady = true, mapOnScreen = false))
    }
}
