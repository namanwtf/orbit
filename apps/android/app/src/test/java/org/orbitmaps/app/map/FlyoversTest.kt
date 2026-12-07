package org.orbitmaps.app.map

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.routing.RoutingFixtures.AMSTERDAM_BBOX
import org.orbitmaps.app.routing.RoutingFixtures.CENTRAAL
import org.orbitmaps.app.settings.OrbitSettings
import java.io.File

/** Bridges lifted above the roads they cross: the shadow layer, the bridge casings, their order and battery saver. */
class FlyoversTest {
    private fun asset(name: String): JSONObject =
        listOf(File("src/main/assets/styles/$name"), File("app/src/main/assets/styles/$name")).first { it.isFile }.readText().let(::JSONObject)

    private val withBasemap = listOf("orbit-day.json", "orbit-night.json")
    private val withoutBasemap = listOf("orbit-day-nobasemap.json", "orbit-night-nobasemap.json")

    private val online = OrbitSettings.DEFAULT_TILES_URL
    private val world = "pmtiles://file:///data/world/world-base.pmtiles"
    private val ams = RegionTiles("amsterdam", Box.of(AMSTERDAM_BBOX)!!, "pmtiles://file:///data/packs/amsterdam/amsterdam.pmtiles", "k")

    private fun layers(style: JSONObject): List<JSONObject> = style.getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    private fun ids(style: JSONObject) = layers(style).map { it.getString("id") }
    private fun layer(style: JSONObject, id: String): JSONObject? = layers(style).firstOrNull { it.getString("id") == id }
    private fun visibility(l: JSONObject) = l.optJSONObject("layout")?.optString("visibility")?.takeIf { it.isNotEmpty() } ?: "visible"

    private fun compose(template: JSONObject, c: LngLat, inputs: MapInputs, flyoverShadows: Boolean = true, buildings3d: Boolean = true) =
        OrbitStyle.compose(
            template, MapTheme.DAY, MapStacking.decide(Box(c.lon - 0.02, c.lat - 0.02, c.lon + 0.02, c.lat + 0.02), c, 14.0, inputs),
            OrbitStyle.BUNDLED_GLYPHS, navigating = false, buildings3d = buildings3d, flyoverShadows = flyoverShadows,
        )

    /** The value of a zoom-interpolated width ["interpolate", …, z0, v0, z1, v1, …] at its last stop. */
    private fun lastStop(width: JSONArray): Double = width.getDouble(width.length() - 1)

    @Test
    fun exportedStylesHaveOneBridgeShadowLayer() {
        for (name in withBasemap) {
            val style = asset(name)
            val shadows = layers(style).filter { it.getString("id") == Flyovers.SHADOW }
            assertEquals(name, 1, shadows.size)
            val s = shadows.single()
            assertEquals("line", s.getString("type"))
            assertEquals(OrbitStyle.TEMPLATE_SOURCE, s.getString("source"))
            assertTrue(style.getJSONObject("sources").has(s.getString("source")))
            assertEquals("transportation", s.getString("source-layer"))
            assertEquals(13.0, s.getDouble("minzoom"), 0.0)
            // Road bridges only (the attribute the pack tiles keep: the slimming reads it from these styles).
            val filter = s.getJSONArray("filter").toString()
            assertTrue(filter, filter.startsWith("[\"all\",[\"==\",[\"get\",\"brunnel\"],\"bridge\"],[\"in\",[\"get\",\"class\"],[\"literal\","))
            for (cls in listOf("motorway", "trunk", "primary", "secondary", "tertiary", "minor", "service")) assertTrue(cls, "\"$cls\"" in filter)
            assertFalse(filter, "\"rail\"" in filter)
            val paint = s.getJSONObject("paint")
            assertEquals("viewport", paint.getString("line-translate-anchor"))
            assertTrue(paint.getDouble("line-opacity") in 0.2..0.7)
            assertTrue(paint.getJSONArray("line-blur").toString().startsWith("[\"interpolate\""))
            // Shifted down (and a little right) on the screen: beside the deck, on the road beneath.
            val translate = paint.getJSONArray("line-translate")
            val far = translate.getJSONArray(translate.length() - 1).getJSONArray(1)
            assertTrue(far.getDouble(1) > far.getDouble(0) && far.getDouble(0) >= 0.0)
            // Exported visible; every value reads, so it can be re-created in place (StylePlan).
            assertEquals("visible", visibility(s))
            assertNotNull(LayerValues.all(s))
        }
        // Without a basemap there are no roads, so nothing to lift (and no shadow).
        for (name in withoutBasemap) {
            val style = asset(name)
            assertFalse(name, style.getJSONObject("sources").has(OrbitStyle.TEMPLATE_SOURCE))
            assertTrue(name, ids(style).none { it.startsWith("bridge-") })
        }
    }

