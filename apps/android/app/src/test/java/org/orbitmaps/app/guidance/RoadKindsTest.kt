package org.orbitmaps.app.guidance

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.car.CarGuidanceMapper
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.lanes.BrunnelRun
import org.orbitmaps.app.lanes.Brunnels
import org.orbitmaps.app.lanes.LaneFixtures
import org.orbitmaps.app.lanes.RoadRun
import org.orbitmaps.app.lanes.RoadRuns
import org.orbitmaps.app.lanes.RouteExtras
import org.orbitmaps.app.nav.HudState
import org.orbitmaps.app.nav.Maneuver
import org.orbitmaps.app.nav.NavigationServiceManager
import org.orbitmaps.app.nav.RouteInfo
import org.orbitmaps.app.nav.VoiceText
import org.orbitmaps.app.ui.JunctionText
import org.orbitmaps.guidance.TurnDirection
import org.orbitmaps.guidance.UnitSystem
import org.orbitmaps.guidance.phrasing.ManeuverKind
import org.orbitmaps.guidance.phrasing.RoadKind
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteDeviation
import uniffi.ferrostar.SpokenInstruction
import uniffi.ferrostar.TripProgress
import uniffi.ferrostar.TripState
import uniffi.ferrostar.TripSummary
import uniffi.ferrostar.UserLocation
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin
import org.orbitmaps.app.format.UnitSystem as AppUnits
import org.orbitmaps.guidance.phrasing.Maneuver as GManeuver

/**
 * A road with no name named by its kind, on real Noida routes (src/test/resources/nav: Valhalla
 * 3.9.3 over the Noida-Greater Noida OSM extract, with the on-device trace the app asks for) and
 * on small made-up junctions for the rules' edges.
 */
class RoadKindsTest {
    // ---- Real routes -----------------------------------------------------------------

    private class Fixture(val route: Route, val roads: RoadRuns?, val brunnels: Brunnels?)

    private fun fixture(name: String): Fixture {
        val json = JSONObject(
            listOf(File("src/test/resources/nav/$name"), File("app/src/test/resources/nav/$name")).first { it.isFile }.readText(),
        )
        val trace = json.getJSONObject("trace").toString()
        return Fixture(LaneFixtures.ferrostarRoute(json.getJSONObject("route").toString()), RouteExtras.parseRoads(trace), RouteExtras.parseBrunnels(trace))
    }

    private fun guidance(f: Fixture, withTrace: Boolean = true) =
        RouteGuidance.build(f.route, UnitSystem.METRIC, roads = f.roads.takeIf { withTrace }, brunnels = f.brunnels.takeIf { withTrace })

    private fun trip(r: Route, step: Int, toNext: Double = 300.0): TripState.Navigating {
        val at = r.steps[step].geometry.first()
        val here = UserLocation(at, 5.0, null, Instant.ofEpochMilli(1_000), null)
        return TripState.Navigating(
            currentStepGeometryIndex = 0uL,
            userLocation = here,
            snappedUserLocation = here,
            remainingSteps = r.steps.drop(step),
            remainingWaypoints = emptyList(),
            progress = TripProgress(distanceToNextManeuver = toNext, distanceRemaining = 1_500.0, durationRemaining = 120.0, durationToNextManeuver = 20.0),
            summary = TripSummary(0.0, 0.0, java.util.Date(), null),
            deviation = RouteDeviation.NoDeviation,
            visualInstruction = r.steps[step].visualInstructions.firstOrNull(),
            spokenInstruction = null,
            annotationJson = null,
        )
    }

    /** What the turn card, the voice, the notification, the car screen and the junction card say for [step]. */
    private data class Said(val card: String, val voice: String?, val notification: String, val car: String, val junction: String)

