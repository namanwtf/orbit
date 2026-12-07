package org.orbitmaps.app.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.lanes.BrunnelRun
import org.orbitmaps.app.lanes.Brunnels
import org.orbitmaps.app.lanes.LaneCountRun
import org.orbitmaps.app.lanes.LanePoint
import org.orbitmaps.app.lanes.RouteExtras
import org.orbitmaps.app.lanes.RouteLane
import org.orbitmaps.app.lanes.StepExtras
import org.orbitmaps.app.routing.CrossFixtures.line
import org.orbitmaps.app.routing.CrossFixtures.route
import uniffi.ferrostar.ManeuverType

class RouteStitchTest {
    private val a = LngLat(77.0, 28.0)
    private val gate = LngLat(76.9, 27.9)
    private val b = LngLat(76.5, 27.4)

    private fun first() = route(line(a, gate, 3), steps = listOf(
        CrossFixtures.step(line(a, gate, 3), ManeuverType.ARRIVE, "NH 48", text = "Arrive at the gateway"),
    ))

    private fun second(): uniffi.ferrostar.Route {
        val pts = line(gate, b, 4)
        return route(pts, steps = listOf(
            CrossFixtures.step(pts.take(2), ManeuverType.TURN, "NH 48", text = "Turn right onto Jaipur Rd"),
            CrossFixtures.step(pts.drop(1), ManeuverType.ARRIVE, "Jaipur Rd", text = "Arrive"),
        ))
    }

    @Test
    fun aSeamMergesTheArriveAndDepartStepsIntoOne() {
        val joined = RouteStitch.join(listOf(RoutePart(first()), RoutePart(second())), listOf(true)).route
        // The arrive-at-the-gateway step and the zero-length arrive step are gone; the road on is one step.
        assertEquals(3, joined.steps.size) // merged, Jaipur Rd step, final zero-length arrive
        val merged = joined.steps[0]
        assertEquals("Turn right onto Jaipur Rd", merged.instruction)
        assertEquals(ManeuverType.TURN, merged.visualInstructions.single().primaryContent.maneuverType)
        assertEquals(first().steps[0].distance + second().steps[0].distance, merged.distance, 1e-6)
        assertEquals(first().steps[0].duration + second().steps[0].duration, merged.duration, 1e-6)
        // No arrive banner anywhere before the real one.
        val arrives = joined.steps.map { s -> s.visualInstructions.firstOrNull()?.primaryContent?.maneuverType == ManeuverType.ARRIVE }
        assertEquals(listOf(false, true, false), arrives)
    }

    @Test
    fun theJoinedGeometryHasNoRepeatedSeamPoint() {
        val joined = RouteStitch.join(listOf(RoutePart(first()), RoutePart(second())), listOf(true)).route
        assertEquals(first().geometry.size + second().geometry.size - 1, joined.geometry.size)
        assertEquals(first().geometry.first(), joined.geometry.first())
        assertEquals(second().geometry.last(), joined.geometry.last())
        val m = joined.steps[0]
        assertEquals(first().steps[0].geometry.size + second().steps[0].geometry.size - 1, m.geometry.size)
        // One annotation per segment of the merged step.
        assertEquals(m.geometry.size - 1, m.annotations!!.size)
    }

    @Test
    fun aSmallGapAtTheSeamIsBridgedByOneSegment() {
        val shifted = LngLat(gate.lon + 0.0001, gate.lat) // ~10 m away: snapped differently in the next region
        val next = route(line(shifted, b, 4), steps = listOf(
            CrossFixtures.step(line(shifted, b, 3), ManeuverType.ARRIVE, "NH 48", text = "Arrive"),
        ))
        val joined = RouteStitch.join(listOf(RoutePart(first()), RoutePart(next)), listOf(true)).route
        assertEquals(first().geometry.size + next.geometry.size, joined.geometry.size)
        val merged = joined.steps[0]
        assertEquals(merged.geometry.size - 1, merged.annotations!!.size)
    }

    @Test
    fun theBridgeOverASeamGapCountsInDistanceAndTime() {
        val shifted = LngLat(gate.lon + 0.005, gate.lat) // ~490 m: the gateway snapped to another point in the next region
        val next = route(line(shifted, b, 4), steps = listOf(
            CrossFixtures.step(line(shifted, b, 3), ManeuverType.ARRIVE, "NH 48", text = "Arrive", speed = 20.0),
        ))
        val one = first()
        val gap = haversine(gate, shifted)
        val joined = RouteStitch.join(listOf(RoutePart(one), RoutePart(next)), listOf(true)).route
        // The straight bridge is in the geometry, so it is in the distance left and the time too.
        assertEquals(one.distance + next.distance + gap, joined.distance, 1e-6)
        val merged = joined.steps[0]
        assertEquals(one.steps[0].distance + gap + next.steps[0].distance, merged.distance, 1e-6)
        // Timed at the speed the first part ended with (20 m/s in the fixture).
        assertEquals(one.steps[0].duration + gap / 20.0 + next.steps[0].duration, merged.duration, 1e-6)
        // The step distances still add up to the route's.
        assertEquals(joined.distance, joined.steps.sumOf { it.distance }, 1e-6)
    }

