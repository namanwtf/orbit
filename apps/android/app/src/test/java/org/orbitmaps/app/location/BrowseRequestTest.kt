package org.orbitmaps.app.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.location.BrowseRequest.Change
import org.orbitmaps.app.location.PositionAge.Stamp

/**
 * The browse map's one GPS request (location/BrowseRequest): sequences replayed through the decision
 * the view model makes, with the real old-position watch (StaleWatch) on a fake clock, counting GPS
 * request registrations ([GpsRequests.Ledger]). The rule before (the request dropped and registered
 * again whenever the shown position turned old or current) is replayed beside it for the numbers.
 */
class BrowseRequestTest {
    @Test
    fun startsOnceKeepsAndRetunesInPlace() {
        assertEquals(Change.START, BrowseRequest.change(running = false, runningIntervalMs = 0L, intervalMs = 5_000L))
        assertEquals(Change.START, BrowseRequest.change(running = false, runningIntervalMs = 5_000L, intervalMs = 5_000L))
        assertEquals(Change.KEEP, BrowseRequest.change(running = true, runningIntervalMs = 5_000L, intervalMs = 5_000L))
        assertEquals(Change.RETUNE, BrowseRequest.change(running = true, runningIntervalMs = 5_000L, intervalMs = 10_000L))
        assertEquals(Change.RETUNE, BrowseRequest.change(running = true, runningIntervalMs = 10_000L, intervalMs = 5_000L))
    }

    @Test
    fun sameSpotSkipsJitterOnlyUnderACurrentGpsFix() {
        val f = SameSpot()
        val here = LngLat(77.3910, 28.5355)
        val near = LngLat(77.39102, 28.53551) // about 2 m
        val away = LngLat(77.39110, 28.5355) // about 10 m
        assertTrue("the first fix always goes on", f.pass(here, shownIsCurrentGps = true))
        assertFalse("2 m from the last, a current GPS fix shown: skipped", f.pass(near, shownIsCurrentGps = true))
        assertTrue("an old position shown: every fix goes on, even at the same spot", f.pass(near, shownIsCurrentGps = false))
        assertFalse(f.pass(near, shownIsCurrentGps = true))
        assertTrue("10 m on: goes on", f.pass(away, shownIsCurrentGps = true))
        // Compared with the last fix that went on (the platform's filter did the same), not the first.
        assertFalse(f.pass(LngLat(77.39111, 28.5355), shownIsCurrentGps = true))
        f.reset()
        assertTrue("browsing starts afresh: the next fix goes on", f.pass(LngLat(77.39111, 28.5355), shownIsCurrentGps = true))
    }

    @Test
    fun ledgerCountsStartsRetunesAndStops() {
        val l = GpsRequests.Ledger()
        val a = Any()
        val b = Any()
        l.requested(a, 1_000L)
        assertEquals(1_000L, l.activeSinceMs)
        l.requested(a, 2_000L)
        assertEquals("the same listener again is a change in place", 1, l.retunes)
        l.requested(b, 3_000L)
        l.removed(a)
        assertEquals("another request still held: no stop, the search goes on", 0, l.stops)
        assertEquals(1_000L, l.activeSinceMs)
        l.removed(b)
        l.removed(b)
        assertEquals(1, l.stops)
        assertEquals(2, l.removals)
        assertEquals(null, l.activeSinceMs)
        l.fix(9_000L)
        assertEquals(GpsRequests.Counts(starts = 2, retunes = 1, removals = 2, stops = 1, active = 0, activeSinceMs = null, lastFixAtMs = 9_000L), l.counts())
    }

    // ---- Sequences ------------------------------------------------------------------------------------

    /**
     * The view model's browse wiring on a fake clock: [legacy] is the rule before (stale ↔ current flips
     * re-ran updateBrowseLocation, which dropped and registered the request again when "every fix"
     * changed), otherwise [BrowseRequest.change]. Positioner resets and cache reads are counted too.
     */
    private class Browse(val legacy: Boolean) {
        var now = 1_800_000_000_000L
        private val pending = mutableListOf<Pair<Long, () -> Unit>>()
        val ledger = GpsRequests.Ledger()
        var resets = 0
        var cacheReads = 0
        private var running = false
        private var interval = 0L
        private var everyFix = false
        private var key: Any? = null
        private var lastStale = false

        var onMap = true
        var foreground = true
        var saver = false
        var hasPosition = false

        val watch: StaleWatch = StaleWatch(
            now = { now },
            schedule = { ms, action ->
                val entry = (now + ms) to action
                pending.add(entry)
                val cancel: () -> Unit = { pending.remove(entry) }
                cancel
            },
            onChange = { _, _ -> flipped() },
        )

        private fun flipped() {
            val s = watch.stale.value
            if (s == lastStale) return
            lastStale = s
            // Before: AppViewModel collected positionStale and re-ran updateBrowseLocation on each flip.
            if (legacy) update()
        }

        fun update() {
            val want = GpsLocationProvider.browseWanted(foreground, navigating = false, hasPermission = true, onMap = onMap, hasPosition = hasPosition)
            if (!want) {
                if (running) ledger.removed(key!!)
                running = false
                watch.watch(false)
                return
            }
            val iv = if (saver) GpsLocationProvider.BROWSE_SAVER_INTERVAL_MS else GpsLocationProvider.BROWSE_INTERVAL_MS
            if (legacy) {
                val ef = watch.stale.value
                if (running && interval == iv && everyFix == ef) return
                // The old job's request went (its cancellation ran first), then the new job's.
                if (running) ledger.removed(key!!)
                start(iv)
                everyFix = ef
            } else {
                when (BrowseRequest.change(running, interval, iv)) {
                    Change.KEEP -> return
                    Change.RETUNE -> {
                        interval = iv
                        ledger.requested(key!!, now)
                        return
                    }
                    Change.START -> start(iv)
                }
            }
            watch.watch(true)
        }