    private fun said(f: Fixture, step: Int, withTrace: Boolean = true): Said {
        val g = guidance(f, withTrace)
        val hud = HudState.from(trip(f.route, step), RouteInfo(f.route, 0), null, g)
        val notice = NavigationServiceManager.notice(trip(f.route, step), 1_500.0, g, null)
        return Said(
            card = listOf(hud.verb, hud.target).filter { it.isNotBlank() }.joinToString(" "),
            voice = hud.instruction?.spoken,
            notification = listOf(notice.maneuver.verb(), notice.maneuver.target(notice.road, null)).filter { it.isNotBlank() }.joinToString(" "),
            car = CarGuidanceMapper.from(notice, Units(AppUnits.METRIC), 0L, null).step.cue,
            junction = JunctionText.description(hud.verb, hud.target, emptyList()),
        )
    }

    private fun assertEverywhere(expected: String, s: Said, voice: String = "In 300 metres, ${expected.replaceFirstChar { it.lowercase() }}") {
        assertEquals(expected, s.card)
        assertEquals(voice, s.voice)
        assertEquals(expected, s.notification)
        assertEquals(expected, s.car)
        assertEquals("Junction view: $expected. Take the highlighted road.", s.junction)
    }

    @Test
    fun offTheExpresswayOntoTheSlipRoadThenTheServiceRoad() {
        // The reported stretch: a bare "Bear left", then "Keep left", and the driver stayed on the expressway.
        val f = fixture("noida-expressway-slip-then-service-road.json")
        assertEquals(listOf(RoadKind.SLIP_ROAD, RoadKind.SERVICE_ROAD), guidance(f).steps.take(2).map { it.maneuver.roadKind })
        assertTrue(guidance(f).steps.drop(2).all { it.maneuver.roadKind == null })
        // The fork follows closely: "Then …" is its verb alone, as for any maneuver.
        assertEverywhere("Bear left onto the slip road", said(f, 0), voice = "In 300 metres, bear left onto the slip road. Then keep left")
        assertEverywhere("Keep left onto the service road", said(f, 1))
        // Before: no name, no kind.
        assertEquals("Bear left", said(f, 0, withTrace = false).card)
        assertEquals("Keep left", said(f, 1, withTrace = false).card)
        assertEquals("In 300 metres, keep left", said(f, 1, withTrace = false).voice)
    }

    @Test
    fun straightOffTheExpresswayOntoTheServiceRoad() {
        val f = fixture("noida-expressway-bear-left-service-road.json")
        assertEquals(RoadKind.SERVICE_ROAD, guidance(f).roadKind(0))
        assertEverywhere("Bear left onto the service road", said(f, 0))
    }

    @Test
    fun upTheFlyover() {
        val f = fixture("noida-dadri-road-flyover.json")
        assertEquals(RoadKind.FLYOVER, guidance(f).roadKind(0))
        assertEverywhere("Bear right up the flyover", said(f, 0))
        assertEquals("Bear right", said(f, 0, withTrace = false).card)
    }

    @Test
    fun intoTheUnderpass() {
        val f = fixture("okhla-dnd-underpass.json")
        assertEquals(RoadKind.UNDERPASS, guidance(f).roadKind(0))
        assertEverywhere("Bear right into the underpass", said(f, 0))
    }

    @Test
    fun turnLeftOntoTheRamp() {
        // Valhalla's banner says "Turn left to take the ramp.", a sentence, not a name: the card said "Turn left".
        val f = fixture("noida-turn-left-ramp.json")
        assertEquals("Turn left to take the ramp.", f.route.steps[0].visualInstructions[0].primaryContent.text)
        assertEquals("Turn left", said(f, 0, withTrace = false).card)
        assertEverywhere("Turn left onto the slip road", said(f, 0))
    }