    @Test
    fun shadowIsAboveTheGroundRoadsAndBelowTheBridges() {
        for (name in withBasemap) {
            val order = ids(asset(name))
            val s = order.indexOf(Flyovers.SHADOW)
            val ground = order.filter { Regex("^(road|tunnel)-(minor|major|highway)").containsMatchIn(it) }
            val bridges = order.filter { it.startsWith("bridge-") && it != Flyovers.SHADOW }
            assertEquals(6, ground.count { it.startsWith("road-") })
            assertEquals(6, bridges.size)
            assertTrue(ground.all { order.indexOf(it) < s })
            assertTrue(bridges.all { order.indexOf(it) > s })
            // The paths and rail are ground level too; the 3D buildings stay above every road.
            assertTrue(order.indexOf("path") < s && order.indexOf("rail") < s)
            assertTrue(order.indexOf(Buildings.EXTRUDED) > order.indexOf("bridge-highway"))
        }
        // Composed for a region on its edge (region full set, online edge set, world base): the shadow is
        // drawn from the primary source only, over every source's ground roads and the route's ground level
        // (a flyover the route passes under shades it), under the route's raised level and the labels.
        val c = compose(asset("orbit-day.json"), LngLat(4.71, 52.35), MapInputs(listOf(ams), onlineTiles = online, worldBaseUrl = world))
        val order = ids(c.style)
        val shadows = c.layers.filter { it.getString("id").endsWith(Flyovers.SHADOW) }
        assertEquals(listOf(Flyovers.SHADOW), shadows.map { it.getString("id") })
        assertEquals(MapStacking.regionSourceId(ams), shadows.single().getString("source"))
        val s = order.indexOf(Flyovers.SHADOW)
        assertTrue(s > order.indexOf("road-highway"))
        assertTrue(s > order.indexOf("${MapStacking.ONLINE_ID}/road-highway"))
        assertTrue(s < order.indexOf("bridge-minor-case"))
        assertTrue(s > order.indexOf("${OrbitStyle.ROUTE}-casing"))
        assertTrue(s > order.indexOf(OrbitStyle.ROUTE_SHEEN))
        assertTrue(s < order.indexOf(OrbitStyle.ROUTE_RAISED_CASING))
        assertTrue(s < order.indexOf(OrbitStyle.FIRST_LABEL_LAYER))
        assertFalse(Flyovers.SHADOW in OrbitStyle.LIGHT_IDS || Flyovers.SHADOW in OrbitStyle.UNDER_IDS)
    }

