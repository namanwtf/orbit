package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
