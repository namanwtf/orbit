package org.orbitmaps.app.map

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.settings.OrbitSettings
import java.io.File

/**
 * A world's changes to the style ([MapWorldPaint]): the template's layers
 * restyled, the extra layers in their places under the route's levels, the
 * overlay under every road, only bundled fonts, and a valid style that every
 * in-place change can rebuild.
 */
class MapWorldPaintTest {
    private fun template(theme: MapTheme): JSONObject {
        val candidates = listOf(File("src/main/assets/styles/orbit-${theme.id}.json"), File("app/src/main/assets/styles/orbit-${theme.id}.json"))
        return JSONObject(candidates.first { it.isFile }.readText())
    }

    private fun layers(style: JSONObject): List<JSONObject> = style.getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    private fun painted(look: MapLook): JSONObject = MapWorldPaint.apply(MapLookPaint.apply(JSONObject(template(look.base).toString()), look), look)

    private fun stack(): MapStack {
        val inputs = MapInputs(
            listOf(RegionTiles("a", Box(4.7, 52.27, 5.1, 52.46), "pmtiles://file:///a.pmtiles", "k")),
            onlineTiles = OrbitSettings.DEFAULT_TILES_URL,
            worldBaseUrl = "pmtiles://file:///w.pmtiles",
        )
        val c = LngLat(4.71, 52.35)
        return MapStacking.decide(Box(c.lon - 0.02, c.lat - 0.02, c.lon + 0.02, c.lat + 0.02), c, 14.0, inputs)
    }

    private fun composed(look: MapLook) = OrbitStyle.compose(template(look.base), look.base, stack(), OrbitStyle.BUNDLED_GLYPHS, navigating = true, look = look)

    @Test
    fun scaledWidths() {
        assertEquals(3.0, MapWorldPaint.scaled(2, 1.5))
        val curve = JSONArray("""["interpolate",["exponential",1.6],["zoom"],10,1,15,["match",["get","class"],"a",2,3]]""")
        assertEquals(
            """["interpolate",["exponential",1.6],["zoom"],10,0.5,15,["*",0.5,["match",["get","class"],"a",2,3]]]""",
            (MapWorldPaint.scaled(curve, 0.5) as JSONArray).toString(),
        )
        val step = JSONArray("""["step",["zoom"],1,12,2]""")
        assertEquals("""["step",["zoom"],2,12,4]""", (MapWorldPaint.scaled(step, 2.0) as JSONArray).toString())
        // Not a zoom curve: wrapped.
        val byClass = JSONArray("""["match",["get","class"],"a",2,3]""")
        assertEquals("""["*",2,["match",["get","class"],"a",2,3]]""", (MapWorldPaint.scaled(byClass, 2.0) as JSONArray).toString())
        // The template is not changed.
        assertEquals("""["interpolate",["exponential",1.6],["zoom"],10,1,15,["match",["get","class"],"a",2,3]]""", curve.toString())
    }

    @Test
    fun roadLayersByLevelAndKind() {
        assertEquals(Triple("road", "major", true), MapWorldPaint.roadOf("road-major-case"))
        assertEquals(Triple("bridge", "highway", false), MapWorldPaint.roadOf("bridge-highway"))
        assertEquals(Triple("tunnel", "minor", false), MapWorldPaint.roadOf("tunnel-minor"))
        for (id in listOf("road-label", "road-label-major", "road-shield", "bridge-shadow", "rail", "road-major-glow", "orbit-route")) assertNull(id, MapWorldPaint.roadOf(id))
    }

    @Test
    fun aLookWithoutAWorldIsLeftAsItIs() {
        for (look in MapLooks.COLOURS) {
            val tpl = MapLookPaint.apply(JSONObject(template(look.base).toString()), look)
            assertEquals(look.id, tpl.toString(), MapWorldPaint.apply(JSONObject(tpl.toString()), look).toString())
            val c = composed(look)
            assertTrue(look.id, c.layers.none { MapWorldPaint.isExtra(it.getString("id")) })
        }
    }

