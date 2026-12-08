package org.orbitmaps.app.map

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.routing.RoutingFixtures.AMSTERDAM_BBOX
import org.orbitmaps.app.settings.OrbitSettings
import java.io.File

/**
 * The Borders setting ([BorderView], [Borders]): which border layers each view shows, the
 * default by the phone's country, and how the composed style draws them per source.
 */
class BordersTest {
    private fun asset(name: String): JSONObject {
        val candidates = listOf(File("src/main/assets/styles/$name"), File("app/src/main/assets/styles/$name"))
        return JSONObject(candidates.first { it.isFile }.readText())
    }

    private fun layers(style: JSONObject): List<JSONObject> = style.getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    private fun visibility(l: JSONObject): String = l.optJSONObject("layout")?.optString("visibility")?.takeIf { it.isNotEmpty() } ?: "visible"

    private val ams = RegionTiles("amsterdam", Box.of(AMSTERDAM_BBOX)!!, "pmtiles://file:///data/packs/amsterdam/amsterdam.pmtiles", "k")
    private val world = "pmtiles://file:///data/world/world-base.pmtiles"
    private val worldLayer = { id: String -> "${MapStacking.WORLD_ID}/$id" }

    private fun stack(c: LngLat, inputs: MapInputs) = MapStacking.decide(Box(c.lon - 0.02, c.lat - 0.02, c.lon + 0.02, c.lat + 0.02), c, 14.0, inputs)

    @Test
    fun eachViewShowsItsLayers() {
        assertEquals(setOf(Borders.LOCAL, Borders.LOCAL_DISPUTED), Borders.shown(BorderView.LOCAL))
        assertEquals(setOf(Borders.COUNTRY, Borders.INDIA), Borders.shown(BorderView.INDIA))
        assertEquals(setOf(Borders.COUNTRY), Borders.shown(BorderView.NEUTRAL))
        // India's claim lines only in the India view; OpenStreetMap's disputed lines only in the local view.
        assertEquals(listOf(BorderView.INDIA), BorderView.entries.filter { Borders.INDIA in Borders.shown(it) })
        assertEquals(listOf(BorderView.LOCAL), BorderView.entries.filter { Borders.LOCAL_DISPUTED in Borders.shown(it) })
        // The world base's lines are never shown together with OpenStreetMap's: one set of country lines per view.
        for (v in BorderView.entries) assertFalse(v.id, Borders.shown(v).any { it in Borders.WORLD_ONLY } && Borders.shown(v).any { it in Borders.LOCAL_IDS })
    }

    @Test
    fun visibilityCoversEverySourcesInstances() {
        val ids = listOf("water", Borders.LOCAL, "omt-online/${Borders.LOCAL_DISPUTED}", worldLayer(Borders.COUNTRY), worldLayer(Borders.INDIA))
        assertEquals(
            mapOf(Borders.LOCAL to "none", "omt-online/${Borders.LOCAL_DISPUTED}" to "none", worldLayer(Borders.COUNTRY) to "visible", worldLayer(Borders.INDIA) to "visible"),
            Borders.visibility(BorderView.INDIA, ids),
        )
        assertEquals(
            mapOf(Borders.LOCAL to "visible", "omt-online/${Borders.LOCAL_DISPUTED}" to "visible", worldLayer(Borders.COUNTRY) to "none", worldLayer(Borders.INDIA) to "none"),
            Borders.visibility(BorderView.LOCAL, ids),
        )
        assertEquals("none", Borders.visibility(BorderView.NEUTRAL, ids)[worldLayer(Borders.INDIA)])
        assertEquals("visible", Borders.visibility(BorderView.NEUTRAL, ids)[worldLayer(Borders.COUNTRY)])
        assertEquals(Borders.COUNTRY, Borders.templateId(worldLayer(Borders.COUNTRY)))
        assertEquals("water", Borders.templateId("water"))
    }