    @Test
    fun aNamedRoadKeepsItsName() {
        val f = fixture("noida-expressway-slip-then-service-road.json")
        val named = f.route.copy(
            steps = f.route.steps.mapIndexed { i, s ->
                if (i != 1) s else s.copy(visualInstructions = s.visualInstructions.map { v -> v.copy(primaryContent = v.primaryContent.copy(text = "Sector 132 Road")) })
            },
        )
        val g = RouteGuidance.build(named, UnitSystem.METRIC, roads = f.roads, brunnels = f.brunnels)
        assertEquals(RoadKind.SERVICE_ROAD, g.roadKind(1))
        val hud = HudState.from(trip(named, 1), RouteInfo(named, 0), null, g)
        assertEquals("towards Sector 132 Road", hud.target)
        assertEquals("In 300 metres, keep left onto Sector 132 Road", hud.instruction!!.spoken)
        assertEquals("towards Sector 132 Road", NavigationServiceManager.notice(trip(named, 1), 1_500.0, g, null).let { it.maneuver.target(it.road, null) })
    }

    @Test
    fun theVoiceSaysItAtItsOwnPrompts() {
        val f = fixture("noida-expressway-slip-then-service-road.json")
        val early = SpokenInstruction("Keep left at the fork.", null, 400.0, UUID.randomUUID())
        val late = SpokenInstruction("Keep left at the fork.", null, 30.0, UUID.randomUUID())
        val route = f.route.copy(steps = f.route.steps.mapIndexed { i, s -> if (i == 1) s.copy(spokenInstructions = listOf(early, late)) else s })
        val g = RouteGuidance.build(route, UnitSystem.METRIC, roads = f.roads, brunnels = f.brunnels)
        val voice = VoiceText(units = { UnitSystem.METRIC }, provided = { g }, buildOnDemand = false)
        assertEquals("In 400 metres, keep left onto the service road", voice.phrase(route, early).second)
        assertEquals("Keep left onto the service road", voice.phrase(route, late).second)
    }

    @Test
    fun noTraceNothingChanges() {
        val f = fixture("noida-dadri-road-flyover.json")
        assertTrue(guidance(f, withTrace = false).steps.all { it.maneuver.roadKind == null })
        // A trace that does not cover the route's own line is not used.
        val short = RoadRuns(f.roads!!.runs, f.roads.lastIndex - 1)
        assertTrue(RoadKinds.forRoute(f.route, guidance(f).steps.map { it.maneuver }, short, f.brunnels).all { it == null })
        // A route with an unnamed road but no trace: the bare verb, as before.
        assertEquals("", Maneuver("fork", "slight left").target(null, null))
        assertEquals("onto the service road", Maneuver("fork", "slight left", roadKind = RoadKind.SERVICE_ROAD).target(null, null))
        assertEquals("towards Sector 18", Maneuver("fork", "slight left", roadKind = RoadKind.SERVICE_ROAD).target("Sector 18", null))
        assertEquals("Sector 18", Maneuver("arrive", roadKind = RoadKind.SERVICE_ROAD).target(null, "Sector 18"))
    }

    // ---- The rules on made-up junctions ---------------------------------------------
    //
    // The route comes 500 m north (points 0..10, 50 m apart), the maneuver is at point 10, then the
    // road taken goes on [outPoints] points in [outHeading] degrees, 50 m apart; the step after ends there.

    private val origin = LngLat(77.39, 28.53)

    private fun offset(from: LngLat, headingDeg: Double, m: Double): LngLat {
        val h = Math.toRadians(headingDeg)
        return LngLat(from.lon + m * sin(h) / (111_320.0 * cos(Math.toRadians(from.lat))), from.lat + m * cos(h) / 111_320.0)
    }

    private fun line(outHeading: Double, outPoints: Int = 8): List<LngLat> {
        val approach = (0..10).map { offset(origin, 0.0, it * 50.0) }
        val out = (1..outPoints).map { offset(approach.last(), outHeading, it * 50.0) }
        return approach + out
    }

