package org.orbitmaps.app.guidance

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.lanes.JunctionBranch
import org.orbitmaps.app.lanes.JunctionLaneCounts
import org.orbitmaps.app.lanes.LaneFixtures
import org.orbitmaps.app.lanes.RouteExtras
import org.orbitmaps.app.nav.Maneuver
import org.orbitmaps.app.ui.JunctionSchematic
import org.orbitmaps.app.ui.SPoint
import org.orbitmaps.guidance.UnitSystem
import org.orbitmaps.guidance.junction.JunctionSchematic as CoreSchematic
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.VisualInstruction
import uniffi.ferrostar.VisualInstructionContent
import kotlin.math.abs
import kotlin.math.atan2

/**
 * The junction card's other roads from the route's on-device trace: a road
 * heading north in Delhi meets a flyover going straight on and a lane to the
 * right at point 3, where the route leaves (bears or turns left).
 */
class JunctionBranchesTest {
    private val trace = LaneFixtures.text("flyover-service-road-split-trace.json")

    private fun c(lat: Double, lon: Double) = GeographicCoordinate(lat, lon)

    /** North up the road to the junction at point 3. */
    private val approach = listOf(c(28.600, 77.300), c(28.601, 77.300), c(28.602, 77.300), c(28.603, 77.300))

    private fun step(geometry: List<GeographicCoordinate>, type: ManeuverType, modifier: ManeuverModifier?) = RouteStep(
        geometry = geometry,
        distance = 300.0,
        duration = 20.0,
        roadName = null,
        exits = emptyList(),
        instruction = "",
        visualInstructions = listOf(
            VisualInstruction(
                primaryContent = VisualInstructionContent("", type, modifier, null, emptyList(), emptyList()),
                secondaryContent = null,
                subContent = null,
                triggerDistanceBeforeManeuver = 300.0,
            ),
        ),
        spokenInstructions = emptyList(),
        annotations = null,
        incidents = emptyList(),
        drivingSide = DrivingSide.LEFT,
        roundaboutExitNumber = null,
    )

    private fun route(type: ManeuverType, modifier: ManeuverModifier, out: List<GeographicCoordinate>): Route {
        val points = approach + out
        return Route(
            points,
            BoundingBox(points.first(), points.last()),
            600.0,
            emptyList(),
            listOf(step(approach, type, modifier), step(listOf(approach.last()) + out, ManeuverType.ARRIVE, null)),
        )
    }

    /** Bearing left onto the service road beside the flyover. */
    private fun fork() = route(ManeuverType.FORK, ManeuverModifier.SLIGHT_LEFT, listOf(c(28.604, 77.2995), c(28.605, 77.299)))

    /** Turning left (west) at the same junction. */
    private fun turn() = route(ManeuverType.TURN, ManeuverModifier.LEFT, listOf(c(28.603, 77.299), c(28.603, 77.298)))

    /** Compass-like angle of a schematic path's far end from the junction, heading-up (0 straight on, + right). */
    private fun angleOf(s: CoreSchematic, points: List<org.orbitmaps.guidance.Point>): Double {
        val end = points.maxBy { abs(it.x - s.center.x) + abs(it.y - s.center.y) }
        return Math.toDegrees(atan2(end.x - s.center.x, -(end.y - s.center.y)))
    }

    // ---- The trace ------------------------------------------------------------------

    @Test
    fun theSameTraceAsksForHeadingsAndRoadClasses() {
        val attrs = JSONObject(RouteExtras.traceRequest("abc", "auto")).getJSONObject("filters").getJSONArray("attributes")
            .let { a -> (0 until a.length()).map { a.getString(it) } }
        assertTrue("node.intersecting_edge.begin_heading" in attrs)
        assertTrue("node.intersecting_edge.road_class" in attrs)
        // Still the lane counts and driveability the lane estimates use.
        assertTrue("node.intersecting_edge.lane_count" in attrs)
        assertTrue("node.intersecting_edge.driveability" in attrs)
    }

    @Test
    fun junctionsKeepTheOtherRoadsHeadingsAndClasses() {
        val j = RouteExtras.parseJunctions(trace)!!
        assertEquals(5, j.lastIndex)
        // Point 2 has only a driveway: no junction there.
        assertNull(j.at(2))
        val node = j.at(3)!!
        // The one-way road coming in and the parking aisle are no ways out; the road with no heading
        // still counts for the lanes but is not drawn.
        assertEquals(listOf(3, 1, 1), node.others)
        assertEquals(
            listOf(JunctionBranch(0.0, "primary", "road", 3), JunctionBranch(90.0, "residential", "road", 1)),
            node.branches,
        )
        assertFalse(node.branches[0].isLink)
        assertTrue(JunctionBranch(45.0, "primary", "ramp", 1).isLink)
    }

