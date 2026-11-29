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
    fun userAgentNamesTheAppAndItsSourceOnly() {
        assertEquals("Orbit/0.1.0-debug (+https://github.com/namanwtf/orbit)", OnlineAccess.userAgent("0.1.0-debug"))
    }
}
