package org.orbitmaps.app.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.location.NetworkFix.Outcome
import org.orbitmaps.app.location.PositionAge.Stamp

/** When the "No GPS yet" bar shows, what it shows, and when Always asks the network by itself. */
class NetworkAutoTest {
    private val now = 1_800_000_000_000L

    /** On the map, no GPS fix, searched past the grace, a network location that is on, Always off. */
    private val waiting = NetworkAuto.Situation(
        watching = true, privateMode = false, offered = true, ready = true,
        gpsCurrent = false, searchedMs = NetworkAuto.SEARCH_GRACE_MS, tapped = false, always = false,
    )

    private val old = Stamp(now - 5 * 60_000, 8f, live = true)

    @Test
    fun theGpsGetsTwentySecondsOnTheMapFirst() {
        assertEquals(20_000L, NetworkAuto.SEARCH_GRACE_MS)
        val early = waiting.copy(searchedMs = 5_000)
        assertFalse(NetworkAuto.waiting(early))
        assertEquals(15_000L, NetworkAuto.msUntilWaiting(early))
        assertTrue(NetworkAuto.waiting(waiting))
        assertNull(NetworkAuto.msUntilWaiting(waiting))
        // "Show my position" does not wait.
        assertTrue(NetworkAuto.waiting(early.copy(tapped = true)))
        assertNull(NetworkAuto.msUntilWaiting(early.copy(tapped = true)))
    }

    @Test
    fun neverWithACurrentGpsFixOffTheMapOrInPrivateMode() {
        for (s in listOf(waiting.copy(gpsCurrent = true), waiting.copy(watching = false), waiting.copy(privateMode = true))) {
            assertFalse(NetworkAuto.waiting(s))
            assertFalse(NetworkAuto.asksByItself(s.copy(always = true)))
            assertNull(NetworkAuto.msUntilWaiting(s.copy(searchedMs = 0)))
            assertEquals(NoGpsBar.Hidden, NetworkAuto.bar(s, old, old = true, dismissed = false, asking = false))
        }
    }

    @Test
    fun alwaysAsksOnlyWhileWaitingWithANetworkLocationThatIsOn() {
        assertFalse(NetworkAuto.asksByItself(waiting))
        val always = waiting.copy(always = true)
        assertTrue(NetworkAuto.asksByItself(always))
        assertFalse(NetworkAuto.asksByItself(always.copy(ready = false)))
        assertFalse(NetworkAuto.asksByItself(always.copy(offered = false)))
        assertFalse(NetworkAuto.asksByItself(always.copy(searchedMs = 19_999)))
        // Navigating or in a free drive the map is not watched; in the background neither.
        assertFalse(NetworkAuto.asksByItself(always.copy(watching = false)))
        assertFalse(NetworkAuto.asksByItself(always.copy(privateMode = true)))
        assertFalse(NetworkAuto.asksByItself(always.copy(gpsCurrent = true)))
    }

    @Test
    fun atOnceTheFirstTimeThenAtMostOnceAMinute() {
        assertEquals(60_000L, NetworkAuto.INTERVAL_MS)
        assertEquals(0L, NetworkAuto.nextAskInMs(null, now))
        assertEquals(60_000L, NetworkAuto.nextAskInMs(now, now))
        assertEquals(15_000L, NetworkAuto.nextAskInMs(now - 45_000, now))
        assertEquals(0L, NetworkAuto.nextAskInMs(now - 60_000, now))
        assertEquals(0L, NetworkAuto.nextAskInMs(now - 3_600_000, now))
    }

    @Test
    fun theBarOffersOnceAndAlwaysWithTheAgeOfTheOldPosition() {
        assertEquals(NoGpsBar.Offer(old.timeMs), NetworkAuto.bar(waiting, old, old = true, dismissed = false, asking = false))
        // No position at all.
        assertEquals(NoGpsBar.Offer(null), NetworkAuto.bar(waiting, null, old = false, dismissed = false, asking = false))
        assertEquals(NoGpsBar.Asking(old.timeMs), NetworkAuto.bar(waiting, old, old = true, dismissed = false, asking = true))
        assertEquals(NoGpsBar.Auto(old.timeMs), NetworkAuto.bar(waiting.copy(always = true), old, old = true, dismissed = false, asking = false))
        assertEquals(NoGpsBar.Offer(old.timeMs), NetworkAuto.bar(waiting.copy(always = true, ready = false), old, old = true, dismissed = false, asking = false))
        // Before the grace, after ×, and where the phone has no network location: nothing.
        assertEquals(NoGpsBar.Hidden, NetworkAuto.bar(waiting.copy(searchedMs = 1_000), old, old = true, dismissed = false, asking = false))
        assertEquals(NoGpsBar.Hidden, NetworkAuto.bar(waiting, old, old = true, dismissed = true, asking = false))
        assertEquals(NoGpsBar.Hidden, NetworkAuto.bar(waiting.copy(offered = false), old, old = true, dismissed = false, asking = false))
    }

    @Test
    fun aNetworkPositionShownIsTheQuietLabelUntilItIsOld() {
        val net = Stamp(now - 2_000, 150f, live = false)
        assertEquals(NoGpsBar.Rough(150f), NetworkAuto.bar(waiting, net, old = false, dismissed = false, asking = false))
        // Also after × and while Always asks again: it says what the dot is.
        assertEquals(NoGpsBar.Rough(150f), NetworkAuto.bar(waiting.copy(always = true), net, old = false, dismissed = true, asking = true))
        // Old: the offer again.
        assertEquals(NoGpsBar.Offer(net.timeMs), NetworkAuto.bar(waiting, net, old = true, dismissed = false, asking = false))
        // A GPS fix: nothing.
        val gps = Stamp(now, 5f, live = true)
        assertEquals(NoGpsBar.Hidden, NetworkAuto.bar(waiting.copy(gpsCurrent = true), gps, old = false, dismissed = false, asking = false))
        // Never in Private mode.
        assertEquals(NoGpsBar.Hidden, NetworkAuto.bar(waiting.copy(privateMode = true), net, old = false, dismissed = false, asking = false))
    }

    @Test
    fun theMapGoesThereAfterATapAndByItselfOnlyOncePerStretchUnlessMoved() {
        // A tap always (Once, Always), when the position is shown.
        assertTrue(NetworkAuto.focuses(Outcome.SHOW, byUser = true, focusedThisStretch = true, panned = true))
        assertFalse(NetworkAuto.focuses(Outcome.NOT_BETTER, byUser = true, focusedThisStretch = false, panned = false))
        // By itself: the first of a stretch without GPS, the map not moved since.
        assertTrue(NetworkAuto.focuses(Outcome.SHOW, byUser = false, focusedThisStretch = false, panned = false))
        assertFalse(NetworkAuto.focuses(Outcome.SHOW, byUser = false, focusedThisStretch = true, panned = false))
        assertFalse(NetworkAuto.focuses(Outcome.SHOW, byUser = false, focusedThisStretch = false, panned = true))
        assertFalse(NetworkAuto.focuses(Outcome.GPS_CURRENT, byUser = false, focusedThisStretch = false, panned = false))
    }
}