    // ---- The junction view -----------------------------------------------------------

    @Test
    fun aForkDrawsTheRealRoadsAtTheirAngles() {
        val g = RouteGuidance.build(fork(), UnitSystem.METRIC, junctionLanes = RouteExtras.parseJunctions(trace))
        val view = g.steps[0].junction!!
        assertFalse(view.branchesInferred)
        assertTrue(view.split)
        assertEquals(listOf(0.0, 90.0), view.branchHeadings)
        val s = view.schematic
        assertEquals(2, s.branches.size)
        // The flyover straight on, the lane to the right: heading-up, at their own angles.
        val angles = s.branches.map { angleOf(s, it.points) }.sorted()
        assertEquals(0.0, angles[0], 2.0)
        assertEquals(90.0, angles[1], 2.0)
        // The route bears off to the left of both.
        assertTrue(s.exitTurn.side < 0)
        assertTrue(angleOf(s, s.exit.points) < -15.0)
    }

    @Test
    fun withoutNodeDataTheForkKeepsTheGuessedBranch() {
        // No trace (a route past the router's trace limits, or fetched online).
        val none = RouteGuidance.build(fork(), UnitSystem.METRIC, junctionLanes = null).steps[0].junction!!
        assertTrue(none.branchesInferred)
        assertTrue(none.split)
        assertTrue(none.branchHeadings.isEmpty())
        assertEquals(1, none.schematic.branches.size)
        // A trace that does not cover the route's own line is not used either.
        val j = RouteExtras.parseJunctions(trace)!!
        val short = JunctionLaneCounts(j.nodes, lastIndex = 4)
        assertTrue(RouteGuidance.build(fork(), UnitSystem.METRIC, junctionLanes = short).steps[0].junction!!.branchesInferred)
        // Nor does a node with only heading-less ways: still the guess.
        val headless = JunctionLaneCounts(j.nodes.map { it.copy(branches = emptyList()) }, j.lastIndex)
        assertTrue(RouteGuidance.build(fork(), UnitSystem.METRIC, junctionLanes = headless).steps[0].junction!!.branchesInferred)
    }

    @Test
    fun aTurnAtAJunctionWithRealRoadsCarriesThem() {
        val g = RouteGuidance.build(turn(), UnitSystem.METRIC, junctionLanes = RouteExtras.parseJunctions(trace))
        val view = g.steps[0].junction!!
        assertFalse(view.split)
        assertFalse(view.branchesInferred)
        assertEquals(listOf(0.0, 90.0), view.branchHeadings)
        // The arrival never gets one.
        assertNull(g.steps[1].junction)
        // The drive screen shows its card ("Turn left, then …") with those roads beside the route.
        val (headings, noOtherRoad) = JunctionSchematic.branchesFor(view)
        assertEquals(listOf(0.0, 90.0), headings)
        assertFalse(noOtherRoad)
        assertEquals(JunctionSchematic.Source.ROUTE, JunctionSchematic.source(Maneuver("turn", "left"), 150.0, true, hasCore = false, noOtherRoad = noOtherRoad))
    }

    /** The trace has the junction at point 3, but its only other ways are one coming in and a driveway. */
    private val bareTrace = """{"edges":[
        {"lane_count":2,"begin_shape_index":0,"end_shape_index":3,
         "end_node":{"intersecting_edges":[{"lane_count":1,"driveability":"backward","use":"road","begin_heading":0},
                                           {"lane_count":1,"driveability":"both","use":"driveway","begin_heading":90}]}},
        {"lane_count":2,"begin_shape_index":3,"end_shape_index":5}
    ]}"""

    @Test
    fun aPlainTurnWithNoOtherRoadGetsNoCard() {
        val j = RouteExtras.parseJunctions(bareTrace)!!
        assertNull(j.at(3))
        val view = RouteGuidance.build(turn(), UnitSystem.METRIC, junctionLanes = j).steps[0].junction!!
        // The map data knows this junction: no other road, nothing guessed.
        assertFalse(view.split)
        assertFalse(view.branchesInferred)
        assertTrue(view.branchHeadings.isEmpty())
        // So the drive screen shows no card that would only repeat the route's L ("Turn left, then U-turn").
        val (headings, noOtherRoad) = JunctionSchematic.branchesFor(view)
        assertTrue(headings.isEmpty())
        assertTrue(noOtherRoad)
        assertNull(JunctionSchematic.source(Maneuver("turn", "left"), 150.0, true, hasCore = false, noOtherRoad = noOtherRoad))
        // A fork there still gets its card, with the guessed branch.
        assertTrue(RouteGuidance.build(fork(), UnitSystem.METRIC, junctionLanes = j).steps[0].junction!!.branchesInferred)
    }

