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

/** In-place source changes: what is removed and added, and that applying it gives the new order. */
class StylePlanTest {
    private val template = listOf(File("src/main/assets/styles/orbit-day.json"), File("app/src/main/assets/styles/orbit-day.json"))
        .first { it.isFile }.readText().let(::JSONObject)
    private val online = OrbitSettings.DEFAULT_TILES_URL
    private val world = "pmtiles://file:///data/world/world-base.pmtiles"
    private val ams = RegionTiles("amsterdam", Box.of(AMSTERDAM_BBOX)!!, "pmtiles://file:///data/packs/amsterdam/amsterdam.pmtiles", "k")
    private val inputs = MapInputs(listOf(ams), onlineTiles = online, worldBaseUrl = world)
    private val runtime = listOf(
        OrbitStyle.ROUTE, "${OrbitStyle.ROUTE}-casing", OrbitStyle.ALTERNATES, "${OrbitStyle.ALTERNATES}-casing",
        OrbitStyle.DESTINATION, "${OrbitStyle.DESTINATION}-halo", OrbitStyle.PUCK, OrbitStyle.FEATURES, "background",
    )

    private fun compose(c: LngLat, zoom: Double = 14.0, inputs: MapInputs = this.inputs, navigating: Boolean = false, buildings3d: Boolean = true) =
        OrbitStyle.compose(
            template, MapTheme.DAY, MapStacking.decide(Box(c.lon - 0.02, c.lat - 0.02, c.lon + 0.02, c.lat + 0.02), c, zoom, inputs),
            OrbitStyle.BUNDLED_GLYPHS, navigating, buildings3d,
        )

    private fun ids(c: OrbitStyle.Composed) = c.layers.map { it.getString("id") }

    /** Applies [plan] to a list of layer ids as MapLibre would (removeLayer, addLayerBelow / addLayer). */
    private fun applied(old: List<String>, sources: Set<String>, plan: StylePlan, extraOnTop: List<String> = emptyList()): Pair<List<String>, Set<String>> {
        val layers = (old + extraOnTop).toMutableList()
        plan.removeLayers.forEach { assertTrue(layers.remove(it)) }
        val src = sources.toMutableSet()
        plan.removeSources.forEach { assertTrue(src.remove(it)) }
        plan.addSources.forEach { assertTrue(src.add(it.first)) }
        for ((spec, below) in plan.addLayers) {
            val id = spec.getString("id")
            assertFalse(id in layers)
            if (spec.optString("source").isNotEmpty()) assertTrue("$id needs ${spec.optString("source")}", spec.optString("source") in src)
            if (below == null) layers.add(id) else {
                val at = layers.indexOf(below)
                assertTrue("$below is in place for $id", at >= 0)
                layers.add(at, id)
            }
        }
        return layers to src
    }

    private fun check(from: OrbitStyle.Composed, to: OrbitStyle.Composed): StylePlan {
        val plan = StylePlan.of(from.layers, from.sources, to.layers, to.sources)
        // Every source removed is unused by the layers that remain.
        val remaining = from.layers.filter { it.getString("id") !in plan.removeLayers }
        assertTrue(remaining.none { it.optString("source") in plan.removeSources })
        // A layer added by others on top (the transit journey) stays on top.
        val (layers, sources) = applied(ids(from), from.sources.keys, plan, extraOnTop = listOf("transit-line"))
        assertEquals(ids(to) + "transit-line", layers)
        assertEquals(to.sources.keys, sources)
        // The route, puck and other runtime layers are never re-created (their data and gradient stay).
        assertTrue(plan.removeLayers.none { it in runtime })
        assertTrue(plan.sourcesAreTiles)
        return plan
    }

    @Test
    fun theSameStackIsNoChange() {
        val a = compose(CENTRAAL)
        assertTrue(StylePlan.of(a.layers, a.sources, compose(CENTRAAL).layers, compose(CENTRAAL).sources).isEmpty)
        // The navigation map mode flips visibility in place, not through a plan.
        val nav = compose(CENTRAAL, navigating = true)
        assertTrue(StylePlan.of(a.layers, a.sources, nav.layers, nav.sources).isEmpty)
        // So do 3D buildings (the setting, battery saver).
        val flat = compose(CENTRAAL, buildings3d = false)
        assertTrue(StylePlan.of(a.layers, a.sources, flat.layers, flat.sources).isEmpty)
    }

