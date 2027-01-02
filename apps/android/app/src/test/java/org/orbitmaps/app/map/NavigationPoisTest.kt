package org.orbitmaps.app.map

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NavigationPoisTest {
    private fun asset(name: String): JSONObject {
        val candidates = listOf(File("src/main/assets/styles/$name"), File("app/src/main/assets/styles/$name"))
        return JSONObject(candidates.first { it.isFile }.readText())
    }

    private fun ids(style: JSONObject): List<String> {
        val layers = style.getJSONArray("layers")
        return (0 until layers.length()).map { layers.getJSONObject(it).getString("id") }
    }

    private fun layer(style: JSONObject, id: String): JSONObject {
        val layers = style.getJSONArray("layers")
        return (0 until layers.length()).map { layers.getJSONObject(it) }.first { it.getString("id") == id }
    }

    private fun visibility(style: JSONObject, id: String): String =
        layer(style, id).optJSONObject("layout")?.optString("visibility")?.ifEmpty { null } ?: "visible"

    @Test
    fun hidesTheLayersTheExportedStyleLists() {
        for (theme in listOf("night", "day")) {
            val style = asset("orbit-$theme.json")
            val listed = style.getJSONObject("metadata").getJSONArray(NavigationPois.METADATA_KEY)
            val expected = (0 until listed.length()).map { listed.getString(it) }
            val pois = NavigationPois.of(style)
            assertEquals(expected.toSet(), pois.layerIds)
            assertTrue("$theme: some POI layers are hidden", pois.layerIds.isNotEmpty())
            // The curated driving set (the poi-drive-* layers) stays; nothing that is not a POI layer goes.
            val poiLayers = ids(style).filter { it.startsWith("poi") }
            val kept = poiLayers - pois.layerIds
            assertTrue("$theme keeps the driving set: $kept", kept.isNotEmpty() && kept.all { it.startsWith("poi-drive-") })
            assertTrue(pois.layerIds.all { it in poiLayers && !it.startsWith("poi-drive-") })
            // Shown again afterwards exactly as the style has them.
            assertTrue(pois.visibility(false).values.all { it == "visible" })
            assertTrue(pois.visibility(true).values.all { it == "none" })
        }
    }

    @Test
    fun bothThemesHideTheSameLayers() {
        assertEquals(NavigationPois.of(asset("orbit-night.json")), NavigationPois.of(asset("orbit-day.json")))
    }

    @Test
    fun aStyleWithoutTheListFallsBackToThePoiTiers() {
        val style = asset("orbit-night.json")
        style.getJSONObject("metadata").remove(NavigationPois.METADATA_KEY)
        assertEquals(NavigationPois.of(asset("orbit-night.json")), NavigationPois.of(style))
    }

    @Test
    fun onlyLayersTheStyleHasAndTheirOwnVisibility() {
        val style = JSONObject()
            .put("metadata", JSONObject().put(NavigationPois.METADATA_KEY, JSONArray(listOf("poi-z15", "poi-z14", "gone"))))
            .put(
                "layers",
                JSONArray()
                    .put(JSONObject().put("id", "road").put("type", "line"))
                    .put(JSONObject().put("id", "poi-z15").put("type", "symbol"))
                    .put(JSONObject().put("id", "poi-z14").put("type", "symbol").put("layout", JSONObject().put("visibility", "none")))
                    .put(JSONObject().put("id", "poi-drive-z14").put("type", "symbol")),
            )
        val pois = NavigationPois.of(style)
        assertEquals(listOf("poi-z15", "poi-z14"), pois.restore.keys.toList())
        // A layer the style itself keeps hidden is not switched on after navigation.
        assertEquals(mapOf("poi-z15" to "visible", "poi-z14" to "none"), pois.visibility(false))
        assertEquals(mapOf("poi-z15" to "none", "poi-z14" to "none"), pois.visibility(true))
    }

    @Test
    fun aStyleWithoutPoisHasNothingToHide() {
        assertEquals(NavigationPois.EMPTY, NavigationPois.of(asset("orbit-day-nobasemap.json")))
        assertTrue(NavigationPois.EMPTY.visibility(true).isEmpty())
    }

    @Test
    fun aStyleLoadedWhileNavigatingStartsWithThemHidden() {
        val url = "pmtiles://file:///data/packs/amsterdam/amsterdam.pmtiles"
        val nav = OrbitStyle.buildWithPois(asset("orbit-night.json"), MapTheme.NIGHT, url, OrbitStyle.BUNDLED_GLYPHS, navigating = true)
        val browse = OrbitStyle.buildWithPois(asset("orbit-night.json"), MapTheme.NIGHT, url, OrbitStyle.BUNDLED_GLYPHS, navigating = false)
        assertEquals(nav.navigationPois, browse.navigationPois)
        val navStyle = JSONObject(nav.json)
        val browseStyle = JSONObject(browse.json)
        for (id in nav.navigationPois.layerIds) {
            assertEquals(id, "none", visibility(navStyle, id))
            assertEquals(id, "visible", visibility(browseStyle, id))
        }
        // The driving set and the runtime layers are untouched.
        for (id in ids(navStyle).filter { it.startsWith("poi-drive-") } + OrbitStyle.ROUTE + OrbitStyle.PUCK) {
            assertEquals(id, "visible", visibility(navStyle, id))
        }
        // Same layer stack either way: only visibility differs.
        assertEquals(ids(browseStyle), ids(navStyle))
    }

    @Test
    fun applyToSwitchesBackAndForth() {
        val style = asset("orbit-day.json")
        val pois = NavigationPois.of(style)
        pois.applyTo(style, navigating = true)
        assertTrue(pois.layerIds.all { visibility(style, it) == "none" })
        pois.applyTo(style, navigating = false)
        assertFalse(pois.layerIds.any { visibility(style, it) == "none" })
    }
}