    @Test
    fun theTemplatesLayersStayInOrderAndExtrasCopyTheirSource() {
        for (look in MapLooks.WORLDS) {
            val tpl = template(look.base)
            val out = JSONObject(painted(look).toString())
            val byId = layers(tpl).associateBy { it.getString("id") }
            val ids = layers(out).map { it.getString("id") }
            assertEquals(look.id, layers(tpl).map { it.getString("id") }, ids.filter { !MapWorldPaint.isExtra(it) })
            assertEquals(look.id, ids.size, ids.toSet().size)
            for (layer in layers(out).filter { MapWorldPaint.isExtra(it.getString("id")) }) {
                val id = layer.getString("id")
                val from = byId.values.single { t ->
                    id.endsWith("-" + t.getString("id")) && t.optString("source-layer") == layer.optString("source-layer")
                }
                assertEquals("$id: source", from.getString("source"), layer.getString("source"))
                assertEquals("$id: filter", from.optJSONArray("filter")?.toString(), layer.optJSONArray("filter")?.toString())
                assertTrue("$id: not drawn below its layer's zoom", layer.optDouble("minzoom", 0.0) >= from.optDouble("minzoom", 0.0))
                assertEquals("$id is a line", "line", layer.getString("type"))
            }
        }
    }

    /** Battery: a few extra layers per world, no more. */
    @Test
    fun aWorldAddsAtMostTwelveLayers() {
        for (look in MapLooks.WORLDS) {
            val base = composed(MapLooks.byId(if (look.base == MapTheme.DAY) MapLooks.ORBIT_DAY.id else MapLooks.ORBIT_NIGHT.id)).layers.size
            val n = composed(look).layers.size - base
            assertTrue("${look.id}: $n extra layers", n in 1..12)
            assertEquals(look.id, n, composed(look).layers.count { MapWorldPaint.isExtra(it.getString("id")) })
        }
    }

    /** The route and every runtime overlay stay over a world's layers: each sits under the route's level it belongs to. */
    @Test
    fun extrasStayUnderTheRoutesLevels() {
        for (look in MapLooks.WORLDS) {
            val ids = composed(look).layers.map { it.getString("id") }
            fun at(id: String) = ids.indexOf(id).also { assertTrue("${look.id}: $id", it >= 0) }
            val tunnel = at(OrbitStyle.ROUTE_TUNNEL_CASING)
            val ground = at("${OrbitStyle.ALTERNATES}-casing")
            val raised = at(OrbitStyle.ROUTE_XRAY)
            val labels = at(OrbitStyle.FIRST_LABEL_LAYER)
            val firstRuntime = ids.indexOfFirst { it.startsWith("orbit-") }
            for ((i, id) in ids.withIndex()) {
                if (!MapWorldPaint.isExtra(id)) continue
                val bridge = "-bridge-" in id || id == "${MapWorldPaint.EXTRA_PREFIX}outline-building" && look.world!!.outlines.any { it.of == "building" && it.overBlocks }
                val limit = when {
                    id == MapWorldPaint.OVERLAY -> tunnel
                    bridge -> raised
                    else -> ground
                }
                assertTrue("${look.id}: $id at $i, under $limit", i < limit && i < labels)
                if (id == MapWorldPaint.OVERLAY) assertTrue("${look.id}: the overlay is under every runtime layer", i < firstRuntime)
            }
            // Every runtime overlay keeps its place on top.
            assertTrue(look.id, ids.last().startsWith("orbit-") || ids.last().startsWith("lane"))
        }
    }

