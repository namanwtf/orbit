package org.orbitmaps.guidance

import org.orbitmaps.guidance.lanes.LaneGuidance
import org.orbitmaps.guidance.lanes.LaneIndication
import org.orbitmaps.guidance.lanes.LaneIndication.LEFT
import org.orbitmaps.guidance.lanes.LaneIndication.NONE
import org.orbitmaps.guidance.lanes.LaneIndication.RIGHT
import org.orbitmaps.guidance.lanes.LaneIndication.SLIGHT_RIGHT
import org.orbitmaps.guidance.lanes.LaneIndication.THROUGH
import org.orbitmaps.guidance.lanes.LaneQuery
import org.orbitmaps.guidance.lanes.LaneSource
import org.orbitmaps.guidance.lanes.LaneState
import org.orbitmaps.guidance.lanes.LaneStrip
import org.orbitmaps.guidance.speed.TravelDirection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LaneGuidanceTest {
    private val rht = DrivingSide.RIGHT
    private val lht = DrivingSide.LEFT

    private fun strip(tags: Map<String, String>, m: TurnDirection, side: DrivingSide = rht, build: LaneQuery.() -> LaneQuery = { this }) =
        LaneGuidance.infer(LaneQuery(tags, m, side).build())

    @Test
    fun parsesTurnLanes() {
        assertEquals(
            listOf(listOf(LEFT), listOf(THROUGH, RIGHT), listOf(NONE), listOf(NONE)),
            LaneGuidance.parseTurnLanes("left|through;right||bogus"),
        )
        assertEquals(LaneIndication.REVERSE, LaneIndication.parse("uturn"))
        assertEquals(SLIGHT_RIGHT, LaneIndication.parse("slight right"))
    }

    @Test
    fun taggedLanesPickTheMatchingArrows() {
        val tags = mapOf("oneway" to "yes", "lanes" to "3", "turn:lanes" to "left|through|through;right")
        val right = strip(tags, TurnDirection.RIGHT)!!
        assertEquals(LaneSource.TAGGED, right.source)
        assertEquals(listOf(2), right.recommended)
        assertEquals(RIGHT, right.lanes[2].highlight)
        assertEquals(LaneState.NOT_VALID, right.lanes[0].state)
        assertTrue(right.confidence >= 0.85)

        assertEquals(listOf(0), strip(tags, TurnDirection.LEFT)!!.recommended)
        val straight = strip(tags, TurnDirection.STRAIGHT)!!
        assertEquals(listOf(1, 2), straight.recommended)
        assertEquals(THROUGH, straight.lanes[2].highlight)
        // A slight left at this junction uses the left-turn lane (same family).
        assertEquals(listOf(0), strip(tags, TurnDirection.SLIGHT_LEFT)!!.recommended)
    }

    @Test
    fun unmarkedEdgeLaneServesATurnWhenNothingIsPainted() {
        val s = strip(mapOf("oneway" to "yes", "turn:lanes" to "left||"), TurnDirection.RIGHT)!!
        assertEquals(listOf(2), s.recommended)
        assertEquals(0.6, s.confidence, 1e-9)
        assertFalse(s.lanes[2].markingKnown)
        assertEquals(RIGHT, s.lanes[2].highlight)
    }

    @Test
    fun motorwayPaintedThroughOnlyTakesTheEdgeLanesForAnExit() {
        val tags = mapOf("highway" to "motorway", "lanes" to "3", "turn:lanes" to "through|through|through")
        val s = strip(tags, TurnDirection.SLIGHT_RIGHT) { copy(exitIsLink = true) }!!
        assertEquals(listOf(2), s.recommended)
        val two = strip(tags, TurnDirection.SLIGHT_RIGHT) { copy(exitIsLink = true, exitLanes = 2) }!!
        assertEquals(listOf(1, 2), two.recommended)
    }

    @Test
    fun backwardDirectionReadsBackwardTags() {
        val tags = mapOf(
            "lanes" to "4", "lanes:forward" to "2", "lanes:backward" to "2",
            "turn:lanes:forward" to "left|through", "turn:lanes:backward" to "through|right",
        )
        val back = strip(tags, TurnDirection.RIGHT) { copy(direction = TravelDirection.BACKWARD) }!!
        assertEquals(listOf(1), back.recommended)
        val fwd = strip(tags, TurnDirection.LEFT)!!
        assertEquals(listOf(0), fwd.recommended)
    }

    @Test
    fun inferredExitUsesTheLinkLaneCount() {
        val tags = mapOf("highway" to "motorway", "lanes" to "3")
        val one = strip(tags, TurnDirection.SLIGHT_RIGHT) { copy(exitIsLink = true) }!!
        assertEquals(LaneSource.INFERRED, one.source)
        assertEquals(listOf(2), one.recommended)
        assertEquals(listOf(SLIGHT_RIGHT), one.lanes[2].indications)
        assertFalse(one.lanes[2].markingKnown)
        val two = strip(tags, TurnDirection.SLIGHT_RIGHT) { copy(exitIsLink = true, exitLanes = 2) }!!
        assertEquals(listOf(1, 2), two.recommended)
        // Never "all lanes exit", even if the link claims as many lanes.
        val greedy = strip(tags, TurnDirection.SLIGHT_RIGHT) { copy(exitIsLink = true, exitLanes = 5) }!!
        assertEquals(listOf(1, 2), greedy.recommended)
        assertTrue(two.confidence <= 0.6)
    }

    @Test
    fun inferredTurnsUseOnlyTheEdgeLane() {
        val tags = mapOf("lanes" to "4")
        val left = strip(tags, TurnDirection.LEFT)!!
        assertEquals(2, left.size) // four lanes, two per direction
        assertEquals(listOf(0), left.recommended)
        val right = strip(tags, TurnDirection.RIGHT)!!
        assertEquals(listOf(1), right.recommended)
        // Near-side turns (right in right-hand traffic) are surer than far-side ones.
        assertTrue(right.confidence > left.confidence)
        // In left-hand traffic the near side is the left.
        assertTrue(strip(tags, TurnDirection.LEFT, lht)!!.confidence > strip(tags, TurnDirection.RIGHT, lht)!!.confidence)
    }

    @Test
    fun uTurnsUseTheLaneNearestTheCentreLine() {
        val tags = mapOf("oneway" to "yes", "lanes" to "3")
        assertEquals(listOf(0), strip(tags, TurnDirection.UTURN, rht)!!.recommended)
        assertEquals(listOf(2), strip(tags, TurnDirection.UTURN, lht)!!.recommended)
    }

    @Test
    fun forkSplitsByBranchLaneCounts() {
        val tags = mapOf("highway" to "motorway", "lanes" to "4")
        val s = strip(tags, TurnDirection.SLIGHT_LEFT) { copy(exitLanes = 2, otherBranchLanes = 3) }!!
        // Lane 1 is shared by both branches: usable, but lane 0 is the one to be in.
        assertEquals(listOf(0), s.recommended)
        assertEquals(listOf(0, 1), s.usable)
        val unknown = strip(tags, TurnDirection.SLIGHT_LEFT)!!
        assertEquals(listOf(0, 1), unknown.recommended)
        assertTrue(unknown.confidence < s.confidence)
    }

    @Test
    fun roundaboutsFollowTheDrivingSide() {
        val tags = mapOf("lanes" to "2", "oneway" to "yes")
        // Left-hand traffic (Delhi, London): turning right at a roundabout, use the right lane.
        assertEquals(listOf(1), strip(tags, TurnDirection.RIGHT, lht) { copy(isRoundabout = true) }!!.recommended)
        assertEquals(listOf(0), strip(tags, TurnDirection.LEFT, lht) { copy(isRoundabout = true) }!!.recommended)
        assertEquals(listOf(0), strip(tags, TurnDirection.STRAIGHT, lht) { copy(isRoundabout = true) }!!.recommended)
        // Right-hand traffic mirrors it.
        assertEquals(listOf(0), strip(tags, TurnDirection.LEFT, rht) { copy(isRoundabout = true) }!!.recommended)
        assertEquals(listOf(1), strip(tags, TurnDirection.STRAIGHT, rht) { copy(isRoundabout = true) }!!.recommended)
    }

    @Test
    fun straightOnPastAnExitAvoidsTheExitLane() {
        val tags = mapOf("highway" to "motorway", "lanes" to "3")
        val plain = strip(tags, TurnDirection.STRAIGHT)!!
        assertTrue(plain.allLanesWork)
        val passing = strip(tags, TurnDirection.STRAIGHT) { copy(passingBranchSide = 1) }!!
        assertEquals(listOf(0, 1), passing.recommended)
        assertEquals(LaneState.VALID, passing.lanes[2].state)
    }

    @Test
    fun aCloseNextManeuverNarrowsTheChoice() {
        val tags = mapOf("oneway" to "yes", "turn:lanes" to "left|left|through")
        val s = strip(tags, TurnDirection.LEFT) { copy(next = TurnDirection.RIGHT) }!!
        assertEquals(listOf(1), s.recommended)
        assertEquals(listOf(0, 1), s.usable)
        val tagged = strip(mapOf("oneway" to "yes", "turn:lanes" to "left|left;through|through"), TurnDirection.LEFT) {
            copy(next = TurnDirection.STRAIGHT)
        }!!
        assertEquals(listOf(1), tagged.recommended)
    }

    @Test
    fun noStripWithoutAChoice() {
        assertNull(strip(mapOf("lanes" to "2"), TurnDirection.LEFT)) // one lane each way
        assertNull(strip(mapOf("lanes" to "3"), TurnDirection.LEFT)) // odd total, split unknown
        assertNull(strip(emptyMap(), TurnDirection.LEFT))
        assertNotNull(strip(mapOf("lanes" to "3", "lanes:backward" to "1"), TurnDirection.LEFT))
        assertNull(strip(mapOf("oneway" to "yes", "lanes" to "1"), TurnDirection.RIGHT))
    }

    @Test
    fun fromRouterKeepsValhallaFlags() {
        val s = LaneStrip.fromRouter(
            indications = listOf(listOf("left"), listOf("straight"), listOf("straight", "right")),
            valid = listOf(false, true, true),
            active = listOf(false, true, false),
            validIndication = listOf(null, "straight", "straight"),
            drivingSide = rht,
        )
        assertEquals(listOf(LaneState.NOT_VALID, LaneState.RECOMMENDED, LaneState.VALID), s.lanes.map { it.state })
        assertEquals(THROUGH, s.lanes[2].highlight)
        assertNull(s.lanes[0].highlight)
    }
}
