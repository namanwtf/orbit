package org.orbitmaps.app.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** When a MapLibre frame counts as under way for the idle checks ([MapRest]). */
@RunWith(AndroidJUnit4::class)
@SmallTest
class MapRestTest {
    @Test
    fun aFrameBegunAfterTheIdleFrameIsUnderWay() {
        // A map world on CI: the idle frame ended at 0 ms, the next one began at 260 ms; 2 s later
        // (the quiet time the idle checks wait for) it had still not finished.
        assertTrue(MapRest.underWay(startedSinceDone = true, lastStartMs = 260, nowMs = 2_260))
        assertTrue(MapRest.underWay(startedSinceDone = true, lastStartMs = 260, nowMs = 5_000))
    }

    @Test
    fun aFinishedFrameIsNotUnderWay() {
        assertFalse(MapRest.underWay(startedSinceDone = false, lastStartMs = 260, nowMs = 2_260))
        // Before the first frame.
        assertFalse(MapRest.underWay(startedSinceDone = false, lastStartMs = 0, nowMs = 1_000))
    }

    @Test
    fun aFrameThatNeverEndsStopsCountingAfterAWhile() {
        assertTrue(MapRest.underWay(startedSinceDone = true, lastStartMs = 1_000, nowMs = 1_000 + MapRest.STUCK_MS - 1))
        assertFalse(MapRest.underWay(startedSinceDone = true, lastStartMs = 1_000, nowMs = 1_000 + MapRest.STUCK_MS))
    }
}
