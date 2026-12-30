package org.orbitmaps.guidance

import org.orbitmaps.guidance.signs.GuideSignStyle
import org.orbitmaps.guidance.signs.GuideSigns
import org.orbitmaps.guidance.signs.SignRoad
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GuideSignsTest {
    private val m = SignRoad.MOTORWAY
    private val o = SignRoad.OTHER

    @Test
    fun motorwaySignsPerCountry() {
        assertEquals(GuideSignStyle.GREEN, GuideSigns.style("CN", m)) // G4, G1508: green expressway signs
        assertEquals(GuideSignStyle.GREEN, GuideSigns.style("US", m))
        assertEquals(GuideSignStyle.BLUE, GuideSigns.style("NL", m))
        assertEquals(GuideSignStyle.BLUE, GuideSigns.style("DE", m))
        assertEquals(GuideSignStyle.GREEN, GuideSigns.style("IN", m))
        assertEquals(GuideSignStyle.GREEN, GuideSigns.style("JP", m))
    }

    @Test
    fun otherRoadsDifferWhereTheConventionDoes() {
        assertEquals(GuideSignStyle.BLUE, GuideSigns.style("CN", o))
        assertEquals(GuideSignStyle.BLUE, GuideSigns.style("JP", o))
        assertEquals(GuideSignStyle.YELLOW, GuideSigns.style("DE", o))
        assertEquals(0xFF111111L, GuideSigns.style("DE", o).text) // black on yellow
        assertEquals(GuideSignStyle.GREEN, GuideSigns.style("US", o))
        assertEquals(GuideSignStyle.BLUE, GuideSigns.style("NL", o))
        assertEquals(GuideSignStyle.GREEN, GuideSigns.style("IN", o))
    }

    @Test
    fun unknownCountriesGetTheNeutralSign() {
        assertEquals(GuideSignStyle.NEUTRAL, GuideSigns.style(null, m))
        assertEquals(GuideSignStyle.NEUTRAL, GuideSigns.style("KE", m))
        assertFalse(GuideSigns.style("XX", o).known)
        assertFalse(GuideSigns.knows("MO"))
        // Subdivision codes resolve to their country; case does not matter.
        assertEquals(GuideSignStyle.BLUE, GuideSigns.style("gb-wls", m))
        assertTrue(GuideSigns.knows("cn"))
    }
}
