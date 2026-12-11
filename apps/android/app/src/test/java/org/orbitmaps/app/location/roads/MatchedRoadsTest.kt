package org.orbitmaps.app.location.roads

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.location.fusion.Fix
import org.orbitmaps.app.location.roads.RoadScenes.MAIN_TO_SERVICE
import org.orbitmaps.app.location.roads.RoadScenes.at

class MatchedRoadsTest {
    @Test
    fun polylinesRoundTrip() {
        val pts = listOf(LngLat(77.2100001, 28.6100002), LngLat(77.2150005, 28.6130001), LngLat(77.2049999, 28.6000003))
        val back = MatchedRoads.decodePolyline(MatchedRoads.encodePolyline(pts))
        assertEquals(pts.size, back.size)
        // Six digits: within about 0.1 m.
        for (i in pts.indices) assertTrue(haversine(pts[i], back[i]) < 0.1)
        // The classic example of the format at precision 5.
        val g = MatchedRoads.decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@", 5)
        assertEquals(38.5, g[0].lat, 1e-9)
        assertEquals(-120.2, g[0].lon, 1e-9)
        assertEquals(43.252, g[2].lat, 1e-9)
        assertEquals(-126.453, g[2].lon, 1e-9)
    }

    @Test
    fun theTrailKeepsTheLatestFixAndSpacesTheRest() {
        val fixes = RoadScenes.drive(RoadScenes.MAIN, 500.0, 1_200.0, speedMps = 5.0, noiseM = 0.0).map { it.first }
        val trail = MatchedRoads.trail(fixes)!!
        assertEquals(fixes.last(), trail.last())
        assertTrue(trail.size <= MatchedRoads.TRAIL_POINTS)
        for (i in 1 until trail.size) assertTrue(haversine(trail[i - 1].position, trail[i].position) >= MatchedRoads.TRAIL_STEP_M - 1e-6)
        assertTrue(haversine(trail.first().position, trail.last().position) <= MatchedRoads.TRAIL_SPAN_M + 1e-6)
        // Oldest first.
        assertTrue(trail.first().timeMs < trail.last().timeMs)
        // Standing (or just started): nothing to match.
        assertNull(MatchedRoads.trail(fixes.take(3)))
        assertNull(MatchedRoads.trail(emptyList()))
        val standing = List(10) { Fix(at(0.0, 0.0), it * 1000L) }
        assertNull(MatchedRoads.trail(standing))
    }

    @Test
    fun theRequestAsksForTheShapeAndTheRoadsOnly() {
        val trail = listOf(Fix(at(0.0, 0.0), 0, 12.0), Fix(at(0.0, 50.0), 1000, 8.0), Fix(at(0.0, 100.0), 2000, 30.0))
        val r = JSONObject(MatchedRoads.request(trail, "motor_scooter"))
        assertEquals("motor_scooter", r.getString("costing"))
        assertEquals("map_snap", r.getString("shape_match"))
        assertEquals(3, r.getJSONArray("shape").length())
        assertEquals(trail[1].position.lat, r.getJSONArray("shape").getJSONObject(1).getDouble("lat"), 1e-12)
        val opts = r.getJSONObject("trace_options")
        assertEquals(MatchedRoads.SEARCH_RADIUS_M, opts.getInt("search_radius"))
        assertEquals(12.0, opts.getDouble("gps_accuracy"), 1e-9)
        val attrs = r.getJSONObject("filters").getJSONArray("attributes").let { a -> (0 until a.length()).map { a.getString(it) } }
        assertTrue("shape" in attrs)
        assertTrue("edge.bridge" in attrs)
        assertTrue("edge.begin_shape_index" in attrs)
        assertEquals("include", r.getJSONObject("filters").getString("action"))
    }

