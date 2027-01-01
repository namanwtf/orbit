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
 * The recolour pass of a map style ([MapLookPaint]) over the exported
 * templates: every base-map colour comes from the look's palette, the JSON
 * stays a valid style, and the overlays (route, alternates, track, lanes,
 * puck…) keep the base theme's colours.
 */
class MapLookPaintTest {
    private fun asset(name: String): JSONObject {
        val candidates = listOf(File("src/main/assets/styles/$name"), File("app/src/main/assets/styles/$name"))
        return JSONObject(candidates.first { it.isFile }.readText())
    }

    private fun template(theme: MapTheme) = asset("orbit-${theme.id}.json")

    private fun layers(style: JSONObject): List<JSONObject> = style.getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    /** Every "#rrggbb" in a paint value (a colour or an expression). */
    private fun colours(v: Any?): List<String> = when (v) {
        is String -> if (v.startsWith("#")) listOf(v.lowercase()) else emptyList()
        is JSONArray -> (0 until v.length()).flatMap { colours(v.opt(it)) }
        else -> emptyList()
    }

    private fun colourProps(layer: JSONObject): Map<String, Any> {
        val paint = layer.optJSONObject("paint") ?: return emptyMap()
        return paint.keys().asSequence().filter { it.endsWith("-color") }.associateWith { paint.get(it) }
    }

    private val recoloured = MapLooks.ALL.filter { !it.ownColours }

    /** A stack with a region, the online map and the world base: every layer set of the style. */
    private fun stack(): MapStack {
        val inputs = MapInputs(
            listOf(RegionTiles("a", Box(4.7, 52.27, 5.1, 52.46), "pmtiles://file:///a.pmtiles", "k")),
            onlineTiles = OrbitSettings.DEFAULT_TILES_URL,
            worldBaseUrl = "pmtiles://file:///w.pmtiles",
        )
        val c = LngLat(4.71, 52.35)
        return MapStacking.decide(Box(c.lon - 0.02, c.lat - 0.02, c.lon + 0.02, c.lat + 0.02), c, 14.0, inputs)
    }

    @Test
    fun everyColouredTemplateLayerHasARole() {
        for (theme in MapTheme.entries) {
            for (layer in layers(template(theme))) {
                val id = layer.getString("id")
                if (colourProps(layer).isEmpty() || id in MapLookPaint.KEEP) continue
                val roles = MapLookPaint.colours(id, MapLooks.INK.palette)
                assertNotNull("${theme.id}: $id has colours but no palette role", roles)
                for (prop in colourProps(layer).keys) assertTrue("${theme.id}: $id $prop", prop in roles!!.keys)
            }
        }
    }

    @Test
    fun aRecolouredTemplateTakesEveryColourFromThePalette() {
        for (look in recoloured) {
            val tpl = template(look.base)
            val out = MapLookPaint.apply(JSONObject(tpl.toString()), look)
            // Still a valid style: it parses again, with the same layers in the same order.
            val again = JSONObject(out.toString())
            assertEquals(layers(tpl).map { it.getString("id") }, layers(again).map { it.getString("id") })
            val allowed = look.palette.all.map { LookPalette.hex(it) }.toSet()
            for ((before, after) in layers(tpl).zip(layers(again))) {
                val id = after.getString("id")
                if (id in MapLookPaint.KEEP) {
                    assertEquals("${look.id}: $id keeps the base colours", before.toString(), after.toString())
                    continue
                }
                for ((prop, value) in colourProps(after)) {
                    val cs = colours(value)
                    assertTrue("${look.id}: $id $prop has a colour", cs.isNotEmpty())
                    for (c in cs) assertTrue("${look.id}: $id $prop $c is not from the palette", c in allowed)
                }
                // Only colours change: filters, widths, layout and the rest are the template's.
                val keys = { o: JSONObject -> o.keys().asSequence().toSet() }
                assertEquals(keys(before), keys(after))
                for (k in keys(before) - "paint") assertEquals("${look.id}: $id $k", before.get(k).toString(), after.get(k).toString())
            }
        }
    }

