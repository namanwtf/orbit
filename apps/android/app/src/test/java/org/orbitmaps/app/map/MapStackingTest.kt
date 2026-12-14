package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.map.LayerSet.BASE
import org.orbitmaps.app.map.LayerSet.FULL
import org.orbitmaps.app.map.LayerSet.LIGHT
import org.orbitmaps.app.map.LayerSet.UNDER
import org.orbitmaps.app.map.MapStacking.ONLINE_ID
import org.orbitmaps.app.map.MapStacking.WORLD_ID
import org.orbitmaps.app.routing.RoutingFixtures.AMSTERDAM_BBOX
import org.orbitmaps.app.routing.RoutingFixtures.CENTRAAL
import org.orbitmaps.app.routing.RoutingFixtures.CONNAUGHT_PLACE
import org.orbitmaps.app.routing.RoutingFixtures.DELHI_BBOX
import org.orbitmaps.app.routing.RoutingFixtures.NETHERLANDS_BBOX
import org.orbitmaps.app.settings.OnlineAccess
import org.orbitmaps.app.settings.OrbitSettings
import kotlin.random.Random

class MapStackingTest {
    private val online = OrbitSettings.DEFAULT_TILES_URL
    private val world = "pmtiles://file:///data/world/world-base.pmtiles"
    private val ams = tiles("amsterdam", AMSTERDAM_BBOX)
    private val delhi = tiles("delhi-ncr", DELHI_BBOX)
    private val shenzhen = LngLat(114.0579, 22.5431)

    private fun tiles(id: String, bbox: List<Double>, key: String = "$id-1", fillsBox: Boolean = false) =
        RegionTiles(id, Box.of(bbox)!!, "pmtiles://file:///data/packs/$id/$id.pmtiles", key, fillsBox)

    /** A view of ±[half] degrees around [c]. */
    private fun view(c: LngLat, half: Double = 0.02) = Box(c.lon - half, c.lat - half, c.lon + half, c.lat + half)

    private fun decide(c: LngLat, zoom: Double, inputs: MapInputs, half: Double = 0.02) = MapStacking.decide(view(c, half), c, zoom, inputs)

    /** (source id, layer set) bottom to top. */
    private fun MapStack.shape() = sources.map { it.id to it.layers }

    private fun id(r: RegionTiles) = MapStacking.regionSourceId(r)

    @Test
    fun centreInsideARegionDrawsTheRegionOnlyNoOnlineSource() {
        val inputs = MapInputs(listOf(ams, delhi), active = "amsterdam", onlineTiles = online)
        val stack = decide(CENTRAAL, 14.0, inputs)
        assertEquals(listOf(id(ams) to FULL), stack.shape())
        assertFalse(stack.online)
        assertEquals(StackSource.Kind.REGION, stack.primary!!.kind)
        // With the world base: it sits underneath, land cover and water only.
        assertEquals(listOf(WORLD_ID to UNDER, id(ams) to FULL), decide(CENTRAAL, 14.0, inputs.copy(worldBaseUrl = world)).shape())
        // The other downloaded region, even though Amsterdam is the active one.
        assertEquals(listOf(id(delhi) to FULL), decide(CONNAUGHT_PLACE, 14.0, inputs).shape())
    }

    @Test
    fun aViewStraddlingARegionEdgeAddsTheOnlineMapUnderTheRegion() {
        // Amsterdam's west edge is at 4.70: the view runs from 4.69 to 4.73.
        val edge = LngLat(4.71, 52.35)
        val inputs = MapInputs(listOf(ams), onlineTiles = online, worldBaseUrl = world)
        val stack = decide(edge, 14.0, inputs)
        assertEquals(listOf(WORLD_ID to UNDER, ONLINE_ID to LIGHT, id(ams) to FULL), stack.shape())
        assertTrue(stack.online)
        assertEquals(id(ams), stack.primary!!.id)
        // Same view in Private mode: the region over the world base, nothing online.
        val private = decide(edge, 14.0, inputs.copy(onlineTiles = null))
        assertEquals(listOf(WORLD_ID to UNDER, id(ams) to FULL), private.shape())
        assertFalse(private.online)
        // Private mode without a world base: the region alone (past its edge, the background).
        assertEquals(listOf(id(ams) to FULL), decide(edge, 14.0, inputs.copy(onlineTiles = null, worldBaseUrl = null)).shape())
    }

