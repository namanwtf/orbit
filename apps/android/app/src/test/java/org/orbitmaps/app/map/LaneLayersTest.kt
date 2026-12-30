package org.orbitmaps.app.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.lanes.LaneGeometry
import java.io.File

/** The lane view's layers in a composed style (MapController adds them to every composition). */
class LaneLayersTest {
    private fun template(): JSONObject {
        val candidates = listOf(File("src/main/assets/styles/orbit-night.json"), File("app/src/main/assets/styles/orbit-night.json"))
        return JSONObject(candidates.first { it.isFile }.readText())
    }

    private val ams = RegionTiles("amsterdam", Box(4.7, 52.27, 5.1, 52.46), "pmtiles://file:///data/packs/amsterdam/amsterdam.pmtiles", "k")

    private fun composed(theme: MapTheme = MapTheme.NIGHT): OrbitStyle.Composed {
        val stack = MapStacking.decide(Box(4.88, 52.36, 4.92, 52.39), org.orbitmaps.app.geo.LngLat(4.9, 52.37), 16.0, MapInputs(listOf(ams)))
        return OrbitStyle.compose(template(), theme, stack, OrbitStyle.BUNDLED_GLYPHS, navigating = true).also { LaneLayers.insert(it.style, theme) }
    }

    @Test
    fun layersSitAroundTheRouteAndUnderThePuck() {
        val c = composed()
        val ids = c.layers.map { it.getString("id") }
        val route = ids.indexOf(OrbitStyle.ROUTE)
        // The raised level's last line: the route's own bridges.
        val raised = ids.indexOf(OrbitStyle.ROUTE_BRIDGE)
        assertTrue(ids.indexOf(LaneLayers.UNDER_FILL) < ids.indexOf("${OrbitStyle.ROUTE}-casing"))
        assertTrue(ids.indexOf(LaneLayers.UNDER_LINE) < route)
        // The lane view lies over the raised route line, so no bridge deck covers it (as before levels).
        assertEquals(raised + 1, ids.indexOf(LaneLayers.FILL))
        assertTrue(ids.indexOf(LaneLayers.FILL) > ids.indexOf("bridge-highway"))
        assertTrue(ids.indexOf(LaneLayers.ARROW) in raised..ids.indexOf(OrbitStyle.FIRST_LABEL_LAYER))
        // The signboard above the labels, under the destination and the puck.
        assertTrue(ids.indexOf(LaneLayers.SIGN) > ids.indexOf("place-major"))
        assertTrue(ids.indexOf(LaneLayers.SIGN) < ids.indexOf(OrbitStyle.PUCK))
        assertEquals(listOf(OrbitStyle.PUCK, OrbitStyle.PUCK_CAR_LAYER, OrbitStyle.PUCK_CAR_CHASE_LAYER), ids.takeLast(3))
        assertEquals("geojson", c.sources.getValue(LaneLayers.SOURCE).getString("type"))
        // Only from zoom 16 (the tilted navigation camera near maneuvers).
        val lane = c.layers.filter { it.optString("source") == LaneLayers.SOURCE }
        assertEquals(7, lane.size)
        assertTrue(lane.all { it.getDouble("minzoom") == LaneLayers.MIN_ZOOM })
    }

    @Test
    fun everyValueReadsAsMapLibreTakesIt() {
        // StyleLayers rebuilds layers from this JSON for in-place changes; every value must read.
        for (l in composed(MapTheme.DAY).layers.filter { it.optString("source") == LaneLayers.SOURCE }) {
            assertNotNull(l.getString("id"), LayerValues.all(l))
        }
    }

    @Test
    fun anInPlaceSourceChangeLeavesTheLaneLayersAlone() {
        val a = composed()
        val stack = MapStacking.decide(Box(4.6, 52.2, 4.75, 52.3), org.orbitmaps.app.geo.LngLat(4.7, 52.28), 12.0, MapInputs(listOf(ams), onlineTiles = OrbitSettingsUrl.ONLINE))
        val b = OrbitStyle.compose(template(), MapTheme.NIGHT, stack, OrbitStyle.BUNDLED_GLYPHS, navigating = true).also { LaneLayers.insert(it.style, MapTheme.NIGHT) }
        val plan = StylePlan.of(a.layers, a.sources, b.layers, b.sources)
        assertTrue(plan.removeLayers.none { it.startsWith("orbit-lanes") })
        assertTrue(plan.addLayers.none { it.first.getString("id").startsWith("orbit-lanes") })
        assertTrue(LaneLayers.SOURCE !in plan.removeSources)
    }

    @Test
    fun signSpritesCoverEveryStyle() {
        val names = LaneLayers.SIGN_STYLES.map { LaneGeometry.signSprite(it) }.toSet()
        assertEquals(4, names.size)
        assertTrue("orbit-sign-00704a" in names) // green
    }

    private object OrbitSettingsUrl {
        const val ONLINE = "https://tiles.openfreemap.org/planet"
    }
}
