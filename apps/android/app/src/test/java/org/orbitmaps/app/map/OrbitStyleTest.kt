package org.orbitmaps.app.map

import org.json.JSONArray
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

class OrbitStyleTest {
    /** The exported style files (apps/web/scripts/export-style.mjs) checked in under assets. */
    private fun asset(name: String): JSONObject {
        val candidates = listOf(File("src/main/assets/styles/$name"), File("app/src/main/assets/styles/$name"))
        return JSONObject(candidates.first { it.isFile }.readText())
    }

    private fun ids(style: JSONObject): List<String> {
        val layers = style.getJSONArray("layers")
        return (0 until layers.length()).map { layers.getJSONObject(it).getString("id") }
    }

    @Test
    fun exportedStylesShareOneLayerStack() {
        val night = asset("orbit-night.json")
        val day = asset("orbit-day.json")
        assertEquals(ids(night), ids(day))
        assertEquals("vector", night.getJSONObject("sources").getJSONObject("omt").getString("type"))
        assertTrue("road-label" in ids(night))
    }

    @Test
    fun pointsAtThePackAndInsertsRuntimeLayersBelowLabels() {
        val json = OrbitStyle.build(asset("orbit-night.json"), MapTheme.NIGHT, "pmtiles://file:///data/packs/amsterdam/amsterdam.pmtiles", OrbitStyle.BUNDLED_GLYPHS)
        val style = JSONObject(json)
        assertEquals("pmtiles://file:///data/packs/amsterdam/amsterdam.pmtiles", style.getJSONObject("sources").getJSONObject("omt").getString("url"))
        assertEquals("asset://glyphs/{fontstack}/{range}.pbf", style.getString("glyphs"))
        val order = ids(style)
        assertTrue(order.indexOf(OrbitStyle.ROUTE) < order.indexOf("road-label"))
        assertTrue(order.indexOf(OrbitStyle.ROUTE_RAISED) < order.indexOf("road-label"))
        assertTrue(order.indexOf("${OrbitStyle.ALTERNATES}-casing") < order.indexOf(OrbitStyle.ROUTE))
        assertEquals(listOf(OrbitStyle.PUCK, OrbitStyle.PUCK_CAR_LAYER, OrbitStyle.PUCK_CAR_CHASE_LAYER), order.takeLast(3))
        // The accuracy circle sits under the dot (and under the keep-out boxes the names keep off).
        assertTrue(order.indexOf(OrbitStyle.PUCK_ACCURACY) in 0 until order.indexOf(OrbitStyle.PUCK))
        // The whole line's speed colours are a line gradient (RouteLevels.WHOLE): line metrics, as before levels.
        assertTrue(style.getJSONObject("sources").getJSONObject(OrbitStyle.ROUTE).getBoolean("lineMetrics"))
        // Written out so it can be checked with the MapLibre style validator.
        File("build/test-styles").apply { mkdirs() }.resolve("orbit-night-runtime.json").writeText(json)
    }

    @Test
    fun worksWithoutAPack() {
        val style = JSONObject(OrbitStyle.build(asset("orbit-day-nobasemap.json"), MapTheme.DAY, null, "https://example.org/{fontstack}/{range}.pbf"))
        assertTrue(!style.getJSONObject("sources").has("omt"))
        assertTrue(OrbitStyle.ROUTE in ids(style))
        assertEquals("https://example.org/{fontstack}/{range}.pbf", style.getString("glyphs"))
    }

    // ---- 3D buildings ---------------------------------------------------------

    private val ams = RegionTiles("amsterdam", Box.of(AMSTERDAM_BBOX)!!, "pmtiles://file:///data/packs/amsterdam/amsterdam.pmtiles", "k")
    private val world = "pmtiles://file:///data/world/world-base.pmtiles"

    private fun stack(c: LngLat, inputs: MapInputs) = MapStacking.decide(Box(c.lon - 0.02, c.lat - 0.02, c.lon + 0.02, c.lat + 0.02), c, 14.0, inputs)

    private fun layer(style: JSONObject, id: String): JSONObject? = style.getJSONArray("layers").let { a ->
        (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.getString("id") == id }
    }