    @Test
    fun theCentrePastTheEdgeMakesTheOnlineMapPrimaryAndDropsTheRegion() {
        val outside = LngLat(4.69, 52.35)
        val stack = decide(outside, 14.0, MapInputs(listOf(ams), onlineTiles = online, worldBaseUrl = world))
        // Online is the primary source: the world base gets its place labels ([BASE]) under it.
        assertEquals(listOf(WORLD_ID to BASE, ONLINE_ID to FULL), stack.shape())
        // Private mode: the region stays the primary source while it is in view.
        assertEquals(listOf(WORLD_ID to UNDER, id(ams) to FULL), decide(outside, 14.0, MapInputs(listOf(ams), worldBaseUrl = world)).shape())
    }

    @Test
    fun adjacentRegionsTogetherCoveringTheViewNeedNothingOnline() {
        val west = tiles("west", listOf(4.0, 52.0, 5.0, 53.0))
        val east = tiles("east", listOf(5.0, 52.0, 6.0, 53.0))
        val border = LngLat(4.99, 52.5)
        val stack = decide(border, 12.0, MapInputs(listOf(west, east), onlineTiles = online, worldBaseUrl = world), half = 0.05)
        assertEquals(listOf(WORLD_ID to UNDER, id(east) to LIGHT, id(west) to FULL), stack.shape())
        assertFalse(stack.online)
        // A gap between them: the online map fills it.
        val gappy = tiles("east", listOf(5.02, 52.0, 6.0, 53.0))
        assertTrue(decide(border, 12.0, MapInputs(listOf(west, gappy), onlineTiles = online), half = 0.05).online)
    }

    @Test
    fun zoomedOutTheOnlineMapIsTheMapAndPrivateModeUsesTheWorldBase() {
        val inputs = MapInputs(listOf(ams), active = "amsterdam", onlineTiles = online, worldBaseUrl = world)
        val z = MapStacking.LOCAL_MIN_ZOOM - 0.5
        assertEquals(listOf(WORLD_ID to BASE, ONLINE_ID to FULL), decide(CENTRAAL, z, inputs, half = 10.0).shape())
        // At zoom 5 inside the region again (its box holds a small enough view).
        assertEquals(listOf(WORLD_ID to UNDER, id(ams) to FULL), decide(CENTRAAL, MapStacking.LOCAL_MIN_ZOOM, inputs, half = 0.05).shape())
        // Private mode zoomed out: the world base with every label, the region drawn over it.
        assertEquals(listOf(WORLD_ID to FULL, id(ams) to LIGHT), decide(CENTRAAL, 3.0, inputs.copy(onlineTiles = null), half = 10.0).shape())
        // Private mode, no world base: the region, as before.
        assertEquals(listOf(id(ams) to FULL), decide(CENTRAAL, 3.0, inputs.copy(onlineTiles = null, worldBaseUrl = null), half = 10.0).shape())
    }

    @Test
    fun noRegionsDownloaded() {
        assertEquals(listOf(WORLD_ID to BASE, ONLINE_ID to FULL), decide(shenzhen, 14.0, MapInputs(onlineTiles = online, worldBaseUrl = world)).shape())
        assertEquals(listOf(ONLINE_ID to FULL), decide(shenzhen, 14.0, MapInputs(onlineTiles = online)).shape())
        assertEquals(listOf(WORLD_ID to FULL), decide(shenzhen, 14.0, MapInputs(worldBaseUrl = world)).shape())
        assertEquals(MapStack.EMPTY, decide(shenzhen, 14.0, MapInputs.NONE))
    }

    @Test
    fun privateModeNeverHasAnOnlineSource() {
        assertNull(OnlineAccess.of(OrbitSettings(privateMode = true)).tiles)
        val rnd = Random(7)
        for (inputs in listOf(MapInputs(listOf(ams, delhi), worldBaseUrl = world), MapInputs(listOf(ams)), MapInputs(worldBaseUrl = world), MapInputs.NONE)) {
            repeat(500) {
                val c = LngLat(rnd.nextDouble(-179.0, 179.0), rnd.nextDouble(-80.0, 80.0))
                val stack = decide(c, rnd.nextDouble(0.0, 20.0), inputs, half = rnd.nextDouble(0.001, 20.0))
                assertFalse(stack.online)
                assertTrue(stack.sources.none { it.id == ONLINE_ID })
            }
            assertFalse(MapStacking.decide(null, null, null, inputs).online)
        }
    }

