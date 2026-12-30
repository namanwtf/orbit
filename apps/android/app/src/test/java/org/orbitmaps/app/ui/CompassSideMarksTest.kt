package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompassSideMarksTest {
    private fun angle(marks: List<Pair<String, Float>>, side: String) = marks.first { it.first == side }.second

    @Test
    fun headingUpPutsLeftOnTheLeftAndRightOnTheRight() {
        val marks = CompassSideMarks.angles(0f)
        assertEquals(270f, angle(marks, "L"), 0.001f)
        assertEquals(90f, angle(marks, "R"), 0.001f)
    }

    @Test
    fun marksTurnWithTheCarInNorthUp() {
        // Car driving south on a north-up map points down the screen: its left is screen right.
        val marks = CompassSideMarks.angles(180f)
        assertEquals(90f, angle(marks, "L"), 0.001f)
        assertEquals(270f, angle(marks, "R"), 0.001f)
    }

    @Test
    fun negativeTurnsWrapIntoRange() {
        val marks = CompassSideMarks.angles(-30f)
        assertEquals(240f, angle(marks, "L"), 0.001f)
        assertEquals(60f, angle(marks, "R"), 0.001f)
        marks.forEach { assertTrue(it.second in 0f..360f) }
    }

    @Test
    fun marksSitInsideTheRing() {
        assertTrue(CompassSideMarks.RADIUS_FRACTION in 0.5f..0.75f)
    }

    @Test
    fun sideArcsStayClearOfTheTicksAndTheLetters() {
        // The arc runs inside the ticks and outside the L/R letter, at the ring's own radius.
        val r = CompassRingMetrics.ringRadiusDp(COMPASS_RING_DP)
        assertTrue(CompassSideMarks.ARC_INSET_DP > 6f)
        assertTrue(r - CompassSideMarks.ARC_INSET_DP > r * CompassSideMarks.RADIUS_FRACTION + 8f)
        // Short enough that the left and right arcs never meet.
        assertTrue(CompassSideMarks.ARC_HALF_DEG in 8f..30f)
    }
}