    private fun visibility(l: JSONObject): String = l.optJSONObject("layout")?.optString("visibility")?.takeIf { it.isNotEmpty() } ?: "visible"

    @Test
    fun exportedStylesHaveCleanExtrudedBuildings() {
        for (theme in MapTheme.entries) {
            val style = asset("orbit-${theme.id}.json")
            val b = layer(style, Buildings.EXTRUDED)!!
            assertEquals("fill-extrusion", b.getString("type"))
            assertEquals("building", b.getString("source-layer"))
            assertEquals(15.0, b.getDouble("minzoom"), 0.0)
            val paint = b.getJSONObject("paint")
            // Heights from OpenMapTiles' render_height / render_min_height, rising from flat at zoom 15 to full at 16.
            val height = paint.getJSONArray("fill-extrusion-height").toString()
            assertTrue(height, height.startsWith("[\"interpolate\",[\"linear\"],[\"zoom\"],15,0,16,"))
            // OpenMapTiles' 5 m default (no height or levels tags) and a missing height both draw a low 4 m
            // block, never a 10 m cube: unknown-height blocks stay low; every building still draws.
            assertEquals("${Buildings.DEFAULT_HEIGHT_M}", "4")
            assertTrue(height, height.contains(Buildings.HEIGHT))
            assertTrue(paint.getJSONArray("fill-extrusion-base").toString().contains("[\"get\",\"render_min_height\"]"))
            assertTrue(paint.getBoolean("fill-extrusion-vertical-gradient"))
            // Nearly solid: solid massing, the streets behind show only faintly.
            assertTrue(paint.getDouble("fill-extrusion-opacity") in 0.7..0.9)
            // Coloured by height: low blocks a shade darker, tall ones lighter, the theme's colour between.
            val colour = paint.getJSONArray("fill-extrusion-color")
            assertEquals("[\"interpolate\",[\"linear\"],${Buildings.HEIGHT},4", colour.toString().substringBefore(",\"#"))
            assertEquals(listOf(4, 15, 40), listOf(3, 5, 7).map { colour.getInt(it) })
            assertEquals("[\"!=\",[\"get\",\"hide_3d\"],true]", b.getJSONArray("filter").toString())
            // Exported with 3D on: the flat footprints hidden, and a light (it shades the extrusions only).
            assertEquals("visible", visibility(b))
            assertEquals("none", visibility(layer(style, Buildings.FLAT)!!))
            assertEquals("viewport", style.getJSONObject("light").getString("anchor"))
            // Every value reads, so the layer can be re-created in place (StylePlan).
            assertTrue(LayerValues.all(b) != null)
        }
        assertFalse(Buildings.EXTRUDED in ids(asset("orbit-day-nobasemap.json")))
    }

    @Test
    fun buildingsBelongToThePrimarySetOnly() {
        val inputs = MapInputs(listOf(ams), onlineTiles = OrbitSettings.DEFAULT_TILES_URL, worldBaseUrl = world)
        // On the region's edge: the region (full set), the online map (edge set), the world base (underlay).
        val c = OrbitStyle.compose(asset("orbit-day.json"), MapTheme.DAY, stack(LngLat(4.71, 52.35), inputs), OrbitStyle.BUNDLED_GLYPHS, navigating = false)
        val buildings = c.layers.filter { it.optString("source-layer") in setOf("building", "flyover_deck", "flyover_pillar") }
        assertEquals(Buildings.IDS, buildings.map { it.getString("id") }.toSet())
        assertTrue(buildings.all { it.getString("source") == MapStacking.regionSourceId(ams) })
        assertFalse(Buildings.IDS.any { it in OrbitStyle.LIGHT_IDS || it in OrbitStyle.UNDER_IDS })
        // Above every road (they hide behind the blocks) and the route's ground level (it is on the
        // road), under the route's raised level and every label.
        val order = ids(c.style)
        val b = order.indexOf(Buildings.EXTRUDED)
        assertTrue(b > order.indexOf("bridge-highway"))
        assertTrue(b > order.indexOf("${MapStacking.ONLINE_ID}/road-highway"))
        assertTrue(b > order.indexOf("${OrbitStyle.ROUTE}-casing"))
        assertTrue(b < order.indexOf(OrbitStyle.ROUTE_RAISED_CASING))
        assertTrue(b < order.indexOf(OrbitStyle.FIRST_LABEL_LAYER))
        // The world base as the only source (Private mode, no region in view) draws no buildings: it has none.
        val worldOnly = MapStack(listOf(StackSource(MapStacking.WORLD_ID, StackSource.Kind.WORLD, world, LayerSet.FULL)))
        val w = OrbitStyle.compose(asset("orbit-night.json"), MapTheme.NIGHT, worldOnly, OrbitStyle.BUNDLED_GLYPHS, navigating = false)
        assertTrue(w.layers.none { it.optString("source-layer") == "building" })
        assertTrue(w.layers.none { it.getString("id").endsWith(Buildings.DECK) })
        assertTrue("place-major" in ids(w.style))
    }

