package org.orbitmaps.app.stops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * How the phone's screen goes on after Ferrostar completes a leg at a stop, read from the view
 * model's source (its trip state needs the phone): the decision is [LegEnd]'s, a re-plan that
 * finds no route ends the trip honestly instead of leaving it frozen, and "Skip next stop" or
 * "Add as stop" during that re-plan start from the trip as counted at the stop (trips QA M2, M3).
 */
class LegEndWiringTest {
    private val vm = listOf(File("src/main/java/org/orbitmaps/app/AppViewModel.kt"), File("app/src/main/java/org/orbitmaps/app/AppViewModel.kt"))
        .first { it.isFile }.readText()

    /** The body of the function starting at [signature] (to its closing brace at the same indent). */
    private fun body(signature: String): String {
        val start = vm.indexOf(signature)
        assertTrue("$signature not found", start >= 0)
        val indent = vm.lastIndexOf('\n', start).let { start - it - 1 }
        val end = vm.indexOf("\n" + " ".repeat(indent) + "}", start)
        return vm.substring(start, end)
    }

    @Test
    fun theStopOrTheArrivalIsDecidedByWhereTheTripStands() {
        val go = body("private fun continueAfterEarlyComplete(")
        assertTrue(go.contains("LegEnd.of(here, ui.hud?.remainingM, ui.trip.next?.position, ui.trip.lastReached,"))
        // A missing HUD is no longer read as 0 m left (the arrival).
        assertFalse(go.contains("?: 0.0"))
        assertFalse(vm.contains("EARLY_COMPLETE_MIN_LEFT_M"))
        // A stop counted just before Ferrostar's Complete is not counted again.
        assertTrue(go.contains("if (at.reachedNow) ui.trip.reached("))
        // Every Complete asks, also on a trip whose last stop is counted already.
        assertTrue(vm.contains("                if (continueAfterEarlyComplete(ui)) return\n"))
    }

    @Test
    fun noRouteOnFromTheStopEndsTheTripAndSaysSo() {
        val plan = body("private fun replanTrip(")
        // Asked once more, then the trip ends there: never "Your trip is unchanged" with guidance stopped.
        assertTrue(plan.contains("if (route == null && legEndTrip != null) {"))
        assertTrue(plan.contains("if (legEndTrip != null) endAfterLegEnd(stops, stops.firstOrNull()?.name ?: destination.name) else failed?.let { _message.value = it }"))
        val end = body("private fun endAfterLegEnd(")
        assertTrue(end.contains("stopNavigation()"))
        assertTrue(end.contains("StopText.legFailed(toward)"))
        assertTrue(end.contains("engine.say(StopText.LEG_FAILED_SPOKEN, org.orbitmaps.app.nav.SoundSource.LEG_FAILED)"))
        // The same for "Go there instead" during that re-plan.
        assertTrue(body("fun goThereInstead(").contains("if (legEndTrip != null) endAfterLegEnd(keptStops, place.name)"))
        // A new route on, or a new trip, clears it.
        assertTrue(body("private fun startTrip(").contains("legEndTrip = null"))
    }

    @Test
    fun skipAndAddDuringThatRePlanStartFromTheStopReached() {
        val skip = body("fun skipNextStop(")
        assertTrue(skip.contains("val trip = legEndTrip ?: n.trip"))
        assertTrue(skip.contains("stops = trip.remaining.drop(1)"))
        assertTrue(skip.contains("reachedMore = trip.done - n.trip.done"))
        val add = body("private fun addAsNextStop(")
        assertTrue(add.contains("val trip = legEndTrip ?: _nav.value.trip"))
        assertTrue(add.contains("reachedMore = trip.done - _nav.value.trip.done"))
    }

    @Test
    fun theWordsAreHonest() {
        assertEquals(
            "No route on to School from here, so guidance has ended. Ask for directions again to carry on.",
            StopText.legFailed("School"),
        )
        assertFalse(StopText.legFailed("School").contains("unchanged"))
    }
}
