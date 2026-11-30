package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import org.orbitmaps.app.lanes.LaneRestriction
import org.orbitmaps.app.nav.Lane

/** The turn card's pure helpers: the maneuver countdown bar and the lane strip's spoken text. */
class TurnCardTest {

    // ---- Countdown bar ---------------------------------------------------------

    @Test
    fun countdownDepletesTowardTheManeuver() {
        // Full at the start of the approach, half-way between, empty at the maneuver.
        assertEquals(1f, TurnCountdown.fraction(500.0, 500.0), 1e-6f)
        assertEquals(0.5f, TurnCountdown.fraction(250.0, 500.0), 1e-6f)
        assertEquals(0f, TurnCountdown.fraction(0.0, 500.0), 1e-6f)
    }

    @Test
    fun countdownClampsAndGuards() {
        // A fix snapped a little past the captured start never overflows the bar.
        assertEquals(1f, TurnCountdown.fraction(520.0, 500.0), 1e-6f)
        // Nothing to show until a start distance is known.
        assertEquals(0f, TurnCountdown.fraction(300.0, 0.0), 1e-6f)
        assertEquals(0f, TurnCountdown.fraction(300.0, -1.0), 1e-6f)
    }

    // ---- Lane strip spoken text -------------------------------------------------

    private fun lane(valid: Boolean, dir: String, restriction: LaneRestriction? = null) =
        Lane(indications = listOf(dir), valid = valid, validIndication = if (valid) dir else null, restriction = restriction)

    @Test
    fun laneTalkbackNamesTheLanesToUse() {
        val lanes = listOf(lane(false, "left"), lane(true, "straight"), lane(true, "right"))
        assertEquals("Lane guidance: 3 lanes, use lane 2, 3 counted from the left", LaneStripText.description(lanes))
    }

    @Test
    fun laneTalkbackCallsOutClosedLanes() {
        val lanes = listOf(lane(true, "straight"), lane(false, "straight", LaneRestriction.BUS))
        assertEquals(
            "Lane guidance: 2 lanes, use lane 1 counted from the left; lane 2 closed lane, bus only",
            LaneStripText.description(lanes),
        )
    }
}