    @Test
    fun exportedStylesHaveRaisedFlyoverDecks() {
        for (theme in MapTheme.entries) {
            val style = asset("orbit-${theme.id}.json")
            val d = layer(style, Buildings.DECK)!!
            assertEquals("fill-extrusion", d.getString("type"))
            assertEquals("flyover_deck", d.getString("source-layer"))
            assertEquals(DeckHeight.MIN_ZOOM, d.getDouble("minzoom"), 0.0)
            assertEquals("visible", visibility(d))
            val paint = d.getJSONObject("paint")
            // Its heights are DeckHeight's (DeckHeightTest checks the very expressions); a 2.5 m slab.
            assertTrue(paint.getJSONArray("fill-extrusion-height").toString().contains("[\"*\",5,[\"-\",[\"coalesce\",[\"get\",\"level\"],1],1]]"))
            assertTrue(paint.getJSONArray("fill-extrusion-base").toString().contains("2.5]]"))
            assertTrue(paint.getBoolean("fill-extrusion-vertical-gradient"))
            // Its sides stand out from the bridge lines: never the bridge casing's colour.
            val casing = layer(style, "bridge-highway-case")!!.getJSONObject("paint").get("line-color").toString()
            assertFalse(paint.get("fill-extrusion-color").toString().contains(casing))
            // Every value reads, so the layer can be re-created in place (StylePlan).
            assertTrue(LayerValues.all(d) != null)
            // Its shadow on the ground (a fill, shifted down the screen) and its pillars (up to its underside).
            val shadow = layer(style, Buildings.DECK_SHADOW)!!
            assertEquals("fill", shadow.getString("type"))
            assertEquals("flyover_deck", shadow.getString("source-layer"))
            assertEquals("viewport", shadow.getJSONObject("paint").getString("fill-translate-anchor"))
            assertTrue(LayerValues.all(shadow) != null)
            val pillar = layer(style, Buildings.PILLAR)!!
            assertEquals("fill-extrusion", pillar.getString("type"))
            assertEquals("flyover_pillar", pillar.getString("source-layer"))
            assertEquals(paint.get("fill-extrusion-base").toString(), pillar.getJSONObject("paint").get("fill-extrusion-height").toString())
            assertEquals(0, pillar.getJSONObject("paint").getInt("fill-extrusion-base"))
            assertTrue(LayerValues.all(pillar) != null)
            // After every bridge line: the shadow, the pillars, the decks, then the 3D buildings.
            val order = ids(style)
            val e = order.indexOf(Buildings.EXTRUDED)
            assertEquals(listOf(Buildings.DECK_SHADOW, Buildings.PILLAR, Buildings.DECK), order.subList(e - 3, e))
            assertTrue(order.filter { it.startsWith("bridge-") }.all { order.indexOf(it) < order.indexOf(Buildings.DECK_SHADOW) })
        }
        assertFalse(Buildings.DECK in ids(asset("orbit-day-nobasemap.json")))
    }