    @Test
    fun totalsAddUpAndTheBoxCoversBothParts() {
        val one = first()
        val two = second()
        val joined = RouteStitch.join(listOf(RoutePart(one), RoutePart(two)), listOf(true)).route
        assertEquals(one.distance + two.distance, joined.distance, 1e-6)
        assertEquals(RouteStitch.durationOf(one) + RouteStitch.durationOf(two), RouteStitch.durationOf(joined), 1e-6)
        assertEquals(minOf(one.bbox.sw.lng, two.bbox.sw.lng), joined.bbox.sw.lng, 0.0)
        assertEquals(maxOf(one.bbox.ne.lat, two.bbox.ne.lat), joined.bbox.ne.lat, 0.0)
    }

    @Test
    fun theSeamWaypointIsDroppedWhateverTheWaypointListHolds() {
        for (withOrigin in listOf(true, false)) {
            val one = route(line(a, gate, 3), withOrigin = withOrigin)
            val two = route(line(gate, b, 3), withOrigin = withOrigin)
            val joined = RouteStitch.join(listOf(RoutePart(one), RoutePart(two)), listOf(true)).route
            val expected = if (withOrigin) 2 else 1
            assertEquals("origin=$withOrigin", expected, joined.waypoints.size)
            assertEquals(b.lon, joined.waypoints.last().coordinate.lng, 1e-9)
            if (withOrigin) assertEquals(a.lon, joined.waypoints.first().coordinate.lng, 1e-9)
        }
    }

    @Test
    fun aStopKeepsItsArriveStepAndWaypoint() {
        val stop = LngLat(76.95, 27.95)
        for (withOrigin in listOf(true, false)) {
            val one = route(line(a, stop, 3), withOrigin = withOrigin)
            val two = route(line(stop, b, 3), withOrigin = withOrigin)
            val joined = RouteStitch.join(listOf(RoutePart(one), RoutePart(two)), listOf(false)).route
            assertEquals(one.steps.size + two.steps.size, joined.steps.size)
            val arrives = joined.steps.count { it.visualInstructions.firstOrNull()?.primaryContent?.maneuverType == ManeuverType.ARRIVE }
            assertEquals(2, arrives)
            assertEquals(if (withOrigin) 3 else 2, joined.waypoints.size)
        }
    }

    @Test
    fun threePartsJoinTwoSeams() {
        val c = LngLat(76.0, 27.0)
        val gate2 = LngLat(76.4, 27.3)
        val one = route(line(a, gate, 3), steps = listOf(CrossFixtures.step(line(a, gate, 3), ManeuverType.ARRIVE)))
        val two = route(line(gate, gate2, 3), steps = listOf(CrossFixtures.step(line(gate, gate2, 3), ManeuverType.ARRIVE)))
        val three = route(line(gate2, c, 3), steps = listOf(CrossFixtures.step(line(gate2, c, 3), ManeuverType.ARRIVE)))
        val joined = RouteStitch.join(listOf(RoutePart(one), RoutePart(two), RoutePart(three)), listOf(true, true)).route
        // One long driving step (all three parts) and the final zero-length arrive step.
        assertEquals(2, joined.steps.size)
        assertEquals(one.steps[0].distance + two.steps[0].distance + three.steps[0].distance, joined.steps[0].distance, 1e-6)
        assertEquals(listOf(a.lon, c.lon), joined.waypoints.map { it.coordinate.lng })
    }

    @Test
    fun aSinglePartIsReturnedAsItIs() {
        val part = RoutePart(first())
        assertEquals(part, RouteStitch.join(listOf(part), emptyList()))
    }

    @Test
    fun anArriveStepThatIsNotZeroLengthStaysAStep() {
        // A first part whose last real step is short but not empty is the one merged, nothing before it is lost.
        val short = LngLat(gate.lon - 0.0002, gate.lat)
        val one = route(line(a, gate, 3), steps = listOf(
            CrossFixtures.step(line(a, short, 3), ManeuverType.TURN, "A", text = "Turn left"),
            CrossFixtures.step(line(short, gate, 2), ManeuverType.ARRIVE, "B", text = "Arrive"),
        ))
        val joined = RouteStitch.join(listOf(RoutePart(one), RoutePart(second())), listOf(true)).route
        assertEquals(1 + 1 + 1 + 1, joined.steps.size) // Turn left step, merged step, Jaipur Rd step, final arrive
        assertEquals("Turn left", joined.steps[0].instruction)
        assertEquals("Turn right onto Jaipur Rd", joined.steps[1].instruction)
    }

    // ---- Extras --------------------------------------------------------------------

