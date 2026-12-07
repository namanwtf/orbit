package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteCardLabelTest {
    private val min = { s: Double -> "${(s / 60).toInt()} min" }

    @Test
    fun bestRouteKeepsItsOtherTagsOnTheSecondLine() {
        assertEquals("Best route" to "Fastest", RouteCardLabel.of(0, listOf("Recommended", "Fastest"), 0.0, min))
        assertEquals("Best route" to "", RouteCardLabel.of(0, emptyList(), 0.0, min))
    }

    @Test
    fun otherRoutesShowTheirTagOrNumberAndTheExtraTime() {
        assertEquals("Route 2" to "+4 min", RouteCardLabel.of(1, emptyList(), 240.0, min))
        assertEquals("Shortest" to "+3 min", RouteCardLabel.of(2, listOf("Shortest"), 180.0, min))
        assertEquals("No tolls" to "Fewest lights", RouteCardLabel.of(1, listOf("No tolls", "Fewest lights"), 20.0, min))
        assertEquals("Route 3" to "", RouteCardLabel.of(2, emptyList(), 0.0, min))
    }

    @Test
    fun aScreenReaderHearsTheLabelDrawnOnTheCard() {
        assertEquals(
            "Best route, Fastest, 25 min, 12 km, 1 toll",
            RouteCardLabel.description(0, listOf("Recommended", "Fastest"), 0.0, min, "25 min", "12 km", listOf("1 toll")),
        )
        assertEquals("Route 2, 4 min longer, 29 min, 14 km", RouteCardLabel.description(1, emptyList(), 240.0, min, "29 min", "14 km", emptyList()))
        // Its tag in place of the number, the extra time, then its other tags.
        assertEquals(
            "No tolls, 3 min longer, Fewest lights, 28 min, 15 km",
            RouteCardLabel.description(1, listOf("No tolls", "Fewest lights"), 180.0, min, "28 min", "15 km", emptyList()),
        )
        // Under a minute longer is not said; no-break spaces read as plain ones.
        assertEquals("Route 3, 25 min, 12 km", RouteCardLabel.description(2, emptyList(), 20.0, min, "25\u00A0min", "12\u00A0km", emptyList()))
    }

    @Test
    fun numbersStayWithTheirUnits() {
        assertEquals("1\u00A0h 45\u00A0min", RouteCardLabel.keepUnits("1 h 45 min"))
        assertEquals("12.5\u00A0km", RouteCardLabel.keepUnits("12.5 km"))
        assertEquals("–", RouteCardLabel.keepUnits("–"))
    }

    @Test
    fun routeCardsStackOnlyWithLargeTextOnANarrowScreen() {
        // The normal size keeps the cards side by side on every phone.
        for (w in listOf(320f, 360f, 411f)) for (n in 1..3) assertFalse(RouteCardRow.stacked(1f, w, n))
        assertFalse(RouteCardRow.stacked(1.15f, 360f, 3))
        // 360 dp: three cards leave about 81 dp of text each; at 130 % they stack, at 200 % two do too.
        assertTrue(RouteCardRow.stacked(1.3f, 360f, 3))
        assertTrue(RouteCardRow.stacked(2f, 360f, 2))
        assertFalse(RouteCardRow.stacked(2f, 360f, 1))
        // A tablet has the room side by side.
        assertFalse(RouteCardRow.stacked(2f, 800f, 3))
    }

    @Test
    fun aScreenReaderHearsOneTollNotOneTolls() {
        // One toll plaza is the common case on Indian highways.
        assertEquals(listOf("1 traffic light", "1 toll", "1 speed camera"), RouteCardLabel.facts(RouteStats(600.0, 9000.0, tolls = 1, cameras = 1, lights = 1), null))
        assertEquals(listOf("12 traffic lights", "no tolls"), RouteCardLabel.facts(RouteStats(600.0, 9000.0, tolls = 0, cameras = 0, lights = 12), null))
        assertEquals(listOf("2 speed cameras", "≈ ₹420 fuel · 2 tolls"), RouteCardLabel.facts(RouteStats(600.0, 9000.0, tolls = 2, cameras = 2), "≈ ₹420 fuel · 2 tolls"))
        assertEquals(emptyList<String>(), RouteCardLabel.facts(RouteStats(600.0, 9000.0), null))
    }
}