    @Test
    fun everyPatternTheStyleNamesIsTheWorlds() {
        for (look in MapLooks.WORLDS) {
            val w = look.world!!
            val used = HashSet<String>()
            for (layer in composed(look).layers) {
                val paint = layer.optJSONObject("paint") ?: continue
                for (p in listOf("background-pattern", "fill-pattern", "line-pattern")) paint.optString(p).takeIf { it.isNotEmpty() }?.let { used += it }
            }
            assertEquals(look.id, w.patternIds.toSet(), used)
        }
    }

    /** Glyphs: only the bundled faces, so a label in any script renders as it does today. */
    @Test
    fun onlyBundledFonts() {
        val bundled = setOf("Noto Sans Regular", "Noto Sans Bold")
        for (look in MapLooks.WORLDS) {
            for (layer in composed(look).layers) {
                val font = layer.optJSONObject("layout")?.optJSONArray("text-font") ?: continue
                for (i in 0 until font.length()) assertTrue("${look.id}: ${layer.getString("id")}", font.getString(i) in bundled)
            }
        }
    }

    @Test
    fun shieldsKeepTheirBadge() {
        for (look in MapLooks.WORLDS) {
            val plain = layers(template(look.base)).single { it.getString("id") == "road-shield" }
            val styled = layers(painted(look)).single { it.getString("id") == "road-shield" }
            assertEquals(look.id, plain.toString(), styled.toString())
        }
    }

    @Test
    fun labelsTakeTheWorldsLettering() {
        val quest = layers(painted(MapWorlds.QUEST_MAP)).associateBy { it.getString("id") }
        val place = quest.getValue("place-major").getJSONObject("layout")
        assertEquals("uppercase", place.getString("text-transform"))
        assertEquals(0.22, place.getDouble("text-letter-spacing"), 1e-9)
        assertEquals("""["Noto Sans Bold"]""", place.getJSONArray("text-font").toString())
        assertEquals(1.8, quest.getValue("place-major").getJSONObject("paint").getDouble("text-halo-width"), 1e-9)
        // Points of interest keep their font and case; their halo follows the world.
        val poi = quest.getValue("poi-z15")
        assertTrue(!poi.getJSONObject("layout").has("text-transform"))
        assertEquals("""["Noto Sans Regular"]""", poi.getJSONObject("layout").getJSONArray("text-font").toString())
        assertEquals(1.8, poi.getJSONObject("paint").getDouble("text-halo-width"), 1e-9)
    }

    @Test
    fun flatWorldsLayTheirBlocksOnTheGround() {
        for (look in MapLooks.WORLDS) {
            val layer = layers(painted(look)).single { it.getString("id") == Buildings.EXTRUDED }
            val b = layer.getJSONObject("paint")
            val round = layer.optJSONObject("layout")?.opt("fill-extrusion-rounded-corner-distance")
            if (look.world!!.blocks.flat) {
                assertEquals(look.id, 0, b.getInt("fill-extrusion-height"))
                assertEquals(look.id, 0, b.getInt("fill-extrusion-base"))
                assertNull("${look.id}: flat blocks drop corner rounding (no raised block to round)", round)
            } else {
                assertTrue(look.id, b.get("fill-extrusion-height") is JSONArray)
                assertTrue("${look.id}: raised blocks keep corner rounding", round is Number && round.toDouble() > 0)
            }
        }
        val cartoon = layers(painted(MapWorlds.CARTOON)).single { it.getString("id") == Buildings.EXTRUDED }.getJSONObject("paint")
        assertTrue(cartoon.getJSONArray("fill-extrusion-height").toString().contains("""["*",0.45,"""))
        assertEquals("step", cartoon.getJSONArray("fill-extrusion-color").getString(0))
    }

