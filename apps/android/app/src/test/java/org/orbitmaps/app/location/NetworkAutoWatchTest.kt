package org.orbitmaps.app.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.location.NetworkFix.Outcome
import org.orbitmaps.app.location.PositionAge.Stamp

/** The "No GPS yet" bar and Always over time: one scheduled check at a time, never a ticking timer. */
class NetworkAutoWatchTest {
    private var now = 10_000_000L
    private val pending = mutableListOf<Pair<Long, () -> Unit>>()
    private var offered = true
    private var ready = true
    private val asks = mutableListOf<Long>()
    private var cancels = 0
    private var askStarts = true

    private val watch = NetworkAutoWatch(
        now = { now },
        schedule = { ms, action ->
            val entry = (now + ms) to action
            pending.add(entry)
            val cancel: () -> Unit = { pending.remove(entry) }
            cancel
        },
        offered = { offered },
        ready = { ready },
        ask = { asks.add(now); askStarts },
        cancel = { cancels++ },
    )

    /** Moves the clock to [t], running what comes due on the way. */
    private fun advanceTo(t: Long) {
        while (true) {
            val next = pending.minByOrNull { it.first } ?: break
            if (next.first > t) break
            pending.remove(next)
            now = next.first
            next.second()
        }
        now = t
    }

    private fun after(ms: Long) = advanceTo(now + ms)

    /** A GPS fix taken [agoMs] before now (wall-clock stamps are only compared, never read as the monotonic clock). */
    private fun gps(agoMs: Long = 0) = Stamp(now - agoMs, 5f, live = true)

    private fun network() = Stamp(now, 150f, live = false)

    @Test
    fun theBarComesAfterTheGraceWithOneCheckAndGoesWithAGpsFix() {
        watch.watch(true)
        watch.position(null, old = false)
        assertEquals(NoGpsBar.Hidden, watch.bar.value)
        assertEquals(1, pending.size)
        assertEquals(now + NetworkAuto.SEARCH_GRACE_MS, pending.single().first)
        after(19_999)
        assertEquals(NoGpsBar.Hidden, watch.bar.value)
        after(1)
        assertEquals(NoGpsBar.Offer(null), watch.bar.value)
        // Waiting, Always off: nothing scheduled, nothing asked.
        assertTrue(pending.isEmpty())
        after(10 * 60_000)
        assertTrue(asks.isEmpty())
        watch.position(gps(), old = false)
        assertEquals(NoGpsBar.Hidden, watch.bar.value)
        assertTrue(pending.isEmpty())
    }

    @Test
    fun theDotTurningGreyAfterTheGraceShowsTheBarAtOnce() {
        watch.watch(true)
        val fix = gps()
        watch.position(fix, old = false)
        assertTrue(pending.isEmpty())
        after(60_000)
        watch.position(fix, old = true)
        assertEquals(NoGpsBar.Offer(fix.timeMs), watch.bar.value)
    }

    @Test
    fun showMyPositionShowsTheBarAtOnceEvenAfterClose() {
        watch.watch(true)
        watch.position(gps(16 * 3_600_000L), old = true)
        assertEquals(NoGpsBar.Hidden, watch.bar.value)
        watch.locateTapped(oldOrMissing = true)
        assertTrue(watch.bar.value is NoGpsBar.Offer)
        watch.dismiss()
        assertEquals(NoGpsBar.Hidden, watch.bar.value)
        // × holds while the position stays old...
        after(5 * 60_000)
        watch.position(gps(16 * 3_600_000L), old = true)
        assertEquals(NoGpsBar.Hidden, watch.bar.value)
        // ...until a tap,
        watch.locateTapped(oldOrMissing = true)
        assertTrue(watch.bar.value is NoGpsBar.Offer)
        watch.dismiss()
        // or a current GPS fix and then an old position again.
        val fix = gps()
        watch.position(fix, old = false)
        assertEquals(NoGpsBar.Hidden, watch.bar.value)
        after(60_000)
        watch.position(fix, old = true)
        assertEquals(NoGpsBar.Offer(fix.timeMs), watch.bar.value)
    }

    @Test
    fun alwaysAsksAtOnceThenOnceAMinuteAndStopsWithTheFirstGpsFix() {
        watch.settings(always = true, privateMode = false)
        watch.watch(true)
        watch.position(null, old = false)
        // The grace first: nothing yet.
        after(19_000)
        assertTrue(asks.isEmpty())
        after(1_000)
        assertEquals(listOf(now), asks)
        assertEquals(1, watch.autoAsks.value)
        assertEquals(1, pending.size)
        assertEquals(now + 60_000, pending.single().first)
        // The network's position is shown: the label, and the next request a minute after the last.
        watch.position(network(), old = false)
        assertEquals(NoGpsBar.Rough(150f), watch.bar.value)
        after(59_999)
        assertEquals(1, asks.size)
        after(1)
        assertEquals(2, asks.size)
        after(60_000)
        assertEquals(3, asks.size)
        assertEquals(3, watch.autoAsks.value)
        // The first GPS fix: nothing more is scheduled or asked.
        watch.position(gps(), old = false)
        assertTrue(pending.isEmpty())
        after(10 * 60_000)
        assertEquals(3, asks.size)
    }

