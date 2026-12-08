package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil

class FramePacingTest {
    /**
     * The follow loop over [ms] on a display refreshing every [vsyncMs], paced as FollowGlideLoop
     * paces it: frame callbacks asked for, and the times frames went to the map. [reportedMs] is
     * the refresh period the display says it has (0: the loop does not know it); [lateMs] how long
     * after the refresh the callback ends; [overshootMs] how late each sleep wakes up.
     */
    private fun run(
        fps: Int,
        vsyncMs: Double,
        ms: Double,
        lateMs: Double = 1.0,
        reportedMs: Double = 0.0,
        overshootMs: Double = 0.0,
    ): Pair<Int, List<Double>> {
        val minGap = (1000 / fps) - 2L
        var callbacks = 0
        val sent = ArrayList<Double>()
        var lastSent = -1e9
        var wake = 0.0
        while (true) {
            // The first refresh at or after the wake-up.
            val frame = ceil(wake / vsyncMs - 1e-9) * vsyncMs
            if (frame > ms) break
            callbacks++
            if (frame - lastSent >= minGap) {
                lastSent = frame
                sent += frame
            }
            // The callback ends [lateMs] after the refresh; the loop then sleeps (whole milliseconds, as the clocks give).
            val now = frame + lateMs
            val idle = FramePacing.idleMs((now - lastSent).toLong(), minGap, reportedMs)
            wake = if (idle > 0) now + idle + overshootMs else frame + vsyncMs
        }
        return callbacks to sent
    }

    @Test
    fun aFastDisplayIsNotWokenOnEveryRefreshUnderTheCap() {
        for (hz in listOf(60.0, 90.0, 120.0, 144.0)) {
            val (callbacks, sent) = run(30, 1000 / hz, 10_000.0)
            // The cap still holds: 30 frames a second.
            assertEquals("$hz Hz sends", 300.0, sent.size.toDouble(), 12.0)
            // At most two wake-ups per frame sent (without the sleep: one per refresh, up to 144 a second).
            assertTrue("$hz Hz: $callbacks callbacks for ${sent.size} frames", callbacks <= 2 * sent.size)
        }
        // Battery saver's 20 fps on a 120 Hz screen: was 6 wake-ups per frame.
        val (saverCallbacks, saverSent) = run(20, 1000 / 120.0, 10_000.0)
        assertEquals(200.0, saverSent.size.toDouble(), 10.0)
        assertTrue("$saverCallbacks for ${saverSent.size}", saverCallbacks <= 2 * saverSent.size)
    }

    @Test
    fun framesStayEvenlySpacedWhenTheMainThreadIsALittleLate() {
        for (hz in listOf(60.0, 90.0, 120.0, 144.0)) {
            val vsync = 1000 / hz
            val (_, sent) = run(30, vsync, 5_000.0, lateMs = 4.0)
            for (i in 1 until sent.size) {
                val gap = sent[i] - sent[i - 1]
                assertTrue("$hz Hz gap $gap", gap < 1000.0 / 30 - 2 + vsync)
            }
        }
    }

    @Test
    fun knowingTheRefreshRateItWakesOncePerFrameDrawn() {
        for (hz in listOf(60.0, 90.0, 120.0, 144.0)) {
            val vsync = 1000 / hz
            val (callbacks, sent) = run(30, vsync, 10_000.0, reportedMs = vsync)
            assertEquals("$hz Hz sends", 300.0, sent.size.toDouble(), 12.0)
            // One frame callback per frame drawn: 30 a second, not 60 (120 Hz) or 120 (no sleep).
            assertEquals("$hz Hz: $callbacks callbacks for ${sent.size} frames", sent.size.toDouble(), callbacks.toDouble(), 1.0)
        }
        val (saverCallbacks, saverSent) = run(20, 1000 / 120.0, 10_000.0, reportedMs = 1000 / 120.0)
        assertEquals(200.0, saverSent.size.toDouble(), 10.0)
        assertEquals(saverSent.size.toDouble(), saverCallbacks.toDouble(), 1.0)
    }

    @Test
    fun knowingTheRefreshRateDrawsOnTheSameRefreshesAsWithout() {
        for (hz in listOf(60.0, 90.0, 120.0, 144.0)) {
            val vsync = 1000 / hz
            for (fps in listOf(30, 20)) {
                val (_, without) = run(fps, vsync, 5_000.0)
                val (_, with) = run(fps, vsync, 5_000.0, reportedMs = vsync)
                assertEquals("$hz Hz $fps fps", without, with)
            }
        }
    }

    @Test
    fun aLateWakeUpOrAWrongRefreshRateCostsACallbackNotAFrame() {
        for (hz in listOf(60.0, 90.0, 120.0)) {
            val vsync = 1000 / hz
            // The main thread up to 5 ms late out of every sleep: still every frame on time.
            val (_, late) = run(30, vsync, 5_000.0, reportedMs = vsync, overshootMs = 5.0)
            val (_, onTime) = run(30, vsync, 5_000.0, reportedMs = vsync)
            assertEquals("$hz Hz late wake-ups", onTime, late)
            // A display that says another rate than it runs at: the cap and the spacing hold, two callbacks a frame at most.
            for (said in listOf(60.0, 90.0, 120.0, 144.0)) {
                val (callbacks, sent) = run(30, vsync, 10_000.0, reportedMs = 1000 / said)
                assertEquals("$hz Hz said $said", 300.0, sent.size.toDouble(), 12.0)
                assertTrue("$hz Hz said $said: $callbacks for ${sent.size}", callbacks <= 2 * sent.size)
                for (i in 1 until sent.size) assertTrue("$hz Hz said $said gap", sent[i] - sent[i - 1] < 1000.0 / 30 - 2 + vsync)
            }
        }
    }

    @Test
    fun anUnknownRefreshRateFallsBackToTheMargin() {
        assertEquals(FramePacing.idleMs(3, 31), FramePacing.idleMs(3, 31, 0.0))
        assertEquals(FramePacing.idleMs(3, 31), FramePacing.idleMs(3, 31, Double.NaN))
        assertEquals(0.0, FramePacing.refreshMs(null), 0.0)
        assertEquals(0.0, FramePacing.refreshMs(0f), 0.0)
        assertEquals(1000 / 120.0, FramePacing.refreshMs(120f), 1e-9)
        // 30 fps on 120 Hz: due 33.3 ms after the last frame, woken 1.5 ms after the refresh at 25 ms.
        assertEquals(24L, FramePacing.idleMs(2, 31, 1000 / 120.0))
        // On 60 Hz: woken just after the refresh at 16.7 ms.
        assertEquals(16L, FramePacing.idleMs(2, 31, 1000 / 60.0))
        assertEquals(0L, FramePacing.idleMs(30, 31, 1000 / 120.0))
    }

    @Test
    fun itNeverSleepsPastAFrameThatIsDue() {
        assertEquals(0L, FramePacing.idleMs(31, 31))
        assertEquals(0L, FramePacing.idleMs(40, 31))
        assertEquals(31L - FramePacing.MARGIN_MS, FramePacing.idleMs(0, 31))
        assertEquals(48L - 5 - FramePacing.MARGIN_MS, FramePacing.idleMs(5, 48))
    }
}
