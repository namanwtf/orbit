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
import kotlin.math.abs

/**
 * The driving version of every built-in map style and world ([DrivingMap]):
 * which layers it hides, quiets and keeps, and that the browse map comes
 * back exactly when the trip ends.
 */
class DrivingMapTest {
    private fun template(theme: MapTheme): JSONObject =
        listOf(File("src/main/assets/styles/orbit-${theme.id}.json"), File("app/src/main/assets/styles/orbit-${theme.id}.json")).first { it.isFile }.readText().let(::JSONObject)

    /** A view on a region's edge: the primary source's layers and an edge source's copies ("<source>/<layer>"). */
    private fun stack(): MapStack {
        val inputs = MapInputs(
            listOf(RegionTiles("a", Box(4.7, 52.27, 5.1, 52.46), "pmtiles://file:///a.pmtiles", "k")),
            onlineTiles = OrbitSettings.DEFAULT_TILES_URL,
            worldBaseUrl = "pmtiles://file:///w.pmtiles",
        )
        val c = LngLat(4.71, 52.35)
        return MapStacking.decide(Box(c.lon - 0.02, c.lat - 0.02, c.lon + 0.02, c.lat + 0.02), c, 14.0, inputs)
    }

    private val themes = listOf(MapTheme.DAY, MapTheme.NIGHT)

    /** Every style and world as the map composes it (Auto in both themes). */
    private fun composedAll(): List<Pair<String, OrbitStyle.Composed>> = MapLooks.ALL.flatMap { look ->
        (if (look.auto) themes else listOf(look.base)).map { theme ->
            "${look.id}/${theme.id}" to OrbitStyle.compose(template(theme), theme, stack(), OrbitStyle.BUNDLED_GLYPHS, navigating = false, look = look)
        }
    }

    private fun layers(style: JSONObject): List<JSONObject> = style.getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    @Test
    fun hidesWaterNamesAndPeaksKeepsRoadNamesAndDrivingPlaces() {
        for ((what, c) in composedAll()) {
            val plan = c.driving
            val hidden = plan.changes.filter { it.kind == DrivingMap.Kind.LAYOUT }
            assertTrue(what, hidden.all { it.name == "visibility" && it.driving == "none" })
            val hiddenIds = hidden.map { DrivingMap.templateId(it.layer) }.toSet()
            assertEquals(what, DrivingMap.HIDDEN, hiddenIds)
            // Road names, road numbers, cities and towns, and the driving places stay as they are.
            val touched = plan.layerIds.map(DrivingMap::templateId).toSet()
            for (kept in listOf("road-label", "road-label-major", "road-shield", "place-major", "poi-drive-z14", "poi-drive-z16")) {
                assertTrue("$what: $kept is changed", kept !in touched)
            }
            // No overlay of Orbit's own (route, puck, pins, lanes) is touched: only the map's layers.
            assertTrue(what, plan.layerIds.none { it.startsWith("orbit-") })
            // Symbols: only the hidden ones, fainter district names and later house numbers.
            val symbols = layers(c.style).filter { it.optString("type") == "symbol" }.map { it.optString("id") }.toSet()
            val changedSymbols = plan.layerIds.filter { it in symbols }.map(DrivingMap::templateId).toSet()
            assertEquals(what, DrivingMap.HIDDEN + DrivingMap.PLACE_MINOR + DrivingMap.HOUSENUMBER, changedSymbols)
        }
    }

    @Test
    fun houseNumbersOnlyCloseUpDistrictNamesFainter() {
        val c = OrbitStyle.compose(template(MapTheme.DAY), MapTheme.DAY, stack(), OrbitStyle.BUNDLED_GLYPHS, navigating = false)
        val house = c.driving.changes.single { it.layer == DrivingMap.HOUSENUMBER }
        assertEquals(DrivingMap.Kind.MIN_ZOOM, house.kind)
        assertEquals(17.0, (house.browse as Number).toDouble(), 0.0)
        assertEquals(DrivingMap.HOUSENUMBER_MIN_ZOOM, (house.driving as Number).toDouble(), 0.0)
        val place = c.driving.changes.single { it.layer == DrivingMap.PLACE_MINOR }
        assertEquals("text-opacity", place.name)
        assertEquals(0.85 * DrivingMap.PLACE_OPACITY, (place.driving as Number).toDouble(), 1e-3)
    }

