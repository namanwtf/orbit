package org.orbitmaps.app.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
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
        assertTrue(order.indexOf("${OrbitStyle.ALTERNATES}-casing") < order.indexOf(OrbitStyle.ROUTE))
        assertEquals(OrbitStyle.PUCK, order.last())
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
}
