package org.orbitmaps.app.ui

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.map.MapTheme

class ThemeSwitchTest {
    @Test
    fun panelsAndBarsKeepTheHeldThemeUntilTheMapHasLoaded() {
        assertEquals(MapTheme.DAY, ThemeSwitch.ui(wanted = MapTheme.NIGHT, held = MapTheme.DAY))
        assertEquals(MapTheme.NIGHT, ThemeSwitch.ui(wanted = MapTheme.NIGHT, held = null))
        // One night state for the panels and the system bar icons.
        assertFalse(ThemeSwitch.isNight(wanted = MapTheme.NIGHT, held = MapTheme.DAY))
        assertTrue(ThemeSwitch.isNight(wanted = MapTheme.NIGHT, held = null))
        assertTrue(ThemeSwitch.isNight(wanted = MapTheme.DAY, held = MapTheme.NIGHT))
    }

    @Test
    fun onlyARealSwitchOverALoadedVisibleMapIsHeld() {
        assertTrue(ThemeSwitch.holds(MapTheme.DAY, MapTheme.NIGHT, mapReady = true, mapOnScreen = true))
        // First style of the session: nothing to hold.
        assertFalse(ThemeSwitch.holds(null, MapTheme.NIGHT, mapReady = false, mapOnScreen = true))
        // Same theme (a region or glyph change reloads in place): no hold.
        assertFalse(ThemeSwitch.holds(MapTheme.DAY, MapTheme.DAY, mapReady = true, mapOnScreen = true))
        // No map loaded yet, or a full page over it: the panels switch at once.
        assertFalse(ThemeSwitch.holds(MapTheme.DAY, MapTheme.NIGHT, mapReady = false, mapOnScreen = true))
        assertFalse(ThemeSwitch.holds(MapTheme.DAY, MapTheme.NIGHT, mapReady = true, mapOnScreen = false))
    }

    @Test
    fun aSecondSwitchKeepsTheLookStillOnScreen() {
        assertEquals(MapTheme.DAY, ThemeSwitch.heldFor(from = MapTheme.DAY, current = null))
        assertEquals(MapTheme.DAY, ThemeSwitch.heldFor(from = MapTheme.NIGHT, current = MapTheme.DAY))
    }

    @Test
    fun theHoldEndsWhenTheWantedStyleHasLoadedOrAtTheCap() {
        val cap = ThemeSwitch.MAX_HOLD_MS
        // The new style has loaded: release at once.
        assertTrue(ThemeSwitch.releases(wanted = MapTheme.NIGHT, loaded = MapTheme.NIGHT, elapsedMs = 0))
        // Still loading, or the old style reported late: hold, until the cap.
        assertFalse(ThemeSwitch.releases(wanted = MapTheme.NIGHT, loaded = null, elapsedMs = 0))
        assertFalse(ThemeSwitch.releases(wanted = MapTheme.NIGHT, loaded = MapTheme.DAY, elapsedMs = cap - 1))
        assertTrue(ThemeSwitch.releases(wanted = MapTheme.NIGHT, loaded = null, elapsedMs = cap))
        assertTrue(ThemeSwitch.releases(wanted = MapTheme.NIGHT, loaded = MapTheme.DAY, elapsedMs = cap + 5_000))
        // Nothing asked of the map: only the cap ends it.
        assertFalse(ThemeSwitch.releases(wanted = null, loaded = null, elapsedMs = 0))
        assertTrue(ThemeSwitch.releases(wanted = null, loaded = null, elapsedMs = cap))
    }

    @Test
    fun theWaitEndsAsSoonAsTheStyleLoads() = runBlocking {
        val states = MutableStateFlow<Pair<MapTheme?, MapTheme?>>(MapTheme.NIGHT to null)
        val started = System.nanoTime()
        val wait = async { ThemeSwitch.awaitRelease(states, capMs = 10_000) }
        delay(50)
        // A late report of the old style does not end it.
        states.value = MapTheme.NIGHT to MapTheme.DAY
        delay(50)
        assertFalse(wait.isCompleted)
        states.value = MapTheme.NIGHT to MapTheme.NIGHT
        assertTrue("released because the style loaded", wait.await())
        assertTrue((System.nanoTime() - started) / 1_000_000 < 5_000)
    }

    @Test
    fun theCapReallyFiresWhenTheStyleNeverLoads() = runBlocking {
        val states = MutableStateFlow<Pair<MapTheme?, MapTheme?>>(MapTheme.NIGHT to null)
        val started = System.nanoTime()
        val loaded = ThemeSwitch.awaitRelease(states, capMs = 200)
        val ms = (System.nanoTime() - started) / 1_000_000
        assertFalse("released by the cap, not by a load", loaded)
        assertTrue("waited the cap ($ms ms)", ms >= 190)
        assertTrue("and not much longer ($ms ms)", ms < 3_000)
    }

    @Test
    fun aRegionChangeKeepsTheLoadedStyle() {
        // The map screen's style effect: it runs again for a region or tiles change (basemap key), and
        // map/MapController.setStyle then keeps the style (same theme and glyphs) and reports no load.
        // Cleared and never set again, the loaded theme stayed null: no backdrop copy after the first
        // region switch (the copy waits for loaded == theme), as on a cold start from a map link.
        var loaded: MapTheme? = null
        fun request(reloads: Boolean, reportsAtOnce: MapTheme? = null) {
            val shown = loaded
            loaded = null
            if (reloads && reportsAtOnce != null) loaded = reportsAtOnce
            loaded = ThemeSwitch.loadedAfterRequest(shown, reloads, reported = loaded)
        }
        request(reloads = true)
        assertEquals("nothing loaded until the style reports", null, loaded)
        loaded = MapTheme.DAY // onStyleLoaded
        request(reloads = false) // the camera came to rest over the downloaded region
        assertEquals(MapTheme.DAY, loaded)
        request(reloads = false) // a second region change
        assertEquals(MapTheme.DAY, loaded)
        // A real day/night switch loads a new style: nothing loaded until it reports.
        request(reloads = true)
        assertEquals(null, loaded)
        // A region change while that load is still on its way keeps waiting for it.
        request(reloads = false)
        assertEquals(null, loaded)
        loaded = MapTheme.NIGHT
        // MapLibre can load a style before setStyle returns: that report is kept.
        request(reloads = true, reportsAtOnce = MapTheme.DAY)
        assertEquals(MapTheme.DAY, loaded)
    }

    @Test
    fun theDefaultCapIsShort() {
        assertTrue(ThemeSwitch.MAX_HOLD_MS in 500..5_000)
    }
}