    private fun kind(
        m: GManeuver,
        into: RoadRun,
        out: RoadRun,
        outHeading: Double = 10.0,
        bridges: List<BrunnelRun> = emptyList(),
        before: List<RoadRun> = emptyList(),
        maneuverBefore: GManeuver? = null,
    ): RoadKind? {
        val l = line(outHeading)
        val last = l.size - 1
        val runs = if (before.isEmpty()) {
            listOf(into.copy(beginIndex = 0, endIndex = 10), out.copy(beginIndex = 10, endIndex = last))
        } else {
            before + listOf(into.copy(endIndex = 10), out.copy(beginIndex = 10, endIndex = last))
        }
        val ends = if (maneuverBefore != null) intArrayOf(4, 10, last) else intArrayOf(10, last)
        val ms = listOfNotNull(maneuverBefore, m, GManeuver(ManeuverKind.ARRIVE))
        return RoadKinds.of(l, ends, ms, RoadRuns(runs, last), Brunnels(bridges, last)).let { it[it.size - 2] }
    }

    private fun road(cls: String, use: String = "road") = RoadRun(0, 0, cls, use, null)

    private val keepLeft = GManeuver(ManeuverKind.KEEP, TurnDirection.SLIGHT_LEFT)
    private val keepRight = GManeuver(ManeuverKind.KEEP, TurnDirection.SLIGHT_RIGHT)
    private val turnLeft = GManeuver(ManeuverKind.TURN, TurnDirection.LEFT)
    private val motorway = road("motorway")

    @Test
    fun serviceRoadOnlyAlongsideTheMainRoad() {
        // A service way or an unnamed local road beside an expressway.
        assertEquals(RoadKind.SERVICE_ROAD, kind(keepLeft, motorway, road("service_other", "service_road"), outHeading = -15.0))
        assertEquals(RoadKind.SERVICE_ROAD, kind(keepLeft, motorway, road("tertiary"), outHeading = -15.0))
        // A side street leaving at an angle is never one.
        assertNull(kind(turnLeft, motorway, road("tertiary"), outHeading = -80.0))
        assertNull(kind(keepLeft, motorway, road("tertiary"), outHeading = -45.0))
        // An unnamed tertiary road beside a secondary road is just a road; a service way there is a service road.
        assertNull(kind(keepLeft, road("secondary"), road("tertiary"), outHeading = -15.0))
        assertEquals(RoadKind.SERVICE_ROAD, kind(keepLeft, road("secondary"), road("service_other", "service_road"), outHeading = -15.0))
        // Not off a residential street.
        assertNull(kind(keepLeft, road("residential"), road("service_other", "service_road"), outHeading = -15.0))
        // Driveways and parking aisles are not service roads.
        assertNull(kind(keepLeft, motorway, road("service_other", "driveway"), outHeading = -15.0))
    }

    @Test
    fun serviceRoadJustAfterTheSlipRoadOffTheExpressway() {
        val slip = road("tertiary", "turn_channel")
        val bearLeft = GManeuver(ManeuverKind.TURN, TurnDirection.SLIGHT_LEFT)
        // Off the expressway at point 4 onto a slip road, then keep left at point 10 onto the road beside it.
        val before = listOf(motorway.copy(beginIndex = 0, endIndex = 4))
        assertEquals(RoadKind.SERVICE_ROAD, kind(keepLeft, slip.copy(beginIndex = 4), road("tertiary"), before = before, maneuverBefore = bearLeft))
        // A full turn off the expressway before is no split beside it.
        assertNull(kind(keepLeft, slip.copy(beginIndex = 4), road("tertiary"), before = before, maneuverBefore = turnLeft))
    }

