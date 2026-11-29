package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RouteCardLabelTest {
    @Test
    fun everyCardHasOneLabelLine() {
        assertEquals("Recommended · Fastest", RouteCardLabel.of(0, listOf("Recommended", "Fastest")))
        assertEquals("Recommended", RouteCardLabel.of(0, emptyList()))
        assertEquals("Shortest", RouteCardLabel.of(2, listOf("Shortest")))
        assertEquals("Route 2", RouteCardLabel.of(1, emptyList()))
        assertEquals("Route 3", RouteCardLabel.of(2, emptyList()))
    }
}
