package org.orbitmaps.app.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.routing.RoutingFixtures.AMSTERDAM_BBOX
import org.orbitmaps.app.settings.OrbitSettings
import java.io.File

/**
 * Where the route's tunnel, ground and raised levels ([RouteLevels]) sit
 * among the road layers of every source ([OrbitStyle.compose]), so the
 * tilted map shows the route under a flyover, over one, and in a tunnel.
 */
class RouteLevelsStyleTest {
    private fun asset(name: String): JSONObject =
        listOf(File("src/main/assets/styles/$name"), File("app/src/main/assets/styles/$name")).first { it.isFile }.readText().let(::JSONObject)

    private val online = OrbitSettings.DEFAULT_TILES_URL
    private val world = "pmtiles://file:///data/world/world-base.pmtiles"
    private val ams = RegionTiles("amsterdam", Box.of(AMSTERDAM_BBOX)!!, "pmtiles://file:///data/packs/amsterdam/amsterdam.pmtiles", "k")

    /** A region on its edge: the region's full set, the online map's edge set, the world base. */
    private fun edge(theme: MapTheme): OrbitStyle.Composed {
        val c = LngLat(4.71, 52.35)
        val stack = MapStacking.decide(Box(c.lon - 0.02, c.lat - 0.02, c.lon + 0.02, c.lat + 0.02), c, 14.0, MapInputs(listOf(ams), onlineTiles = online, worldBaseUrl = world))
        return OrbitStyle.compose(asset("orbit-${theme.id}.json"), theme, stack, OrbitStyle.BUNDLED_GLYPHS, navigating = true)
            .also { LaneLayers.insert(it.style, theme) }
    }

    private fun base(id: String) = id.substringAfterLast('/')

    @Test
    fun eachLevelSitsBetweenTheRightRoadsOfEverySource() {
        for (theme in MapTheme.entries) {
            val c = edge(theme)
            val order = c.layers.map { it.getString("id") }
            fun at(id: String) = order.indexOf(id).also { assertTrue("$id missing", it >= 0) }
            val tiles = c.layers.filter { it.optString("source").startsWith("omt-") }.map { it.getString("id") }
            val tunnels = tiles.filter { base(it).startsWith("tunnel-") }
            val roads = tiles.filter { base(it).startsWith("road-") && !base(it).startsWith("road-label") && base(it) != "road-shield" }
            val bridges = tiles.filter { base(it).startsWith("bridge-") }
            // Both the region and the online map draw roads and bridges here.
            assertTrue(roads.any { it.contains('/') } && roads.any { !it.contains('/') })
            assertTrue(bridges.any { it.contains('/') } && bridges.any { !it.contains('/') })
            // Tunnel level: over every tunnel, under every ground road (a road over the underpass covers it).
            val tunnel = at(OrbitStyle.ROUTE_TUNNEL_CASING)
            assertTrue(tunnels.all { at(it) < tunnel })
            assertTrue(roads.all { at(it) > at(OrbitStyle.ROUTE_TUNNEL) })
            // Ground level: over every ground road, under every bridge (a flyover's deck and shadow cover it).
            val ground = listOf("${OrbitStyle.ALTERNATES}-casing", OrbitStyle.ALTERNATES, "${OrbitStyle.ROUTE}-casing", OrbitStyle.ROUTE, OrbitStyle.ROUTE_SHEEN).map(::at)
            assertEquals(ground.sorted(), ground)
            assertTrue(roads.all { at(it) < ground.first() })
            assertTrue(bridges.all { at(it) > ground.last() })
            assertTrue(at(Flyovers.SHADOW) > ground.last())
            // Raised level: over every bridge and the 3D buildings, under every label; the
            // see-through route first, over the decks, their shadows and the buildings.
            val raised = listOf(
                OrbitStyle.ROUTE_XRAY, "${OrbitStyle.ALTERNATES_RAISED}-casing", OrbitStyle.ALTERNATES_RAISED, OrbitStyle.ROUTE_RAISED_SHADOW,
                OrbitStyle.ROUTE_RAISED_CASING, OrbitStyle.ROUTE_RAISED, OrbitStyle.ROUTE_RAISED_SHEEN,
            ).map(::at)
            assertEquals(raised.sorted(), raised)
            assertTrue(bridges.all { at(it) < raised.first() })
            assertTrue(at(Buildings.EXTRUDED) < raised.first())
            assertTrue(at(Buildings.EXTRUDED) > ground.last())
            assertTrue(at(Flyovers.SHADOW) < raised.first())
            // No map layer between the see-through route and the raised level: everything below the labels is under it.
            assertTrue(tiles.all { at(it) < at(OrbitStyle.ROUTE_XRAY) || at(it) > raised.last() })
            assertTrue(raised.last() < at(OrbitStyle.FIRST_LABEL_LAYER))
            // The lane view lies on the raised line, under its gloss (and so over the see-through route).
            assertTrue(at(LaneLayers.FILL) in raised[5]..raised[6])
            // Every runtime layer can be re-created in place (StylePlan).
            for (l in c.layers.filter { it.optString("source") == OrbitStyle.ROUTE || it.optString("source") == OrbitStyle.ALTERNATES }) {
                assertNotNull(l.getString("id"), LayerValues.all(l))
            }
        }
        assertEquals(edge(MapTheme.DAY).layers.map { it.getString("id") }, edge(MapTheme.NIGHT).layers.map { it.getString("id") })
    }

