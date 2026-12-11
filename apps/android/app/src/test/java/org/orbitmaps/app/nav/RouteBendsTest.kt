package org.orbitmaps.app.nav

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.car.CarGuidanceMapper
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.projectOnLine
import org.orbitmaps.app.lanes.LaneFixtures
import org.orbitmaps.app.ui.JunctionSchematic
import org.orbitmaps.guidance.UnitSystem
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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.orbitmaps.app.format.UnitSystem as AppUnits

/**
 * Sharp bends before a maneuver, on the route an owner drove in Noida Sector 142
 * (src/test/resources/nav/noida-sector142-underpass-route.json: Valhalla 3.9.3 over the
 * Noida–Greater Noida OSM extract, the request the app sends, trimmed). Step 1 leaves the
 * tertiary road onto a service road, runs about 100 m north-west, swings about 90° right into
 * the underpass below the expressway (one OSM way, no junction: Valhalla says nothing there)
 * and ends with a left turn 231 m from its start; a U-turn follows 276 m later. The card said
 * "175 m Turn left, Then: Make a U-turn" while the road ahead turned right.
 */
class RouteBendsTest {
    private val json: JSONObject = JSONObject(
        listOf(File("src/test/resources/nav/noida-sector142-underpass-route.json"), File("app/src/test/resources/nav/noida-sector142-underpass-route.json"))
            .first { it.isFile }.readText(),
    )

    /** The fixture as Ferrostar sees it, voice instructions included. */
    private val route: Route = run {
        val base = LaneFixtures.ferrostarRoute(json.toString())
        val steps = json.getJSONArray("routes").getJSONObject(0).getJSONArray("legs").getJSONObject(0).getJSONArray("steps")
        base.copy(
            steps = base.steps.mapIndexed { i, s ->
                val v = steps.getJSONObject(i).optJSONArray("voiceInstructions")
                val spoken = (0 until (v?.length() ?: 0)).map { k ->
                    val o = v!!.getJSONObject(k)
                    SpokenInstruction(o.getString("announcement"), null, o.getDouble("distanceAlongGeometry"), UUID.randomUUID())
                }
                s.copy(spokenInstructions = spoken)
            },
        )
    }
    private val info = RouteInfo(route, 0)
    private val bends = RouteBends.of(route)

    private fun location(lat: Double, lng: Double) =
        UserLocation(uniffi.ferrostar.GeographicCoordinate(lat, lng), 5.0, null, Instant.ofEpochMilli(1_000), null)

    /** Ferrostar's trip state on step [from], [toNext] metres before its maneuver. */
    private fun trip(from: Int, toNext: Double): TripState.Navigating {
        val at = route.steps[from].geometry.first()
        return TripState.Navigating(
            currentStepGeometryIndex = 0uL,
            userLocation = location(at.lat, at.lng),
            snappedUserLocation = location(at.lat, at.lng),
            remainingSteps = route.steps.drop(from),
            remainingWaypoints = emptyList(),
            progress = TripProgress(distanceToNextManeuver = toNext, distanceRemaining = 900.0, durationRemaining = 150.0, durationToNextManeuver = 20.0),
            summary = TripSummary(0.0, 0.0, java.util.Date(), null),
            deviation = RouteDeviation.NoDeviation,
            visualInstruction = route.steps[from].visualInstructions.firstOrNull(),
            spokenInstruction = null,
            annotationJson = null,
        )
    }

    private fun line(i: Int): List<LngLat> = route.steps[i].geometry.map { LngLat(it.lng, it.lat) }

    // ---- Finding the bend, once per route ---------------------------------------------

    @Test
    fun theUnderpassBendIsFoundOnItsStepOnly() {
        val b = bends.onStep(1).single()
        assertTrue(b.right)
        assertTrue("about 90°: ${b.degrees}", b.degrees in 80.0..100.0)
        assertTrue("about 123 m before the left turn: ${b.beforeManeuverM}", b.beforeManeuverM in 110.0..135.0)
        assertEquals(1, bends.count)
        assertEquals(route.steps.size, bends.stepCount)
        // The route info finds them with the route, and the lookup is the same object afterwards.
        assertTrue(info.bends === RouteBends.of(route))
    }

    // ---- Turn card -------------------------------------------------------------------

