package org.orbitmaps.app.map

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.routing.RoutingFixtures.AMSTERDAM_BBOX
import org.orbitmaps.app.routing.RoutingFixtures.CENTRAAL
import org.orbitmaps.app.routing.RoutingFixtures.CONNAUGHT_PLACE
import org.orbitmaps.app.routing.RoutingFixtures.DELHI_BBOX
import org.orbitmaps.app.routing.RoutingFixtures.region
import org.orbitmaps.app.settings.OnlineAccess
import org.orbitmaps.app.settings.OrbitSettings
import java.io.File
import java.nio.file.Files

class BasemapChoiceTest {
    private lateinit var root: File
    private val world = OrbitSettings.DEFAULT_TILES_URL
    private val shenzhen = LngLat(114.0579, 22.5431)

    @Before
    fun setUp() {
        root = Files.createTempDirectory("orbit-basemap").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun insideADownloadedRegionTheMapIsLocalOutsideItIsTheOnlineWorldMap() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val delhi = region(root, "delhi-ncr", DELHI_BBOX)
        val regions = listOf(ams, delhi)
        assertEquals(Basemap.Local(ams), BasemapChoice.choose(CENTRAAL, 14.0, regions, ams, world))
        // The camera moved to the other downloaded region: its own tiles, even though Amsterdam is active.
        assertEquals(Basemap.Local(delhi), BasemapChoice.choose(CONNAUGHT_PLACE, 14.0, regions, ams, world))
        // Shenzhen, nothing downloaded there: the world map.
        assertEquals(Basemap.Online(world), BasemapChoice.choose(shenzhen, 14.0, regions, ams, world))
        assertTrue(BasemapChoice.choose(shenzhen, 14.0, regions, ams, world).online)
        assertFalse(BasemapChoice.choose(CENTRAAL, 14.0, regions, ams, world).online)
    }

    @Test
    fun firstLaunchWithNothingDownloadedShowsTheWorld() {
        assertEquals(Basemap.Online(world), BasemapChoice.choose(null, null, emptyList(), null, world))
        assertEquals(Basemap.Online(world), BasemapChoice.choose(shenzhen, 3.0, emptyList(), null, world))
    }