    @Test
    fun eachLayerDrawsOnlyItsLevel() {
        val layers = edge(MapTheme.NIGHT).layers.associateBy { it.getString("id") }
        fun filter(id: String) = layers.getValue(id).getJSONArray("filter").toString()
        // Runs for casings and gloss, coloured pieces for the line itself.
        assertEquals("""["all",["==",["get","k"],"r"],["==",["get","l"],"g"]]""", filter("${OrbitStyle.ROUTE}-casing"))
        assertEquals("""["all",["==",["get","k"],"p"],["==",["get","l"],"g"]]""", filter(OrbitStyle.ROUTE))
        assertEquals("""["all",["==",["get","k"],"p"],["==",["get","l"],"b"]]""", filter(OrbitStyle.ROUTE_RAISED))
        assertEquals("""["all",["==",["get","k"],"r"],["==",["get","l"],"t"]]""", filter(OrbitStyle.ROUTE_TUNNEL))
        // Only a real bridge casts the route's shadow (not the whole route raised for want of data).
        assertTrue(filter(OrbitStyle.ROUTE_RAISED_SHADOW).contains("""["==",["get","b"],true]"""))
        assertEquals("""["==",["get","l"],"b"]""", filter(OrbitStyle.ALTERNATES_RAISED))
        // The pieces carry their own speed colour; the tunnel is dashed and see-through.
        assertEquals("""["get","c"]""", layers.getValue(OrbitStyle.ROUTE).getJSONObject("paint").getJSONArray("line-color").toString())
        val tunnel = layers.getValue(OrbitStyle.ROUTE_TUNNEL).getJSONObject("paint")
        assertTrue(tunnel.has("line-dasharray") && tunnel.getDouble("line-opacity") < 1.0)
        assertTrue(layers.getValue(OrbitStyle.ROUTE_TUNNEL_CASING).getJSONObject("paint").getDouble("line-opacity") < 1.0)
        // The same widths on every level, so a bridge's raised piece covers the ground copy exactly.
        assertEquals(
            layers.getValue("${OrbitStyle.ROUTE}-casing").getJSONObject("paint").get("line-width").toString(),
            layers.getValue(OrbitStyle.ROUTE_RAISED_CASING).getJSONObject("paint").get("line-width").toString(),
        )
    }

