package org.orbitmaps.app.map

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The driven part's layers ([TrailLayers]) as MapLibre will draw them. */
class TrailLayersTest {
    @Test
    fun slotLayersAreNeverDashedSoTheirGradientEndsTheGreyAtTheCar() {
        // MapLibre ignores line-gradient on a line with line-dasharray (style spec: line-gradient
        // requires no line-dasharray) and draws the whole cell in the plain grey: in a tunnel the
        // car's cell turned grey ahead of the car, and an armed tunnel cell before the car got there.
        for (level in TrailLayers.LEVELS) assertFalse("slot on $level", TrailLayers.dashed(level, slot = true))
    }

    @Test
    fun cellsBehindTheCarInATunnelStayDashedLikeTheTunnelRoute() {
        assertTrue(TrailLayers.dashed(RouteLevel.TUNNEL, slot = false))
        assertFalse(TrailLayers.dashed(RouteLevel.GROUND, slot = false))
        assertFalse(TrailLayers.dashed(RouteLevel.RAISED, slot = false))
    }
}
