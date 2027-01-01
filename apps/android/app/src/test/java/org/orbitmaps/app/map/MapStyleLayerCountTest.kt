package org.orbitmaps.app.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.routing.RoutingFixtures.AMSTERDAM_BBOX
import org.orbitmaps.app.routing.RoutingFixtures.CENTRAAL
import org.orbitmaps.app.settings.OrbitSettings
import java.io.File

/**
 * The style per stack ([OrbitStyle.compose]): sources, layer sets, order,
 * and the layer count before and after per-source layers (see the Android
 * README, "Map sources").
 */
class MapStyleLayerCountTest {
    private fun asset(name: String): JSONObject {
        val candidates = listOf(File("src/main/assets/styles/$name"), File("app/src/main/assets/styles/$name"))
        return JSONObject(candidates.first { it.isFile }.readText())
    }

    private val template = asset("orbit-night.json")
    private val online = OrbitSettings.DEFAULT_TILES_URL
    private val world = "pmtiles://file:///data/world/world-base.pmtiles"
    private val ams = RegionTiles("amsterdam", Box.of(AMSTERDAM_BBOX)!!, "pmtiles://file:///data/packs/amsterdam/amsterdam.pmtiles", "k")
    private val west = RegionTiles("west", Box(4.0, 52.0, 5.0, 53.0), "pmtiles://file:///data/packs/west/west.pmtiles", "k")
    private val east = RegionTiles("east", Box(5.0, 52.0, 6.0, 53.0), "pmtiles://file:///data/packs/east/east.pmtiles", "k")

    private fun compose(stack: MapStack, navigating: Boolean = false) =
        OrbitStyle.compose(template, MapTheme.NIGHT, stack, OrbitStyle.BUNDLED_GLYPHS, navigating)

    private fun stack(c: LngLat, zoom: Double, inputs: MapInputs, half: Double = 0.02) =
        MapStacking.decide(Box(c.lon - half, c.lat - half, c.lon + half, c.lat + half), c, zoom, inputs)