    @Test
    fun theSeeThroughRouteIsThinFaintAndOnlyAhead() {
        for (theme in MapTheme.entries) {
            val layers = edge(theme).layers.associateBy { it.getString("id") }
            val xray = layers.getValue(OrbitStyle.ROUTE_XRAY)
            assertEquals(OrbitStyle.ROUTE, xray.getString("source")) // the route's own source: nothing new to send
            assertEquals("line", xray.getString("type"))
            // Every stretch ahead of the start until the car moves (MapController.setRouteAhead moves it).
            assertEquals("""["all",["==",["get","k"],"x"],[">",["get","e"],0]]""", xray.getJSONArray("filter").toString())
            assertEquals("""["all",["==",["get","k"],"x"],[">",["get","e"],1250]]""", OrbitStyle.xrayFilter(1250).toString())
            val paint = xray.getJSONObject("paint")
            assertEquals("""["get","c"]""", paint.getJSONArray("line-color").toString())
            assertEquals(0.4, paint.getDouble("line-opacity"), 0.051)
            // About 40 % of the route's width at every stop (no casing, gloss or chevrons of its own).
            fun stops(id: String) = layers.getValue(id).getJSONObject("paint").getJSONArray("line-width").let { a -> listOf(4, 6, 8).map { a.getDouble(it) } }
            for ((x, r) in stops(OrbitStyle.ROUTE_XRAY).zip(stops(OrbitStyle.ROUTE))) assertTrue("$x of $r", x / r in 0.35..0.45)
            assertEquals(1, layers.values.count { it.optString("source") == OrbitStyle.ROUTE && it.toString().contains("\"${RouteLevels.XRAY}\"") })
            assertNotNull(LayerValues.all(xray))
        }
    }

    @Test
    fun theRouteShadowFollowsTheBridgeShadowSwitch() {
        for (on in listOf(true, false)) {
            val c = OrbitStyle.compose(asset("orbit-day.json"), MapTheme.DAY, MapStack.EMPTY, OrbitStyle.BUNDLED_GLYPHS, navigating = false, flyoverShadows = on)
            val shadow = c.layers.single { it.getString("id") == OrbitStyle.ROUTE_RAISED_SHADOW }
            assertEquals(if (on) "visible" else "none", shadow.optJSONObject("layout")?.optString("visibility"))
        }
        assertEquals(mapOf(Flyovers.SHADOW to "none", Flyovers.ROUTE_SHADOW to "none"), Flyovers.visibilities(false, Flyovers.IDS.toSet()))
        assertEquals(mapOf(Flyovers.ROUTE_SHADOW to "visible"), Flyovers.visibilities(true, setOf(Flyovers.ROUTE_SHADOW)))
    }

    @Test
    fun slotsPutTheLevelsInOrderEvenWithoutBridges() {
        val ids = listOf("background", "water", "tunnel-major", "tunnel-highway", "path", "road-major", "bridge-shadow", "bridge-major", "building-3d", "road-label", "place-major")
        assertEquals(OrbitStyle.Slots(tunnelEnd = 4, bridges = 6, labels = 9), OrbitStyle.slots(ids))
        // No tunnel layers: the tunnel level goes just under the first ground road.
        assertEquals(OrbitStyle.Slots(2, 3, 4), OrbitStyle.slots(listOf("background", "water", "road-minor", "bridge-minor", "road-label")))
        // The background-only style: every level at the end, in order.
        assertEquals(OrbitStyle.Slots(1, 1, 1), OrbitStyle.slots(listOf("background")))
        for (name in listOf("orbit-day-nobasemap.json", "orbit-night-nobasemap.json")) {
            val order = JSONObject(OrbitStyle.build(asset(name), MapTheme.DAY, null, OrbitStyle.BUNDLED_GLYPHS)).getJSONArray("layers").let { a ->
                (0 until a.length()).map { a.getJSONObject(it).getString("id") }
            }
            assertTrue(order.indexOf(OrbitStyle.ROUTE_TUNNEL) < order.indexOf(OrbitStyle.ROUTE))
            assertTrue(order.indexOf(OrbitStyle.ROUTE) < order.indexOf(OrbitStyle.ROUTE_RAISED))
            assertEquals(OrbitStyle.PUCK, order.last())
        }
    }
}