    private fun extras(route: uniffi.ferrostar.Route, lanePoint: Int?, runs: List<LaneCountRun>? = null, dest: String? = null): RouteExtras {
        val steps = route.steps.mapIndexed { i, _ ->
            StepExtras(
                if (i == 0 && lanePoint != null) listOf(LanePoint(lanePoint, listOf(RouteLane(listOf("left"), true, true, "left")))) else emptyList(),
                if (i == 0) dest else null, null, null,
            )
        }
        return RouteExtras(steps, null, "encoded", runs)
    }

    @Test
    fun lanePointsAndLaneCountsMoveOntoTheJoinedGeometry() {
        val one = first()
        val two = second()
        val e1 = extras(one, 1, listOf(LaneCountRun(0, 2, 2, true, "primary", false)), dest = "Delhi")
        val e2 = extras(two, 2, listOf(LaneCountRun(1, 3, 3, false, "secondary", false)), dest = "Jaipur")
        val joined = RouteStitch.join(listOf(RoutePart(one, e1), RoutePart(two, e2)), listOf(true))
        val ex = joined.extras
        assertNotNull(ex)
        assertEquals(joined.route.steps.size, ex!!.steps.size)
        val offset = one.geometry.size - 1
        // The merged step carries both parts' lane points, the second one shifted past the first part's geometry.
        assertEquals(listOf(1, 2 + offset), ex.steps[0].lanePoints.map { it.geometryIndex })
        assertEquals("Jaipur", ex.steps[0].destinations)
        assertEquals(listOf(0 to 2, 1 + offset to 3 + offset), ex.laneCounts!!.map { it.beginIndex to it.endIndex })
        // The encoded shape of one part no longer fits the joined route.
        assertNull(ex.geometry)
    }

    @Test
    fun extrasAreDroppedWhenAnyPartHasNone() {
        val joined = RouteStitch.join(listOf(RoutePart(first(), extras(first(), null)), RoutePart(second())), listOf(true))
        assertNull(joined.extras)
    }

    @Test
    fun laneCountsAreDroppedWhenAnyPartHasNone() {
        val one = first()
        val two = second()
        val joined = RouteStitch.join(listOf(RoutePart(one, extras(one, null, listOf(LaneCountRun(0, 1, 2, true, null, false)))), RoutePart(two, extras(two, null, null))), listOf(true))
        assertNotNull(joined.extras)
        assertNull(joined.extras!!.laneCounts)
    }

    @Test
    fun bridgesAndTunnelsMoveOntoTheJoinedGeometry() {
        val one = first()
        val two = second()
        val e1 = extras(one, null).withTrace(null, Brunnels(listOf(BrunnelRun(0, 1, bridge = true)), one.geometry.size - 1))
        val e2 = extras(two, null).withTrace(null, Brunnels(listOf(BrunnelRun(2, 3, bridge = false)), two.geometry.size - 1))
        val joined = RouteStitch.join(listOf(RoutePart(one, e1), RoutePart(two, e2)), listOf(true))
        val b = joined.extras!!.brunnels!!
        val offset = one.geometry.size - 1
        assertEquals(listOf(BrunnelRun(0, 1, true), BrunnelRun(2 + offset, 3 + offset, false)), b.runs)
        // Read against the joined line: its last index is the joined line's.
        assertEquals(joined.route.geometry.size - 1, b.lastIndex)
    }

    @Test
    fun bridgesAreUnknownWhenAnyPartHasNoneOrAMismatchedTrace() {
        val one = first()
        val two = second()
        val known = extras(one, null).withTrace(null, Brunnels(emptyList(), one.geometry.size - 1))
        val none = RouteStitch.join(listOf(RoutePart(one, known), RoutePart(two, extras(two, null))), listOf(true))
        assertNull(none.extras!!.brunnels)
        // A part whose trace was read against another shape (its last index is not the part's) does not count.
        val off = extras(two, null).withTrace(null, Brunnels(emptyList(), two.geometry.size + 3))
        val mismatched = RouteStitch.join(listOf(RoutePart(one, known), RoutePart(two, off)), listOf(true))
        assertNull(mismatched.extras!!.brunnels)
    }

    @Test
    fun mergedStepsKeepTheirTotalsWithoutAnnotations() {
        val one = route(line(a, gate, 3), steps = listOf(CrossFixtures.step(line(a, gate, 3), ManeuverType.ARRIVE, withAnnotations = false)))
        val two = route(line(gate, b, 3), steps = listOf(CrossFixtures.step(line(gate, b, 3), ManeuverType.ARRIVE, withAnnotations = false)))
        val joined = RouteStitch.join(listOf(RoutePart(one), RoutePart(two)), listOf(true)).route
        assertTrue(joined.steps[0].annotations!!.isEmpty())
        assertEquals(haversine(a, gate) + haversine(gate, b), joined.steps[0].distance, 1.0)
    }
}