    private fun ids(style: JSONObject) = style.getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }

    @Test
    fun layerCountsStayReasonable() {
        val before = JSONObject(OrbitStyle.build(asset("orbit-night.json"), MapTheme.NIGHT, ams.url, OrbitStyle.BUNDLED_GLYPHS)).getJSONArray("layers").length()
        val edge = LngLat(4.71, 52.35)
        val cases = linkedMapOf(
            "region (before: one source)" to before,
            "region" to compose(stack(CENTRAAL, 14.0, MapInputs(listOf(ams), onlineTiles = online))).layers.size,
            "region + world base" to compose(stack(CENTRAAL, 14.0, MapInputs(listOf(ams), onlineTiles = online, worldBaseUrl = world))).layers.size,
            "online + world base" to compose(stack(LngLat(114.05, 22.54), 14.0, MapInputs(onlineTiles = online, worldBaseUrl = world))).layers.size,
            "region edge + online + world base" to compose(stack(edge, 14.0, MapInputs(listOf(ams), onlineTiles = online, worldBaseUrl = world))).layers.size,
            "two regions' border + world base" to compose(stack(LngLat(4.99, 52.5), 12.0, MapInputs(listOf(west, east), worldBaseUrl = world), 0.05)).layers.size,
            "world base only" to compose(MapStack(listOf(StackSource(MapStacking.WORLD_ID, StackSource.Kind.WORLD, world, LayerSet.FULL)))).layers.size,
            "nothing" to compose(MapStack.EMPTY).layers.size,
        )
        // Written out for the README table.
        File("build/test-styles").apply { mkdirs() }.resolve("layer-counts.txt").writeText(cases.entries.joinToString("\n") { "${it.key}: ${it.value}" })
        // The driving set spans z13–z16, so the points of interest draw in eight layers (poi-z14…z17 and
        // poi-drive-z13…z16), one more than a single driving tier would — every count below includes them.
        // 58 before peaks and house numbers (peak and housenumber text layers, in the style the pipeline slims to). 55 before 3D buildings (building-3d next to the hidden flat footprints), 56 before the bridge shadow (Flyovers), 57 before the route gloss sheen, 60 before the route's levels (tunnel, ground, raised: RouteLevels), 68 before the see-through route (OrbitStyle.ROUTE_XRAY), 69 before the whole line in one piece with its bridges drawn again (gradient and bridge layers), 74 before the raised flyover decks (Buildings.DECK), 75 before the country borders (Borders: four layers), 79 before the car puck's own flat layer (OrbitStyle.PUCK_CAR_LAYER), 80 before the decks' ground shadow and pillars (Buildings.DECK_SHADOW, Buildings.PILLAR), 82 before the boxes the names keep off while driving (LabelKeepOut.LAYER), 83 before a rough position's accuracy circle (OrbitStyle.PUCK_ACCURACY), 84 before the car puck's billboarded 3D chase layer (OrbitStyle.PUCK_CAR_CHASE_LAYER), drawn last of all.
        assertEquals(85, before)
        // The world base's own border layers (Borders.WORLD_ONLY) are drawn from it alone.
        assertEquals(before - Borders.WORLD_ONLY.size, cases["region"])
        assertEquals(before + OrbitStyle.UNDER_IDS.size, cases["region + world base"])
        assertEquals(before + OrbitStyle.UNDER_IDS.size + OrbitStyle.LIGHT_IDS.size, cases["region edge + online + world base"])
        // Worst case: the primary set, the underlay and the capped edge sets; never a second full set.
        val worst = before + OrbitStyle.UNDER_IDS.size + MapStacking.MAX_EDGE_SOURCES * OrbitStyle.LIGHT_IDS.size
        assertTrue(cases.values.all { it <= worst })
        assertTrue("a full set per source would be ${2 * before - 24}", worst < 2 * before)
        assertEquals(28, cases["nothing"]) // background + the runtime layers (the route on three levels and see-through, the destination, the accuracy circle, the keep-out boxes, the puck, and the car on its flat and chase layers)
    }

    @Test
    fun theRegionStackKeepsTheStylesOwnLayersAndPointsThemAtTheRegion() {
        val c = compose(stack(CENTRAAL, 14.0, MapInputs(listOf(ams), onlineTiles = online)))
        val built = JSONObject(OrbitStyle.build(asset("orbit-night.json"), MapTheme.NIGHT, ams.url, OrbitStyle.BUNDLED_GLYPHS))
        // The same layers in the same order, but for the world base's own borders: no world base here.
        assertEquals(ids(built).filter { it !in Borders.WORLD_ONLY }, ids(c.style))
        val sources = c.style.getJSONObject("sources")
        assertFalse(sources.has(OrbitStyle.TEMPLATE_SOURCE))
        val id = MapStacking.regionSourceId(ams)
        assertEquals(ams.url, sources.getJSONObject(id).getString("url"))
        assertTrue(sources.getJSONObject(id).getString("attribution").contains("OpenStreetMap"))
        for (layer in c.layers) {
            val src = layer.optString("source")
            if (src.isNotEmpty()) assertTrue("${layer.getString("id")} -> $src", sources.has(src))
        }
        // The navigation set is the same as the one-source style's.
        assertEquals(NavigationPois.of(built), c.navigationPois)
        assertEquals("asset://sprites/orbit-night", c.style.getString("sprite"))
    }

    @Test
    fun edgeSourcesUnderThePrimaryAndTheRouteUnderEveryLabel() {
        val c = compose(stack(LngLat(4.71, 52.35), 14.0, MapInputs(listOf(ams), onlineTiles = online, worldBaseUrl = world)))
        val order = ids(c.style)
        val layers = c.layers
        val sources = c.style.getJSONObject("sources")
        assertTrue(sources.getJSONObject(MapStacking.ONLINE_ID).getString("attribution").contains("OpenFreeMap"))
        assertEquals(online, sources.getJSONObject(MapStacking.ONLINE_ID).getString("url"))
        // The world base at a region's edge: land cover and water only, and not past UNDER_MAX_ZOOM
        // (the region is the real map here; the base only fills the strip past its edge), plus its
        // own country borders (Borders.WORLD_ONLY), at every zoom.
        val under = layers.filter { it.optString("source") == MapStacking.WORLD_ID }
        assertEquals(OrbitStyle.UNDER_IDS + Borders.WORLD_ONLY, under.map { it.getString("id").substringAfter('/') }.toSet())
        assertTrue(under.filter { it.getString("id").substringAfter('/') in OrbitStyle.UNDER_IDS }.all { it.getDouble("maxzoom") <= OrbitStyle.UNDER_MAX_ZOOM })
        assertTrue(under.filter { it.getString("id").substringAfter('/') in Borders.WORLD_ONLY }.none { it.has("maxzoom") })
        assertTrue(under.all { it.getString("id").startsWith("${MapStacking.WORLD_ID}/") })
        // The online map's edge set: no POIs, buildings or road labels.
        val edge = layers.filter { it.optString("source") == MapStacking.ONLINE_ID }.map { it.getString("id").substringAfter('/') }.toSet()
        assertEquals(OrbitStyle.LIGHT_IDS, edge)
        // Fills: world, then online, then the region; the route's raised level above every fill and line,
        // under every label.
        assertTrue(order.indexOf("${MapStacking.WORLD_ID}/water") < order.indexOf("${MapStacking.ONLINE_ID}/water"))
        assertTrue(order.indexOf("${MapStacking.ONLINE_ID}/water") < order.indexOf("water"))
        val route = order.indexOf(OrbitStyle.ROUTE_RAISED_CASING)
        for ((i, l) in layers.withIndex()) {
            val src = l.optString("source")
            if (src.isEmpty() || !src.startsWith("omt-")) continue
            if (l.getString("type") == "symbol" && l.getString("id").substringAfter('/').let { it == OrbitStyle.FIRST_LABEL_LAYER || order.indexOf(it) > order.indexOf(OrbitStyle.FIRST_LABEL_LAYER) }) {
                assertTrue("${l.getString("id")} above the route", i > route)
            } else if (l.getString("type") != "symbol") {
                assertTrue("${l.getString("id")} under the route", i < route)
            }
        }
        // The region's labels are placed before the online map's (above them).
        assertTrue(order.indexOf("place-major") > order.indexOf("${MapStacking.ONLINE_ID}/place-major"))
        assertEquals(listOf(OrbitStyle.PUCK, OrbitStyle.PUCK_CAR_LAYER, OrbitStyle.PUCK_CAR_CHASE_LAYER), order.takeLast(3))
        File("build/test-styles").apply { mkdirs() }.resolve("orbit-night-stacked.json").writeText(c.json)
    }

    @Test
    fun onlineOutsideEveryPackKeepsTheWorldBasePlaceLabelsUnderneathAtCityZoom() {
        // The owner's bug: online in Noida (no pack), city zoom, OpenFreeMap unreachable -> blank.
        val noida = LngLat(77.39, 28.54)
        val c = compose(stack(noida, 14.0, MapInputs(onlineTiles = online, worldBaseUrl = world)))
        val order = ids(c.style)
        // The world base is the bottom source, under the online map.
        assertTrue(order.indexOf("${MapStacking.WORLD_ID}/water") < order.indexOf("water"))
        // Its place labels draw at city zoom (not capped), so an unreachable online map still names
        // the place; they are placed below the online map's labels, so where it renders they collide away.
        val label = c.layers.single { it.getString("id") == "${MapStacking.WORLD_ID}/place-major" }
        assertTrue(!label.has("maxzoom") || label.getDouble("maxzoom") > 14.0)
        assertTrue(order.indexOf("${MapStacking.WORLD_ID}/place-major") < order.indexOf("place-major"))
        // The coarse land and water stay capped (their z7 geometry would bleed past the online map).
        for (id in OrbitStyle.UNDER_IDS) {
            assertTrue(id, c.layers.single { it.getString("id") == "${MapStacking.WORLD_ID}/$id" }.getDouble("maxzoom") <= OrbitStyle.UNDER_MAX_ZOOM)
        }
    }

    @Test
    fun navigatingHidesThePrimarySetsPois() {
        val c = compose(stack(CENTRAAL, 14.0, MapInputs(listOf(ams))), navigating = true)
        val hidden = c.layers.filter { it.optJSONObject("layout")?.optString("visibility") == "none" }.map { it.getString("id") }.toSet()
        // Besides the flat building footprints, hidden while the 3D buildings draw, and the border
        // layers of the views not shown (the neutral view by default: no local lines).
        assertEquals(c.navigationPois.layerIds + Buildings.FLAT + Borders.LOCAL_IDS, hidden)
        assertTrue(c.navigationPois.layerIds.isNotEmpty())
    }

    @Test
    fun theTemplateIsNotChanged() {
        val before = template.toString()
        compose(stack(LngLat(4.71, 52.35), 14.0, MapInputs(listOf(ams), onlineTiles = online, worldBaseUrl = world)))
        assertEquals(before, template.toString())
    }
}
