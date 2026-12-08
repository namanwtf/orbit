package org.orbitmaps.guidance

import org.orbitmaps.guidance.lanes.LaneIndication.LEFT
import org.orbitmaps.guidance.lanes.LaneIndication.RIGHT
import org.orbitmaps.guidance.lanes.LaneIndication.SLIGHT_LEFT
import org.orbitmaps.guidance.lanes.LaneIndication.SLIGHT_RIGHT
import org.orbitmaps.guidance.lanes.LaneIndication.THROUGH
import org.orbitmaps.guidance.lanes.LaneSource
import org.orbitmaps.guidance.lanes.LaneSplit
import org.orbitmaps.guidance.lanes.LaneState
import org.orbitmaps.guidance.lanes.LaneStrip
import org.orbitmaps.guidance.phrasing.InstructionBuilder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LaneSplitTest {
    private fun arrows(s: LaneStrip) = s.lanes.map { it.indications.single() }
    private fun states(s: LaneStrip) = s.lanes.map { it.state }

    @Test
    fun countsAddUpOrNothing() {
        // Both branches tagged: only an exact split.
        assertEquals(1 to 2, LaneSplit.counts(3, 1, 2))
        assertEquals(2 to 2, LaneSplit.counts(4, 2, 2))
        assertNull(LaneSplit.counts(3, 2, 2)) // a lane added at the split
        assertNull(LaneSplit.counts(4, 1, 2)) // a lane dropped at the split
        // One branch untagged: worked out only when each branch keeps a lane.
        assertEquals(1 to 2, LaneSplit.counts(3, null, 2))
        assertEquals(2 to 1, LaneSplit.counts(3, 2, null))
        assertNull(LaneSplit.counts(3, null, 3)) // k would be 0
        assertNull(LaneSplit.counts(3, null, 4)) // k would be negative
        assertNull(LaneSplit.counts(3, 3, null)) // m would be 0
        // Neither tagged, or no lanes to split.
        assertNull(LaneSplit.counts(3, null, null))
        assertNull(LaneSplit.counts(1, 1, 1))
        assertNull(LaneSplit.counts(0, null, 1))
        assertNull(LaneSplit.counts(2, 0, 2))
    }

    @Test
    fun noidaExpresswayLeftExit() {
        // lanes=3 before the exit, the link untagged, the expressway goes on with lanes=2; India drives on the left.
        val s = LaneSplit.estimate(3, null, 2, TurnDirection.SLIGHT_LEFT, DrivingSide.LEFT)!!
        assertEquals(listOf(SLIGHT_LEFT, THROUGH, THROUGH), arrows(s))
        assertEquals(listOf(LaneState.RECOMMENDED, LaneState.NOT_VALID, LaneState.NOT_VALID), states(s))
        assertEquals(listOf(0), s.recommended)
        assertEquals(SLIGHT_LEFT, s.lanes[0].highlight)
        assertNull(s.lanes[1].highlight)
        assertEquals(LaneSource.INFERRED, s.source)
        assertEquals(DrivingSide.LEFT, s.drivingSide)
        assertTrue(s.lanes.none { it.markingKnown })
    }

    @Test
    fun rightExitTakesTheRightmostLanes() {
        val s = LaneSplit.estimate(4, 2, 2, TurnDirection.SLIGHT_RIGHT, DrivingSide.RIGHT)!!
        assertEquals(listOf(THROUGH, THROUGH, SLIGHT_RIGHT, SLIGHT_RIGHT), arrows(s))
        assertEquals(listOf(2, 3), s.recommended)
    }

    @Test
    fun theSideIsWhereTheBranchGoesInEitherTraffic() {
        // A right exit in left-hand traffic still uses the right lanes; a left one in right-hand traffic the left.
        assertEquals(listOf(2), LaneSplit.estimate(3, 1, 2, TurnDirection.SLIGHT_RIGHT, DrivingSide.LEFT)!!.recommended)
        assertEquals(listOf(0, 1), LaneSplit.estimate(3, null, 1, TurnDirection.SLIGHT_LEFT, DrivingSide.RIGHT)!!.recommended)
    }

    @Test
    fun keepingOnTheMainRoadAtAFork() {
        // The route stays on the 2-lane main road to the right; the 1-lane link leaves left.
        val s = LaneSplit.estimate(3, 2, null, TurnDirection.SLIGHT_RIGHT, DrivingSide.LEFT)!!
        assertEquals(listOf(THROUGH, SLIGHT_RIGHT, SLIGHT_RIGHT), arrows(s))
        assertEquals(listOf(1, 2), s.recommended)
    }

    @Test
    fun sharpBranchesGetPlainArrows() {
        assertEquals(listOf(LEFT, THROUGH), arrows(LaneSplit.estimate(2, 1, 1, TurnDirection.LEFT, DrivingSide.RIGHT)!!))
        assertEquals(listOf(THROUGH, RIGHT), arrows(LaneSplit.estimate(2, 1, 1, TurnDirection.SHARP_RIGHT, DrivingSide.RIGHT)!!))
    }

    @Test
    fun mismatchesAndNoSideGiveNothing() {
        assertNull(LaneSplit.estimate(3, 2, 2, TurnDirection.SLIGHT_LEFT, DrivingSide.LEFT))
        assertNull(LaneSplit.estimate(3, null, null, TurnDirection.SLIGHT_LEFT, DrivingSide.LEFT))
        assertNull(LaneSplit.estimate(3, 1, 2, TurnDirection.STRAIGHT, DrivingSide.LEFT))
        assertNull(LaneSplit.estimate(3, 1, 2, TurnDirection.UTURN, DrivingSide.LEFT))
    }

    @Test
    fun anEstimateIsNeverSpoken() {
        val s = LaneSplit.estimate(3, null, 2, TurnDirection.SLIGHT_LEFT, DrivingSide.LEFT)!!
        assertNull(InstructionBuilder(UnitSystem.METRIC).lanes(s))
    }
}