    @Test
    fun roadLinesTakeTheWorldsShape() {
        val pixel = layers(painted(MapWorlds.PIXEL_LAND)).associateBy { it.getString("id") }
        for (id in listOf("road-minor", "road-major-case", "bridge-highway", "tunnel-major")) {
            assertEquals(id, "butt", pixel.getValue(id).getJSONObject("layout").getString("line-cap"))
            assertEquals(id, "miter", pixel.getValue(id).getJSONObject("layout").getString("line-join"))
        }
        val rallyList = layers(painted(MapWorlds.RALLY))
        val rally = rallyList.associateBy { it.getString("id") }
        val rallyIds = rallyList.map { it.getString("id") }
        // Kerbs: white dashes the width of the motorway's red edge, just over it, on the ground and on bridges, not in tunnels.
        for (level in listOf("road", "bridge")) {
            val kerb = rally.getValue("world-kerb-$level-highway")
            assertEquals(rallyIds.indexOf("$level-highway-case") + 1, rallyIds.indexOf("world-kerb-$level-highway"))
            assertEquals("#f2f2f2", kerb.getJSONObject("paint").getString("line-color"))
            assertEquals(MapWorldPaint.KERB_DASH.map { it }, kerb.getJSONObject("paint").getJSONArray("line-dasharray").let { a -> (0 until a.length()).map { a.getDouble(it) } })
            assertEquals(
                rally.getValue("$level-highway-case").getJSONObject("paint").get("line-width").toString(),
                kerb.getJSONObject("paint").get("line-width").toString(),
            )
            assertEquals(LookPalette.hex(MapWorlds.RALLY.palette.casingHighway), rally.getValue("$level-highway-case").getJSONObject("paint").getString("line-color"))
            // From the city overview: no zoom floor over the edge's own (none).
            assertTrue(!kerb.has("minzoom"))
        }
        assertTrue(rallyIds.none { it.startsWith("world-kerb-tunnel") })
        // Lane paint from zoom 12, never thinner than its floor.
        val centre = rally.getValue("world-centre-road-major")
        assertEquals(12.0, centre.getDouble("minzoom"), 0.0)
        assertEquals("[5,4]", centre.getJSONObject("paint").getJSONArray("line-dasharray").toString())
        val width = centre.getJSONObject("paint").getJSONArray("line-width")
        assertEquals("interpolate", width.getString(0))
        var i = 4
        while (i < width.length()) {
            val out = width.get(i)
            assertTrue("$out", (out is Number && out.toDouble() >= 1.2) || (out is JSONArray && out.getString(0) == "max"))
            i += 2
        }
        // The paint also in solid lines, which every renderer draws: yellow edges on the primary roads
        // (the other main roads keep the palette's grey) and red motorway edges, from the city overview
        // on, on the ground and on bridges.
        for (level in listOf("road", "bridge")) {
            val major = rally.getValue("$level-major-case")
            val colour = major.getJSONObject("paint").getJSONArray("line-color")
            assertEquals("""["match",["get","class"],["primary"],"#f5c518","#9c9c9c"]""", colour.toString())
            val highway = rally.getValue("$level-highway-case")
            assertEquals("#c8102e", highway.getJSONObject("paint").getString("line-color"))
            for (edge in listOf(major, highway)) {
                assertTrue(!edge.getJSONObject("paint").has("line-dasharray") && edge.optDouble("minzoom", 0.0) <= 12.0)
            }
        }
        // Other worlds keep one edge colour per road kind.
        val cartoonEdge = layers(painted(MapWorlds.CARTOON)).single { it.getString("id") == "road-major-case" }
        assertEquals(LookPalette.hex(MapWorlds.CARTOON.palette.casingMajor), cartoonEdge.getJSONObject("paint").getString("line-color"))
        // No world uses a line or background pattern (fill patterns only).
        for (look in MapLooks.WORLDS) for (layer in composed(look).layers) {
            val paint = layer.optJSONObject("paint") ?: continue
            assertTrue("${look.id}: ${layer.getString("id")}", !paint.has("line-pattern") && !paint.has("background-pattern"))
        }
        val neon = layers(painted(MapWorlds.NEON_GRID)).associateBy { it.getString("id") }
        val glow = neon.getValue("world-glow-road-highway").getJSONObject("paint")
        assertTrue(glow.has("line-blur"))
        assertEquals(0.25, glow.getDouble("line-opacity"), 0.0)
        // Thin bright cores over the glow.
        assertTrue(neon.getValue("road-highway").getJSONObject("paint").getJSONArray("line-width").toString().contains("5.225"))
    }

