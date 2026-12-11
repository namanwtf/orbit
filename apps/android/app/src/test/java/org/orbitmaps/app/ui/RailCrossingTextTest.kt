package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RailCrossingTextTest {
    @Test
    fun theChipSaysTheDistanceThenAhead() {
        assertEquals("Railway crossing in 350 m", RailCrossingText.line(350.0, "350 m"))
        assertEquals("Railway crossing in 60 m", RailCrossingText.line(60.0, "60 m"))
        assertEquals("Railway crossing ahead", RailCrossingText.line(50.0, "50 m"))
        assertEquals("Railway crossing ahead", RailCrossingText.line(4.0, "0 m"))
    }
}