    @Test
    fun flyoverAndUnderpassFromTheGround() {
        val flyover = listOf(BrunnelRun(11, 16, bridge = true))
        assertEquals(RoadKind.FLYOVER, kind(keepRight, road("secondary"), road("secondary"), outHeading = 15.0, bridges = flyover))
        assertEquals(RoadKind.UNDERPASS, kind(keepRight, road("secondary"), road("secondary"), outHeading = 15.0, bridges = listOf(BrunnelRun(11, 13, bridge = false))))
        // A culvert (under 100 m) is no flyover.
        assertNull(kind(keepRight, road("secondary"), road("secondary"), outHeading = 15.0, bridges = listOf(BrunnelRun(11, 12, bridge = true))))
        // Starting farther than 150 m on.
        assertNull(kind(keepRight, road("secondary"), road("secondary"), outHeading = 15.0, bridges = listOf(BrunnelRun(14, 18, bridge = true))))
        // Already up on it: nothing to go up.
        assertNull(kind(keepRight, road("secondary"), road("secondary"), outHeading = 15.0, bridges = listOf(BrunnelRun(8, 16, bridge = true))))
        // A full turn and then a bridge (over a canal, say) is not "up the flyover".
        assertNull(kind(turnLeft, road("secondary"), road("secondary"), outHeading = -90.0, bridges = flyover))
    }

    @Test
    fun slipRoads() {
        assertEquals(RoadKind.SLIP_ROAD, kind(keepLeft, motorway, road("motorway", "ramp"), outHeading = -20.0))
        assertEquals(RoadKind.SLIP_ROAD, kind(turnLeft, road("tertiary"), road("tertiary", "ramp"), outHeading = -80.0))
        assertEquals(RoadKind.SLIP_ROAD, kind(keepLeft, road("primary"), road("primary", "turn_channel"), outHeading = -20.0))
        // A turn lane at a plain left turn: the verb says enough.
        assertNull(kind(turnLeft, road("primary"), road("primary", "turn_channel"), outHeading = -80.0))
        // A fork between two slip roads: both are.
        assertNull(kind(keepLeft, road("motorway", "ramp"), road("motorway", "ramp"), outHeading = -20.0))
        // An exit or a ramp maneuver says so itself ("Take the exit on the left").
        assertNull(kind(GManeuver(ManeuverKind.OFF_RAMP, TurnDirection.SLIGHT_LEFT), motorway, road("motorway", "ramp"), outHeading = -20.0))
        assertNull(kind(GManeuver(ManeuverKind.ON_RAMP, TurnDirection.SLIGHT_LEFT), road("primary"), road("motorway", "ramp"), outHeading = -20.0))
    }

    @Test
    fun stayingOnTheExpresswayOrTheMainRoad() {
        assertEquals(RoadKind.EXPRESSWAY, kind(keepRight, motorway, motorway, outHeading = 10.0))
        assertEquals(RoadKind.MAIN_ROAD, kind(keepRight, road("trunk"), road("trunk"), outHeading = 10.0))
        assertEquals(RoadKind.MAIN_ROAD, kind(keepRight, road("primary"), road("primary"), outHeading = 10.0))
        assertNull(kind(keepRight, road("secondary"), road("secondary"), outHeading = 10.0))
        // Onto another road class, or bending away: not "staying".
        assertNull(kind(keepRight, motorway, road("trunk"), outHeading = 10.0))
        assertNull(kind(keepRight, motorway, motorway, outHeading = 50.0))
        assertNull(kind(GManeuver(ManeuverKind.TURN, TurnDirection.RIGHT), motorway, motorway, outHeading = 25.0))
    }

    @Test
    fun neverAtRoundaboutsUTurnsMergesOrTheArrival() {
        for (m in listOf(
            GManeuver(ManeuverKind.ROUNDABOUT, TurnDirection.LEFT),
            GManeuver(ManeuverKind.UTURN, TurnDirection.UTURN),
            GManeuver(ManeuverKind.MERGE, TurnDirection.SLIGHT_LEFT),
            GManeuver(ManeuverKind.CONTINUE, TurnDirection.STRAIGHT),
            GManeuver(ManeuverKind.ARRIVE),
        )) {
            assertNull(m.kind.name, kind(m, motorway, road("motorway", "ramp"), outHeading = -20.0))
        }
    }
}