    @Test
    fun beforeTheBendTheCardSaysFollowTheRoadRightThenTurnLeft() {
        // Where the owner was: 175 m from the left turn, about 52 m before the bend.
        val hud = HudState.from(trip(1, 175.0), info, null)
        assertEquals(Maneuver.BEND, hud.maneuver.type)
        assertEquals("right", hud.maneuver.modifier)
        assertEquals("Follow the road right", hud.verb)
        assertEquals("", hud.target)
        val toBend = 175.0 - bends.onStep(1).single().beforeManeuverM
        assertEquals(toBend, hud.distanceToNext, 1e-9)
        assertEquals("Turn left", hud.then?.verb())
        assertTrue(hud.lanes.isEmpty())
        assertEquals(175.0, hud.bend?.toManeuverM ?: 0.0, 1e-9)
        assertEquals("left", hud.bend?.maneuver?.modifier)
        // The arrow is the bend's: drawn right, like any right turn.
        assertEquals(90.0, org.orbitmaps.app.ui.ManeuverGlyph.angleFor(hud.maneuver.modifier), 0.0)
    }

    @Test
    fun pastTheBendTheCardIsTheTurnAgain() {
        val hud = HudState.from(trip(1, 100.0), info, null)
        assertEquals("Turn left", hud.verb)
        assertEquals("turn", hud.maneuver.type)
        assertEquals(100.0, hud.distanceToNext, 1e-9)
        // The U-turn 276 m on is "Then" again.
        assertEquals("uturn", hud.then?.modifier)
        assertNull(hud.bend)
        assertNotNull(hud.stepBendM)
    }

    @Test
    fun onFootTheBendIsNotSaid() {
        val walk = RouteInfo(route, 0, TravelMode.WALK)
        assertEquals("Turn left", HudState.from(trip(1, 175.0), walk, null).verb)
    }

    @Test
    fun otherStepsKeepTheirCard() {
        val hud = HudState.from(trip(0, 150.0), info, null)
        assertEquals("Turn left", hud.verb)
        assertNull(hud.bend)
        assertNull(hud.stepBendM)
    }

    @Test
    fun theNotificationAndTheCarScreenSayTheBendToo() {
        val before = NavigationServiceManager.notice(trip(1, 175.0), 1140.0, null, bends)
        assertEquals("Follow the road right", before.maneuver.verb())
        assertEquals(175.0 - bends.onStep(1).single().beforeManeuverM, before.distanceToNext, 1e-9)
        val car = CarGuidanceMapper.from(before, Units(AppUnits.METRIC), 0L, "Advant Navis")
        assertEquals("Follow the road right", car.step.cue)
        val after = NavigationServiceManager.notice(trip(1, 100.0), 1140.0, null, bends)
        assertEquals("Turn left", after.maneuver.verb())
        assertEquals(100.0, after.distanceToNext, 1e-9)
        // No bends (on foot, by bike): the maneuver as before.
        assertEquals("Turn left", NavigationServiceManager.notice(trip(1, 175.0), 1140.0, null, null).maneuver.verb())
    }

    // ---- Voice -----------------------------------------------------------------------

    @Test
    fun aPromptBeforeTheBendSaysItFirst() {
        val voice = VoiceText(units = { UnitSystem.METRIC })
        val early = route.steps[1].spokenInstructions.single { it.triggerDistanceBeforeManeuver > 150 }
        val text = voice.phrase(route, early).second
        assertTrue(text, text.startsWith("Follow the road right, then in 200 m"))
        assertTrue(text, text.contains("turn left", ignoreCase = true))
        // The prompt at the turn, after the bend: unchanged.
        val late = route.steps[1].spokenInstructions.single { it.triggerDistanceBeforeManeuver < 100 }
        val now = voice.phrase(route, late).second
        assertFalse(now, now.contains("Follow the road"))
        assertTrue(now, now.startsWith("Turn left"))
        // Not said when the trip's mode does not say bends.
        val quiet = VoiceText(units = { UnitSystem.METRIC }, bends = { null })
        assertFalse(quiet.phrase(route, early).second.contains("Follow the road"))
    }

    @Test
    fun spokenWording() {
        val bend = Bend(right = true, beforeManeuverM = 120.0, degrees = 90.0)
        assertEquals("Follow the road right, then turn left.", BendCue.spoken(bend, "Turn left."))
        assertEquals("Follow the road right, then in 150 metres, turn left.", BendCue.spoken(bend, "In 150 metres, turn left."))
        assertEquals("Follow the road left, then NH 24 ahead.", BendCue.spoken(bend.copy(right = false), "NH 24 ahead."))
        assertTrue(BendCue.saidBefore(bend, 193.7))
        assertFalse(BendCue.saidBefore(bend, 55.5))
        // Never read as a road name ("onto Follow the road right").
        assertTrue(Maneuver.isManeuverPhrase("Follow the road right"))
    }

    // ---- Junction picture --------------------------------------------------------------

