package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Test
import org.orbitmaps.app.ui.theme.ReduceMotion

class MapControllerFitTest {
    @Test
    fun aSinglePointFitJumpsWhenMotionIsReduced() {
        // The callers pass ReduceMotion.fitMs(...): 0 with "Remove animations" on.
        assertEquals(0, MapController.singlePointMs(ReduceMotion.fitMs(700, reduced = true)))
        assertEquals(600, MapController.singlePointMs(ReduceMotion.fitMs(700, reduced = false)))
        assertEquals(0, MapController.singlePointMs(-1))
    }
}
