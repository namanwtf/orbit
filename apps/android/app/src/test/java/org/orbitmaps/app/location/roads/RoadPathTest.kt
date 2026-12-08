package org.orbitmaps.app.location.roads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.location.fusion.RouteLine
import org.orbitmaps.app.location.roads.RoadScenes.at
import org.orbitmaps.app.map.LevelRun
import org.orbitmaps.app.map.RouteLevel

class RoadPathTest {
    private val north = RoadScenes.path("n", RoadScenes.line(0.0 to 0.0, 0.0 to 500.0))

    @Test
    fun aFixBesideThePathIsMeasuredWithItsSide() {
        val right = north.measure(at(10.0, 200.0))!!
        assertEquals(200.0, right.along, 0.5)
        assertEquals(10.0, right.offsetM, 0.2)
        assertEquals(10.0, right.signedM, 0.2)
        assertEquals(0.0, right.bearing, 0.5)
        val left = north.measure(at(-7.0, 300.0))!!
        assertEquals(-7.0, left.signedM, 0.2)
    }

    @Test
    fun beyondItsEndThePathCarriesOnStraight() {
        // 100 m past the end, 4 m to the right: measured against the road carried on, not its end point.
        val m = north.measure(at(4.0, 600.0))!!
        assertEquals(600.0, m.along, 0.5)
        assertEquals(4.0, m.offsetM, 0.2)
        assertEquals(4.0, m.signedM, 0.2)
        // Before its start too.
        val b = north.measure(at(-3.0, -50.0))!!
        assertEquals(-50.0, b.along, 0.5)
        assertEquals(3.0, b.offsetM, 0.2)
        // Too far beyond: the end point itself.
        val far = north.measure(at(0.0, 500.0 + RoadPath.EXTEND_M + 50))!!
        assertEquals(500.0, far.along, 0.5)
        assertTrue(far.offsetM > RoadPath.EXTEND_M)
    }

    @Test
    fun thePartAtAPointIsTheOneHoldingIt() {
        val p = RoadScenes.path("p", RoadScenes.line(0.0 to 0.0, 0.0 to 300.0)) {
            listOf(RoadPart(100.0, 300.0, name = "B"), RoadPart(0.0, 100.0, name = "A"))
        }
        assertEquals("A", p.partAt(50.0)!!.name)
        assertEquals("B", p.partAt(150.0)!!.name)
        // Off either end: the nearest part.
        assertEquals("A", p.partAt(-20.0)!!.name)
        assertEquals("B", p.partAt(400.0)!!.name)
        assertNull(north.partAt(10.0))
    }

    @Test
    fun slowRoadsAreServiceRoadsAndStreetsNotMainRoads() {
        assertTrue(RoadPart(0.0, 1.0, roadClass = "service_other").slow)
        assertTrue(RoadPart(0.0, 1.0, roadClass = "tertiary", use = "service_road").slow)
        assertTrue(RoadPart(0.0, 1.0, roadClass = "residential").slow)
        assertFalse(RoadPart(0.0, 1.0, roadClass = "trunk", use = "road").slow)
        assertFalse(RoadPart(0.0, 1.0, roadClass = "motorway", use = "ramp").slow)
    }

    @Test
    fun theRoutePathCarriesItsBridgesAndRoads() {
        val pts = RoadScenes.line(0.0 to 0.0, 0.0 to 1000.0)
        val line = RouteLine(pts, cumulative(pts))
        val levels = listOf(LevelRun(0.0, 400.0, RouteLevel.GROUND), LevelRun(400.0, 700.0, RouteLevel.RAISED, bridge = true), LevelRun(700.0, 1000.0, RouteLevel.GROUND))
        val bare = RoadPath.ofRoute(line, levels)
        assertTrue(bare.onRoute)
        assertEquals(RoadPath.ROUTE_ID, bare.id)
        assertTrue(bare.partAt(500.0)!!.bridge)
        val roads = listOf(RoadPart(0.0, 450.0, roadClass = "primary"), RoadPart(450.0, 650.0, roadClass = "primary"), RoadPart(650.0, 1000.0, roadClass = "residential"))
        val withRoads = RoadPath.ofRoute(line, levels, roads)
        assertFalse(withRoads.partAt(100.0)!!.bridge)
        assertTrue(withRoads.partAt(500.0)!!.bridge)
        assertTrue(withRoads.partAt(900.0)!!.slow)
    }
}
