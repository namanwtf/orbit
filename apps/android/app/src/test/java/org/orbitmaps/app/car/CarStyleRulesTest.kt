package org.orbitmaps.app.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.map.Basemap
import org.orbitmaps.app.map.MapInputs
import org.orbitmaps.app.map.MapTheme
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.settings.ThemeMode
import org.orbitmaps.app.theme.Sun
import org.orbitmaps.app.theme.ThemeClock
import java.time.Instant

/** The car map's style: Private mode and the first-run screen, the car's night mode, when it looks at the sun again. */
class CarStyleRulesTest {
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()
    private val amsterdam = LngLat(4.89, 52.37)
    private val noonAms = ms("2026-11-28T11:30:00Z")
    private val nightAms = ms("2026-11-28T20:00:00Z")

    @Test
    fun noOnlineTilesInPrivateModeOrBeforeTheFirstRunScreenIsClosed() {
        // Off by default (offline first): no online tiles on the car screen either.
        assertNull(CarStyleRules.tiles(OrbitSettings(), onboardingSeen = true))
        val s = OrbitSettings(onlineMap = true)
        assertEquals(s.tilesUrl, CarStyleRules.tiles(s, onboardingSeen = true))
        assertNull(CarStyleRules.tiles(s, onboardingSeen = false))
        assertNull(CarStyleRules.tiles(s.copy(privateMode = true), onboardingSeen = true))
        assertNull(CarStyleRules.tiles(s.copy(tilesUrl = " "), onboardingSeen = true))
    }

    @Test
    fun privateModeThemeAndGlyphsChangeTheInputsOtherSettingsDoNot() {
        val s = OrbitSettings(onlineMap = true)
        val base = CarStyleRules.inputs(s, onboardingSeen = true)
        assertNotEquals(base, CarStyleRules.inputs(s.copy(privateMode = true), onboardingSeen = true))
        assertNotEquals(base, CarStyleRules.inputs(s, onboardingSeen = false))
        assertNotEquals(base, CarStyleRules.inputs(s.copy(tilesUrl = "https://tiles.example.org/planet"), onboardingSeen = true))
        assertNotEquals(base, CarStyleRules.inputs(s.copy(theme = ThemeMode.NIGHT), onboardingSeen = true))
        assertNotEquals(base, CarStyleRules.inputs(s.copy(glyphsUrl = "https://glyphs.example.org/{fontstack}/{range}.pbf"), onboardingSeen = true))
        // Settings the style is not made from: no restyle.
        assertEquals(base, CarStyleRules.inputs(s.copy(sound = org.orbitmaps.app.nav.SoundMode.MUTE, simulate = true), onboardingSeen = true))
        // Private mode before the first-run screen is closed: no online tiles either way, nothing to redo.
        assertEquals(CarStyleRules.inputs(s, false), CarStyleRules.inputs(s.copy(privateMode = true), false))
    }

    @Test
    fun theCarsNightModeAlwaysWinsOnTheCarScreen() {
        // Forced Day: light by day, dark while the car says night (no glare).
        assertFalse(CarStyleRules.isDark(ThemeMode.DAY, carDark = false, nowMs = nightAms, position = amsterdam))
        assertTrue(CarStyleRules.isDark(ThemeMode.DAY, carDark = true, nowMs = noonAms, position = amsterdam))
        // Forced Night stays dark.
        assertTrue(CarStyleRules.isDark(ThemeMode.NIGHT, carDark = false, nowMs = noonAms, position = amsterdam))
        // Auto: the sun, or the car's night mode.
        assertTrue(CarStyleRules.isDark(ThemeMode.AUTO, carDark = false, nowMs = nightAms, position = amsterdam))
        assertFalse(CarStyleRules.isDark(ThemeMode.AUTO, carDark = false, nowMs = noonAms, position = amsterdam))
        assertTrue(CarStyleRules.isDark(ThemeMode.AUTO, carDark = true, nowMs = noonAms, position = amsterdam))
    }

    @Test
    fun autoRestylesJustAfterSunsetNotOnAFixedTimer() {
        val sunset = Sun.times(noonAms, amsterdam.lat, amsterdam.lon)!!.sunsetMs
        val before = sunset - 5 * 60_000L
        assertEquals(sunset - before + 5_000L, CarStyleRules.nextRestyleMs(ThemeMode.AUTO, before, amsterdam))
        // Far from sunrise or sunset: still at least every 15 minutes, in case the car moved far.
        assertEquals(ThemeClock.MAX_SLEEP_MS, CarStyleRules.nextRestyleMs(ThemeMode.AUTO, noonAms, amsterdam))
        // Seconds before it: not a busy loop.
        assertEquals(ThemeClock.MIN_SLEEP_MS, CarStyleRules.nextRestyleMs(ThemeMode.AUTO, sunset - 30_000L, amsterdam))
    }

    @Test
    fun aStaleOnlineMapLeavesTheStyleBeforeTheCarMapStartsAgain() {
        val tiles = OrbitSettings().tilesUrl
        val inputs = MapInputs(active = "nl", onlineTiles = tiles, worldBaseUrl = "pmtiles://asset://world/world.pmtiles")
        val loaded = CarStyle(MapTheme.NIGHT, Basemap.Online(tiles, inputs), "")
        // Still allowed: nothing to change, nothing redone.
        assertNull(CarStyleRules.withoutStaleOnline(loaded, tiles))
        // Private mode (or the first-run screen) now: the same style, without the online map.
        val stripped = CarStyleRules.withoutStaleOnline(loaded, null)!!
        assertNull(stripped.basemap.inputs.onlineTiles)
        assertEquals(inputs.copy(onlineTiles = null), stripped.basemap.inputs)
        assertEquals(loaded.theme, stripped.theme)
        assertEquals(loaded.glyphsUrl, stripped.glyphsUrl)
        // Another address now: the old one goes too.
        assertNull(CarStyleRules.withoutStaleOnline(loaded, "https://tiles.example.org/planet")!!.basemap.inputs.onlineTiles)
        // No online map loaded, or no style yet: nothing to do.
        assertNull(CarStyleRules.withoutStaleOnline(stripped, null))
        assertNull(CarStyleRules.withoutStaleOnline(null, null))
    }

    @Test
    fun forcedThemesOnlyLookAgainOnTheLongFallback() {
        assertEquals(CarStyleRules.FALLBACK_MS, CarStyleRules.nextRestyleMs(ThemeMode.DAY, noonAms, amsterdam))
        assertEquals(CarStyleRules.FALLBACK_MS, CarStyleRules.nextRestyleMs(ThemeMode.NIGHT, noonAms, null))
    }
}
