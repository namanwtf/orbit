package org.orbitmaps.app.drive

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

class RoadHereTest {
    private val answer = """
        {"edges":[
          {"names":["Hauptstrasse"],"speed_limit":30,"speed":28.0,"road_class":"residential","use":"road","length":0.20},
          {"names":["Ring","B 3"],"speed_limit":60,"speed":55.5,"road_class":"secondary","use":"road","length":0.35},
          {"names":["Ring"],"speed_limit":60,"road_class":"secondary","use":"road","length":0.001}
        ],"units":"kilometers"}
    """.trimIndent()

    @Test
    fun theRoadIsTheLastRealEdge() {
        val r = RoadHere.parse(answer)
        assertNotNull(r)
        assertEquals("Ring", r!!.name)
        assertEquals(60, r.limitKmh)
        assertEquals(55.5, r.expectedKmh!!, 1e-9)
        assertEquals("secondary", r.roadClass)
        assertFalse(r.ramp)
    }

    @Test
    fun noLimitTaggedMeansNone() {
        val r = RoadHere.parse("""{"edges":[{"names":["Lane"],"speed":40.0,"road_class":"tertiary","length":0.5}]}""")!!
        assertNull(r.limitKmh)
        assertNull(r.limit("km/h"))
        // A limit of 0 or an absurd value is "none", not a sign.
        assertNull(RoadHere.parse("""{"edges":[{"speed_limit":0,"length":1}]}""")!!.limitKmh)
        assertNull(RoadHere.parse("""{"edges":[{"speed_limit":255,"length":1}]}""")!!.limitKmh)
    }

    @Test
    fun aRampIsRecognisedAndUnnamedRoadsAreEmpty() {
        val r = RoadHere.parse("""{"edges":[{"use":"ramp","road_class":"motorway","length":0.4}]}""")!!
        assertTrue(r.ramp)
        assertEquals("", r.name)
    }

    @Test
    fun theEstimateUsesTheClassOfTheMatchedRoad() {
        // An untagged expressway in a dense area: Valhalla's 89 km/h is its urban motorway speed,
        // not a trunk road's; the estimate is the expressway one, never the city street's 50.
        val expressway = RoadHere.parse("""{"edges":[{"names":["Noida-Greater Noida Expressway"],"speed":89.0,"road_class":"motorway","use":"road","length":0.5}]}""")!!
        assertEquals("road", expressway.use)
        val l = expressway.estimatedLimit("IN")!!
        assertEquals(80, l.value)
        assertTrue(l.inferred)
        assertEquals(100, RoadHere("x", null, 105.0, "motorway", false).estimatedLimit("IN")!!.value)
        assertEquals(60, RoadHere("x", null, 73.0, "trunk", false).estimatedLimit("IN")!!.value)
        // The service road beside it: its own class, its own low estimate.
        assertEquals(20, RoadHere("Service Road", null, 20.0, "service_other", false).estimatedLimit("IN")!!.value)
    }