    @Test
    fun aTapCountsForTheMinute() {
        watch.watch(true)
        watch.position(gps(5 * 60_000), old = true)
        after(NetworkAuto.SEARCH_GRACE_MS)
        // Always: its one request now (the view model asks it), then the setting on.
        watch.userAsked()
        watch.settings(always = true, privateMode = false)
        assertTrue(asks.isEmpty())
        assertEquals(now + 60_000, pending.single().first)
        after(60_000)
        assertEquals(1, asks.size)
    }

    @Test
    fun aRequestThatCannotStartStillWaitsTheMinute() {
        askStarts = false
        watch.settings(always = true, privateMode = false)
        watch.watch(true)
        watch.position(null, old = false)
        after(NetworkAuto.SEARCH_GRACE_MS)
        assertEquals(1, asks.size)
        assertEquals(0, watch.autoAsks.value)
        assertEquals(now + 60_000, pending.single().first)
    }

    @Test
    fun privateModeStopsAtOnceAndHidesTheBar() {
        watch.settings(always = true, privateMode = false)
        watch.watch(true)
        watch.position(null, old = false)
        after(NetworkAuto.SEARCH_GRACE_MS)
        assertEquals(1, asks.size)
        watch.position(network(), old = false)
        watch.settings(always = true, privateMode = true)
        assertEquals(1, cancels)
        assertTrue(pending.isEmpty())
        assertEquals(NoGpsBar.Hidden, watch.bar.value)
        after(10 * 60_000)
        assertEquals(1, asks.size)
        // Off again: asks again (a minute after the last).
        watch.settings(always = true, privateMode = false)
        assertEquals(1, pending.size)
        after(0)
        assertEquals(2, asks.size)
    }

    @Test
    fun leavingTheMapCancelsAndTheGraceStartsAgainOnReturn() {
        watch.settings(always = true, privateMode = false)
        watch.watch(true)
        watch.position(gps(5 * 60_000), old = true)
        after(NetworkAuto.SEARCH_GRACE_MS)
        assertEquals(1, asks.size)
        // Background, navigating, a free drive or another screen: nothing runs.
        watch.watch(false)
        assertEquals(1, cancels)
        assertTrue(pending.isEmpty())
        assertEquals(NoGpsBar.Hidden, watch.bar.value)
        after(10 * 60_000)
        assertEquals(1, asks.size)
        watch.watch(true)
        assertEquals(now + NetworkAuto.SEARCH_GRACE_MS, pending.single().first)
        after(NetworkAuto.SEARCH_GRACE_MS)
        assertEquals(2, asks.size)
    }

    @Test
    fun withoutANetworkLocationNothingShowsAndAlwaysWaitsWhileItIsOff() {
        watch.watch(true)
        offered = false
        watch.position(null, old = false)
        after(NetworkAuto.SEARCH_GRACE_MS)
        assertEquals(NoGpsBar.Hidden, watch.bar.value)
        offered = true
        ready = false
        watch.settings(always = true, privateMode = false)
        // Always waits; the offer stays, and Once says the network location is off.
        assertEquals(NoGpsBar.Offer(null), watch.bar.value)
        assertTrue(pending.isEmpty())
        assertTrue(asks.isEmpty())
    }

    @Test
    fun askingShowsOnTheBar() {
        watch.watch(true)
        watch.position(null, old = false)
        watch.locateTapped(oldOrMissing = true)
        watch.asking(true)
        assertEquals(NoGpsBar.Asking(null), watch.bar.value)
        watch.asking(false)
        assertEquals(NoGpsBar.Offer(null), watch.bar.value)
    }

    @Test
    fun theMapMovesByItselfOnlyForTheFirstPositionOfAStretchUnlessMoved() {
        watch.settings(always = true, privateMode = false)
        watch.watch(true)
        watch.position(null, old = false)
        after(NetworkAuto.SEARCH_GRACE_MS)
        assertTrue(watch.mayFocus(Outcome.SHOW, byUser = false))
        assertFalse(watch.mayFocus(Outcome.SHOW, byUser = false))
        // A tap always goes there.
        assertTrue(watch.mayFocus(Outcome.SHOW, byUser = true))
        // A GPS fix ends the stretch; the next one may go there again, unless the map was moved.
        watch.position(gps(), old = false)
        watch.position(gps(), old = true)
        watch.panned()
        assertFalse(watch.mayFocus(Outcome.SHOW, byUser = false))
        // "Show my position" put the map back on the position.
        watch.locateTapped(oldOrMissing = true)
        assertTrue(watch.mayFocus(Outcome.SHOW, byUser = false))
        assertFalse(watch.mayFocus(Outcome.NOT_BETTER, byUser = true))
    }
}