    @Test
    fun insideADownloadedRegionAtZoomFiveOrMoreNoOnlineSource() {
        val rnd = Random(11)
        val box = Box.of(AMSTERDAM_BBOX)!!
        val inputs = MapInputs(listOf(ams, delhi), onlineTiles = online, worldBaseUrl = world)
        repeat(1000) {
            val w = rnd.nextDouble(box.west, box.east)
            val e = rnd.nextDouble(w, box.east)
            val s = rnd.nextDouble(box.south, box.north)
            val n = rnd.nextDouble(s, box.north)
            val v = Box(w, s, e, n)
            val c = LngLat((w + e) / 2, (s + n) / 2)
            val stack = MapStacking.decide(v, c, rnd.nextDouble(MapStacking.LOCAL_MIN_ZOOM, 22.0), inputs)
            assertFalse("$v", stack.online)
            assertEquals(id(ams), stack.primary!!.id)
        }
    }

    @Test
    fun worldBaseAbsentChangesNothingElse() {
        val edge = LngLat(4.71, 52.35)
        val withWorld = MapInputs(listOf(ams), onlineTiles = online, worldBaseUrl = world)
        val without = withWorld.copy(worldBaseUrl = null)
        for ((c, z) in listOf(CENTRAAL to 14.0, edge to 14.0, shenzhen to 14.0, CENTRAAL to 3.0)) {
            val a = decide(c, z, withWorld).sources.filter { it.kind != StackSource.Kind.WORLD }
            val b = decide(c, z, without).sources
            assertEquals(a, b)
            assertTrue(b.none { it.kind == StackSource.Kind.WORLD })
        }
        assertEquals(listOf(ONLINE_ID to FULL), MapStacking.decide(null, null, null, without.copy(regions = emptyList())).shape())
    }

    @Test
    fun theActiveRegionWinsWhereRegionsOverlapElseTheSmallest() {
        val nl = tiles("netherlands", NETHERLANDS_BBOX)
        val inputs = MapInputs(listOf(nl, ams), onlineTiles = online)
        // The view is inside both: the smallest box holding the centre is the primary one, the other an edge source.
        assertEquals(listOf(id(nl) to LIGHT, id(ams) to FULL), decide(CENTRAAL, 14.0, inputs).shape())
        assertEquals(listOf(id(ams) to LIGHT, id(nl) to FULL), decide(CENTRAAL, 14.0, inputs.copy(active = "netherlands")).shape())
    }

    /**
     * The owner's map in Noida: Delhi NCR (cut to its box) and a state extract whose box holds Noida
     * too (Haryana's box runs to 77.62 E) but whose map has no data there. With the state active it was
     * drawn in full and Delhi NCR as an edge source: roads and water only, no buildings, names, points
     * of interest, rail lines or paths.
     */
    @Test
    fun aRegionCutToItsBoxIsDrawnInFullWhereAnActiveStatesBoxHoldsTheCentre() {
        val ncr = tiles("delhi-ncr", DELHI_BBOX, fillsBox = true)
        val haryana = tiles("india-northern-zone-haryana", listOf(74.44, 27.63, 77.62, 30.95))
        val noida = LngLat(77.40, 28.517)
        val inputs = MapInputs(listOf(haryana, ncr), active = haryana.id, worldBaseUrl = world)
        for (online in listOf(null, this.online)) {
            val i = inputs.copy(onlineTiles = online)
            // Zoomed in close (the owner's view) and at city zoom: Delhi NCR in full, the state at the edge.
            for (zoom in listOf(17.5, 12.0)) {
                assertEquals(listOf(WORLD_ID to UNDER, id(haryana) to LIGHT, id(ncr) to FULL), decide(noida, zoom, i).shape())
            }
            // Delhi NCR active: the same map (it was already right then).
            assertEquals(decide(noida, 17.5, i), decide(noida, 17.5, i.copy(active = ncr.id)))
            // Outside Delhi NCR's box (Panipat, Haryana): the state, in full.
            assertEquals(listOf(WORLD_ID to UNDER, id(haryana) to FULL), decide(LngLat(76.97, 29.39), 14.0, i).shape())
        }
        // No more drawing than before: one full layer set, the same sources as with Delhi NCR active.
        val before = decide(noida, 17.5, inputs.copy(active = ncr.id))
        val after = decide(noida, 17.5, inputs)
        assertEquals(1, after.sources.count { it.layers == FULL })
        assertEquals(before.sources.map { it.layers }.sorted(), after.sources.map { it.layers }.sorted())
        // Two regions cut to their boxes: the active one, else the smallest, as before.
        val city = tiles("noida-city", listOf(77.3, 28.45, 77.5, 28.65), fillsBox = true)
        assertEquals(id(city), decide(noida, 15.0, MapInputs(listOf(ncr, city))).primary!!.id)
        assertEquals(id(ncr), decide(noida, 15.0, MapInputs(listOf(ncr, city), active = ncr.id)).primary!!.id)
    }

