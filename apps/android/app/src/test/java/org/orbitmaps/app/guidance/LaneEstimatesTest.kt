package org.orbitmaps.app.guidance

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.lanes.JunctionLaneCounts
import org.orbitmaps.app.lanes.JunctionLanes
import org.orbitmaps.app.lanes.LaneFixtures
import org.orbitmaps.app.lanes.RouteExtras
import org.orbitmaps.app.nav.HudState
import org.orbitmaps.app.nav.Lane
import org.orbitmaps.app.nav.NavigationServiceManager
import org.orbitmaps.app.nav.RouteInfo
import org.orbitmaps.app.routing.RoutePart
import org.orbitmaps.app.routing.RouteStitch
import org.orbitmaps.app.ui.JunctionText
import org.orbitmaps.app.ui.TurnCardLanes
import org.orbitmaps.app.ui.LaneStripText
import org.orbitmaps.guidance.TurnDirection
import org.orbitmaps.guidance.UnitSystem
import org.orbitmaps.guidance.lanes.LaneSource
import org.orbitmaps.guidance.lanes.LaneState
import org.orbitmaps.guidance.phrasing.ManeuverKind
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.LaneInfo
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteDeviation
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.TripProgress
import uniffi.ferrostar.TripState
import uniffi.ferrostar.TripSummary
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.VisualInstruction
import uniffi.ferrostar.VisualInstructionContent
import java.time.Instant
import org.orbitmaps.guidance.DrivingSide as GDrivingSide
import org.orbitmaps.guidance.phrasing.Maneuver as GManeuver

/**
 * Estimated lanes at a split, from the route's trace to the turn card: the
 * Noida-Greater Noida Expressway's left exit (lanes=3, an untagged link, the
 * expressway going on with lanes=2; India drives on the left).
 */
class LaneEstimatesTest {
    private val trace = LaneFixtures.text("noida-expressway-left-exit-trace.json")

    // ---- The trace ------------------------------------------------------------------

    @Test
    fun traceRequestAsksForTheOtherWaysOut() {
        val attrs = JSONObject(RouteExtras.traceRequest("abc", "auto")).getJSONObject("filters").getJSONArray("attributes")
            .let { a -> (0 until a.length()).map { a.getString(it) } }
        assertTrue("node.intersecting_edge.lane_count" in attrs)
        assertTrue("node.intersecting_edge.driveability" in attrs)
        assertTrue("node.intersecting_edge.use" in attrs)
    }

    @Test
    fun junctionsFromTheTrace() {
        val j = RouteExtras.parseJunctions(trace)!!
        assertEquals(7, j.lastIndex)
        // The on-ramp merging in (only drivable towards the node) and the driveway off the link are no ways out.
        assertEquals(listOf(JunctionLanes(4, approach = 3, taken = 1, others = listOf(2))), j.nodes)
        assertEquals(j.nodes[0], j.at(4))
        assertNull(j.at(2))
    }

    @Test
    fun junctionsNeedEdgesThatRunOn() {
        assertNull(RouteExtras.parseJunctions("""{"edges":[]}"""))
        assertNull(RouteExtras.parseJunctions("not json"))
        // A gap in the shape indices: nothing is trusted.
        assertNull(RouteExtras.parseJunctions("""{"edges":[{"lane_count":3,"begin_shape_index":0,"end_shape_index":2},{"lane_count":1,"begin_shape_index":3,"end_shape_index":4}]}"""))
    }

    // ---- The rule over Valhalla's counts ---------------------------------------------

    private val bearLeft = GManeuver(ManeuverKind.OFF_RAMP, TurnDirection.SLIGHT_LEFT)

    @Test
    fun noidaExitGivesTheLeftLane() {
        val s = LaneEstimates.at(JunctionLanes(4, 3, 1, listOf(2)), bearLeft, GDrivingSide.LEFT)!!
        assertEquals(LaneSource.INFERRED, s.source)
        assertEquals(listOf(LaneState.RECOMMENDED, LaneState.NOT_VALID, LaneState.NOT_VALID), s.lanes.map { it.state })
        val lanes = LaneEstimates.toLanes(s)
        assertEquals(listOf("slight left", "straight", "straight"), lanes.map { it.shown })
        assertEquals(listOf(true, false, false), lanes.map { it.valid })
        assertEquals("slight left", lanes[0].validIndication)
    }

    @Test
    fun aOneThatCouldBeUntaggedMustNotChangeTheAnswer() {
        // n=4, the link 1 (one lane, or untagged), the main road 2: tagged it is a dropped lane, untagged 2 lanes exit.
        assertNull(LaneEstimates.at(JunctionLanes(0, 4, 1, listOf(2)), bearLeft, GDrivingSide.LEFT))
        // Both branches 1 at a 2-lane road: maybe neither is tagged.
        assertNull(LaneEstimates.at(JunctionLanes(0, 2, 1, listOf(1)), bearLeft, GDrivingSide.LEFT))
        // A tagged 2-lane main road going on right, the 1 on the left link: both readings agree.
        assertEquals(listOf(1, 2), LaneEstimates.at(JunctionLanes(0, 3, 2, listOf(1)), GManeuver(ManeuverKind.KEEP, TurnDirection.SLIGHT_RIGHT), GDrivingSide.LEFT)!!.recommended)
    }

