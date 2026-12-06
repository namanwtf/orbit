package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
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
    fun aScreenReaderHearsOneTollNotOneTolls() {
        // One toll plaza is the common case on Indian highways.
        assertEquals(listOf("1 traffic light", "1 toll", "1 speed camera"), RouteCardLabel.facts(RouteStats(600.0, 9000.0, tolls = 1, cameras = 1, lights = 1), null))
        assertEquals(listOf("12 traffic lights", "no tolls"), RouteCardLabel.facts(RouteStats(600.0, 9000.0, tolls = 0, cameras = 0, lights = 12), null))
        assertEquals(listOf("2 speed cameras", "≈ ₹420 fuel · 2 tolls"), RouteCardLabel.facts(RouteStats(600.0, 9000.0, tolls = 2, cameras = 2), "≈ ₹420 fuel · 2 tolls"))
        assertEquals(emptyList<String>(), RouteCardLabel.facts(RouteStats(600.0, 9000.0), null))
    }
}