    @Test
    fun repointingThePrimarySetCarriesTheBuildingsChoice() {
        // Battery saver on (flat buildings), then the camera crosses out of the region: the building
        // layers re-created on the online map come up flat too.
        val edge = compose(LngLat(4.71, 52.35), buildings3d = false)
        val out = compose(LngLat(4.69, 52.35), buildings3d = false)
        val plan = check(edge, out)
        val added = plan.addLayers.map { it.first }.associateBy { it.getString("id") }
        assertEquals("none", added.getValue(Buildings.EXTRUDED).getJSONObject("layout").getString("visibility"))
        assertEquals("visible", added.getValue(Buildings.FLAT).getJSONObject("layout").getString("visibility"))
        assertEquals(MapStacking.ONLINE_ID, added.getValue(Buildings.EXTRUDED).getString("source"))
    }

    @Test
    fun movingToARegionsEdgeOnlyAddsTheOnlineEdgeSet() {
        val inside = compose(CENTRAAL)
        val edge = compose(LngLat(4.71, 52.35))
        val plan = check(inside, edge)
        assertTrue(plan.removeLayers.isEmpty())
        assertEquals(listOf(MapStacking.ONLINE_ID), plan.addSources.map { it.first })
        assertEquals(OrbitStyle.LIGHT_IDS.size, plan.addLayers.size)
        // And back: removed again, nothing else touched.
        val back = check(edge, inside)
        assertTrue(back.addLayers.isEmpty())
        assertEquals(listOf(MapStacking.ONLINE_ID), back.removeSources)
    }

    @Test
    fun crossingOutOfTheRegionRepointsThePrimaryLayersAtTheOnlineMapWithoutAReload() {
        val edge = compose(LngLat(4.71, 52.35))
        val out = compose(LngLat(4.69, 52.35))
        val plan = check(edge, out)
        // The online source stays (its tiles too); the region's goes.
        assertTrue(plan.addSources.isEmpty())
        assertEquals(listOf(MapStacking.regionSourceId(ams)), plan.removeSources)
        // The online map gains its full layer set; the world base gains its place labels (UNDER -> BASE):
        // all added layers are the online map's or the world base's, none a reload.
        assertTrue(plan.addLayers.all { it.first.getString("source").let { s -> s == MapStacking.ONLINE_ID || s == MapStacking.WORLD_ID } })
        // The world base's land and water underlay is untouched (only its place labels are added).
        assertTrue(plan.removeLayers.none { it.startsWith(MapStacking.WORLD_ID) })
        assertEquals(OrbitStyle.BASE_LABEL_IDS, plan.addLayers.filter { it.first.getString("source") == MapStacking.WORLD_ID }.map { it.first.getString("id").substringAfter('/') }.toSet())
    }

    @Test
    fun privateModeAndInstallsAreInPlaceToo() {
        val nothing = compose(LngLat(4.69, 52.35), inputs = MapInputs())
        val installed = compose(CENTRAAL, inputs = MapInputs(listOf(ams)))
        check(nothing, installed)
        check(installed, nothing)
        check(compose(LngLat(114.05, 22.54)), compose(LngLat(114.05, 22.54), inputs = inputs.copy(onlineTiles = null)))
        // An updated region file: a new source, the layers re-created on it.
        val updated = compose(CENTRAAL, inputs = MapInputs(listOf(ams.copy(key = "k2"))))
        val plan = check(installed, updated)
        assertEquals(1, plan.addSources.size)
        assertEquals(1, plan.removeSources.size)
    }

    @Test
    fun aChangedSourceUnderTheSameIdRecreatesItsLayers() {
        val a = compose(LngLat(114.05, 22.54))
        val b = compose(LngLat(114.05, 22.54), inputs = inputs.copy(onlineTiles = "https://tiles.example.org/planet"))
        val plan = check(a, b)
        assertEquals(listOf(MapStacking.ONLINE_ID), plan.removeSources)
        assertEquals(listOf(MapStacking.ONLINE_ID), plan.addSources.map { it.first })
        assertTrue(plan.removeLayers.isNotEmpty())
    }

    @Test
    fun geojsonSourcesAreNeverRecreatedInPlace() {
        val a = compose(CENTRAAL)
        val sources = a.sources.toMutableMap()
        sources[OrbitStyle.ROUTE] = JSONObject().put("type", "geojson").put("data", JSONObject().put("type", "FeatureCollection").put("features", org.json.JSONArray().put(1)))
        assertFalse(StylePlan.of(a.layers, a.sources, a.layers, sources).sourcesAreTiles)
    }

    @Test
    fun signaturesIgnoreKeyOrderAndVisibility() {
        val x = JSONObject("""{"id":"a","type":"line","layout":{"visibility":"none","line-cap":"round"},"paint":{"line-width":2,"line-color":"#fff"}}""")
        val y = JSONObject("""{"paint":{"line-color":"#fff","line-width":2.0},"layout":{"line-cap":"round"},"type":"line","id":"a"}""")
        assertEquals(StylePlan.signature(x), StylePlan.signature(y))
    }
}
