package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.settings.SpeedWarning

class OverSpeedTest {
    private val m = OverSpeedMonitor()
    private var t = 0L

    /** One fix a second. */
    private fun fix(speed: Int, limit: Int? = 50, w: SpeedWarning = SpeedWarning.PLUS_5): OverSpeedMonitor.State {
        t += 1_000
        return m.update(speed, limit, w, t)
    }

    @Test
    fun toleranceLines() {
        assertEquals(50.0, SpeedWarning.AT_LIMIT.threshold(50), 1e-9)
        assertEquals(52.5, SpeedWarning.PLUS_5.threshold(50), 1e-9)
        assertEquals(132.0, SpeedWarning.PLUS_10.threshold(120), 1e-9)
        assertEquals(SpeedWarning.PLUS_5, SpeedWarning.DEFAULT)
        assertEquals(SpeedWarning.PLUS_10, SpeedWarning.parse("PLUS_10"))
        assertEquals(SpeedWarning.PLUS_5, SpeedWarning.parse("nonsense"))
        assertEquals(SpeedWarning.PLUS_5, SpeedWarning.parse(null))
    }

    @Test
    fun onAfterTwoFixesOverTheLineAndOffBelowTheBand() {
        assertFalse(fix(52).over) // under 52.5
        assertFalse(fix(53).over) // first fix over
        val on = fix(53)
        assertTrue(on.over)
        assertTrue(on.started)
        assertTrue(on.chime)
        // between the line and the band below it: stays on
        assertTrue(fix(52).over)
        assertTrue(fix(51).over)
        // 2 below the line (50.5): off
        assertFalse(fix(50).over)
    }

    @Test
    fun noFlickerAtTheLine() {
        // Alternating just over / just under never sets it off: two fixes in a row are needed.
        repeat(10) {
            assertFalse(fix(53).over)
            assertFalse(fix(52).over)
        }
        assertEquals(0, m.crossings)
        // Once on, wobbling at the line keeps it on: no flicker either way.
        fix(54)
        assertTrue(fix(54).over)
        repeat(10) {
            assertTrue(fix(52).over)
            assertTrue(fix(53).over)
        }
        assertEquals(1, m.crossings)
    }

    @Test
    fun aBigJumpSetsItOffAtOnce() {
        val s = fix(58) // 5.5 over the line
        assertTrue(s.over)
        assertTrue(s.chime)
    }

    @Test
    fun atTheLimitAndPlusTen() {
        assertFalse(fix(50, w = SpeedWarning.AT_LIMIT).over)
        fix(51, w = SpeedWarning.AT_LIMIT)
        assertTrue(fix(51, w = SpeedWarning.AT_LIMIT).over)
        m.reset()
        fix(55, w = SpeedWarning.PLUS_10)
        assertFalse(fix(55, w = SpeedWarning.PLUS_10).over) // 55 is the +10 % line itself
        fix(56, w = SpeedWarning.PLUS_10)
        assertTrue(fix(56, w = SpeedWarning.PLUS_10).over)
    }

    @Test
    fun oneChimePerCrossingAndAQuietGap() {
        fix(55)
        assertTrue(fix(55).chime)
        // still over: no more tones
        repeat(5) { assertFalse(fix(56).chime) }
        // back under, over again 10 s later: red again, no tone (quiet gap)
        fix(45)
        repeat(8) { fix(45) }
        fix(55)
        val again = fix(55)
        assertTrue(again.over)
        assertTrue(again.started)
        assertFalse(again.chime)
        // much later: a tone again
        fix(45)
        t += OverSpeedMonitor.CHIME_GAP_MS
        fix(55)
        assertTrue(fix(55).chime)
        assertEquals(3, m.crossings)
    }

    @Test
    fun noLimitNoWarning() {
        fix(90)
        assertTrue(fix(90).over)
        assertFalse(fix(90, limit = null).over) // the limit went away: off at once
        assertFalse(fix(90, limit = null).over)
    }

    @Test
    fun hysteresisGrowsOnFastRoads() {
        assertEquals(2.0, OverSpeedMonitor.hysteresis(50), 1e-9)
        assertEquals(2.4, OverSpeedMonitor.hysteresis(120), 1e-9)
    }

    @Test
    fun limitsInTheSpeedUnit() {
        assertEquals(50, OverSpeedMonitor.inUnit(SpeedLimit(50, "km/h"), "km/h"))
        assertEquals(48, OverSpeedMonitor.inUnit(SpeedLimit(30, "mph"), "km/h"))
        assertEquals(31, OverSpeedMonitor.inUnit(SpeedLimit(50, "km/h"), "mph"))
        assertEquals(97, SpeedWatch.shownSpeed(27.0, "km/h"))
        assertEquals(60, SpeedWatch.shownSpeed(26.8224, "mph"))
    }
}