    @Test
    fun theJunctionPictureStartsBeforeTheBend() {
        val b = bends.onStep(1).single()
        val before = JunctionSchematic.beforeFor(b.beforeManeuverM)
        assertEquals(b.beforeManeuverM + JunctionSchematic.BEND_LEAD_M, before, 1e-9)
        assertEquals(JunctionSchematic.BEFORE_M, JunctionSchematic.beforeFor(null), 0.0)
        assertEquals(JunctionSchematic.BEFORE_M, JunctionSchematic.beforeFor(JunctionSchematic.BEND_WINDOW_M + 1), 0.0)
        // The left turn's place on the route line.
        val turn = route.steps[2].geometry.first().let { LngLat(it.lng, it.lat) }
        val at = projectOnLine(info.line, info.cum, turn).second
        val plain = JunctionSchematic.from(info.line, info.cum, at)!!
        val withBend = JunctionSchematic.from(info.line, info.cum, at, before)!!
        // 90 m before the turn the approach is straight up the underpass ...
        assertTrue(plain.approach.all { abs(it.x) < 10f })
        // ... from before the bend it comes in from the right, swings up, then the exit goes left.
        assertTrue("starts to the right: ${withBend.approach.first()}", withBend.approach.first().x > 15f)
        assertTrue(withBend.approach.last().let { abs(it.x) < 1f && abs(it.y) < 1f })
        assertTrue("exit goes left: ${withBend.exit.last()}", withBend.exit.last().x < -25f)
    }

    // ---- No cue ----------------------------------------------------------------------

    /** A line from [start] through legs of (bearing, metres), a point every [stepM] metres. */
    private fun path(start: LngLat, vararg legs: Pair<Double, Double>, stepM: Double = 5.0): List<LngLat> {
        val out = arrayListOf(start)
        var p = start
        for ((b, m) in legs) {
            var done = 0.0
            while (done < m - 1e-9) {
                val d = minOf(stepM, m - done)
                val r = Math.toRadians(b)
                p = LngLat(p.lon + d * sin(r) / (111_320.0 * cos(Math.toRadians(p.lat))), p.lat + d * cos(r) / 110_540.0)
                out.add(p)
                done += d
            }
        }
        return out
    }

    private val origin = LngLat(77.41, 28.49)

    @Test
    fun aBendToTheSameSideAsTheTurnIsNotSaid() {
        // The underpass step itself, if it ended with a right turn.
        assertTrue(RouteBends.stepBends(line(1), "turn", "right", "turn").isEmpty())
        assertEquals(1, RouteBends.stepBends(line(1), "turn", "left", "turn").size)
        // Nor before a U-turn, an arrival or in a roundabout.
        assertTrue(RouteBends.stepBends(line(1), "continue", "uturn", "turn").isEmpty())
        assertTrue(RouteBends.stepBends(line(1), "arrive", "left", "turn").isEmpty())
        assertTrue(RouteBends.stepBends(line(1), "exit roundabout", "left", "roundabout").isEmpty())
    }

    @Test
    fun aGentleCurveIsNotABend() {
        // 90° to the right over 200 m of road (about 45° in any 40 m), then a left turn 100 m on.
        val legs = (0 until 40).map { (it * 90.0 / 40) to 5.0 }.toTypedArray()
        val curve = path(origin, 0.0 to 100.0, *legs, 90.0 to 100.0)
        assertTrue(RouteBends.sharpBends(curve).isEmpty())
        assertTrue(RouteBends.stepBends(curve, "turn", "left", "turn").isEmpty())
        // The same 90° within 20 m is one.
        val sharp = path(origin, 0.0 to 100.0, 45.0 to 10.0, 90.0 to 100.0)
        assertEquals(1, RouteBends.stepBends(sharp, "turn", "left", "turn").size)
    }

    @Test
    fun aBendAtTheManeuverIsPartOfIt() {
        // A right bend 15 m before a left turn: the junction's own shape, not a bend of its own.
        val atTurn = path(origin, 0.0 to 200.0, 90.0 to 15.0)
        assertEquals(1, RouteBends.sharpBends(atTurn).size)
        assertTrue(RouteBends.stepBends(atTurn, "turn", "left", "turn").isEmpty())
        // Nor right after the step's start (the end of the turn before it) ...
        val atStart = path(origin, 0.0 to 15.0, 90.0 to 200.0)
        assertTrue(RouteBends.stepBends(atStart, "turn", "left", "turn").isEmpty())
        // ... nor a kilometre before the turn: there the road just winds.
        val far = path(origin, 0.0 to 100.0, 90.0 to 1000.0)
        assertTrue(RouteBends.stepBends(far, "turn", "left", "turn").isEmpty())
        // 100 m before the turn it is said.
        val near = path(origin, 0.0 to 100.0, 90.0 to 100.0)
        assertEquals(100.0, RouteBends.stepBends(near, "turn", "left", "turn").single().beforeManeuverM, 3.0)
    }
}