    @Test
    fun byClassRoadColours() {
        val p = MapLooks.NEON_NIGHT.palette
        val highway = MapLookPaint.colours("road-highway", p)!!["line-color"] as JSONArray
        assertEquals("""["match",["get","class"],["motorway"],"${LookPalette.hex(p.motorway)}","${LookPalette.hex(p.trunk)}"]""", highway.toString())
        val major = MapLookPaint.colours("bridge-major", p)!!["line-color"] as JSONArray
        assertEquals("""["match",["get","class"],["primary"],"${LookPalette.hex(p.primary)}","${LookPalette.hex(p.secondary)}"]""", major.toString())
        val minor = MapLookPaint.colours("tunnel-minor", p)!!["line-color"] as JSONArray
        assertEquals("""["match",["get","class"],["service","track"],"${LookPalette.hex(p.service)}","${LookPalette.hex(p.minor)}"]""", minor.toString())
        // One colour, no expression, when the classes share it.
        assertEquals(LookPalette.hex(MapLooks.HIGH_CONTRAST.palette.motorway), MapLookPaint.colours("road-highway", MapLooks.HIGH_CONTRAST.palette)!!["line-color"])
        assertNull(MapLookPaint.colours("road-shield", p))
        assertNull(MapLookPaint.colours(OrbitStyle.ROUTE, p))
    }

    @Test
    fun ownColourLooksLeaveTheTemplateAsItIs() {
        for (look in listOf(MapLooks.AUTO, MapLooks.ORBIT_DAY, MapLooks.ORBIT_NIGHT)) {
            for (theme in MapTheme.entries) {
                val tpl = template(theme)
                assertEquals(tpl.toString(), MapLookPaint.apply(JSONObject(tpl.toString()), look).toString())
            }
        }
    }

    /** The route, alternates, destination, puck, track and lane layers are identical in every look. */
    @Test
    fun overlaysKeepTheBaseThemesColours() {
        val stack = stack()
        for (look in recoloured) {
            val theme = look.base
            val tpl = template(theme)
            val templateIds = layers(tpl).map { it.getString("id") }.toSet()
            // A world's own layers ([MapWorldPaint]) are base map too; everything else must not change.
            fun isTemplate(id: String) = MapWorldPaint.isExtra(id) || templateIds.any { id == it || id.endsWith("/$it") }
            fun composed(l: MapLook) = OrbitStyle.compose(tpl, theme, stack, OrbitStyle.BUNDLED_GLYPHS, navigating = true, look = l)
                .also { LaneLayers.insert(it.style, theme) }
            val plain = composed(MapLooks.AUTO).layers.filter { !isTemplate(it.getString("id")) }.associateBy { it.getString("id") }
            val styled = composed(look).layers.filter { !isTemplate(it.getString("id")) }.associateBy { it.getString("id") }
            assertEquals(look.id, plain.keys, styled.keys)
            for (id in OrbitStyle.ROUTE_LINE_IDS + listOf(OrbitStyle.ALTERNATES, OrbitStyle.DESTINATION, OrbitStyle.ROUTE_XRAY, LaneLayers.FILL)) {
                assertTrue("${look.id}: $id present", id in styled)
            }
            for ((id, layer) in plain) assertEquals("${look.id}: $id", layer.toString(), styled.getValue(id).toString())
        }
    }

    /** Layers added in place are rebuilt from JSON (map/StyleLayers): every recoloured value must read. */
    @Test
    fun everyLayerOfEveryLookReads() {
        val stack = stack()
        for (look in MapLooks.ALL) {
            val composed = OrbitStyle.compose(template(look.base), look.base, stack, OrbitStyle.BUNDLED_GLYPHS, navigating = false, look = look)
            for (layer in composed.layers) assertNotNull("${look.id}: ${layer.getString("id")}", LayerValues.all(layer))
        }
    }

