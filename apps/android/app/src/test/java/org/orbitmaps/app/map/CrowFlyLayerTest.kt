package org.orbitmaps.app.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.routing.RoutingFixtures.AMSTERDAM_BBOX
import org.orbitmaps.app.routing.RoutingFixtures.CENTRAAL
import org.orbitmaps.app.settings.OrbitSettings
import java.io.File

/**
 * Where the thin straight line to the destination ([RouteExtras.CROW_FLY])
 * lands among the composed style's layers ([OrbitStyle.compose], then
 * [RouteExtras.install]): over the 3D buildings and the flyover decks, so a
 * block in front of it never hides it on the tilted drive map, and under the
 * route's raised level, the labels, the destination and the puck; and still
 * there after an in-place source change ([StylePlan]) re-points the map's
 * layers when the view crosses a region's edge.
 */
class CrowFlyLayerTest {
    private fun asset(name: String): JSONObject =
        listOf(File("src/main/assets/styles/$name"), File("app/src/main/assets/styles/$name")).first { it.isFile }.readText().let(::JSONObject)

    private val ams = RegionTiles("amsterdam", Box.of(AMSTERDAM_BBOX)!!, "pmtiles://file:///data/packs/amsterdam/amsterdam.pmtiles", "k")
    private val inputs = MapInputs(listOf(ams), onlineTiles = OrbitSettings.DEFAULT_TILES_URL, worldBaseUrl = "pmtiles://file:///data/world/world-base.pmtiles")

    /** Inside the region, on its edge (with the online map's edge set) and past it (the online map primary). */
    private val views = listOf(CENTRAAL, LngLat(4.71, 52.35), LngLat(4.69, 52.35))

    private fun compose(theme: MapTheme, c: LngLat) = OrbitStyle.compose(
        asset("orbit-${theme.id}.json"), theme,
        MapStacking.decide(Box(c.lon - 0.02, c.lat - 0.02, c.lon + 0.02, c.lat + 0.02), c, 14.0, inputs),
        OrbitStyle.BUNDLED_GLYPHS, navigating = true,
    )

    /** RouteExtras.add on a list of ids: just over [above] if there, else just under [below] if there, else on top. */
    private fun MutableList<String>.place(id: String, above: String? = null, below: String? = null) = when {
        above != null && above in this -> add(indexOf(above) + 1, id)
        below != null && below in this -> add(indexOf(below), id)
        else -> add(id)
    }

    /** The composed layers with the line added as [RouteExtras.install] adds it, then the see-through trail slots over the same layer. */
    private fun installed(ids: List<String>) = ids.toMutableList().apply {
        place(RouteExtras.CROW_FLY, above = RouteExtras.CROW_FLY_OVER, below = RouteExtras.CROW_FLY_UNDER)
        for (s in 0 until TrailPlan.SLOTS) place(TrailLayers.xraySlot(s), above = OrbitStyle.ROUTE_XRAY)
    }

    private fun assertPlaced(order: List<String>, what: String) {
        fun at(id: String) = order.indexOf(id).also { assertTrue("$what: $id missing", it >= 0) }
        val line = at(RouteExtras.CROW_FLY)
        // Over every building and deck, and every bridge and its shadow, of every source.
        val under = order.filter { val b = it.substringAfterLast('/'); b in Buildings.IDS || b.startsWith("bridge-") }
        assertTrue(what, Buildings.EXTRUDED in under && Buildings.DECK in under && Flyovers.SHADOW in under)
        for (id in under) assertTrue("$what: $id over the line", at(id) < line)
        // Over the route's ground level (which a block in front of it hides) and the see-through route.
        for (id in listOf("${OrbitStyle.ROUTE}-casing", OrbitStyle.ROUTE, OrbitStyle.ROUTE_SHEEN, OrbitStyle.ROUTE_XRAY)) {
            assertTrue("$what: $id over the line", at(id) < line)
        }
        // No map layer between the buildings and the line: nothing from the map draws over it below the labels.
        assertTrue(what, order.subList(at(OrbitStyle.ROUTE_XRAY), line).all { it == OrbitStyle.ROUTE_XRAY || it.startsWith("${OrbitStyle.ROUTE_XRAY}-") })
        // Under the rest of the raised level: the route is drawn over the line where they meet.
        for (id in listOf(OrbitStyle.ROUTE_RAISED_CASING, OrbitStyle.ROUTE_RAISED, OrbitStyle.ROUTE_BRIDGE, OrbitStyle.FIRST_LABEL_LAYER, OrbitStyle.DESTINATION, OrbitStyle.PUCK)) {
            assertTrue("$what: $id under the line", at(id) > line)
        }
    }

    @Test
    fun theLineToTheDestinationIsDrawnOverTheBuildingsAndDecksAndUnderTheRaisedRoute() {
        for (theme in MapTheme.entries) for (v in views) {
            assertPlaced(installed(compose(theme, v).layers.map { it.getString("id") }), "$theme at $v")
        }
    }

    @Test
    fun anInPlaceSourceChangeKeepsTheLineOverTheBuildings() {
        for (theme in MapTheme.entries) for (from in views) for (to in views) {
            if (from == to) continue
            val a = compose(theme, from)
            val b = compose(theme, to)
            val plan = StylePlan.of(a.layers, a.sources, b.layers, b.sources)
            // As MapController applies it to the live style, which has the line in it.
            val live = installed(a.layers.map { it.getString("id") })
            plan.removeLayers.forEach { assertTrue(live.remove(it)) }
            for ((spec, below) in plan.addLayers) live.place(spec.getString("id"), below = below)
            assertPlaced(live, "$theme $from to $to")
        }
    }

    @Test
    fun withoutTheSeeThroughRouteTheLineStaysUnderTheRouteCasing() {
        val ids = listOf("road-major", "${OrbitStyle.ROUTE}-casing", OrbitStyle.ROUTE, "building-3d", "road-label").toMutableList()
        ids.place(RouteExtras.CROW_FLY, above = RouteExtras.CROW_FLY_OVER, below = RouteExtras.CROW_FLY_UNDER)
        assertEquals(1, ids.indexOf(RouteExtras.CROW_FLY))
    }
}
