package org.orbitmaps.app.ui

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The turn card's countdown glide (ui/CountdownEase) on a fake UI clock: how many
 * times the bar is redrawn per fix on a 60 Hz and a 120 Hz display.
 */
class CountdownEaseTest {
    /** A UI clock whose frames come every [vsyncUs] microseconds; delays move it on. */
    private class Clock(val vsyncUs: Long) {
        var nowUs = 0L

        fun frame(): Long {
            nowUs = (nowUs / vsyncUs + 1) * vsyncUs
            return nowUs / 1000
        }

        fun advance(ms: Long) {
            nowUs += ms * 1000
        }
    }

    private class Run(val values: List<Float>, val timesMs: List<Long>)

    private fun glide(from: Float, to: Float, durationMs: Int, vsyncUs: Long): Run {
        val clock = Clock(vsyncUs)
        val values = ArrayList<Float>()
        val times = ArrayList<Long>()
        runBlocking {
            CountdownEase.run(from, to, durationMs, ease = { it }, frameMs = { clock.frame() }, wait = { clock.advance(it) }) {
                values.add(it)
                times.add(clock.nowUs / 1000)
            }
        }
        return Run(values, times)
    }

    @Test
    fun atMostAbout30StepsASecondWhateverTheDisplay() {
        for (vsyncUs in listOf(16_667L, 8_333L)) {
            val r = glide(0.8f, 0.7f, 420, vsyncUs)
            // A per-frame tween asks for one frame per refresh: 420 ms is 25 frames at 60 Hz, 50 at 120 Hz.
            assertTrue("${r.values.size} steps at $vsyncUs µs", r.values.size <= 420 / CountdownEase.FRAME_MS.toInt() + 1)
            // Still a glide, not a jump.
            assertTrue(r.values.size >= 5)
            // Never two steps closer than the frame gap.
            r.timesMs.zipWithNext().forEach { (a, b) -> assertTrue("$a → $b", b - a >= CountdownEase.FRAME_MS) }
        }
    }

    @Test
    fun endsExactlyOnTheFixValueAndMovesOneWay() {
        val r = glide(0.8f, 0.7f, 420, 16_667L)
        assertEquals(0.7f, r.values.last(), 0f)
        r.values.zipWithNext().forEach { (a, b) -> assertTrue("$a → $b", b <= a) }
        assertTrue(r.values.first() < 0.8f)
        // Filling up again for the next maneuver works the same way.
        val up = glide(0.05f, 1f, 420, 8_333L)
        assertEquals(1f, up.values.last(), 0f)
        up.values.zipWithNext().forEach { (a, b) -> assertTrue("$a → $b", b >= a) }
    }

    @Test
    fun reducedMotionOrNoChangeIsOneStep() {
        // "Remove animations": straight to the value, one redraw.
        val reduced = glide(0.8f, 0.7f, 0, 16_667L)
        assertEquals(listOf(0.7f), reduced.values)
        // The same value (a fix that did not move the bar): one write of an unchanged value, which redraws nothing.
        val same = glide(0.5f, 0.5f, 420, 16_667L)
        assertEquals(listOf(0.5f), same.values)
    }
}
