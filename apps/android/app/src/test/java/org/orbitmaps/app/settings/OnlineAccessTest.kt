package org.orbitmaps.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineAccessTest {
    @Test
    fun offlineFirstByDefaultWithOpenServersOnATap() {
        val d = OrbitSettings()
        assertFalse(d.privateMode)
        val a = OnlineAccess.of(d, updater = true)
        // No online map without its switch (there is no tap for the map).
        assertNull(a.tiles)
        // Search, routes and the update check: their servers, for a tap only.
        assertEquals("https://photon.komoot.io/api", a.search)
        assertEquals("https://valhalla1.openstreetmap.de", a.routing)
        assertEquals(OrbitSettings.DEFAULT_TRANSIT_URL, a.transitLive)
        assertEquals(OrbitSettings.DEFAULT_UPDATES_URL, a.updates)
        assertFalse(a.searchAsYouType)
        assertFalse(a.autoRouting)
        assertFalse(a.autoUpdates)
        assertFalse(a.none)
    }

    @Test
    fun eachSwitchOpensItsOwnServiceOnly() {
        val map = OnlineAccess.of(OrbitSettings(onlineMap = true), updater = true)
        assertEquals("https://tiles.openfreemap.org/planet", map.tiles)
        assertFalse(map.searchAsYouType || map.autoRouting || map.autoUpdates)
        val search = OnlineAccess.of(OrbitSettings(searchAsYouType = true), updater = true)
        assertTrue(search.searchAsYouType)
        assertNull(search.tiles)
        assertFalse(search.autoRouting || search.autoUpdates)
        val routing = OnlineAccess.of(OrbitSettings(autoOnlineRouting = true), updater = true)
        assertTrue(routing.autoRouting)
        assertFalse(routing.searchAsYouType || routing.autoUpdates)
        val updates = OnlineAccess.of(OrbitSettings(checkUpdates = true), updater = true)
        assertTrue(updates.autoUpdates)
        assertFalse(updates.searchAsYouType || updates.autoRouting)
        // A switch with no server set opens nothing.
        assertFalse(OnlineAccess.of(OrbitSettings(searchAsYouType = true, searchUrl = "")).searchAsYouType)
        assertNull(OnlineAccess.of(OrbitSettings(onlineMap = true, tilesUrl = " ")).tiles)
    }

    @Test
    fun privateModeWinsOverEverySwitch() {
        val all = OrbitSettings(privateMode = true, onlineMap = true, searchAsYouType = true, autoOnlineRouting = true, checkUpdates = true)
        assertEquals(OnlineAccess.NONE, OnlineAccess.of(all, updater = true))
    }

    @Test
    fun privateModeTurnsOffTilesSearchAndRouting() {
        val a = OnlineAccess.of(OrbitSettings(privateMode = true))
        assertNull(a.tiles)
        assertNull(a.search)
        assertNull(a.routing)
        assertTrue(a.none)
        assertEquals(OnlineAccess.NONE, a)
        // Whatever servers are set.
        assertEquals(OnlineAccess.NONE, OnlineAccess.of(OrbitSettings(privateMode = true, tilesUrl = "https://t.example/planet", searchUrl = "https://s.example/api")))
    }

    @Test
    fun aBlankServerTurnsOffJustThatFeature() {
        val a = OnlineAccess.of(OrbitSettings(onlineMap = true, tilesUrl = "", searchUrl = "   ", valhallaUrl = " https://route.example "))
        assertNull(a.tiles)
        assertNull(a.search)
        assertEquals("https://route.example", a.routing)
        assertTrue(OnlineAccess.of(OrbitSettings(tilesUrl = "", searchUrl = "", valhallaUrl = "")).none)
    }

    @Test
    fun liveTransitServerIsTapGatedAndClosedInPrivateModeOrWhenBlank() {
        // Default: the Transitous server, for a tap only (never a background switch).
        assertEquals(OrbitSettings.DEFAULT_TRANSIT_URL, OnlineAccess.of(OrbitSettings()).transitLive)
        // A blank server closes just live times.
        assertNull(OnlineAccess.of(OrbitSettings(transitUrl = "  ")).transitLive)
        assertEquals("https://motis.example", OnlineAccess.of(OrbitSettings(transitUrl = " https://motis.example ")).transitLive)
        // Private mode closes it with everything else.
        assertNull(OnlineAccess.of(OrbitSettings(privateMode = true, transitUrl = "https://motis.example")).transitLive)
    }

    @Test
    fun updateCheckOnlyInBuildsWithTheUpdaterAndNeverInPrivateMode() {
        // Release builds (BuildConfig.UPDATER): the default update.json.
        assertEquals(OrbitSettings.DEFAULT_UPDATES_URL, OnlineAccess.of(OrbitSettings(), updater = true).updates)
        // A build without the updater (debug): never.
        assertNull(OnlineAccess.of(OrbitSettings(), updater = false).updates)
        // Unit tests run the debug variant, which has no updater.
        assertNull(OnlineAccess.of(OrbitSettings()).updates)
        // Private mode closes it with everything else.
        assertEquals(OnlineAccess.NONE, OnlineAccess.of(OrbitSettings(privateMode = true), updater = true))
        // On a test channel build a blank address closes just the updater; the official build
        // has no such setting and always reads the official feed.
        assertNull(OnlineAccess.of(OrbitSettings(updatesUrl = " "), updater = true, channel = "beta").updates)
        assertEquals(OrbitSettings.OFFICIAL_UPDATES_URL, OnlineAccess.of(OrbitSettings(updatesUrl = " "), updater = true, channel = "").updates)
        // The updater alone keeps "none" false.
        assertFalse(OnlineAccess.of(OrbitSettings(tilesUrl = "", searchUrl = "", valhallaUrl = ""), updater = true).none)
    }

    @Test
    fun aGlyphServerTheUserSetIsNotUsedInPrivateModeOrWithTheOnlineMapOff() {
        val glyphs = "https://glyphs.example/{fontstack}/{range}.pbf"
        assertEquals(glyphs, OnlineAccess.userGlyphs(OrbitSettings(glyphsUrl = glyphs, onlineMap = true)))
        // Part of the online map: off with its switch (the default), so no glyph request goes online.
        assertEquals("", OnlineAccess.userGlyphs(OrbitSettings(glyphsUrl = glyphs)))
        assertEquals(org.orbitmaps.app.map.OrbitStyle.BUNDLED_GLYPHS, org.orbitmaps.app.map.OrbitStyle.glyphs(OnlineAccess.of(OrbitSettings()).tiles, OnlineAccess.userGlyphs(OrbitSettings(glyphsUrl = glyphs))))
        assertEquals("", OnlineAccess.userGlyphs(OrbitSettings(glyphsUrl = glyphs, onlineMap = true, privateMode = true)))
        assertEquals("", OnlineAccess.userGlyphs(OrbitSettings()))
        // What the style is then built with: the bundled glyphs, never the user's server.
        assertEquals(
            org.orbitmaps.app.map.OrbitStyle.BUNDLED_GLYPHS,
            org.orbitmaps.app.map.OrbitStyle.glyphs(null, OnlineAccess.userGlyphs(OrbitSettings(glyphsUrl = glyphs, privateMode = true))),
        )
        // The car screen restyles when Private mode turns on (its style inputs change).
        val off = org.orbitmaps.app.car.CarStyleRules.inputs(OrbitSettings(glyphsUrl = glyphs, tilesUrl = "", onlineMap = true), onboardingSeen = true)
        val on = org.orbitmaps.app.car.CarStyleRules.inputs(OrbitSettings(glyphsUrl = glyphs, tilesUrl = "", onlineMap = true, privateMode = true), onboardingSeen = true)
        assertEquals(glyphs, off.glyphsUrl)
        assertEquals("", on.glyphsUrl)
        assertTrue(off != on)
    }

    @Test
    fun userAgentNamesTheAppAndItsSourceOnly() {
        assertEquals("Orbit (+https://github.com/namanwtf/orbit)", OnlineAccess.NEUTRAL_USER_AGENT)
    }
}
