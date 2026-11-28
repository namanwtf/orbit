package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.guidance.UnitSystem
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.SpokenInstruction
import uniffi.ferrostar.VisualInstruction
import uniffi.ferrostar.VisualInstructionContent
import java.util.UUID

/** Spoken prompts: guidance-core's phrasing, Valhalla's text as the fallback, nothing said twice. */
class VoiceTextTest {
    private fun c(lat: Double, lon: Double) = GeographicCoordinate(lat, lon)

    private fun say(text: String, trigger: Double) = SpokenInstruction(text, null, trigger, UUID.randomUUID())

    private fun step(
        geometry: List<GeographicCoordinate>,
        distance: Double,
        type: ManeuverType,
        modifier: ManeuverModifier?,
        text: String,
        spoken: List<SpokenInstruction>,
        towards: String? = null,
    ) = RouteStep(
        geometry = geometry,
        distance = distance,
        duration = distance / 20,
        roadName = null,
        exits = emptyList(),
        instruction = "",
        visualInstructions = listOf(
            VisualInstruction(
                primaryContent = VisualInstructionContent(text, type, modifier, null, emptyList(), emptyList()),
                secondaryContent = towards?.let { VisualInstructionContent(it, type, modifier, null, emptyList(), emptyList()) },
                subContent = null,
                triggerDistanceBeforeManeuver = distance,
            ),
        ),
        spokenInstructions = spoken,
        annotations = null,
        incidents = emptyList(),
        drivingSide = DrivingSide.RIGHT,
        roundaboutExitNumber = null,
    )

    private val a = c(52.38, 4.90)
    private val b = c(52.39, 4.90)
    private val e = c(52.392, 4.903)
    private val f = c(52.40, 4.91)

    /** North out of Amsterdam: a right exit towards Zaandam, a right turn onto Kanaaldijk, arrival. */
    private fun route(): Route {
        val steps = listOf(
            step(listOf(a, b), 1110.0, ManeuverType.OFF_RAMP, ManeuverModifier.SLIGHT_RIGHT, "S118",
                listOf(say("In 1 kilometer, Take the exit on the right.", 1000.0)), towards = "Zaandam"),
            step(listOf(b, e), 300.0, ManeuverType.TURN, ManeuverModifier.RIGHT, "Kanaaldijk",
                listOf(say("In 200 meters, Turn right onto Kanaaldijk.", 200.0), say("Turn right onto Kanaaldijk.", 20.0), say("Turn right.", 10.0))),
            step(listOf(e, f), 1000.0, ManeuverType.ARRIVE, ManeuverModifier.RIGHT, "Kanaaldijk 12",
                listOf(say("You have arrived at your destination.", 0.0))),
        )
        return Route(listOf(a, b, e, f), BoundingBox(a, f), 2410.0, emptyList(), steps)
    }

    private var now = 0L
    private fun voice(units: UnitSystem = UnitSystem.METRIC, features: List<RouteFeature> = emptyList()) =
        VoiceText(units = { units }, features = { features }, clock = { now })

    @Test
    fun speaksGuidanceCorePhrasing() {
        val r = route()
        val v = voice()
        val prompt = r.steps[1].spokenInstructions[0]
        val text = v.textFor(r, prompt)!!
        assertNotEquals(prompt.text, text)
        assertTrue(text, text.startsWith("In 200 metres"))
        assertTrue(text, "Kanaaldijk" in text)
        val exit = v.textFor(r, r.steps[0].spokenInstructions[0])!!
        assertTrue(exit, "exit" in exit.lowercase() && "Zaandam" in exit)
    }

    @Test
    fun landmarksAndUnitsFromSettings() {
        val fuel = RouteFeature(RoadFeature("fuel", LngLat(4.9027, 52.3916), "Shell", ""), 1300.0)
        val r = route()
        val text = voice(features = listOf(fuel)).textFor(r, r.steps[1].spokenInstructions[0])!!
        assertTrue(text, text.contains("fuel", ignoreCase = true))
        val us = voice(units = UnitSystem.IMPERIAL_US).textFor(r, r.steps[1].spokenInstructions[0])!!
        assertTrue(us, "feet" in us)
        val uk = voice(units = UnitSystem.IMPERIAL_UK).textFor(r, r.steps[1].spokenInstructions[0])!!
        assertTrue(uk, "yards" in uk)
    }

    @Test
    fun fallsBackToValhallasText() {
        val v = voice()
        val stray = say("Continue for 2 kilometers.", 2000.0)
        assertEquals("Continue for 2 kilometers.", v.textFor(route(), stray))
        assertEquals("Turn left.", v.textFor(null, say("Turn left.", 30.0)))
        // A prompt from another route object (its utterance ids are its own).
        val other = route().steps[1].spokenInstructions[0]
        assertEquals("In 200 meters, Turn right onto Kanaaldijk.", v.textFor(route(), other))
    }

    @Test
    fun nothingIsSpokenTwice() {
        val r = route()
        val v = voice()
        val (far, near, last) = r.steps[1].spokenInstructions
        assertNotNull(v.textFor(r, far))
        // Two of Valhalla's prompts that read the same once rephrased ("Turn right onto Kanaaldijk"): one is said.
        val first = v.textFor(r, near)
        assertNotNull(first)
        assertNull(v.textFor(r, last))
        assertNull(v.textFor(r, near))
        // After a reroute the same maneuver has new utterance ids but the same words: not repeated.
        val rerouted = route()
        assertNull(v.textFor(rerouted, rerouted.steps[1].spokenInstructions[1]))
        // Later (a loop back to the same turn), or on a new trip, it is said again.
        now += VoiceText.REPEAT_WINDOW_MS + 1
        assertEquals(first, v.textFor(r, near))
        v.reset()
        assertEquals(first, v.textFor(r, near))
    }

    @Test
    fun theSameWordsAtAnotherJunctionAreSpoken() {
        // Two unnamed right turns one block apart: same words, different maneuvers.
        val g = c(52.393, 4.905)
        val steps = listOf(
            step(listOf(a, b), 500.0, ManeuverType.TURN, ManeuverModifier.RIGHT, "", listOf(say("Turn right.", 15.0))),
            step(listOf(b, e), 120.0, ManeuverType.TURN, ManeuverModifier.RIGHT, "", listOf(say("Turn right.", 15.0))),
            step(listOf(e, g), 300.0, ManeuverType.ARRIVE, null, "", listOf(say("You have arrived.", 0.0))),
        )
        val r = Route(listOf(a, b, e, g), BoundingBox(a, g), 920.0, emptyList(), steps)
        val v = voice()
        val one = v.textFor(r, steps[0].spokenInstructions[0])
        val two = v.textFor(r, steps[1].spokenInstructions[0])
        assertNotNull(one)
        assertNotNull(two)
    }
}