    @Test
    fun widthsWithAFloor() {
        assertEquals(1.2, MapWorldPaint.atLeast(0.5, 1.2))
        assertEquals(3.0, MapWorldPaint.atLeast(3.0, 1.2))
        assertEquals(0.5, MapWorldPaint.atLeast(0.5, 0.0))
        val curve = JSONArray("""["interpolate",["exponential",1.6],["zoom"],10,0.4,15,2,18,["get","w"]]""")
        assertEquals(
            """["interpolate",["exponential",1.6],["zoom"],10,1.2,15,2,18,["max",1.2,["get","w"]]]""",
            (MapWorldPaint.atLeast(curve, 1.2) as JSONArray).toString(),
        )
        assertEquals("""["max",1,["get","w"]]""", (MapWorldPaint.atLeast(JSONArray("""["get","w"]"""), 1.0) as JSONArray).toString())
    }

    /**
     * Every world paints its own ground everywhere, past the tiles' edge too:
     * the background keeps a solid colour (the world's land), and a texture
     * comes as a fill of one polygon over the whole world, just above it.
     */
    @Test
    fun eachWorldPaintsItsGroundEverywhere() {
        for (look in MapLooks.WORLDS) {
            val c = composed(look)
            val ids = c.layers.map { it.getString("id") }
            val background = c.layers.single { it.getString("type") == "background" }
            assertEquals(look.id, "background", background.getString("id"))
            assertEquals(look.id, 0, ids.indexOf("background"))
            val paint = background.getJSONObject("paint")
            assertEquals(look.id, LookPalette.hex(look.palette.land), paint.getString("background-color"))
            assertTrue(look.id, !paint.has("background-pattern") && paint.optDouble("background-opacity", 1.0) == 1.0)
            val w = look.world!!
            val ground = c.layers.firstOrNull { it.getString("id") == MapWorldPaint.GROUND }
            if (w.ground == null) {
                assertNull(look.id, ground)
                continue
            }
            assertNotNull(look.id, ground)
            assertEquals(look.id, 1, ids.indexOf(MapWorldPaint.GROUND))
            assertEquals("fill", ground!!.getString("type"))
            assertEquals(MapWorldPaint.WORLD_SOURCE, ground.getString("source"))
            assertEquals(w.ground, ground.getJSONObject("paint").getString("fill-pattern"))
            assertTrue(!ground.has("minzoom") && !ground.has("maxzoom") && !ground.has("filter"))
            // The source: the whole world, in the style itself (nothing fetched).
            val source = c.sources.getValue(MapWorldPaint.WORLD_SOURCE)
            assertEquals("geojson", source.getString("type"))
            assertTrue(!source.has("url"))
            val ring = source.getJSONObject("data").getJSONObject("geometry").getJSONArray("coordinates").getJSONArray(0)
            val lons = (0 until ring.length()).map { ring.getJSONArray(it).getDouble(0) }
            val lats = (0 until ring.length()).map { ring.getJSONArray(it).getDouble(1) }
            assertEquals(-180.0, lons.min(), 0.0)
            assertEquals(180.0, lons.max(), 0.0)
            assertTrue(lats.min() <= -85.05 && lats.max() >= 85.05)
        }
        // A world with neither texture adds no source; the plain looks none either.
        assertTrue(MapWorldPaint.WORLD_SOURCE !in composed(MapLooks.ORBIT_DAY).sources)
        assertTrue(MapWorldPaint.WORLD_SOURCE !in composed(MapWorlds.CARTOON).sources)
        assertTrue(MapWorldPaint.WORLD_SOURCE in composed(MapWorlds.TACTICAL).sources)
    }