    @Test
    fun bridgeCasingsAreWiderAndInTheirOwnColour() {
        for (name in withBasemap) {
            val style = asset(name)
            for (cls in listOf("minor", "major", "highway")) {
                val bridge = layer(style, "bridge-$cls-case")!!.getJSONObject("paint")
                val road = layer(style, "road-$cls-case")!!.getJSONObject("paint")
                assertNotEquals("$name $cls", road.getString("line-color"), bridge.getString("line-color"))
                assertTrue("$name $cls", lastStop(bridge.getJSONArray("line-width")) > lastStop(road.getJSONArray("line-width")))
                // The deck keeps the road's width and colour.
                val deck = layer(style, "bridge-$cls")!!
                assertEquals(layer(style, "road-$cls")!!.getJSONObject("paint").toString(), deck.getJSONObject("paint").toString())
                // Stacked bridges: the higher OSM layer last (1 where a bridge has none).
                for (l in listOf(deck, layer(style, "bridge-$cls-case")!!)) {
                    assertEquals("[\"coalesce\",[\"get\",\"layer\"],1]", l.getJSONObject("layout").getJSONArray("line-sort-key").toString())
                }
                // Ground roads are not sorted (no extra layout work).
                assertNull(layer(style, "road-$cls")!!.getJSONObject("layout").opt("line-sort-key"))
            }
        }
        // Day and night share the stack; only colours differ.
        assertEquals(ids(asset("orbit-day.json")), ids(asset("orbit-night.json")))
    }

    @Test
    fun batterySaverHidesTheShadowOnly() {
        assertTrue(Flyovers.shown(batterySaver = false))
        assertFalse(Flyovers.shown(batterySaver = true))
        val template = asset("orbit-day.json")
        // Private mode (no online map) or not: the shadow follows battery saver alone.
        for (inputs in listOf(MapInputs(listOf(ams)), MapInputs(listOf(ams), onlineTiles = online, worldBaseUrl = world))) {
            for (saver in listOf(false, true)) {
                val c = compose(template, CENTRAAL, inputs, flyoverShadows = Flyovers.shown(saver), buildings3d = Buildings.shown(true, saver))
                assertEquals(if (saver) "none" else "visible", visibility(layer(c.style, Flyovers.SHADOW)!!))
                // The bridges themselves always draw.
                assertTrue(listOf("bridge-highway-case", "bridge-highway").all { visibility(layer(c.style, it)!!) == "visible" })
            }
        }
        // Independent of the 3D buildings setting.
        val flatWithShadow = compose(template, CENTRAAL, MapInputs(listOf(ams)), flyoverShadows = true, buildings3d = false)
        assertEquals("visible", visibility(layer(flatWithShadow.style, Flyovers.SHADOW)!!))
        assertEquals("none", visibility(layer(flatWithShadow.style, Buildings.EXTRUDED)!!))
        // The flip is a visibility change in place, never a plan of new layers.
        val on = compose(template, CENTRAAL, MapInputs(listOf(ams)))
        val off = compose(template, CENTRAAL, MapInputs(listOf(ams)), flyoverShadows = false)
        assertTrue(StylePlan.of(on.layers, on.sources, off.layers, off.sources).isEmpty)
        assertEquals(mapOf(Flyovers.SHADOW to "none"), Flyovers.visibility(false, present = true))
        // An older export without the layer is left alone.
        assertEquals(emptyMap<String, String>(), Flyovers.visibility(true, present = false))
    }

    @Test
    fun theOnlineMapDrawsTheShadowAndARestackKeepsBatterySaver() {
        val template = asset("orbit-day.json")
        val inputs = MapInputs(listOf(ams), onlineTiles = online, worldBaseUrl = world)
        // Outside every region the online map (OpenFreeMap, the same OpenMapTiles schema) is the primary source.
        val out = compose(template, LngLat(4.69, 52.35), inputs, flyoverShadows = false)
        assertEquals(MapStacking.ONLINE_ID, layer(out.style, Flyovers.SHADOW)!!.getString("source"))
        // Crossing out of the region in battery saver: the shadow re-created on the online map stays hidden.
        val edge = compose(template, LngLat(4.71, 52.35), inputs, flyoverShadows = false)
        val plan = StylePlan.of(edge.layers, edge.sources, out.layers, out.sources)
        val added = plan.addLayers.map { it.first }.associateBy { it.getString("id") }
        assertEquals("none", added.getValue(Flyovers.SHADOW).getJSONObject("layout").getString("visibility"))
    }
}