    @Test
    fun mismatchesAndUnsureBranchesGiveNothing() {
        // A lane added at the split.
        assertNull(LaneEstimates.at(JunctionLanes(0, 3, 2, listOf(2)), bearLeft, GDrivingSide.LEFT))
        // Two other ways out: which one is the other branch is not known.
        assertNull(LaneEstimates.at(JunctionLanes(0, 3, 1, listOf(2, 1)), bearLeft, GDrivingSide.LEFT))
        // No lane count before the split.
        assertNull(LaneEstimates.at(JunctionLanes(0, 1, 1, listOf(1)), bearLeft, GDrivingSide.LEFT))
        assertNull(LaneEstimates.at(null, bearLeft, GDrivingSide.LEFT))
    }

    @Test
    fun onlyAtSplits() {
        assertTrue(LaneEstimates.eligible(GManeuver(ManeuverKind.KEEP, TurnDirection.SLIGHT_RIGHT)))
        assertTrue(LaneEstimates.eligible(GManeuver(ManeuverKind.ON_RAMP, TurnDirection.RIGHT)))
        assertTrue(LaneEstimates.eligible(GManeuver(ManeuverKind.TURN, TurnDirection.SLIGHT_LEFT)))
        assertFalse(LaneEstimates.eligible(GManeuver(ManeuverKind.TURN, TurnDirection.LEFT)))
        assertFalse(LaneEstimates.eligible(GManeuver(ManeuverKind.ROUNDABOUT, TurnDirection.LEFT)))
        assertFalse(LaneEstimates.eligible(GManeuver(ManeuverKind.KEEP, TurnDirection.STRAIGHT)))
        assertFalse(LaneEstimates.eligible(GManeuver(ManeuverKind.OFF_RAMP)))
    }

    @Test
    fun leftHandAndRightHandTrafficSplitTheSameWay() {
        val j = JunctionLanes(0, 3, 1, listOf(2))
        val rightExit = GManeuver(ManeuverKind.OFF_RAMP, TurnDirection.SLIGHT_RIGHT)
        assertEquals(listOf(2), LaneEstimates.at(j, rightExit, GDrivingSide.LEFT)!!.recommended)
        assertEquals(listOf(2), LaneEstimates.at(j, rightExit, GDrivingSide.RIGHT)!!.recommended)
        assertEquals(listOf(0), LaneEstimates.at(j, bearLeft, GDrivingSide.RIGHT)!!.recommended)
    }

    // ---- From the trace to the turn card ---------------------------------------------

    private fun c(lat: Double, lon: Double) = GeographicCoordinate(lat, lon)

    /** Eight points south-east down the expressway; the link leaves left at point 4. */
    private val points = listOf(
        c(28.5400, 77.3900), c(28.5390, 77.3910), c(28.5380, 77.3920), c(28.5370, 77.3930),
        c(28.5360, 77.3940), c(28.5352, 77.3944), c(28.5344, 77.3948), c(28.5336, 77.3952),
    )