    @Test
    fun edgeRegionsAreCapped() {
        val regions = (0 until 8).map { i -> tiles("r$i", listOf(4.0 + i * 0.1, 52.0, 4.1 + i * 0.1, 53.0)) }
        val stack = decide(LngLat(4.35, 52.5), 9.0, MapInputs(regions), half = 0.4)
        assertEquals(1 + MapStacking.MAX_EDGE_SOURCES, stack.sources.size)
        assertEquals("r3", stack.primary!!.region)
        // With the online map at the uncovered edge, it takes one of the light sets.
        val withOnline = decide(LngLat(4.35, 52.5), 9.0, MapInputs(regions, onlineTiles = online), half = 0.4)
        assertEquals(1 + MapStacking.MAX_EDGE_SOURCES, withOnline.sources.size)
        assertTrue(withOnline.online)
    }

    @Test
    fun beforeTheCameraIsKnownTheActiveRegionIsShownWithoutAnyOnlineRequest() {
        val inputs = MapInputs(listOf(ams), active = "amsterdam", onlineTiles = online, worldBaseUrl = world)
        assertEquals(listOf(WORLD_ID to UNDER, id(ams) to FULL), MapStacking.decide(null, null, null, inputs).shape())
        assertEquals(listOf(WORLD_ID to BASE, ONLINE_ID to FULL), MapStacking.decide(null, null, null, MapInputs(onlineTiles = online, worldBaseUrl = world)).shape())
        assertEquals(listOf(WORLD_ID to FULL), MapStacking.decide(null, null, null, MapInputs(worldBaseUrl = world)).shape())
        assertEquals(MapStack.EMPTY, MapStacking.decide(null, null, null, MapInputs.NONE))
    }

    @Test
    fun anUpdatedRegionFileIsANewSource() {
        assertNotEquals(id(ams), id(tiles("amsterdam", AMSTERDAM_BBOX, key = "amsterdam-2")))
        assertEquals(id(ams), id(tiles("amsterdam", AMSTERDAM_BBOX)))
    }

    @Test
    fun boxCoverageAndViews() {
        val a = Box(0.0, 0.0, 1.0, 1.0)
        val b = Box(1.0, 0.0, 2.0, 1.0)
        assertTrue(Box.covers(listOf(a, b), Box(0.5, 0.2, 1.5, 0.8)))
        assertFalse(Box.covers(listOf(a), Box(0.5, 0.2, 1.5, 0.8)))
        // An L of two boxes leaves a corner uncovered.
        assertFalse(Box.covers(listOf(Box(0.0, 0.0, 2.0, 1.0), Box(0.0, 1.0, 1.0, 2.0)), Box(0.5, 0.5, 1.5, 1.5)))
        assertTrue(Box.covers(listOf(Box(0.0, 0.0, 2.0, 1.0), Box(0.0, 1.0, 1.0, 2.0), Box(1.0, 1.0, 2.0, 2.0)), Box(0.5, 0.5, 1.5, 1.5)))
        assertFalse(Box.covers(emptyList(), a))
        // Across the antimeridian a view is the world's width.
        assertEquals(Box(-180.0, -10.0, 180.0, 10.0), Box.view(170.0, -10.0, -170.0, 10.0))
        assertFalse(a.intersects(b))
        assertTrue(a.intersects(Box(0.9, 0.0, 2.0, 1.0)))
    }
}
