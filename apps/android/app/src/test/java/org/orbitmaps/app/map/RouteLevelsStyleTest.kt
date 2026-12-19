package org.orbitmaps.app.map

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.lanes.BrunnelRun
import org.orbitmaps.app.lanes.Brunnels
import org.orbitmaps.app.routing.RoutingFixtures.AMSTERDAM_BBOX
import org.orbitmaps.app.settings.OrbitSettings
import java.io.File

/**
 * Where the route's tunnel, ground and raised levels ([RouteLevels]) sit
 * among the road layers of every source ([OrbitStyle.compose]), so the
 * tilted map shows the route under a flyover, over one, and in a tunnel;
 * and what each layer draws of a route's features (its filters evaluated
 * here), so a route on screen is one continuous line with no casing rim
 * across its colour.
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

    private val raisedOrder = listOf(
        OrbitStyle.ROUTE_XRAY, "${OrbitStyle.ALTERNATES_RAISED}-casing", OrbitStyle.ALTERNATES_BRIDGE_CASING, OrbitStyle.ALTERNATES_RAISED,
        OrbitStyle.ROUTE_RAISED_SHADOW, OrbitStyle.ROUTE_RAISED_CASING, OrbitStyle.ROUTE_BRIDGE_CASING, OrbitStyle.ROUTE_RAISED, OrbitStyle.ROUTE_BRIDGE,
        OrbitStyle.ROUTE_RAISED_SHEEN, OrbitStyle.ROUTE_BRIDGE_SHEEN,
    )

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
            val ground = listOf(
                "${OrbitStyle.ALTERNATES}-casing", OrbitStyle.ALTERNATES, "${OrbitStyle.ROUTE}-casing", OrbitStyle.ROUTE, OrbitStyle.ROUTE_PIECES, OrbitStyle.ROUTE_SHEEN,
            ).map(::at)
            assertEquals(ground.sorted(), ground)
            assertTrue(roads.all { at(it) < ground.first() })
            assertTrue(bridges.all { at(it) > ground.last() })
            assertTrue(at(Flyovers.SHADOW) > ground.last())
            // Raised level: over every bridge and the 3D buildings, under every label; the
            // see-through route first, over the decks, their shadows and the buildings.
            val raised = raisedOrder.map(::at)
            assertEquals(raised.sorted(), raised)
            assertTrue(bridges.all { at(it) < raised.first() })
            assertTrue(at(Buildings.EXTRUDED) < raised.first())
            assertTrue(at(Buildings.EXTRUDED) > ground.last())
            assertTrue(at(Flyovers.SHADOW) < raised.first())
            // No map layer between the see-through route and the raised level: everything below the labels is under it.
            assertTrue(tiles.all { at(it) < at(OrbitStyle.ROUTE_XRAY) || at(it) > raised.last() })
            assertTrue(raised.last() < at(OrbitStyle.FIRST_LABEL_LAYER))
            // The lane view lies on the raised line, under its gloss (and so over the see-through route).
            assertTrue(at(LaneLayers.FILL) in at(OrbitStyle.ROUTE_BRIDGE)..at(OrbitStyle.ROUTE_RAISED_SHEEN))
            // Every runtime layer can be re-created in place (StylePlan).
            val runtime = setOf(OrbitStyle.ROUTE, OrbitStyle.ROUTE_XRAY, OrbitStyle.ALTERNATES)
            for (l in c.layers.filter { it.optString("source") in runtime }) assertNotNull(l.getString("id"), LayerValues.all(l))
        }
        assertEquals(edge(MapTheme.DAY).layers.map { it.getString("id") }, edge(MapTheme.NIGHT).layers.map { it.getString("id") })
    }

    // ---- What each layer draws ------------------------------------------------

    /** MapLibre's filter for the few operators the runtime layers use. */
    private fun matches(filter: Any?, props: JSONObject): Boolean = eval(filter, props) == true

    private fun eval(e: Any?, props: JSONObject): Any? {
        if (e !is JSONArray) return e
        val args = (1 until e.length()).map { e.get(it) }
        return when (val op = e.getString(0)) {
            "all" -> args.all { eval(it, props) == true }
            "any" -> args.any { eval(it, props) == true }
            "get" -> props.opt(args[0] as String)
            "==" -> eval(args[0], props).let { a -> val b = eval(args[1], props); a != null && a.toString() == b.toString() }
            ">" -> (eval(args[0], props) as? Number)?.toDouble()?.let { it > (eval(args[1], props) as Number).toDouble() } == true
            else -> error("operator $op not handled here")
        }
    }

    private fun features(json: String): List<JSONObject> =
        JSONObject(json).getJSONArray("features").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    /** A straight line east, 2 km, a point every 100 m (so a distance along it is its longitude). */
    private val line = (0..20).map { LngLat(4.85 + it * 0.0014735, 52.37) }
    private val cum = cumulative(line)

    /** Where [f] runs along [line], in metres: (from, to). */
    private fun span(f: JSONObject): Pair<Double, Double> {
        val c = f.getJSONObject("geometry").getJSONArray("coordinates")
        fun m(i: Int) = (c.getJSONArray(i).getDouble(0) - line.first().lon) / (line.last().lon - line.first().lon) * cum.last()
        return m(0) to m(c.length() - 1)
    }

    /** The metres of [line] the features cover, together (overlaps counted once). */
    private fun covered(fs: List<JSONObject>): Double {
        var total = 0.0
        var reach = Double.NEGATIVE_INFINITY
        for ((a, b) in fs.map(::span).sortedBy { it.first }) {
            val from = maxOf(a, reach)
            if (b > from) total += b - from
            reach = maxOf(reach, b)
        }
        return total
    }

    private val style by lazy { edge(MapTheme.NIGHT).layers.associateBy { it.getString("id") } }

    /** The route source's features [id] draws. */
    private fun drawn(id: String, json: String): List<JSONObject> {
        val layer = style.getValue(id)
        return features(json).filter { matches(layer.opt("filter"), it.getJSONObject("properties")) }
    }

    private fun cap(id: String) = style.getValue(id).getJSONObject("layout").getString("line-cap")

    private fun route(brunnels: Brunnels?) = RouteLevels.routeGeoJson(line, cum, RouteLevels.runs(brunnels, cum)) { m -> if (m < 1000) 0x35A46B else 0xDD7C3C }

    private val unknown get() = route(null)
    private val flat get() = route(Brunnels(emptyList(), 20))
    private val bridge get() = route(Brunnels(listOf(BrunnelRun(5, 8, true)), 20))
    private val tunnel get() = route(Brunnels(listOf(BrunnelRun(5, 8, true), BrunnelRun(12, 14, false)), 20))

    @Test
    fun aPreviewRouteIsDrawnWholeWithOrWithoutItsBridgesAndTunnels() {
        // Every metre of a route is drawn by a route-line layer, whatever is known of its levels.
        for ((name, json) in listOf("unknown" to unknown, "flat" to flat, "bridge" to bridge, "tunnel" to tunnel)) {
            val all = OrbitStyle.ROUTE_LINE_IDS.flatMap { drawn(it, json) }
            assertEquals(name, cum.last(), covered(all), 0.5)
            // And outlined: the casings (the tunnel's dim one included) cover it too.
            val casings = listOf("${OrbitStyle.ROUTE}-casing", OrbitStyle.ROUTE_RAISED_CASING, OrbitStyle.ROUTE_BRIDGE_CASING, OrbitStyle.ROUTE_TUNNEL_CASING)
            assertEquals(name, cum.last(), covered(casings.flatMap { drawn(it, json) }), 0.5)
        }
        // Not known: the whole line on the raised level, exactly as before levels: one casing, one gradient line, one gloss.
        assertEquals(1, drawn(OrbitStyle.ROUTE_RAISED, unknown).size)
        assertEquals(1, drawn(OrbitStyle.ROUTE_RAISED_CASING, unknown).size)
        assertEquals(1, drawn(OrbitStyle.ROUTE_RAISED_SHEEN, unknown).size)
        for (id in listOf(OrbitStyle.ROUTE, OrbitStyle.ROUTE_PIECES, OrbitStyle.ROUTE_BRIDGE, OrbitStyle.ROUTE_TUNNEL, "${OrbitStyle.ROUTE}-casing")) {
            assertTrue(id, drawn(id, unknown).isEmpty())
        }
        // Known, nothing raised or under: the whole line on the ground, in one piece.
        assertEquals(1, drawn(OrbitStyle.ROUTE, flat).size)
        assertEquals(1, drawn("${OrbitStyle.ROUTE}-casing", flat).size)
        assertTrue(drawn(OrbitStyle.ROUTE_RAISED, flat).isEmpty() && drawn(OrbitStyle.ROUTE_BRIDGE, flat).isEmpty())
        // A bridge: the whole line on the ground, the bridge again over the decks (its pieces cover it exactly).
        assertEquals(1, drawn(OrbitStyle.ROUTE, bridge).size)
        assertEquals(cum[8] - cum[5], covered(drawn(OrbitStyle.ROUTE_BRIDGE, bridge)), 0.5)
        assertEquals(1, drawn(OrbitStyle.ROUTE_BRIDGE_CASING, bridge).size)
        assertEquals(1, drawn(OrbitStyle.ROUTE_RAISED_SHADOW, bridge).size)
        // A tunnel: no whole line (it would cross over the roads above the tunnel); dimmed under the roads.
        assertTrue(drawn(OrbitStyle.ROUTE, tunnel).isEmpty())
        assertEquals(cum[14] - cum[12], covered(drawn(OrbitStyle.ROUTE_TUNNEL, tunnel)), 0.5)
        assertEquals(cum.last() - (cum[14] - cum[12]) - (cum[8] - cum[5]), covered(drawn(OrbitStyle.ROUTE_PIECES, tunnel)), 0.5)
        // The whole line's layers carry the gradient MapController gives them, on a source with line metrics.
        assertEquals(listOf(OrbitStyle.ROUTE, OrbitStyle.ROUTE_RAISED), OrbitStyle.GRADIENT_IDS)
        assertTrue(edge(MapTheme.DAY).sources.getValue(OrbitStyle.ROUTE).getBoolean("lineMetrics"))
    }

    @Test
    fun noCasingIsDrawnPerPieceAndNoneCrossesTheColourWhereABridgeComesDown() {
        val casings = listOf("${OrbitStyle.ROUTE}-casing", OrbitStyle.ROUTE_RAISED_CASING, OrbitStyle.ROUTE_BRIDGE_CASING, OrbitStyle.ROUTE_TUNNEL_CASING)
        for (json in listOf(unknown, flat, bridge, tunnel)) {
            for (id in casings + OrbitStyle.ROUTE_SHEEN + OrbitStyle.ROUTE_RAISED_SHEEN + OrbitStyle.ROUTE_BRIDGE_SHEEN + OrbitStyle.ROUTE_RAISED_SHADOW) {
                assertTrue(id, drawn(id, json).none { it.getJSONObject("properties").getString(RouteLevels.KIND) == RouteLevels.PIECE })
            }
            // One casing per stretch of line: never two casings over the same metre on one level.
            for (id in casings) {
                val fs = drawn(id, json)
                assertEquals(id, fs.sumOf { span(it).second - span(it).first }, covered(fs), 0.5)
            }
        }
        // A bridge over the ground line: its casing, gloss and shadow end flat (a round end would draw a dark
        // ring across the colour below); the whole line keeps its round ends, as before.
        for (id in listOf(OrbitStyle.ROUTE_BRIDGE_CASING, OrbitStyle.ROUTE_BRIDGE_SHEEN, OrbitStyle.ROUTE_RAISED_SHADOW, OrbitStyle.ALTERNATES_BRIDGE_CASING)) {
            assertEquals(id, "butt", cap(id))
        }
        for (id in listOf("${OrbitStyle.ROUTE}-casing", OrbitStyle.ROUTE, OrbitStyle.ROUTE_RAISED_CASING, OrbitStyle.ROUTE_RAISED, "${OrbitStyle.ALTERNATES}-casing")) {
            assertEquals(id, "round", cap(id))
        }
        // The same widths on every level, so a bridge drawn again covers the ground line exactly.
        fun width(id: String) = style.getValue(id).getJSONObject("paint").get("line-width").toString()
        assertEquals(width("${OrbitStyle.ROUTE}-casing"), width(OrbitStyle.ROUTE_BRIDGE_CASING))
        assertEquals(width(OrbitStyle.ROUTE), width(OrbitStyle.ROUTE_BRIDGE))
        assertEquals(width(OrbitStyle.ROUTE), width(OrbitStyle.ROUTE_PIECES))
        // Pieces carry their own speed colour; the tunnel is one continuous, dimmed line (dashes drew a
        // ladder of stripes on the tilted map that read as a zebra crossing, not as passing beneath).
        assertEquals("""["get","c"]""", style.getValue(OrbitStyle.ROUTE_BRIDGE).getJSONObject("paint").getJSONArray("line-color").toString())
        val tunnel = style.getValue(OrbitStyle.ROUTE_TUNNEL).getJSONObject("paint")
        assertEquals(OrbitStyle.TUNNEL_OPACITY, tunnel.getDouble("line-opacity"), 0.0)
        assertTrue(OrbitStyle.TUNNEL_OPACITY in 0.4..0.7)
        // No route layer is dashed, on any level.
        for ((id, layer) in style) if (id.startsWith(OrbitStyle.ROUTE)) assertFalse(id, layer.optJSONObject("paint")?.has("line-dasharray") == true)
        assertTrue(style.getValue(OrbitStyle.ROUTE_TUNNEL_CASING).getJSONObject("paint").getDouble("line-opacity") < 1.0)
    }

    @Test
    fun alternativesAreOneWholeLineWithTheirBridgesRaised() {
        val levels = RouteLevels.runs(Brunnels(listOf(BrunnelRun(5, 8, true)), 20), cum)
        val json = MapController.collection(listOf(RouteLevels.alternateFeatures(line, cum, levels)))
        fun drawnAlt(id: String) = features(json).filter { matches(style.getValue(id).opt("filter"), it.getJSONObject("properties")) }
        assertEquals(1, drawnAlt(OrbitStyle.ALTERNATES).size)
        assertEquals(1, drawnAlt("${OrbitStyle.ALTERNATES}-casing").size)
        assertEquals(1, drawnAlt(OrbitStyle.ALTERNATES_BRIDGE_CASING).size)
        assertEquals(1, drawnAlt(OrbitStyle.ALTERNATES_RAISED).size)
        assertTrue(drawnAlt("${OrbitStyle.ALTERNATES_RAISED}-casing").isEmpty())
        // Unknown: the whole alternative raised, as before.
        val before = MapController.collection(listOf(RouteLevels.alternateFeatures(line, cum, RouteLevels.runs(null, cum))))
        assertEquals(1, features(before).count { matches(style.getValue("${OrbitStyle.ALTERNATES_RAISED}-casing").opt("filter"), it.getJSONObject("properties")) })
    }

    @Test
    fun theSeeThroughRouteIsThinFaintOnlyAheadAndShowsAllOfItBeforeTheTrip() {
        for (theme in MapTheme.entries) {
            val c = edge(theme)
            val layers = c.layers.associateBy { it.getString("id") }
            val xray = layers.getValue(OrbitStyle.ROUTE_XRAY)
            // Its own source: moving its filter lays out its stretches, never the route.
            assertEquals(OrbitStyle.ROUTE_XRAY, xray.getString("source"))
            assertEquals("geojson", c.sources.getValue(OrbitStyle.ROUTE_XRAY).getString("type"))
            assertEquals("line", xray.getString("type"))
            assertEquals("butt", xray.getJSONObject("layout").getString("line-cap"))
            // Every stretch until the trip starts (map/TrailLayers moves it past the car's cell).
            assertEquals("""[">",["get","i"],-1]""", xray.getJSONArray("filter").toString())
            assertEquals("""[">",["get","i"],12]""", OrbitStyle.xrayFilter(12).toString())
            val paint = xray.getJSONObject("paint")
            assertEquals("""["get","c"]""", paint.getJSONArray("line-color").toString())
            assertEquals(0.4, paint.getDouble("line-opacity"), 0.051)
            // About 40 % of the route's width at every stop (no casing, gloss or chevrons of its own).
            fun stops(id: String) = layers.getValue(id).getJSONObject("paint").getJSONArray("line-width").let { a -> listOf(4, 6, 8).map { a.getDouble(it) } }
            for ((x, r) in stops(OrbitStyle.ROUTE_XRAY).zip(stops(OrbitStyle.ROUTE))) assertTrue("$x of $r", x / r in 0.35..0.45)
            assertNotNull(LayerValues.all(xray))
        }
        // In a preview (nothing driven, the filter at -1) every stretch of the ground and tunnel route shows.
        val levels = RouteLevels.runs(Brunnels(listOf(BrunnelRun(5, 8, true), BrunnelRun(12, 14, false)), 20), cum)
        val cells = features(RouteLevels.xrayGeoJson(line, cum, levels) { 0x35A46B })
        assertTrue(cells.isNotEmpty())
        assertTrue(cells.all { matches(OrbitStyle.xrayFilter(), it.getJSONObject("properties")) })
        // 550 m into the trip: only the stretches past the car's cell; the car's cell is drawn from the car on
        // (map/TrailLayers), so none of its own stretches shows, and none behind it.
        val trail = RouteTrail.of(cum, levels) { 0x35A46B }
        val car = trail.cellAt(550.0)
        val ahead = cells.filter { matches(OrbitStyle.xrayFilter(car), it.getJSONObject("properties")) }
        assertTrue(ahead.isNotEmpty() && ahead.size < cells.size)
        assertTrue(ahead.all { span(it).first > trail.cells[car].end - 0.5 })
        assertFalse(cells.filter { it !in ahead }.any { span(it).second > trail.cells[car].end + 0.5 })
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
            assertEquals(listOf(OrbitStyle.PUCK, OrbitStyle.PUCK_CAR_LAYER, OrbitStyle.PUCK_CAR_CHASE_LAYER), order.takeLast(3))
        }
    }
}