    /** Round a narrow canal, an outline on a city overview would read as a road: some only start further in. */
    @Test
    fun outlinesStartAtTheirZoom() {
        val pixel = layers(painted(MapWorlds.PIXEL_LAND)).associateBy { it.getString("id") }
        assertEquals(14.0, pixel.getValue("world-outline-water").getDouble("minzoom"), 0.0)
        assertTrue(!pixel.getValue("world-outline-building").has("minzoom") || pixel.getValue("world-outline-building").getDouble("minzoom") == pixel.getValue("building").optDouble("minzoom"))
    }

    @Test
    fun theLightIsTheWorlds() {
        val rally = painted(MapWorlds.RALLY).getJSONObject("light")
        assertEquals("#ffb266", rally.getString("color"))
        assertEquals("[1.5,250,75]", rally.getJSONArray("position").toString())
        assertEquals(template(MapTheme.DAY).getJSONObject("light").toString(), painted(MapWorlds.QUEST_MAP).getJSONObject("light").toString())
    }

    @Test
    fun theOverlayGoesUnderTheRoutesTunnelLevel() {
        val ids = listOf("background", "water", "tunnel-minor", OrbitStyle.ROUTE_TUNNEL_CASING, "road-minor")
        assertEquals(3, MapWorldPaint.overlayIndex(ids))
        assertEquals(1, MapWorldPaint.overlayIndex(listOf("background", "road-minor", "road-label")))
        assertEquals(1, MapWorldPaint.overlayIndex(listOf("background", "road-label")))
        assertEquals(1, MapWorldPaint.overlayIndex(listOf("background")))
        // Once only.
        val c = composed(MapWorlds.TACTICAL)
        MapWorldPaint.overlay(c.style, MapWorlds.TACTICAL)
        assertEquals(1, c.layers.count { it.getString("id") == MapWorldPaint.OVERLAY })
        // A see-through fill over the whole world, not a background pattern.
        val o = c.layers.single { it.getString("id") == MapWorldPaint.OVERLAY }
        assertEquals("fill", o.getString("type"))
        assertEquals(MapWorldPaint.WORLD_SOURCE, o.getString("source"))
        assertEquals("tactical-grid", o.getJSONObject("paint").getString("fill-pattern"))
    }

    /** Layers re-pointed in place are rebuilt from JSON ([LayerValues]): every value of a world reads. */
    @Test
    fun everyWorldLayerReads() {
        for (look in MapLooks.WORLDS) for (layer in composed(look).layers) assertNotNull("${look.id}: ${layer.getString("id")}", LayerValues.all(layer))
    }

    /** Pixel Land's limited palette: every colour of its base map is one of its sixteen. */
    @Test
    fun pixelLandPaintsWithSixteenColours() {
        val allowed = MapWorlds.PIXEL_COLOURS.map { LookPalette.hex(it) }.toSet()
        fun colours(v: Any?): List<String> = when (v) {
            is String -> if (v.startsWith("#")) listOf(v.lowercase()) else emptyList()
            is JSONArray -> (0 until v.length()).flatMap { colours(v.opt(it)) }
            else -> emptyList()
        }
        for (layer in layers(painted(MapWorlds.PIXEL_LAND))) {
            if (layer.getString("id") in MapLookPaint.KEEP) continue
            val paint = layer.optJSONObject("paint") ?: continue
            for (k in paint.keys()) for (c in colours(paint.get(k))) assertTrue("${layer.getString("id")} $k $c", c in allowed)
        }
        for (spec in MapWorlds.PIXEL_LAND.world!!.patterns) {
            for (px in spec.draw().colours) assertTrue("${spec.id} %08x".format(px), (px ushr 24) == 0xFF && (px and 0xFFFFFF) in MapWorlds.PIXEL_COLOURS)
        }
    }
}
