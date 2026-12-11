package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The drive screen's numbers are read in a glance: large enough, and steady as they change. */
class HudGlanceTypeTest {
    @Test
    fun theSpeedIsLargeAndThreeDigitsFitInsideTheDisc() {
        assertTrue(SPEED_SP >= 28f)
        // Bold tabular digits are about 0.6 em wide; "120" must stay inside the speed pill's
        // disc, clear of its round edge (6 dp on each side).
        val inner = SPEED_DISC_DP - 2 * 6
        assertTrue("${3 * 0.6f * SPEED_SP} dp in $inner dp", 3 * 0.6f * SPEED_SP <= inner)
    }

    @Test
    fun theLimitSignInTheSpeedPillIsNearlyFullSize() {
        assertTrue(ROAD_LIMIT_SIGN_SCALE >= 0.85f)
        // The digits of a rectangular sign (22 sp at full size) stay at 18 sp or more.
        assertTrue(22f * ROAD_LIMIT_SIGN_SCALE >= 18f)
    }

    @Test
    fun changingNumbersUseTabularFigures() {
        assertEquals("tnum", TABULAR_FIGURES)
    }
}