    @Test
    fun anAnswerIsReadAsAPathWithItsRoads() {
        val shape = RoadScenes.line(0.0 to 800.0, 0.0 to 1_000.0, RoadScenes.SERVICE_W to 1_100.0, RoadScenes.SERVICE_W to 1_300.0, step = 50.0)
        // 0..4 main road, 4..7 slip road (the corner at index 4, 1000 m north), 7..11 service road.
        val edges = JSONArray()
            .put(JSONObject().put("names", JSONArray().put("NH 24")).put("road_class", "trunk").put("use", "road").put("begin_shape_index", 0).put("end_shape_index", 4))
            .put(JSONObject().put("names", JSONArray()).put("road_class", "trunk").put("use", "ramp").put("bridge", false).put("begin_shape_index", 4).put("end_shape_index", 7))
            .put(JSONObject().put("names", JSONArray().put("").put("Service Road")).put("road_class", "service_other").put("use", "service_road").put("begin_shape_index", 7).put("end_shape_index", shape.size - 1))
        val json = JSONObject().put("shape", MatchedRoads.encodePolyline(shape)).put("edges", edges).toString()
        val path = MatchedRoads.parse(json, "m1")!!
        assertEquals("m1", path.id)
        assertFalse(path.onRoute)
        assertEquals(shape.size, path.line.line.size)
        assertEquals("NH 24", path.partAt(100.0)!!.name)
        assertEquals("ramp", path.partAt(250.0)!!.use)
        val svc = path.partAt(path.length - 10)!!
        assertEquals("Service Road", svc.name)
        assertTrue(svc.slow)
        // The path runs the way the car went: north.
        assertEquals(0.0, path.measure(at(0.0, 850.0))!!.bearing, 1.0)
        assertTrue(RoadScenes.distanceTo(MAIN_TO_SERVICE, path.line.pointAt(path.length / 2)) < 1.0)
    }

    @Test
    fun aBridgeEdgeIsABridgePart() {
        val shape = RoadScenes.line(0.0 to 0.0, 0.0 to 300.0, step = 100.0)
        val edges = JSONArray().put(JSONObject().put("names", JSONArray().put("Flyover")).put("bridge", true).put("begin_shape_index", 0).put("end_shape_index", 3))
        val path = MatchedRoads.parse(JSONObject().put("shape", MatchedRoads.encodePolyline(shape)).put("edges", edges).toString())!!
        assertTrue(path.partAt(150.0)!!.bridge)
    }

    @Test
    fun eachRoadCarriesWhatItsLimitComesFrom() {
        val shape = RoadScenes.line(0.0 to 0.0, 0.0 to 300.0, step = 100.0)
        val edges = JSONArray()
            .put(JSONObject().put("names", JSONArray().put("Expressway")).put("road_class", "motorway").put("speed_limit", 100).put("speed", 89.0).put("density", 4).put("begin_shape_index", 0).put("end_shape_index", 1))
            .put(JSONObject().put("road_class", "service_other").put("speed_limit", 0).put("speed", 20.0).put("begin_shape_index", 1).put("end_shape_index", 2))
            // 255: Valhalla's "unlimited / none tagged".
            .put(JSONObject().put("road_class", "trunk").put("speed_limit", 255).put("begin_shape_index", 2).put("end_shape_index", 3))
        val path = MatchedRoads.parse(JSONObject().put("shape", MatchedRoads.encodePolyline(shape)).put("edges", edges).toString())!!
        val main = path.partAt(50.0)!!
        assertEquals(100, main.limitKmh)
        assertEquals(89.0, main.expectedKmh!!, 1e-9)
        assertEquals(4, main.density)
        val service = path.partAt(150.0)!!
        assertNull(service.limitKmh)
        assertEquals(20.0, service.expectedKmh!!, 1e-9)
        assertNull(service.density)
        assertNull(path.partAt(250.0)!!.limitKmh)
        assertNull(path.partAt(250.0)!!.expectedKmh)
    }

    @Test
    fun noRoadNoPath() {
        assertNull(MatchedRoads.parse(null))
        assertNull(MatchedRoads.parse(""))
        assertNull(MatchedRoads.parse("not json"))
        assertNull(MatchedRoads.parse("""{"error_code":442,"error":"No path could be found"}"""))
        assertNull(MatchedRoads.parse(JSONObject().put("shape", MatchedRoads.encodePolyline(listOf(at(0.0, 0.0)))).toString()))
        // Edges with indices that do not fit the shape are left out, the path stands.
        val shape = RoadScenes.line(0.0 to 0.0, 0.0 to 100.0, step = 50.0)
        val bad = JSONArray().put(JSONObject().put("begin_shape_index", 2).put("end_shape_index", 9))
        val p = MatchedRoads.parse(JSONObject().put("shape", MatchedRoads.encodePolyline(shape)).put("edges", bad).toString())
        assertNotNull(p)
        assertTrue(p!!.parts.isEmpty())
    }
}
