package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil

class FramePacingTest {
    /**
     * The follow loop over [ms] on a display refreshing every [vsyncMs], paced as FollowGlideLoop
     * paces it: frame callbacks asked for, and the times frames went to the map.
     */
    private fun run(fps: Int, vsyncMs: Double, ms: Double, lateMs: Double = 1.0): Pair<Int, List<Double>> {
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
            // The callback ends [lateMs] after the refresh; the loop then sleeps.
            val now = frame + lateMs
            val idle = FramePacing.idleMs((now - lastSent).toLong(), minGap)
            wake = if (idle > 0) now + idle else frame + vsyncMs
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
    fun itNeverSleepsPastAFrameThatIsDue() {
        assertEquals(0L, FramePacing.idleMs(31, 31))
        assertEquals(0L, FramePacing.idleMs(40, 31))
        assertEquals(31L - FramePacing.MARGIN_MS, FramePacing.idleMs(0, 31))
        assertEquals(48L - 5 - FramePacing.MARGIN_MS, FramePacing.idleMs(5, 48))
    }
}
