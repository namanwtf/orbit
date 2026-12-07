package org.orbitmaps.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineAccessTest {
    @Test
    fun hybridByDefaultWithOpenServers() {
        val d = OrbitSettings()
        assertFalse(d.privateMode)
        val a = OnlineAccess.of(d)
        assertEquals("https://tiles.openfreemap.org/planet", a.tiles)
        assertEquals("https://photon.komoot.io/api", a.search)
        assertEquals("https://valhalla1.openstreetmap.de", a.routing)
        assertFalse(a.none)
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
        val a = OnlineAccess.of(OrbitSettings(tilesUrl = "", searchUrl = "   ", valhallaUrl = " https://route.example "))
        assertNull(a.tiles)
        assertNull(a.search)
        assertEquals("https://route.example", a.routing)
        assertTrue(OnlineAccess.of(OrbitSettings(tilesUrl = "", searchUrl = "", valhallaUrl = "")).none)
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
    fun aGlyphServerTheUserSetIsNotUsedInPrivateMode() {
        val glyphs = "https://glyphs.example/{fontstack}/{range}.pbf"
        assertEquals(glyphs, OnlineAccess.userGlyphs(OrbitSettings(glyphsUrl = glyphs)))
        assertEquals("", OnlineAccess.userGlyphs(OrbitSettings(glyphsUrl = glyphs, privateMode = true)))
        assertEquals("", OnlineAccess.userGlyphs(OrbitSettings()))
        // What the style is then built with: the bundled glyphs, never the user's server.
        assertEquals(
            org.orbitmaps.app.map.OrbitStyle.BUNDLED_GLYPHS,
            org.orbitmaps.app.map.OrbitStyle.glyphs(null, OnlineAccess.userGlyphs(OrbitSettings(glyphsUrl = glyphs, privateMode = true))),
        )
        // The car screen restyles when Private mode turns on (its style inputs change).
        val off = org.orbitmaps.app.car.CarStyleRules.inputs(OrbitSettings(glyphsUrl = glyphs, tilesUrl = ""), onboardingSeen = true)
        val on = org.orbitmaps.app.car.CarStyleRules.inputs(OrbitSettings(glyphsUrl = glyphs, tilesUrl = "", privateMode = true), onboardingSeen = true)
        assertEquals(glyphs, off.glyphsUrl)
        assertEquals("", on.glyphsUrl)
        assertTrue(off != on)
    }

    @Test
    fun userAgentNamesTheAppAndItsSourceOnly() {
        assertEquals("Orbit (+https://github.com/namanwtf/orbit)", OnlineAccess.NEUTRAL_USER_AGENT)
    }
}
