package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RouteLineTapTest {
    // Three routes on screen (px): the selected one straight up the middle, one swinging left, one right.
    // All start together at the bottom (a shared stretch of road) and meet again at the top.
    private val best = floatArrayOf(500f, 1500f, 500f, 1200f, 500f, 600f, 500f, 300f)
    private val left = floatArrayOf(500f, 1500f, 500f, 1200f, 200f, 900f, 500f, 300f)
    private val right = floatArrayOf(500f, 1500f, 500f, 1200f, 800f, 900f, 500f, 300f)
    private val lines = listOf(best, left, right)
    private val tol = 60f

    @Test
    fun aTapOnAnAlternativeLinePicksIt() {
        assertEquals(1, RouteLineTap.pick(lines, 0, 350f, 1050f, tol))
        assertEquals(2, RouteLineTap.pick(lines, 0, 650f, 1050f, tol))
    }

    @Test
    fun theToleranceIsGenerousButNotEndless() {
        // 40 px beside the left route's line still picks it; 200 px away is nothing.
        assertEquals(1, RouteLineTap.pick(lines, 0, 200f - 40f, 900f, tol))
        assertNull(RouteLineTap.pick(lines, 0, 0f, 0f, tol))
    }

    @Test
    fun aSharedStretchOfRoadKeepsTheSelectedRoute() {
        // Under the finger all three lines run together: the selected route (drawn on top) wins.
        assertEquals(0, RouteLineTap.pick(lines, 0, 505f, 1350f, tol))
        assertEquals(2, RouteLineTap.pick(lines, 2, 505f, 1350f, tol))
    }

    @Test
    fun theNearestLineWinsWhenTwoAreInReach() {
        // Between the middle line (x 500) and the right one near its bend: the closer one is meant.
        assertEquals(2, RouteLineTap.pick(lines, 0, 760f, 900f, tol))
        assertEquals(0, RouteLineTap.pick(lines, 2, 520f, 700f, tol))
    }

    @Test
    fun distanceToAPolyline() {
        assertEquals(10f, RouteLineTap.distance(floatArrayOf(0f, 0f, 100f, 0f), 50f, 10f), 1e-3f)
        // Past the end: to the end point.
        assertEquals(5f, RouteLineTap.distance(floatArrayOf(0f, 0f, 100f, 0f), 103f, 4f), 1e-3f)
        assertEquals(5f, RouteLineTap.distance(floatArrayOf(3f, 4f), 0f, 0f), 1e-3f)
        assertEquals(Float.POSITIVE_INFINITY, RouteLineTap.distance(floatArrayOf(), 0f, 0f))
    }
}