    @Test
    fun defaultIsIndiaViewWhenThePhoneIsInOrForIndia() {
        assertEquals(BorderView.INDIA, Borders.defaultView("in", "in", "IN"))
        // Any one of them: the network (in India with a foreign SIM), the SIM, the region setting.
        assertEquals(BorderView.INDIA, Borders.defaultView("in", "us", "US"))
        assertEquals(BorderView.INDIA, Borders.defaultView("", "in", "GB"))
        assertEquals(BorderView.INDIA, Borders.defaultView(null, null, "IN"))
        assertEquals(BorderView.INDIA, Borders.defaultView(" IN ", null, null))
        // Elsewhere: the local view.
        assertEquals(BorderView.LOCAL, Borders.defaultView("nl", "nl", "NL"))
        assertEquals(BorderView.LOCAL, Borders.defaultView(null, null, ""))
        assertEquals(BorderView.LOCAL, Borders.defaultView("pk", "cn", "BD"))
    }

    @Test
    fun viewsHaveStableIdsAndPlainLabels() {
        assertEquals(listOf("local", "india", "neutral"), BorderView.entries.map { it.id })
        assertEquals(listOf("Local view", "India view", "Neutral"), BorderView.entries.map { it.label })
        assertEquals(BorderView.INDIA, BorderView.byId("india"))
        assertNull(BorderView.byId("pakistan"))
        assertNull(BorderView.byId(null))
        assertEquals(BorderView.NEUTRAL, Borders.EXPORTED)
    }

    @Test
    fun theExportedStyleStartsNeutralWithTheFourLayers() {
        for (theme in MapTheme.entries) {
            val byId = layers(asset("orbit-${theme.id}.json")).associateBy { it.getString("id") }
            assertTrue(Borders.IDS.all { it in byId })
            for (id in Borders.IDS) assertEquals("${theme.id} $id", if (id in Borders.shown(Borders.EXPORTED)) "visible" else "none", visibility(byId.getValue(id)))
            assertEquals("boundary_view", byId.getValue(Borders.INDIA).getString("source-layer"))
            assertEquals(JSONArray("""["all",["==",["get","view"],"IN"],["==",["get","admin_level"],2]]""").toString(), byId.getValue(Borders.INDIA).getJSONArray("filter").toString())
            for (id in listOf(Borders.COUNTRY, Borders.LOCAL, Borders.LOCAL_DISPUTED)) assertEquals("boundary", byId.getValue(id).getString("source-layer"))
        }
    }

    @Test
    fun applyToWritesTheViewIntoTheStyle() {
        val style = asset("orbit-night.json")
        Borders.applyTo(style, BorderView.INDIA)
        val byId = layers(style).associateBy { it.getString("id") }
        assertEquals("visible", visibility(byId.getValue(Borders.COUNTRY)))
        assertEquals("visible", visibility(byId.getValue(Borders.INDIA)))
        assertEquals("none", visibility(byId.getValue(Borders.LOCAL)))
        assertEquals("none", visibility(byId.getValue(Borders.LOCAL_DISPUTED)))
        // Other layers keep their own layout.
        assertEquals("round", byId.getValue(Borders.COUNTRY).getJSONObject("layout").getString("line-join"))
        assertEquals("visible", visibility(byId.getValue("water")))
    }

