package org.orbitmaps.app.map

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

/** The view model's summary of the stack (the credit line) and what it hands the map. */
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
        val inside = BasemapChoice.choose(CENTRAAL, 14.0, regions, ams, world)
        assertTrue(inside is Basemap.Local && inside.region == ams)
        assertFalse(inside.online)
        // The camera moved to the other downloaded region: its own tiles, even though Amsterdam is active.
        assertEquals(delhi, (BasemapChoice.choose(CONNAUGHT_PLACE, 14.0, regions, ams, world) as Basemap.Local).region)
        // Shenzhen, nothing downloaded there: the world map.
        val there = BasemapChoice.choose(shenzhen, 14.0, regions, ams, world)
        assertEquals(world, (there as Basemap.Online).tileJsonUrl)
        assertTrue(there.online)
        // Every downloaded region is handed to the map, whichever the summary names.
        assertEquals(listOf("amsterdam", "delhi-ncr"), there.inputs.regions.map { it.id })
        assertEquals("amsterdam", there.inputs.active)
    }

    @Test
    fun nearARegionsEdgeTheCreditSaysOnlineMap() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        // Inside Amsterdam's box, a few hundred metres from its west edge (4.70).
        val edge = LngLat(4.705, 52.35)
        assertTrue(BasemapChoice.choose(edge, 15.0, listOf(ams), ams, world).online)
        // Private mode: no online map, at the edge too.
        assertFalse(BasemapChoice.choose(edge, 15.0, listOf(ams), ams, null).online)
    }

    @Test
    fun firstLaunchWithNothingDownloadedShowsTheWorld() {
        assertTrue(BasemapChoice.choose(null, null, emptyList(), null, world) is Basemap.Online)
        assertTrue(BasemapChoice.choose(shenzhen, 3.0, emptyList(), null, world) is Basemap.Online)
    }

    @Test
    fun zoomedOutToAContinentTheWorldMapTakesOver() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        assertTrue(BasemapChoice.choose(CENTRAAL, BasemapChoice.LOCAL_MIN_ZOOM - 0.5, listOf(ams), ams, world) is Basemap.Online)
        // In Private mode it stays on the region.
        assertTrue(BasemapChoice.choose(CENTRAAL, 2.0, listOf(ams), ams, null) is Basemap.Local)
        // With a world base, zoomed out in Private mode: the world base.
        assertTrue(BasemapChoice.choose(CENTRAAL, 2.0, listOf(ams), ams, null, worldBaseUrl = "pmtiles://file:///w.pmtiles") is Basemap.World)
    }

    @Test
    fun privateModeNeverChoosesOnlineTiles() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val tiles = OnlineAccess.of(OrbitSettings(privateMode = true)).tiles
        assertNull(tiles)
        // Outside every region and no world base: nothing to draw there (the region is drawn where it is in view).
        assertTrue(BasemapChoice.choose(shenzhen, 14.0, listOf(ams), ams, tiles) is Basemap.None)
        assertTrue(BasemapChoice.choose(shenzhen, 14.0, emptyList(), null, tiles) is Basemap.None)
        assertTrue(BasemapChoice.choose(null, null, emptyList(), null, tiles) is Basemap.None)
        // Before the camera is known, the active region.
        assertTrue(BasemapChoice.choose(null, null, listOf(ams), ams, tiles) is Basemap.Local)
        // A blank tile URL is the same as no online map.
        assertNull(BasemapChoice.choose(shenzhen, 14.0, emptyList(), null, OnlineAccess.of(OrbitSettings(tilesUrl = "")).tiles).inputs.onlineTiles)
        assertNull(MapInputs.of(emptyList(), null, " ", null).onlineTiles)
    }

    @Test
    fun regionsWithoutAMapFileAreNotDrawn() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        File(ams.dir, ams.pack.files.getValue(PackKind.MAP).name).delete()
        assertTrue(MapInputs.of(listOf(ams), ams, null, null).regions.isEmpty())
    }

    @Test
    fun keyChangesWithWhatCanBeDrawnNotWithARereadRegion() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val a = BasemapChoice.choose(CENTRAAL, 14.0, listOf(ams), ams, world)
        assertEquals(a.key, BasemapChoice.choose(CENTRAAL, 14.0, listOf(ams.copy()), ams.copy(), world).key)
        assertEquals(a, BasemapChoice.choose(CENTRAAL, 14.0, listOf(ams.copy()), ams.copy(), world))
        // Private mode, another region, a world base, an updated file: new keys.
        assertNotEquals(a.key, BasemapChoice.choose(CENTRAAL, 14.0, listOf(ams), ams, null).key)
        val delhi = region(root, "delhi-ncr", DELHI_BBOX)
        assertNotEquals(a.key, BasemapChoice.choose(CENTRAAL, 14.0, listOf(ams, delhi), ams, world).key)
        assertNotEquals(a.key, BasemapChoice.choose(CENTRAAL, 14.0, listOf(ams), ams, world, "pmtiles://file:///w.pmtiles").key)
        File(ams.dir, "amsterdam.pmtiles").setLastModified(1_000_000L)
        assertNotEquals(a.key, BasemapChoice.choose(CENTRAAL, 14.0, listOf(ams), ams, world).key)
    }

    @Test
    fun theMapIsGivenTheRegionFileAndTheOnlineSource() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val inputs = BasemapChoice.choose(CENTRAAL, 14.0, listOf(ams), ams, world).inputs
        assertEquals("pmtiles://file://${File(ams.dir, "amsterdam.pmtiles").absolutePath}", inputs.regions.single().url)
        assertEquals(world, inputs.onlineTiles)
        assertNull(inputs.worldBaseUrl)
    }

    @Test
    fun approximateViewIsAboutAPhoneScreen() {
        val v = BasemapChoice.approximateView(CENTRAAL, 14.0)
        // At z14 a 640 dp wide view is about 0.028 degrees of longitude.
        assertEquals(0.0275, v.east - v.west, 0.001)
        assertTrue(v.contains(CENTRAAL))
        assertEquals(Box.WORLD.west, BasemapChoice.approximateView(CENTRAAL, 0.0).west, 0.0)
    }

    @Test
    fun glyphsFollowPrivateModeAndStayBundledOnACustomServer() {
        assertEquals(OrbitStyle.OPENFREEMAP_GLYPHS, OrbitStyle.glyphs(world, ""))
        assertEquals(OrbitStyle.BUNDLED_GLYPHS, OrbitStyle.glyphs(null, ""))
        assertEquals(OrbitStyle.BUNDLED_GLYPHS, OrbitStyle.glyphs("https://tiles.example.org/planet", ""))
        // The user's glyph server wins everywhere.
        assertEquals("https://g.example/{fontstack}/{range}.pbf", OrbitStyle.glyphs(world, "https://g.example/{fontstack}/{range}.pbf"))
        assertEquals("https://g.example/{fontstack}/{range}.pbf", OrbitStyle.glyphs(null, " https://g.example/{fontstack}/{range}.pbf "))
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
    fun onlineGlyphRangesAreWithheldWhileNoOnlineSourceIsDrawn() {
        val bundled = setOf("Noto Sans Regular/0-255")
        val base = "https://tiles.openfreemap.org/fonts/"
        val devanagari = "${base}Noto%20Sans%20Regular/2304-2559.pbf"
        assertEquals(BundledGlyphs.Route.Network, BundledGlyphs.route(devanagari, bundled, online = true))
        assertEquals(BundledGlyphs.Route.Withheld, BundledGlyphs.route(devanagari, bundled, online = false))
        // Bundled ranges come from the APK either way.
        val latin = "${base}Noto%20Sans%20Regular/0-255.pbf"
        assertEquals(BundledGlyphs.Route.Asset("glyphs/Noto Sans Regular/0-255.pbf"), BundledGlyphs.route(latin, bundled, online = false))
        // Tiles and the user's own glyph server are not glyph requests of the online map.
        assertEquals(BundledGlyphs.Route.Network, BundledGlyphs.route("https://tiles.openfreemap.org/planet", bundled, online = false))
        assertEquals(BundledGlyphs.Route.Network, BundledGlyphs.route("http://10.0.2.2:8080/fonts/Noto%20Sans%20Regular/2304-2559.pbf", bundled, online = false))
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
}
