package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManeuverRoadTextTest {
    @Test
    fun keepsNamesAndSigns() {
        assertEquals("Prins Hendrikkade", Maneuver.roadText("Prins Hendrikkade"))
        assertEquals("A10 / Zaandam", Maneuver.roadText(" A10 / Zaandam "))
        assertEquals("St. Johns Rd", Maneuver.roadText("St. Johns Rd"))
    }

    @Test
    fun dropsValhallaSentences() {
        assertNull(Maneuver.roadText("Turn left onto the walkway."))
        assertNull(Maneuver.roadText("Take the exit."))
        assertNull(Maneuver.roadText(""))
        assertNull(Maneuver.roadText(null))
        assertEquals("", Maneuver("turn", "left").target(Maneuver.roadText("Bear left."), null))
    }

    @Test
    fun recognizesManeuverPhrases() {
        // The phrases the verb renders, in any case and with trailing punctuation.
        for (phrase in listOf("Bear left", "Keep right", "keep right.", "TURN LEFT", "Merge left", "Sharp right", "Make a U-turn", "Go straight", "Continue", "Take the exit", "Take the ramp")) {
            assertTrue(phrase, Maneuver.isManeuverPhrase(phrase))
        }
        assertFalse(Maneuver.isManeuverPhrase(null))
        assertFalse(Maneuver.isManeuverPhrase(""))
    }

    @Test
    fun keepsRealRoadsThatContainADirectionWord() {
        // A direction word inside a name is fine; only the whole phrase is stripped.
        for (road in listOf("Bear Left Road", "West Street", "Keep Street", "Left Bank", "Continuation Drive", "Merge Lane")) {
            assertTrue(road, Maneuver.isManeuverPhrase(road).not())
            assertEquals(road, Maneuver.roadText(road))
        }
    }

    @Test
    fun maneuverPhraseIsNotUsedAsRoadText() {
        // The bug: "Bear left" has no trailing dot, so the old sentence check let
        // it through and the card read "Keep right onto Bear left.".
        assertNull(Maneuver.roadText("Bear left"))
        assertNull(Maneuver.roadText("Keep right"))
        assertEquals("", Maneuver("new name", "slight right").target(Maneuver.roadText("Bear left"), null))
        // A genuine road still produces the tail.
        assertEquals("onto Main Street", Maneuver("new name", "slight right").target(Maneuver.roadText("Main Street"), null))
    }
}
