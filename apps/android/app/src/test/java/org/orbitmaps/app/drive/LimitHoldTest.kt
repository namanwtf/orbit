package org.orbitmaps.app.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.orbitmaps.app.nav.SpeedLimit

class LimitHoldTest {
    private fun est(v: Int) = SpeedLimit(v, "km/h", inferred = true, confidence = 0.4)
    private fun posted(v: Int) = SpeedLimit(v, "km/h")

    @Test
    fun oneMatchOnTheServiceRoadDoesNotDropTheEstimate() {
        val h = LimitHold()
        assertEquals(est(100), h.next(est(100)))
        // One lookup put the car on the parallel service road: the expressway's estimate stays.
        assertEquals(est(100), h.next(est(20)))
        // Back on the expressway: nothing changed.
        assertEquals(est(100), h.next(est(100)))
        // Two lookups in a row on the slower road: it is the road now.
        assertEquals(est(100), h.next(est(50)))
        assertEquals(est(50), h.next(est(50)))
    }

    @Test
    fun postedHigherFirstAndNoneAreShownAtOnce() {
        val h = LimitHold()
        assertEquals(est(50), h.next(est(50)))
        assertEquals(est(100), h.next(est(100)))
        // A posted limit is what the data says: at once, also when lower.
        assertEquals(posted(40), h.next(posted(40)))
        assertNull(h.next(null))
        assertEquals(est(30), h.next(est(30)))
        // A lower estimate after a posted limit waits for a second lookup too.
        assertEquals(posted(80), h.next(posted(80)))
        assertEquals(posted(80), h.next(est(50)))
        assertEquals(est(50), h.next(est(50)))
    }

    @Test
    fun twoDifferentLowerAnswersAreNotAgreement() {
        val h = LimitHold()
        h.next(est(100))
        assertEquals(est(100), h.next(est(30)))
        assertEquals(est(100), h.next(est(50)))
        h.reset()
        assertEquals(est(30), h.next(est(30)))
    }
}