    @Test
    fun aRoundaboutKeepsItsCardWithoutBranches() {
        val roundabout = route(ManeuverType.ROUNDABOUT, ManeuverModifier.RIGHT, listOf(c(28.6035, 77.3005), c(28.604, 77.300)))
        // The trace's node is the entry, not the exits: no view is made from it.
        val g = RouteGuidance.build(roundabout, UnitSystem.METRIC, junctionLanes = RouteExtras.parseJunctions(bareTrace))
        assertNull(g.steps[0].junction)
        val (_, noOtherRoad) = JunctionSchematic.branchesFor(g.steps[0].junction)
        assertFalse(noOtherRoad)
        assertEquals(JunctionSchematic.Source.ROUTE, JunctionSchematic.source(Maneuver("roundabout", "right"), 150.0, false, hasCore = false, noOtherRoad = noOtherRoad))
    }

    @Test
    fun withoutATraceEveryCardShowsAsBefore() {
        // A route fetched online, or one past the router's trace limits: nothing is known about the junctions.
        val kinds = listOf(
            ManeuverModifier.LEFT to Maneuver("turn", "left"),
            ManeuverModifier.U_TURN to Maneuver("turn", "uturn"),
            ManeuverModifier.SHARP_RIGHT to Maneuver("turn", "sharp right"),
        )
        for ((modifier, m) in kinds) {
            val view = RouteGuidance.build(route(ManeuverType.TURN, modifier, listOf(c(28.603, 77.299), c(28.603, 77.298))), UnitSystem.METRIC, junctionLanes = null).steps[0].junction
            assertNull("$modifier", view)
            val (headings, noOtherRoad) = JunctionSchematic.branchesFor(view)
            assertTrue(headings.isEmpty())
            assertFalse(noOtherRoad)
            // Turn then another turn close behind (or a bend just before it): the route-path card, as before.
            assertEquals("$modifier", JunctionSchematic.Source.ROUTE, JunctionSchematic.source(m, 150.0, true, hasCore = false, noOtherRoad = noOtherRoad))
        }
        // A U-turn and a sharp turn get theirs even alone.
        assertEquals(JunctionSchematic.Source.ROUTE, JunctionSchematic.source(Maneuver("turn", "uturn"), 150.0, false, hasCore = false))
        assertEquals(JunctionSchematic.Source.ROUTE, JunctionSchematic.source(Maneuver("turn", "sharp right"), 150.0, false, hasCore = false))
        // A roundabout too.
        assertEquals(JunctionSchematic.Source.ROUTE, JunctionSchematic.source(Maneuver("roundabout", "right"), 150.0, false, hasCore = false))
    }

    // ---- The route-path card ---------------------------------------------------------

    @Test
    fun theRoutePathCardDrawsEachRoadAtItsBearing() {
        // Drive east 200 m, then turn right (south); a road goes straight on (east) and one leaves left (north).
        val lat = 52.37
        val dLon = 200 / (111_320 * Math.cos(Math.toRadians(lat)))
        val dLat = 200 / 110_540.0
        val line = listOf(LngLat(4.89, lat), LngLat(4.89 + dLon, lat), LngLat(4.89 + dLon, lat - dLat))
        val cum = DoubleArray(line.size).also { for (i in 1 until line.size) it[i] = it[i - 1] + 200.0 }
        // The road back west is the one the car arrives on: not drawn again.
        val s = JunctionSchematic.from(line, cum, cum[1], branchHeadings = listOf(90.0, 0.0, 270.0))!!
        assertFalse(s.branchesInferred)
        assertEquals(2, s.branches.size)
        val (ahead, left) = s.branches
        assertEquals(SPoint(0f, 0f), ahead.first())
        // Straight on: up the card.
        assertTrue("${ahead.last()}", abs(ahead.last().x) < 2f && ahead.last().y < -0.8f * s.extent)
        // North off an eastbound road: to the left, level with the junction.
        assertTrue("${left.last()}", left.last().x < -0.8f * s.extent && abs(left.last().y) < 2f)
        // Everything inside the drawing's box.
        for (p in s.branches.flatten()) assertTrue("$p", abs(p.x) <= s.extent && abs(p.y) <= s.extent)
        // Without headings, as before: the route alone.
        assertTrue(JunctionSchematic.from(line, cum, cum[1])!!.branches.isEmpty())
    }
}