    @Test
    fun flyoverDecksRenderAtThePrimaryPacksScale() {
        // The drawn deck layer divides a ramp share by the primary pack's scale: an older pack that
        // declares none (null) reads at the twentieths scale, a pack that declares the hundredths scale
        // reads at it. So today's live packs (no declared scale) render correctly the moment this ships.
        val box = Box.of(AMSTERDAM_BBOX)!!
        val cases = mapOf(
            null to DeckHeight.V4_RAMP_UNITS, // an older, currently-published pack
            100 to 100, // a pack built on the hundredths scale
            20 to 20,
        )
        for ((declared, scale) in cases) {
            val region = RegionTiles("amsterdam", box, "pmtiles://file:///data/packs/amsterdam/amsterdam.pmtiles", "k", deckRampUnits = declared)
            val c = OrbitStyle.compose(asset("orbit-night.json"), MapTheme.NIGHT, stack(CENTRAAL, MapInputs(listOf(region))), OrbitStyle.BUNDLED_GLYPHS, navigating = true)
            val deck = c.layers.single { it.getString("id") == Buildings.DECK }.getJSONObject("paint")
            val top = DeckHeight.topExpression(scale)
            assertEquals(JSONArray(DeckHeight.byZoom(top)).toString(), deck.getJSONArray("fill-extrusion-height").toString())
            assertEquals(JSONArray(DeckHeight.byZoom(top, DeckHeight.THICKNESS_M)).toString(), deck.getJSONArray("fill-extrusion-base").toString())
            // The divisor is the pack's scale, nothing else.
            assertTrue("scale $scale", deck.getJSONArray("fill-extrusion-height").toString().contains("[\"get\",\"ramp\"],$scale],$scale]"))
            val pillar = c.layers.single { it.getString("id") == Buildings.PILLAR }.getJSONObject("paint")
            assertEquals(JSONArray(DeckHeight.byZoom(top, DeckHeight.THICKNESS_M)).toString(), pillar.getJSONArray("fill-extrusion-height").toString())
        }
    }

    @Test
    fun decksSitBetweenTheGroundRouteAndTheRaisedRoute() {
        val c = OrbitStyle.compose(asset("orbit-night.json"), MapTheme.NIGHT, stack(CENTRAAL, MapInputs(listOf(ams))), OrbitStyle.BUNDLED_GLYPHS, navigating = true)
        val order = ids(c.style)
        val d = order.indexOf(Buildings.DECK)
        // A deck in front of the ground route covers it (as the flyover does); the see-through route,
        // the route's own bridges and every label are drawn over the decks.
        for (id in listOf("${OrbitStyle.ROUTE}-casing", OrbitStyle.ROUTE, OrbitStyle.ROUTE_PIECES, OrbitStyle.ROUTE_TUNNEL, "bridge-highway")) {
            assertTrue(id, order.indexOf(id) in 0 until d)
        }
        for (
            id in listOf(
                OrbitStyle.ROUTE_XRAY, OrbitStyle.ROUTE_RAISED_SHADOW, OrbitStyle.ROUTE_BRIDGE_CASING, OrbitStyle.ROUTE_BRIDGE,
                OrbitStyle.ROUTE_RAISED, OrbitStyle.FIRST_LABEL_LAYER, "road-label-major", OrbitStyle.PUCK,
            )
        ) {
            assertTrue(id, order.indexOf(id) > d)
        }
    }