    @Test
    fun theBackgroundOnlyStyleTakesTheLand() {
        val look = MapLooks.BLUEPRINT
        val style = JSONObject(OrbitStyle.build(asset("orbit-day-nobasemap.json"), MapTheme.NIGHT, null, OrbitStyle.BUNDLED_GLYPHS, look))
        val byId = layers(style).associateBy { it.getString("id") }
        assertEquals(LookPalette.hex(look.palette.land), byId.getValue("background").getJSONObject("paint").getString("background-color"))
        // Its label anchor is a background layer with no colour: nothing is added to it.
        assertEquals(setOf("background-opacity"), byId.getValue("road-label").getJSONObject("paint").keys().asSequence().toSet())
    }

    /** The classic looks' palettes are the templates' colours, so their previews show the real map. */
    @Test
    fun classicPalettesMatchTheTemplates() {
        for ((theme, p) in listOf(MapTheme.DAY to MapLooks.DAY_PALETTE, MapTheme.NIGHT to MapLooks.NIGHT_PALETTE)) {
            val byId = layers(template(theme)).associateBy { it.getString("id") }
            fun paint(id: String, prop: String) = byId.getValue(id).getJSONObject("paint").getString(prop).lowercase()
            val pairs = listOf(
                Triple("background", "background-color", p.land),
                Triple("landuse-residential", "fill-color", p.landuse),
                Triple("park", "fill-color", p.park),
                Triple("landcover-wood", "fill-color", p.wood),
                Triple("landcover-sand", "fill-color", p.sand),
                Triple("water", "fill-color", p.water),
                Triple("waterway", "line-color", p.waterLine),
                Triple("building", "fill-color", p.building),
                Triple("building", "fill-outline-color", p.buildingOutline),
                Triple("flyover-pillar", "fill-extrusion-color", p.deckPillar),
                Triple("flyover-deck-shadow", "fill-color", p.deckShadow),
                Triple("road-highway", "line-color", p.motorway),
                Triple("road-major", "line-color", p.primary),
                Triple("road-minor", "line-color", p.minor),
                Triple("road-minor-case", "line-color", p.casing),
                Triple("road-major-case", "line-color", p.casingMajor),
                Triple("road-highway-case", "line-color", p.casingHighway),
                Triple("rail", "line-color", p.rail),
                Triple("boundary-state", "line-color", p.boundary),
                Triple(Borders.COUNTRY, "line-color", p.country),
                Triple(Borders.INDIA, "line-color", p.country),
                Triple(Borders.LOCAL, "line-color", p.country),
                Triple(Borders.LOCAL_DISPUTED, "line-color", p.country),
                Triple("bridge-shadow", "line-color", p.shadow),
                Triple("place-minor", "text-color", p.label),
                Triple("place-major", "text-color", p.labelStrong),
                Triple("place-minor", "text-halo-color", p.halo),
                Triple("water-label", "text-color", p.waterLabel),
            )
            for ((id, prop, want) in pairs) assertEquals("${theme.id}: $id $prop", LookPalette.hex(want), paint(id, prop))
            // The 3D buildings by height and the decks by class: the same expressions as the pass writes.
            fun expr(id: String, prop: String) = byId.getValue(id).getJSONObject("paint").get(prop).toString()
            assertEquals(MapLookPaint.byHeight(p).toString(), expr("building-3d", "fill-extrusion-color"))
            assertEquals(MapLookPaint.colours("flyover-deck", p)!!["fill-extrusion-color"].toString(), expr("flyover-deck", "fill-extrusion-color"))
            // Paths take their colour by trail/cycle grade; the fallback (last branch) is the plain path colour.
            val pathColour = byId.getValue("path").getJSONObject("paint").getJSONArray("line-color")
            assertEquals("${theme.id}: path default", LookPalette.hex(p.path), pathColour.getString(pathColour.length() - 1).lowercase())
        }
    }
}