    private fun step(geometry: List<GeographicCoordinate>, type: ManeuverType, modifier: ManeuverModifier?, text: String, lanes: List<LaneInfo>) = RouteStep(
        geometry = geometry,
        distance = 400.0,
        duration = 20.0,
        roadName = null,
        exits = emptyList(),
        instruction = "",
        visualInstructions = listOf(
            VisualInstruction(
                primaryContent = VisualInstructionContent(text, type, modifier, null, lanes, emptyList()),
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

    private fun route(bannerLanes: List<LaneInfo> = emptyList()) = Route(
        points,
        BoundingBox(points.last(), points.first()),
        800.0,
        emptyList(),
        listOf(
            step(points.take(5), ManeuverType.OFF_RAMP, ManeuverModifier.SLIGHT_LEFT, "Bear left", bannerLanes),
            step(points.drop(4), ManeuverType.ARRIVE, null, "Arrive", emptyList()),
        ),
    )

    private fun trip(r: Route) = TripState.Navigating(
        currentStepGeometryIndex = 0uL,
        userLocation = UserLocation(points[1], 5.0, null, Instant.ofEpochMilli(1_000), null),
        snappedUserLocation = UserLocation(points[1], 5.0, null, Instant.ofEpochMilli(1_000), null),
        remainingSteps = r.steps,
        remainingWaypoints = emptyList(),
        progress = TripProgress(distanceToNextManeuver = 300.0, distanceRemaining = 700.0, durationRemaining = 35.0, durationToNextManeuver = 15.0),
        summary = TripSummary(0.0, 0.0, java.util.Date(), null),
        deviation = RouteDeviation.NoDeviation,
        visualInstruction = null,
        spokenInstruction = null,
        annotationJson = null,
    )

    @Test
    fun theTraceReachesTheTurnCardAsAnEstimate() {
        val r = route()
        val g = RouteGuidance.build(r, UnitSystem.METRIC, junctionLanes = RouteExtras.parseJunctions(trace))
        assertNotNull(g.steps[0].estimatedLanes)
        assertNull(g.steps[1].estimatedLanes)
        val hud = HudState.from(trip(r), RouteInfo(r, 0), null, g)
        assertTrue(hud.lanesEstimated)
        assertEquals(listOf("slight left", "straight", "straight"), hud.lanes.map { it.shown })
        assertEquals(listOf(true, false, false), hud.lanes.map { it.valid })
        assertEquals(LaneSource.INFERRED, hud.laneStrip!!.source)
        assertTrue(hud.maneuver.leftHandTraffic)
        // Drawn, but never said as fact.
        val spoken = hud.instruction!!.spoken
        assertFalse(spoken, spoken.contains("lane", ignoreCase = true))
        // The notice the car screen reads carries the same lanes, as plain shapes.
        assertEquals(hud.lanes, NavigationServiceManager.noticeLanes(emptyList(), g, r.steps.size))
        // ...and says they are an estimate, so the car screen draws them as one.
        assertTrue(NavigationServiceManager.noticeStrip(emptyList(), g, r.steps.size).estimated)
    }

    @Test
    fun theRoutersLanesWin() {
        val banner = listOf(
            LaneInfo(true, listOf("slight left"), "slight left"),
            LaneInfo(true, listOf("slight left", "straight"), "slight left"),
            LaneInfo(false, listOf("straight"), null),
        )
        val r = route(banner)
        val g = RouteGuidance.build(r, UnitSystem.METRIC, junctionLanes = RouteExtras.parseJunctions(trace))
        val hud = HudState.from(trip(r), RouteInfo(r, 0), null, g)
        assertFalse(hud.lanesEstimated)
        assertEquals(listOf(true, true, false), hud.lanes.map { it.valid })
        assertEquals(LaneSource.TAGGED, hud.laneStrip!!.source)
        val lanes = hud.lanes
        assertEquals(lanes, NavigationServiceManager.noticeLanes(lanes, g, r.steps.size))
        assertFalse(NavigationServiceManager.noticeStrip(lanes, g, r.steps.size).estimated)
    }

    @Test
    fun noTraceNoEstimate() {
        val r = route()
        val g = RouteGuidance.build(r, UnitSystem.METRIC, junctionLanes = null)
        val hud = HudState.from(trip(r), RouteInfo(r, 0), null, g)
        assertFalse(hud.lanesEstimated)
        assertTrue(hud.lanes.isEmpty())
        // A trace that does not cover the route's own line is not used.
        val short = JunctionLaneCounts(listOf(JunctionLanes(4, 3, 1, listOf(2))), lastIndex = 5)
        assertNull(RouteGuidance.build(r, UnitSystem.METRIC, junctionLanes = short).steps[0].estimatedLanes)
    }

    @Test
    fun junctionsFollowTheStitchedRoute() {
        val r = route()
        val extras = RouteExtras(r.steps.map { org.orbitmaps.app.lanes.StepExtras(emptyList(), null, null, null) }, null, null, junctions = RouteExtras.parseJunctions(trace))
        val two = RouteStitch.join(listOf(RoutePart(r, extras), RoutePart(r, extras)), listOf(false)).extras!!.junctions!!
        // The second part's node moves past the first part's points (its repeated first point is not dropped here).
        assertEquals(listOf(4, 4 + points.size), two.nodes.map { it.index })
        assertEquals(2 * points.size - 1, two.lastIndex)
    }

    // ---- How it reads ----------------------------------------------------------------

    @Test
    fun talkBackSaysEstimated() {
        val lanes = listOf(Lane(listOf("slight left"), true, "slight left"), Lane(listOf("straight"), false, null), Lane(listOf("straight"), false, null))
        assertEquals("Estimated lanes: 3 lanes, use lane 1 counted from the left", LaneStripText.description(lanes, estimated = true))
        assertEquals("Lane guidance: 3 lanes, use lane 1 counted from the left", LaneStripText.description(lanes))
        assertTrue(JunctionText.description("Bear left", "", lanes, lanesEstimated = true).contains("Estimated lanes"))
        // The turn card's lane row leaves room for the "≈" mark.
        assertTrue(TurnCardLanes.cellDp(3, 150f, estimated = true) < TurnCardLanes.cellDp(3, 150f))
    }
}
