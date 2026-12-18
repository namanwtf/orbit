package org.orbitmaps.app.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

/**
 * The browse map's slow-while-parked interval (location/BrowseStill): the pure decision the view model
 * makes from an anchor fix and the time a move was last seen. 5 s/10 s is the normal rate, 30 s the
 * widened one; times are a monotonic clock in ms.
 */
class BrowseStillTest {
    private val normal = 5_000L
    private val still = 30_000L
    private val here = LngLat(77.3910, 28.5355)

    @Test
    fun stillForTwoMinutesWithAFixWidens() {
        val lastMove = 1_000_000L
        val now = lastMove + BrowseStill.STILL_AFTER_MS
        assertTrue(BrowseStill.isStill(hasPosition = true, lastMoveMs = lastMove, nowMs = now))
        assertEquals(still, BrowseStill.interval(hasPosition = true, lastMoveMs = lastMove, nowMs = now, normalMs = normal, stillMs = still))
    }

    @Test
    fun movedWithinTwoMinutesStaysFast() {
        val lastMove = 1_000_000L
        val now = lastMove + BrowseStill.STILL_AFTER_MS - 1L
        assertFalse(BrowseStill.isStill(hasPosition = true, lastMoveMs = lastMove, nowMs = now))
        assertEquals(normal, BrowseStill.interval(hasPosition = true, lastMoveMs = lastMove, nowMs = now, normalMs = normal, stillMs = still))
    }

    @Test
    fun noFixYetStaysFast() {
        // No position and no move seen: acquisition must stay fast, so never widen.
        assertFalse(BrowseStill.isStill(hasPosition = false, lastMoveMs = null, nowMs = 9_000_000L))
        assertEquals(normal, BrowseStill.interval(hasPosition = false, lastMoveMs = null, nowMs = 9_000_000L, normalMs = normal, stillMs = still))
        // A move was seen long ago but there is still no shown position: still fast.
        assertFalse(BrowseStill.isStill(hasPosition = false, lastMoveMs = 1_000L, nowMs = 9_000_000L))
        assertEquals(normal, BrowseStill.interval(hasPosition = false, lastMoveMs = 1_000L, nowMs = 9_000_000L, normalMs = normal, stillMs = still))
    }

    @Test
    fun theSaverRateIsWidenedTheSameWay() {
        val saver = 10_000L
        val lastMove = 1_000_000L
        assertEquals(saver, BrowseStill.interval(hasPosition = true, lastMoveMs = lastMove, nowMs = lastMove + 60_000L, normalMs = saver, stillMs = still))
        assertEquals(still, BrowseStill.interval(hasPosition = true, lastMoveMs = lastMove, nowMs = lastMove + BrowseStill.STILL_AFTER_MS, normalMs = saver, stillMs = still))
    }

    @Test
    fun aMoveIsOnlyBeyondTheRadius() {
        val near = LngLat(77.39110, 28.5355) // about 10 m
        val far = LngLat(77.39130, 28.5355) // about 20 m
        assertFalse("10 m from the anchor is jitter standing still", BrowseStill.moved(here, near))
        assertTrue("well beyond the radius is a move", BrowseStill.moved(here, far))
    }
}
