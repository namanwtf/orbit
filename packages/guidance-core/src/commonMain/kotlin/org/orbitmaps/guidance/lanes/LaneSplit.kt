package org.orbitmaps.guidance.lanes

import org.orbitmaps.guidance.DrivingSide
import org.orbitmaps.guidance.TurnDirection

/**
 * Estimated lanes at a split (a fork, an exit, a slip road or a slight turn)
 * where the map has lane counts (`lanes`) but no turn lanes (`turn:lanes`):
 * most of India, for one.
 *
 * The rule is narrow on purpose, as a wrong lane is worse than none:
 * - the road before the split has [approach] = n ≥ 2 lanes;
 * - the branch the route takes has k lanes, the other branch m, and a strip
 *   is shown only when k + m == n. One untagged branch is worked out from
 *   the other (k = n − m or m = n − k) only when that leaves at least one
 *   lane for each branch. Neither branch tagged, or counts that do not add
 *   up (a lane added or dropped at the split): no strip.
 * - the k lanes on the side the branch leaves to are the ones to take
 *   (a left exit: the leftmost k), in left- and right-hand traffic alike;
 *   the other m lanes go on and are not recommended.
 *
 * The result is [LaneSource.INFERRED] with a confidence under the level the
 * phrasing speaks ([ESTIMATE_CONFIDENCE]): it is drawn as an estimate and
 * never said as fact.
 */
public object LaneSplit {
    /** Below [org.orbitmaps.guidance.phrasing.InstructionBuilder]'s default lane confidence, so it is never spoken. */
    public const val ESTIMATE_CONFIDENCE: Double = 0.5

    /**
     * The lanes (taken branch, other branch) at a split of [approach] lanes,
     * from the branches' counts where known (null: not tagged); null when they
     * do not add up or cannot be worked out.
     */
    public fun counts(approach: Int, taken: Int?, other: Int?): Pair<Int, Int>? {
        val n = approach
        if (n < 2) return null
        val k: Int
        val m: Int
        when {
            taken != null && other != null -> {
                k = taken
                m = other
            }
            taken == null && other != null -> {
                m = other
                k = n - m
            }
            taken != null && other == null -> {
                k = taken
                m = n - k
            }
            else -> return null
        }
        if (k < 1 || m < 1 || k + m != n) return null
        return k to m
    }

    /**
     * The estimated strip for taking a branch in [maneuver]'s direction at a
     * split of [approach] lanes, or null (see [counts]; also null for a
     * straight-on or U-turn direction, which has no side to split to).
     */
    public fun estimate(approach: Int, taken: Int?, other: Int?, maneuver: TurnDirection, drivingSide: DrivingSide): LaneStrip? {
        val side = maneuver.side
        if (side == 0) return null
        val (k, _) = counts(approach, taken, other) ?: return null
        val n = approach
        val exit = if (side < 0) 0 until k else (n - k) until n
        val arrow = arrowFor(maneuver)
        val cells = (0 until n).map { i ->
            if (i in exit) {
                LaneCell(listOf(arrow), LaneState.RECOMMENDED, arrow, markingKnown = false)
            } else {
                LaneCell(listOf(LaneIndication.THROUGH), LaneState.NOT_VALID, null, markingKnown = false)
            }
        }
        return LaneStrip(cells, LaneSource.INFERRED, ESTIMATE_CONFIDENCE, drivingSide)
    }

    /** Slight arrows for a slight branch; a plain left or right for a sharper one. */
    internal fun arrowFor(maneuver: TurnDirection): LaneIndication = when (maneuver) {
        TurnDirection.SLIGHT_LEFT -> LaneIndication.SLIGHT_LEFT
        TurnDirection.SLIGHT_RIGHT -> LaneIndication.SLIGHT_RIGHT
        TurnDirection.LEFT, TurnDirection.SHARP_LEFT -> LaneIndication.LEFT
        TurnDirection.RIGHT, TurnDirection.SHARP_RIGHT -> LaneIndication.RIGHT
        TurnDirection.STRAIGHT, TurnDirection.UTURN -> LaneIndication.THROUGH
    }
}