    @Test
    fun zoomedOutToAContinentTheWorldMapTakesOver() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        assertEquals(Basemap.Online(world), BasemapChoice.choose(CENTRAAL, BasemapChoice.LOCAL_MIN_ZOOM - 0.5, listOf(ams), ams, world))
        assertEquals(Basemap.Local(ams), BasemapChoice.choose(CENTRAAL, BasemapChoice.LOCAL_MIN_ZOOM, listOf(ams), ams, world))
        // In Private mode it stays on the region.
        assertEquals(Basemap.Local(ams), BasemapChoice.choose(CENTRAAL, 2.0, listOf(ams), ams, null))
    }

    @Test
    fun privateModeNeverChoosesOnlineTiles() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val tiles = OnlineAccess.of(OrbitSettings(privateMode = true)).tiles
        assertNull(tiles)
        // Outside every region: the active region, as before this mode existed.
        assertEquals(Basemap.Local(ams), BasemapChoice.choose(shenzhen, 14.0, listOf(ams), ams, tiles))
        assertEquals(Basemap.Local(ams), BasemapChoice.choose(shenzhen, 14.0, listOf(ams), null, tiles))
        assertEquals(Basemap.None, BasemapChoice.choose(shenzhen, 14.0, emptyList(), null, tiles))
        assertEquals(Basemap.None, BasemapChoice.choose(null, null, emptyList(), null, tiles))
        // A blank tile URL is the same as no online map.
        assertEquals(Basemap.None, BasemapChoice.choose(shenzhen, 14.0, emptyList(), null, OnlineAccess.of(OrbitSettings(tilesUrl = "")).tiles))
    }

    @Test
    fun theSmallestRegionHoldingTheCentreWinsAndRegionsWithoutAMapAreSkipped() {
        val netherlands = region(root, "netherlands", listOf(3.3, 50.7, 7.3, 53.6))
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        assertEquals(Basemap.Local(ams), BasemapChoice.choose(CENTRAAL, 12.0, listOf(netherlands, ams), null, world))
        File(ams.dir, ams.pack.files.getValue(PackKind.MAP).name).delete()
        assertEquals(Basemap.Local(netherlands), BasemapChoice.choose(CENTRAAL, 12.0, listOf(netherlands, ams), ams, world))
    }

    @Test
    fun styleKeyChangesWithTheSourceNotWithARereadRegion() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val again = ams.copy()
        assertEquals(Basemap.Local(ams).key, Basemap.Local(again).key)
        assertNotEquals(Basemap.Local(ams).key, Basemap.Online(world).key)
        assertNotEquals(Basemap.Online(world).key, Basemap.Online("https://tiles.example/planet").key)
    }

    @Test
    fun theStylePointsAtTheChosenSource() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        assertEquals("pmtiles://file://${File(ams.dir, "amsterdam.pmtiles").absolutePath}", OrbitStyle.tilesUrl(Basemap.Local(ams)))
        assertEquals(world, OrbitStyle.tilesUrl(Basemap.Online(world)))
        assertNull(OrbitStyle.tilesUrl(Basemap.None))

        val style = asset("orbit-day.json")
        OrbitStyle.onlineAttribution(style, world)
        val json = JSONObject(OrbitStyle.build(style, MapTheme.DAY, OrbitStyle.tilesUrl(Basemap.Online(world)), OrbitStyle.glyphs(Basemap.Online(world), "")))
        val omt = json.getJSONObject("sources").getJSONObject("omt")
        assertEquals("vector", omt.getString("type"))
        assertEquals("https://tiles.openfreemap.org/planet", omt.getString("url"))
        assertTrue(omt.getString("attribution").contains("OpenFreeMap"))
        assertTrue(omt.getString("attribution").contains("OpenStreetMap"))
        assertEquals("https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf", json.getString("glyphs"))
    }

    @Test
    fun glyphsStayBundledOfflineAndOnACustomServer() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        assertEquals(OrbitStyle.BUNDLED_GLYPHS, OrbitStyle.glyphs(Basemap.Local(ams), ""))
        assertEquals(OrbitStyle.BUNDLED_GLYPHS, OrbitStyle.glyphs(Basemap.None, ""))
        assertEquals(OrbitStyle.BUNDLED_GLYPHS, OrbitStyle.glyphs(Basemap.Online("https://tiles.example.org/planet"), ""))
        assertEquals(OrbitStyle.OPENFREEMAP_GLYPHS, OrbitStyle.glyphs(Basemap.Online(world), ""))
        // The user's glyph server wins everywhere.
        assertEquals("https://g.example/{fontstack}/{range}.pbf", OrbitStyle.glyphs(Basemap.Local(ams), "https://g.example/{fontstack}/{range}.pbf"))
        assertFalse(OrbitStyle.isOpenFreeMap("https://tiles.openfreemap.org.example.com/planet"))
        assertFalse(OrbitStyle.isOpenFreeMap("not a url"))
    }

    @Test
    fun bundledGlyphRangesAreAnsweredFromTheApk() {
        val bundled = setOf("Noto Sans Regular/0-255", "Noto Sans Bold/0-255", "Noto Sans Regular/1024-1279")
        val base = "https://tiles.openfreemap.org/fonts/"
        assertEquals("glyphs/Noto Sans Regular/0-255.pbf", BundledGlyphs.assetFor("${base}Noto%20Sans%20Regular/0-255.pbf", bundled))
        assertEquals("glyphs/Noto Sans Bold/0-255.pbf", BundledGlyphs.assetFor("${base}Noto%20Sans%20Bold/0-255.pbf", bundled))
        // CJK, Devanagari and others are fetched.
        assertNull(BundledGlyphs.assetFor("${base}Noto%20Sans%20Regular/19968-20223.pbf", bundled))
        assertNull(BundledGlyphs.assetFor("${base}Noto%20Sans%20Regular/2304-2559.pbf", bundled))
        // Other hosts and other requests are untouched.
        assertNull(BundledGlyphs.assetFor("https://tiles.example.org/fonts/Noto%20Sans%20Regular/0-255.pbf", bundled))
        assertNull(BundledGlyphs.assetFor("https://tiles.openfreemap.org/planet", bundled))
        assertNull(BundledGlyphs.assetFor(base + "0-255.pbf", bundled))
    }

    @Test
    fun everyBundledGlyphFileIsFound() {
        val dir = listOf(File("src/main/assets/glyphs"), File("app/src/main/assets/glyphs")).first { it.isDirectory }
        val bundled = dir.listFiles()!!.flatMap { stack -> stack.listFiles()!!.map { "${stack.name}/${it.name.removeSuffix(".pbf")}" } }.toSet()
        assertTrue("Noto Sans Regular/0-255" in bundled)
        for (key in bundled) {
            val url = OrbitStyle.OPENFREEMAP_GLYPHS.replace("{fontstack}", key.substringBefore('/').replace(" ", "%20")).replace("{range}", key.substringAfter('/'))
            assertEquals("glyphs/$key.pbf", BundledGlyphs.assetFor(url, bundled))
        }
    }

    private fun asset(name: String): JSONObject {
        val candidates = listOf(File("src/main/assets/styles/$name"), File("app/src/main/assets/styles/$name"))
        return JSONObject(candidates.first { it.isFile }.readText())
    }
}