    @Test
    fun aKondliResidentialStreetIsNotEstimatedAtSeventy() {
        // The request asks for Valhalla's road density on the matched edge.
        val attrs = JSONObject(RoadHere.request(listOf(LngLat(77.31, 28.61), LngLat(77.311, 28.611))))
            .getJSONObject("filters").getJSONArray("attributes").let { a -> (0 until a.length()).map { a.getString(it) } }
        assertTrue("edge.density" in attrs)
        // A residential street in a dense road network: Valhalla's urban speed and density.
        val dense = RoadHere.parse("""{"edges":[{"speed":30.0,"road_class":"residential","use":"road","density":12,"length":0.2}]}""")!!
        assertEquals(12, dense.density)
        assertEquals(30, dense.estimatedLimit("IN")!!.value)
        // The same street where Valhalla found the network sparse (its rural 35 km/h): was 70, now 30.
        val sparse = RoadHere.parse("""{"edges":[{"speed":35.0,"road_class":"residential","use":"road","density":4,"length":0.2}]}""")!!
        assertEquals(30, sparse.estimatedLimit("IN")!!.value)
        // No density reported (an older engine): the speed decides, still never 70 on a minor road.
        assertNull(RoadHere.parse("""{"edges":[{"speed":35.0,"road_class":"residential","length":0.2}]}""")!!.density)
        assertEquals(30, RoadHere("x", null, 35.0, "residential", false).estimatedLimit("IN")!!.value)
        assertEquals(40, RoadHere("x", null, 40.0, "unclassified", false).estimatedLimit("IN")!!.value)
        assertEquals(30, RoadHere("x", null, 40.0, "unclassified", false, density = 10).estimatedLimit("IN")!!.value)
        assertEquals(50, RoadHere("x", null, 50.0, "tertiary", false).estimatedLimit("IN")!!.value)
        assertEquals(50, RoadHere("x", null, 40.0, "tertiary", false, density = 10).estimatedLimit("IN")!!.value)
        // Built-up by density decides over the speed elsewhere too: a German street at density 12 is 50.
        assertEquals(50, RoadHere("x", null, 35.0, "residential", false, density = 12).estimatedLimit("DE")!!.value)
    }

    @Test
    fun answersWithoutEdgesAreNull() {
        assertNull(RoadHere.parse(null))
        assertNull(RoadHere.parse(""))
        assertNull(RoadHere.parse("not json"))
        assertNull(RoadHere.parse("""{"edges":[]}"""))
        assertNull(RoadHere.parse("""{"error_code":171,"error":"No suitable edges near location"}"""))
    }

    @Test
    fun theLimitReadsInTheDisplayUnit() {
        val r = RoadHere("x", 105, null, null, false)
        assertEquals(105, r.limit("km/h")!!.value)
        // 105 km/h = 65.2 mph: the sign says 65.
        val mph = r.limit("mph")!!
        assertEquals(65, mph.value)
        assertEquals("mph", mph.unit)
        assertEquals(30, RoadHere("x", 48, null, null, false).limit("mph")!!.value)
    }

    @Test
    fun theRequestMapMatchesTheTrailOnDeviceWithOnlyTheNeededAttributes() {
        val body = JSONObject(RoadHere.request(listOf(LngLat(10.0, 50.0), LngLat(10.001, 50.0)), accuracyM = 8.0))
        assertEquals("map_snap", body.getString("shape_match"))
        assertEquals("auto", body.getString("costing"))
        assertEquals(2, body.getJSONArray("shape").length())
        assertEquals(50.0, body.getJSONArray("shape").getJSONObject(0).getDouble("lat"), 1e-9)
        assertEquals(8.0, body.getJSONObject("trace_options").getDouble("gps_accuracy"), 1e-9)
        val attrs = body.getJSONObject("filters").getJSONArray("attributes")
        val names = (0 until attrs.length()).map { attrs.getString(it) }
        assertTrue("edge.speed_limit" in names && "edge.names" in names)
        assertEquals("include", body.getJSONObject("filters").getString("action"))
        // No URL or endpoint anywhere in the request.
        assertFalse(body.toString().contains("http"))
    }

    @Test
    fun theTrailKeepsSpacedPointsAndNeedsADirection() {
        val t = RoadTrail()
        fun p(m: Double) = LngLat(10.0 + m / (111_195.0 * Math.cos(Math.toRadians(50.0))), 50.0)
        t.add(p(0.0))
        assertNull(t.shape())
        t.add(p(5.0)) // too close to the last: not kept
        assertNull(t.shape())
        t.add(p(15.0))
        assertNull(t.shape()) // only 15 m long
        t.add(p(30.0))
        assertEquals(3, t.shape()!!.size)
        for (i in 3..12) t.add(p(30.0 + i * 15.0))
        assertEquals(RoadTrail.MAX_POINTS, t.shape()!!.size)
        t.reset()
        assertNull(t.shape())
    }
}
