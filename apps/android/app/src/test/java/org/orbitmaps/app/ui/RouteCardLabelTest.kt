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
}
