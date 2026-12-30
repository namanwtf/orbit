package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SignLetterTest {
    @Test
    fun centreMovesInkToTheMiddle() {
        // A "P" outline drawn at the origin: ink from -15 (cap top above the baseline) to 0.
        val dy = SignLetter.centre(42f, -15f, 0f)
        assertEquals(28.5f, dy, 0.001f)
        // Its ink then spans 13.5..28.5 in a 42 px sign: 13.5 px of room above and below.
        assertEquals(42f - 28.5f, -15f + dy, 0.001f)
        // Ink already centred does not move.
        assertEquals(0f, SignLetter.centre(20f, 5f, 15f), 0.001f)
    }

    @Test
    fun fitShrinksOnlyWhatIsTooWide() {
        assertEquals(14f, SignLetter.fit(14f, 10f, 20f), 0.001f)
        assertEquals(14f, SignLetter.fit(14f, 20f, 20f), 0.001f)
        assertEquals(7f, SignLetter.fit(14f, 40f, 20f), 0.001f)
        assertEquals(14f, SignLetter.fit(14f, 0f, 20f), 0.001f)
    }

    @Test
    fun parkingCornersAsBefore() {
        // 4 dp at 16 dp and 5 dp at 20 dp, the corners the signs had.
        assertEquals(4f, 16f * SignLetter.PARKING_CORNER_PERCENT / 100f, 0.001f)
        assertEquals(5f, 20f * SignLetter.PARKING_CORNER_PERCENT / 100f, 0.001f)
    }
}