    @Test
    fun everyRoadIsQuieterAndBuildingsSofter() {
        for ((what, c) in composedAll()) {
            val plan = c.driving
            val roads = layers(c.style).filter { it.optString("type") == "line" && DrivingMap.isRoadLine(DrivingMap.templateId(it.optString("id"))) }
            assertTrue(what, roads.size > 10)
            for (road in roads) {
                val id = road.optString("id")
                val change = plan.changes.singleOrNull { it.layer == id && it.name == "line-color" }
                // Every road whose colour has any colourfulness is quietened; a grey one may stay as it is.
                val colours = hexes(road.getJSONObject("paint").get("line-color"))
                if (change == null) {
                    assertTrue("$what: $id not quietened", colours.all { DrivingMap.quiet(it) == it })
                    continue
                }
                val before = hexes(change.browse)
                val after = hexes(change.driving)
                assertEquals("$what: $id", before.size, after.size)
                for ((b, a) in before.zip(after)) {
                    val lb = RouteInk.lch(b)
                    val la = RouteInk.lch(a)
                    assertTrue("$what: $id %06x→%06x keeps its lightness".format(b, a), abs(lb[0] - la[0]) <= 8)
                    assertTrue("$what: $id %06x→%06x is greyer".format(b, a), la[1] <= lb[1] * 0.5 + 2)
                }
            }
            // The 3D buildings (when the style has them on this source) are fainter.
            plan.changes.singleOrNull { it.layer == Buildings.EXTRUDED }?.let { b ->
                assertEquals("fill-extrusion-opacity", b.name)
                assertEquals(what, (b.browse as Number).toDouble() * DrivingMap.BUILDING_OPACITY, (b.driving as Number).toDouble(), 1e-3)
            }
            assertNotNull("$what: 3D buildings softened", plan.changes.singleOrNull { it.layer == Buildings.EXTRUDED })
        }
    }

    @Test
    fun theBrowseMapComesBackExactly() {
        for ((what, c) in composedAll()) {
            val original = StylePlan.canonical(c.style)
            val copy = JSONObject(c.style.toString())
            c.driving.applyTo(copy, driving = true)
            assertTrue(what, StylePlan.canonical(copy) != original)
            c.driving.applyTo(copy, driving = false)
            assertEquals(what, original, StylePlan.canonical(copy))
        }
    }

    /** MapLibre takes every driving value (the same reader an in-place layer goes through). */
    @Test
    fun everyValueReadsForTheMap() {
        for ((what, c) in composedAll()) {
            for (ch in c.driving.changes.filter { it.kind == DrivingMap.Kind.PAINT }) {
                assertNotNull("$what: ${ch.layer} ${ch.name}", LayerValues.of(ch.name, ch.driving))
                assertNotNull("$what: ${ch.layer} ${ch.name}", LayerValues.of(ch.name, ch.browse))
            }
        }
    }

    @Test
    fun opacityCurvesScaleTheirOutputsOnly() {
        assertEquals(0.45, DrivingMap.scaled(0.9, 0.5) as Double, 1e-9)
        val curve = DrivingMap.scaled(JSONArray("""["interpolate",["linear"],["zoom"],15,0.6,16,1]"""), 0.5) as JSONArray
        assertEquals("""["interpolate",["linear"],["zoom"],15,0.3,16,0.5]""", curve.toString())
        val step = DrivingMap.scaled(JSONArray("""["step",["zoom"],0.4,14,0.8]"""), 0.5) as JSONArray
        assertEquals("""["step",["zoom"],0.2,14,0.4]""", step.toString())
        // A data expression is left alone.
        assertNull(DrivingMap.scaled(JSONArray("""["match",["get","class"],"farmland",0.45,0.9]"""), 0.5))
    }

    @Test
    fun colourExpressionsKeepTheirLogic() {
        val v = JSONArray("""["match",["get","class"],["motorway","trunk"],"#ffd484","#fff"]""")
        val q = DrivingMap.quietColours(v) as JSONArray
        assertEquals("match", q.getString(0))
        assertEquals("""["motorway","trunk"]""", q.getJSONArray(2).toString())
        assertEquals(LookPalette.hex(DrivingMap.quiet(0xFFD484)), q.getString(3))
        assertEquals("#ffffff", q.getString(4))
        assertEquals("class", q.getJSONArray(1).getString(1))
    }

    private fun hexes(v: Any): List<Int> = when (v) {
        is String -> listOfNotNull(Regex("#([0-9a-fA-F]{6}|[0-9a-fA-F]{3})").matchEntire(v)?.groupValues?.get(1)?.let { h ->
            (if (h.length == 3) h.map { "$it$it" }.joinToString("") else h).toInt(16)
        })
        is JSONArray -> (0 until v.length()).flatMap { hexes(v.get(it)) }
        else -> emptyList()
    }
}