        private fun start(iv: Long) {
            key = Any()
            ledger.requested(key!!, now)
            running = true
            interval = iv
            resets++
            cacheReads++
        }

        /** A fix shown on the browse map: the GPS's own ([live]) or one heard passively, cached or from the network. */
        fun fix(live: Boolean, accuracyM: Float = if (live) 5f else 150f) {
            val stamp = Stamp(now, accuracyM, live)
            if (!live && !PositionAge.prefer(watch.newest, stamp, now)) return
            watch.note(stamp)
            if (!hasPosition) {
                hasPosition = true
                update()
            }
        }

        fun advanceTo(t: Long) {
            while (true) {
                val next = pending.minByOrNull { it.first } ?: break
                if (next.first > t) break
                pending.remove(next)
                now = next.first
                next.second()
            }
            now = t
        }

        fun advance(ms: Long) = advanceTo(now + ms)
    }

    /** Both rules over the same [script]; returns (before, after). */
    private fun replay(script: (Browse) -> Unit): Pair<Browse, Browse> = Browse(legacy = true).also(script) to Browse(legacy = false).also(script)

    /** The flight-and-airport case: one GPS fix, then 30 min without; another app's network fix heard every 70 s. */
    private fun indoorsWithPassiveFixes(b: Browse) {
        b.update()
        b.fix(live = true)
        repeat(25) {
            b.advance(70_000L)
            b.fix(live = false)
        }
        b.advance(60_000L)
    }

    @Test
    fun passiveFixesWhileTheGpsSearchesNeverRestartIt() {
        val (before, after) = replay(::indoorsWithPassiveFixes)
        // Each passive fix made the old dot current and a minute later it was old again: two restarts per fix,
        // 51 restarts (52 requests) in the 30 minutes.
        assertEquals(52, before.ledger.starts)
        assertEquals(51, before.ledger.stops)
        assertEquals(52, before.resets)
        // Now: the one request of the start, never dropped; the positioner and the cache only at the start.
        assertEquals(1, after.ledger.starts)
        assertEquals(0, after.ledger.removals)
        assertEquals(0, after.ledger.stops)
        assertEquals(1, after.ledger.active)
        assertEquals("the search time counts from the start, through every flip", 1_800_000_000_000L, after.ledger.activeSinceMs)
        assertEquals(1, after.resets)
        assertEquals(1, after.cacheReads)
    }

    /** Always on: GPS searching, a network position asked every minute (answered 2 s later), for 20 min. */
    private fun alwaysNetworkEveryMinute(b: Browse) {
        b.update()
        b.fix(live = true)
        b.advance(60_000L)
        repeat(20) {
            b.advance(2_000L)
            b.fix(live = false)
            b.advance(58_000L)
        }
        b.advance(5_000L)
    }

    @Test
    fun alwaysNetworkPositionsNeverRestartTheGps() {
        val (before, after) = replay(::alwaysNetworkEveryMinute)
        assertEquals(42, before.ledger.starts)
        assertEquals(41, before.ledger.stops)
        assertEquals(1, after.ledger.starts)
        assertEquals(0, after.ledger.stops)
        assertEquals(0, after.ledger.retunes)
    }

    @Test
    fun theGpsBackAfterAnOldPositionChangesNothing() {
        val (before, after) = replay { b ->
            b.update()
            b.fix(live = true)
            b.advance(5 * 60_000L)
            b.fix(live = true)
            b.advance(5_000L)
            b.fix(live = true)
        }
        // Old (a restart to take every fix) and current again (a restart back to 5 m): two before.
        assertEquals(3, before.ledger.starts)
        assertEquals(1, after.ledger.starts)
        assertEquals(0, after.ledger.stops)
    }

    @Test
    fun batterySaverRetunesInPlaceWithNoGap() {
        val (before, after) = replay { b ->
            b.update()
            b.fix(live = true)
            b.saver = true
            b.update()
            b.advance(30_000L)
            b.saver = false
            b.update()
        }
        assertEquals("before: a new request each time, the GPS left without one in between", 2, before.ledger.stops)
        assertEquals(1, after.ledger.starts)
        assertEquals(2, after.ledger.retunes)
        assertEquals("never a moment without the request", 0, after.ledger.stops)
        assertEquals(1, after.ledger.active)
        assertEquals(1, after.resets)
    }

    @Test
    fun theFirstPositionAndOtherCallsOnTheMapChangeNothing() {
        val (_, after) = replay { b ->
            b.update()
            b.update()
            b.fix(live = true)
            // Recording started or stopped, the screen redrawn, "Show my position": updateBrowseLocation again.
            repeat(5) { b.update() }
        }
        assertEquals(1, after.ledger.starts)
        assertEquals(0, after.ledger.removals)
    }

    @Test
    fun leavingTheMapOrTheScreenStillStopsTheGps() {
        val (before, after) = replay { b ->
            b.update()
            b.fix(live = true)
            // Settings with a position known: off, as before (GpsLocationProvider.browseWanted).
            b.onMap = false
            b.update()
            b.onMap = true
            b.update()
            // Orbit in the background, not recording: off.
            b.foreground = false
            b.update()
            b.foreground = true
            b.update()
        }
        assertEquals(before.ledger.starts, after.ledger.starts)
        assertEquals(3, after.ledger.starts)
        assertEquals(2, after.ledger.stops)
        assertEquals(1, after.ledger.active)
        // A real start of browsing still starts the positioning afresh and reads the cache.
        assertEquals(3, after.resets)
        assertEquals(3, after.cacheReads)
    }
}