    @Test
    fun decksGoWithThe3dBuildings() {
        val s = stack(CENTRAAL, MapInputs(listOf(ams)))
        for (on in listOf(true, false)) {
            for (theme in MapTheme.entries) {
                val c = OrbitStyle.compose(asset("orbit-${theme.id}.json"), theme, s, OrbitStyle.BUNDLED_GLYPHS, navigating = false, buildings3d = on)
                for (id in Buildings.WITH_3D) {
                    assertEquals(if (on) "visible" else "none", visibility(layer(c.style, id)!!))
                    assertEquals(visibility(layer(c.style, Buildings.EXTRUDED)!!), visibility(layer(c.style, id)!!))
                }
            }
        }
        val all = setOf(Buildings.FLAT, Buildings.EXTRUDED, Buildings.DECK)
        assertEquals(mapOf(Buildings.DECK to "visible", Buildings.EXTRUDED to "visible", Buildings.FLAT to "none"), Buildings.visibility(true, all))
        assertEquals(mapOf(Buildings.DECK to "none", Buildings.EXTRUDED to "none", Buildings.FLAT to "visible"), Buildings.visibility(false, all))
        // Battery saver (Buildings.shown false) hides them with the 3D buildings.
        assertEquals("none", Buildings.visibility(Buildings.shown(setting = true, batterySaver = true), all)[Buildings.DECK])
        val withShadow = Buildings.IDS
        val off = Buildings.visibility(Buildings.shown(setting = true, batterySaver = true), withShadow)
        assertEquals(listOf("none", "none", "none"), Buildings.WITH_3D.map { off[it] })
        assertEquals("visible", off[Buildings.FLAT])
    }

    @Test
    fun buildingsSettingAndBatterySaverPickTheVisibleLayer() {
        assertTrue(Buildings.shown(setting = true, batterySaver = false))
        assertFalse(Buildings.shown(setting = true, batterySaver = true))
        assertFalse(Buildings.shown(setting = false, batterySaver = false))
        assertFalse(Buildings.shown(setting = false, batterySaver = true))
        val s = stack(CENTRAAL, MapInputs(listOf(ams)))
        for ((on, extruded, flat) in listOf(Triple(true, "visible", "none"), Triple(false, "none", "visible"))) {
            val c = OrbitStyle.compose(asset("orbit-day.json"), MapTheme.DAY, s, OrbitStyle.BUNDLED_GLYPHS, navigating = true, buildings3d = on)
            assertEquals(extruded, visibility(layer(c.style, Buildings.EXTRUDED)!!))
            assertEquals(flat, visibility(layer(c.style, Buildings.FLAT)!!))
            // The navigation map mode is independent.
            assertTrue(c.navigationPois.layerIds.all { visibility(layer(c.style, it)!!) == "none" })
        }
        // An older export without the 3D layer keeps its flat footprints either way.
        assertEquals(mapOf(Buildings.FLAT to "visible"), Buildings.visibility(false, setOf(Buildings.FLAT)))
        assertEquals(mapOf(Buildings.FLAT to "visible"), Buildings.visibility(true, setOf(Buildings.FLAT)))
        assertEquals(emptyMap<String, String>(), Buildings.visibility(true, emptySet()))
    }

    @Test
    fun theAccuracyCircleGrowsWithTheMapAndLiesOnTheGround() {
        val json = OrbitStyle.build(asset("orbit-night.json"), MapTheme.NIGHT, "pmtiles://file:///x.pmtiles", OrbitStyle.BUNDLED_GLYPHS)
        val layers = JSONObject(json).getJSONArray("layers")
        val ring = (0 until layers.length()).map { layers.getJSONObject(it) }.single { it.getString("id") == OrbitStyle.PUCK_ACCURACY }
        assertEquals("circle", ring.getString("type"))
        assertEquals(OrbitStyle.PUCK, ring.getString("source"))
        assertEquals("""["has","${OrbitStyle.ACCURACY_PX0}"]""", ring.getJSONArray("filter").toString())
        val paint = ring.getJSONObject("paint")
        // Doubling per zoom level from the zoom-0 radius: exponential base 2 from 0 to 24.
        val radius = paint.getJSONArray("circle-radius").toString()
        assertTrue(radius, radius.startsWith("""["interpolate",["exponential",2],["zoom"],0,["get","acc0"],24,["*",["get","acc0"],16777216]"""))
        assertEquals("map", paint.getString("circle-pitch-alignment"))
        // Blue like the live dot, grey like the old one.
        assertTrue(paint.getJSONArray("circle-color").toString().contains("#3B82F6"))
        assertTrue(paint.getJSONArray("circle-color").toString().contains("#6B7280"))
        assertEquals(null, OrbitStyle.accuracyPxAtZoom0(null, 52.0))
        assertEquals(null, OrbitStyle.accuracyPxAtZoom0(0.0, 52.0))
    }
}
