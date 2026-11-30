package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PoseSmootherTest {
    @Test
    fun shortestDeltaTurnsTheShortWayRoundTheWrap() {
        // 359° → 1° is +2° the short way, never −358° the long way.
        assertEquals(2.0, PoseSmoother.shortestDelta(359.0, 1.0), 1e-9)
        assertEquals(-2.0, PoseSmoother.shortestDelta(1.0, 359.0), 1e-9)
        // A half turn is reported as +180 (the boundary), both directions equal.
        assertEquals(180.0, abs(PoseSmoother.shortestDelta(0.0, 180.0)), 1e-9)
    }

    @Test
    fun theDeadZoneSwallowsHeadingNoise() {
        // A sub-dead-zone wobble leaves the bearing exactly where it was: the car does not twitch.
        assertEquals(90.0, PoseSmoother.easeBearing(90.0, 91.0, 2.0, 70.0), 1e-9)
        assertEquals(90.0, PoseSmoother.easeBearing(90.0, 88.5, 2.0, 70.0), 1e-9)
        // Just past the dead-zone it starts to move.
        assertTrue(PoseSmoother.easeBearing(90.0, 93.0, 2.0, 70.0) > 90.0)
    }

    @Test
    fun theRateLimitEasesASharpTurnRoundInsteadOfSnapping() {
        // A 90° corner cannot be taken in one fix: the step is capped, on the shortest arc.
        val step1 = PoseSmoother.easeBearing(0.0, 90.0, 2.0, 25.0)
        assertEquals(25.0, step1, 1e-9)
        val step2 = PoseSmoother.easeBearing(step1, 90.0, 2.0, 25.0)
        assertEquals(50.0, step2, 1e-9)
        // An ordinary turn inside the limit passes straight through.
        assertEquals(40.0, PoseSmoother.easeBearing(10.0, 40.0, 2.0, 70.0), 1e-9)
    }

    @Test
    fun theRateLimitedStepCrossesTheWrapTheShortWay() {
        // From 350° toward 10° it steps up through 360°/0°, never down through 180°.
        val next = PoseSmoother.easeBearing(350.0, 10.0, 2.0, 15.0)
        assertEquals(5.0, next, 1e-9) // 350 + 15 = 365 → 5
    }

    @Test
    fun aRateLimitedEaseReachesTheTargetInFiniteStepsThenHolds() {
        var b = 0.0
        repeat(20) { b = PoseSmoother.easeBearing(b, 90.0, 2.0, 25.0) }
        assertEquals(90.0, b, 1e-9)
        // Once there, a straight road (same target) asks for no further move — no perpetual churn.
        assertEquals(90.0, PoseSmoother.easeBearing(90.0, 90.0, 2.0, 25.0), 1e-9)
    }

    @Test
    fun theGlideFractionIsAClampedEaseInOut() {
        assertEquals(0.0, PoseSmoother.fraction(0, 1_000), 1e-9)
        assertEquals(1.0, PoseSmoother.fraction(1_000, 1_000), 1e-9)
        // Clamped: a late fix never drives it past 1.
        assertEquals(1.0, PoseSmoother.fraction(1_500, 1_000), 1e-9)
        // Symmetric smoothstep: halfway in time is halfway along, and it starts slow.
        assertEquals(0.5, PoseSmoother.fraction(500, 1_000), 1e-9)
        assertTrue(PoseSmoother.fraction(250, 1_000) < 0.25)
        assertTrue(PoseSmoother.fraction(750, 1_000) > 0.75)
        // A zero (or negative) duration is already done.
        assertEquals(1.0, PoseSmoother.fraction(0, 0), 1e-9)
    }

    @Test
    fun theFollowEaseOverlapsTheFixGapButIsClampedAndReduceMotionPassesThrough() {
        // A 1 s fix gap eases a little longer, so the map is still moving when the next fix lands.
        val d = PoseSmoother.followDurationMs(1_000)
        assertTrue(d > 1_000)
        assertEquals(1_300, d)
        // Never longer than the ceiling, however large the gap.
        assertEquals(PoseSmoother.MAX_FOLLOW_MS, PoseSmoother.followDurationMs(5_000))
        // "Remove animations" hands ~1 ms for an all-but-instant move: left untouched.
        assertEquals(1, PoseSmoother.followDurationMs(1))
    }
}
