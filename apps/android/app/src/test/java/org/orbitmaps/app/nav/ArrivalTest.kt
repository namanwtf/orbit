package org.orbitmaps.app.nav

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.lanes.LaneFixtures
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.VisualInstruction
import uniffi.ferrostar.VisualInstructionContent

class ArrivalTest {
    /**
     * Connaught Place → Noida Sector 18 (online Valhalla): it ends with a 39 m step, a 14 m step and a
     * 5.8 m one. The fixture keeps no geometry per step, so the steps are built here the way Ferrostar's
     * OSRM parser builds them (distance, the banners' maneuver); the arrival needs nothing else.
     */
    private val steps: List<RouteStep> = run {
        val route = JSONObject(LaneFixtures.text("delhi-cp-noida18-online.json")).getJSONObject("route").getJSONArray("routes").getJSONObject(0)
        val legs = route.getJSONArray("legs")
        (0 until legs.length()).flatMap { l ->
            val ss = legs.getJSONObject(l).getJSONArray("steps")
            (0 until ss.length()).map { i -> step(ss.getJSONObject(i)) }
        }
    }

    private fun step(s: JSONObject): RouteStep {
        val banners = s.optJSONArray("bannerInstructions") ?: JSONArray()
        val visuals = (0 until banners.length()).map { b ->
            val banner = banners.getJSONObject(b)
            val p = banner.getJSONObject("primary")
            VisualInstruction(
                VisualInstructionContent(p.optString("text"), type(p.optString("type")), modifier(p.optString("modifier")), null, null, emptyList()),
                null,
                null,
                banner.optDouble("distanceAlongGeometry", 0.0),
            )
        }
        return RouteStep(
            geometry = emptyList(),
            distance = s.optDouble("distance", 0.0),
            duration = s.optDouble("duration", 0.0),
            roadName = s.optString("name").takeIf { it.isNotEmpty() },
            exits = emptyList(),
            instruction = s.getJSONObject("maneuver").optString("instruction"),
            visualInstructions = visuals,
            spokenInstructions = emptyList(),
            annotations = null,
            incidents = emptyList(),
            drivingSide = null,
            roundaboutExitNumber = null,
        )
    }

    /** OSRM's "turn", "new name", "end of road"… as Ferrostar's enum. */
    private fun type(t: String): ManeuverType? = t.takeIf { it.isNotEmpty() }?.let { ManeuverType.valueOf(it.uppercase().replace(' ', '_')) }

    private fun modifier(m: String): ManeuverModifier? = when (m) {
        "" -> null
        "uturn" -> ManeuverModifier.U_TURN
        else -> ManeuverModifier.valueOf(m.uppercase().replace(' ', '_'))
    }

    /** Ferrostar's remaining steps with the step [fromEnd] places before the last as the current one. */
    private fun remaining(fromEnd: Int): List<RouteStep> = steps.takeLast(fromEnd + 1)

    @Test
    fun theFixtureEndsWithTwoTurnsCloseToTheDestination() {
        val last = steps.takeLast(4)
        assertEquals(listOf(39.0, 14.0, 5.825, 0.0), last.map { it.distance })
        assertEquals(ManeuverType.TURN, last[0].visualInstructions.first().primaryContent.maneuverType)
        assertEquals(ManeuverType.TURN, last[1].visualInstructions.first().primaryContent.maneuverType)
        assertEquals(ManeuverType.ARRIVE, last[2].visualInstructions.first().primaryContent.maneuverType)
        assertTrue(last[3].visualInstructions.isEmpty())
    }

    @Test
    fun aCarWithinFortyMetresButTwoTurnsToGoHasNotArrived() {
        // On the 39 m step, 35 m from the end: inside the car's 40 m, with the left and right turns still ahead.
        assertTrue(TravelMode.DRIVE.arrived(35.0))
        assertFalse(Arrival.arrived(TravelMode.DRIVE, 35.0, remaining(3)))
        // On the 14 m step: the right turn at its end is still to make.
        assertFalse(Arrival.arrived(TravelMode.DRIVE, 19.8, remaining(2)))
        assertFalse(Arrival.arrived(TravelMode.DRIVE, 6.0, remaining(2)))
    }

    @Test
    fun theFinalStepArrives() {
        assertTrue(Arrival.arrived(TravelMode.DRIVE, 5.8, remaining(1)))
        assertTrue(Arrival.arrived(TravelMode.DRIVE, 0.0, remaining(0)))
        assertFalse(Arrival.maneuverAhead(remaining(1)))
    }

    @Test
    fun theModesRadiusStillApplies() {
        // A walk arrives within 12 m only, also on the last step.
        assertFalse(Arrival.arrived(TravelMode.WALK, 20.0, remaining(1)))
        assertTrue(Arrival.arrived(TravelMode.WALK, 5.8, remaining(1)))
        assertFalse(Arrival.arrived(TravelMode.DRIVE, 60.0, remaining(0)))
    }

    @Test
    fun goingStraightOnIsNotATurn() {
        val straight = fakeStep(ManeuverType.CONTINUE, ManeuverModifier.STRAIGHT)
        val newName = fakeStep(ManeuverType.NEW_NAME, null)
        val bearLeft = fakeStep(ManeuverType.CONTINUE, ManeuverModifier.SLIGHT_LEFT)
        val arrive = remaining(1)
        assertFalse(Arrival.maneuverAhead(listOf(straight) + arrive))
        assertFalse(Arrival.maneuverAhead(listOf(newName) + arrive))
        assertTrue(Arrival.maneuverAhead(listOf(bearLeft) + arrive))
        assertTrue(Arrival.maneuverAhead(listOf(fakeStep(ManeuverType.ROUNDABOUT, ManeuverModifier.RIGHT)) + arrive))
    }

    /** The fixture's 39 m step with its banner's maneuver replaced. */
    private fun fakeStep(type: ManeuverType, modifier: ManeuverModifier?): RouteStep {
        val s = steps[steps.size - 4]
        val v = s.visualInstructions.first()
        return s.copy(visualInstructions = listOf(v.copy(primaryContent = v.primaryContent.copy(maneuverType = type, maneuverModifier = modifier))))
    }
}