    @Test
    fun indiaAndNeutralLinesComeFromTheWorldBaseOnlyAtEveryZoom() {
        // A region with the online map past its edge and the world base under both.
        val inputs = MapInputs(listOf(ams), onlineTiles = OrbitSettings.DEFAULT_TILES_URL, worldBaseUrl = world)
        for (view in BorderView.entries) {
            val c = OrbitStyle.compose(asset("orbit-day.json"), MapTheme.DAY, stack(LngLat(4.71, 52.35), inputs), OrbitStyle.BUNDLED_GLYPHS, navigating = false, borders = view)
            val borders = c.layers.filter { Borders.templateId(it.getString("id")) in Borders.IDS }
            for (l in borders) {
                val id = Borders.templateId(l.getString("id"))
                if (id in Borders.WORLD_ONLY) {
                    assertEquals(id, MapStacking.WORLD_ID, l.getString("source"))
                    // The world base under a region is capped at UNDER_MAX_ZOOM for its land and water, not for these.
                    assertFalse(id, l.has("maxzoom"))
                } else {
                    assertTrue(id, l.getString("source") != MapStacking.WORLD_ID)
                }
                assertEquals("${view.id} $id", if (id in Borders.shown(view)) "visible" else "none", visibility(l))
            }
            // Local lines from the region (primary) and the online map (edge); the world base's from it alone.
            assertEquals(
                setOf(Borders.LOCAL, Borders.LOCAL_DISPUTED, "${MapStacking.ONLINE_ID}/${Borders.LOCAL}", "${MapStacking.ONLINE_ID}/${Borders.LOCAL_DISPUTED}", worldLayer(Borders.COUNTRY), worldLayer(Borders.INDIA)),
                borders.map { it.getString("id") }.toSet(),
            )
            // Every source's borders over every source's fills, under every ground road.
            val order = c.layers.map { it.getString("id") }
            val firstBorder = borders.minOf { order.indexOf(it.getString("id")) }
            val lastBorder = borders.maxOf { order.indexOf(it.getString("id")) }
            for (fill in listOf("water", "park", "${MapStacking.ONLINE_ID}/water", worldLayer("water"))) assertTrue(fill, order.indexOf(fill) < firstBorder)
            for (road in listOf("road-minor", "${MapStacking.ONLINE_ID}/road-minor")) assertTrue(road, order.indexOf(road) > lastBorder)
            assertTrue(order.indexOf(OrbitStyle.ROUTE_TUNNEL) < firstBorder)
            assertTrue(order.indexOf(OrbitStyle.ROUTE) > lastBorder)
        }
        // No world base: the india and neutral views have no country line to draw.
        val regionOnly = OrbitStyle.compose(asset("orbit-day.json"), MapTheme.DAY, stack(LngLat(4.9, 52.37), MapInputs(listOf(ams))), OrbitStyle.BUNDLED_GLYPHS, navigating = false, borders = BorderView.INDIA)
        assertTrue(regionOnly.layers.none { it.getString("id") in Borders.WORLD_ONLY })
    }

    @Test
    fun theWorldBaseAloneDrawsEveryView() {
        val worldOnly = MapStack(listOf(StackSource(MapStacking.WORLD_ID, StackSource.Kind.WORLD, world, LayerSet.FULL)))
        val c = OrbitStyle.compose(asset("orbit-night.json"), MapTheme.NIGHT, worldOnly, OrbitStyle.BUNDLED_GLYPHS, navigating = false, borders = BorderView.LOCAL)
        val ids = c.layers.map { it.getString("id") }
        assertTrue(Borders.IDS.all { it in ids })
        assertEquals("visible", visibility(c.layers.single { it.getString("id") == Borders.LOCAL }))
        assertEquals("none", visibility(c.layers.single { it.getString("id") == Borders.COUNTRY }))
    }

    @Test
    fun everyBorderLayerTakesTheLooksCountryColour() {
        for (look in MapLooks.ALL.filter { !it.ownColours }) {
            for (id in Borders.IDS) assertEquals(look.id, mapOf("line-color" to LookPalette.hex(look.palette.country)), MapLookPaint.colours(id, look.palette))
        }
        // A look without its own country colour draws borders in its state-line colour.
        val plain = LookPalette(
            land = 1, landuse = 2, park = 3, water = 4, building = 5, motorway = 6, primary = 7, minor = 8,
            casing = 9, casingMajor = 10, casingHighway = 11, label = 12, labelStrong = 13, halo = 14, boundary = 0x123456,
        )
        assertEquals(0x123456, plain.country)
        assertTrue(plain.country in plain.all)
    }
}
