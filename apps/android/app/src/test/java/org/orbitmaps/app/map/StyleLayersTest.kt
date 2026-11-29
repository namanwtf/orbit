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

/** Layers added in place are rebuilt from JSON: every value the styles use must read. */
class StyleLayersTest {
    private fun asset(name: String): JSONObject {
        val candidates = listOf(File("src/main/assets/styles/$name"), File("app/src/main/assets/styles/$name"))
        return JSONObject(candidates.first { it.isFile }.readText())
    }

    @Test
    fun everyLayerOfTheStackedStylesReads() {
        for (theme in MapTheme.entries) {
            val inputs = MapInputs(
                listOf(RegionTiles("a", Box(4.7, 52.27, 5.1, 52.46), "pmtiles://file:///a.pmtiles", "k")),
                onlineTiles = OrbitSettings.DEFAULT_TILES_URL,
                worldBaseUrl = "pmtiles://file:///w.pmtiles",
            )
            val c = LngLat(4.71, 52.35)
            val stack = MapStacking.decide(Box(c.lon - 0.02, c.lat - 0.02, c.lon + 0.02, c.lat + 0.02), c, 14.0, inputs)
            val composed = OrbitStyle.compose(asset("orbit-${theme.id}.json"), theme, stack, OrbitStyle.BUNDLED_GLYPHS, navigating = true)
            for (layer in composed.layers) {
                assertNotNull("${theme.id}: ${layer.getString("id")}", LayerValues.all(layer))
                assertTrue(layer.getString("type") in setOf("background", "fill", "line", "symbol", "circle", "fill-extrusion"))
            }
        }
    }

    @Test
    fun constantsArraysAndExpressions() {
        assertEquals(LayerValue.Texts(listOf("Noto Sans Bold")), LayerValues.of("text-font", JSONArray("""["Noto Sans Bold"]""")))
        assertEquals(LayerValue.Nums(listOf(2f, 2f)), LayerValues.of("line-dasharray", JSONArray("[2,2]")))
        assertEquals(LayerValue.Nums(listOf(0f, 1.2f)), LayerValues.of("text-offset", JSONArray("[0,1.2]")))
        assertEquals(LayerValue.Expr("""["get","name"]"""), LayerValues.of("text-field", JSONArray("""["get","name"]""")))
        assertEquals(LayerValue.Expr("""["get","font"]"""), LayerValues.of("text-font", JSONArray("""["get","font"]""")))
        val interpolate = JSONArray("""["interpolate",["linear"],["zoom"],8,12,14,18]""")
        assertEquals(LayerValue.Expr(interpolate.toString()), LayerValues.of("text-size", interpolate))
        assertEquals(LayerValue.Num(1.5f), LayerValues.of("line-width", 1.5))
        assertEquals(LayerValue.Num(2f), LayerValues.of("text-halo-width", 2))
        assertEquals(LayerValue.Text("#ffffff"), LayerValues.of("fill-color", "#ffffff"))
        assertEquals(LayerValue.Flag(true), LayerValues.of("text-optional", true))
        assertEquals(LayerValue.Flag(true), LayerValues.of("fill-extrusion-vertical-gradient", true))
        // A legacy zoom function cannot be added in place (the controller then reloads the style).
        assertNull(LayerValues.of("line-width", JSONObject("""{"stops":[[10,1],[16,4]]}""")))
        assertNull(LayerValues.all(JSONObject("""{"id":"x","type":"line","paint":{"line-width":{"stops":[[10,1]]}}}""")))
    }
}
