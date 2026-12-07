package org.orbitmaps.app.tracks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingWriteRuleTest {
    private val min = 60_000L

    @Test
    fun aShortRecordingWaitsForThirtyPointsAndFiveMinutes() {
        assertFalse(RecordingStore.shouldWrite(newPoints = 29, totalPoints = 60, sinceWriteMs = 10 * min))
        assertFalse(RecordingStore.shouldWrite(newPoints = 30, totalPoints = 60, sinceWriteMs = 4 * min))
        assertTrue(RecordingStore.shouldWrite(newPoints = 30, totalPoints = 60, sinceWriteMs = 5 * min))
    }

    @Test
    fun aLongRecordingWaitsForATenthOfItsPoints() {
        // 3 h of guidance at about 1 kept point a second: 10,800 points.
        assertFalse(RecordingStore.shouldWrite(newPoints = 1_000, totalPoints = 10_800, sinceWriteMs = 20 * min))
        assertTrue(RecordingStore.shouldWrite(newPoints = 1_080, totalPoints = 10_800, sinceWriteMs = 20 * min))
    }

    @Test
    fun manyPointsQuicklyStillWaitForTheTimeFloor() {
        // A fast drive keeps nearly every 1 s fix: 300 points in under five minutes is not enough on its own.
        assertFalse(RecordingStore.shouldWrite(newPoints = 300, totalPoints = 600, sinceWriteMs = 4 * min + 59_000))
        assertTrue(RecordingStore.shouldWrite(newPoints = 300, totalPoints = 600, sinceWriteMs = 5 * min))
    }

    @Test
    fun aClockThatWentBackwardsDoesNotBlockWrites() {
        assertTrue(RecordingStore.shouldWrite(newPoints = 30, totalPoints = 30, sinceWriteMs = -3_600_000L))
    }

    @Test
    fun totalWritesOnALongDriveStayFew() {
        // Simulate 3 h at one kept point a second and count the writes the rule allows.
        var lastCount = 0
        var lastAt = 0L
        var writes = 0
        for (s in 1..3 * 3_600) {
            val now = s * 1_000L
            if (RecordingStore.shouldWrite(s - lastCount, s, now - lastAt)) {
                writes++
                lastCount = s
                lastAt = now
            }
        }
        // The old rule (every 30 points) wrote 360 times.
        assertTrue("writes: $writes", writes in 20..40)
    }
}
