package org.orbitmaps.app.location

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The state behind the "No GPS yet" bar and Always ([NetworkAuto]), with one scheduled check at a time
 * and no timer that ticks: the end of the GPS's grace on the map, or the next request by itself (at
 * most every [NetworkAuto.INTERVAL_MS]). Nothing is scheduled while a current GPS fix is shown, off the
 * map, in the background, navigating or in Private mode; leaving the map or turning Private mode on
 * also cancels a request under way ([cancel]).
 *
 * [now] is a monotonic clock (ms). [schedule] runs its action after a delay (ms) and returns a function
 * that cancels it. [offered] and [ready] are read when needed (location/NetworkFix.offers, and whether
 * the phone's network location is on). [ask] starts one request by itself and says whether it started
 * (location/NetworkAsk). Call from one thread (the main thread).
 */
class NetworkAutoWatch(
    private val now: () -> Long,
    private val schedule: (delayMs: Long, action: () -> Unit) -> (() -> Unit),
    private val offered: () -> Boolean,
    private val ready: () -> Boolean,
    private val ask: () -> Boolean,
    private val cancel: () -> Unit = {},
) {
    private val _bar = MutableStateFlow<NoGpsBar>(NoGpsBar.Hidden)

    /** What the bar on the browse map shows. */
    val bar: StateFlow<NoGpsBar> = _bar.asStateFlow()

    private val _autoAsks = MutableStateFlow(0)

    /** How many requests Orbit made by itself (Always) since it started. */
    val autoAsks: StateFlow<Int> = _autoAsks.asStateFlow()

    private var watching = false
    private var watchedSince = 0L
    private var privateMode = false
    private var always = false
    private var newest: PositionAge.Stamp? = null
    private var old = false
    private var asking = false
    private var tapped = false
    private var dismissed = false
    private var lastAskAt: Long? = null
    private var stretch = false
    private var focused = false
    private var panned = false

    private var pending: (() -> Unit)? = null
    private var pendingAt = Long.MIN_VALUE

    /** Orbit is on screen on the browse map, not navigating and not in a free drive. Off cancels a request under way. */
    fun watch(on: Boolean) {
        if (watching == on) return
        watching = on
        if (on) {
            watchedSince = now()
        } else {
            tapped = false
            cancel()
        }
        update()
    }

    /** The setting (Always) and Private mode; Private mode on stops everything at once. */
    fun settings(always: Boolean, privateMode: Boolean) {
        if (this.always == always && this.privateMode == privateMode) return
        val stop = privateMode && !this.privateMode
        this.always = always
        this.privateMode = privateMode
        if (stop) cancel()
        update()
    }

    /** The newest fix behind the shown position, and whether it is old (location/StaleWatch). */
    fun position(newest: PositionAge.Stamp?, old: Boolean) {
        this.newest = newest
        this.old = old
        if (gpsCurrent()) {
            // A current GPS fix: × and the tap are over; the next old position offers again.
            dismissed = false
            tapped = false
        }
        update()
    }

    /** A network request started or ended (location/NetworkAsk). */
    fun asking(on: Boolean) {
        if (asking == on) return
        asking = on
        update()
    }

    /**
     * "Show my position": the map goes to the position (a request by itself may move it there again).
     * With the position old or missing ([oldOrMissing]) the bar shows at once, even after ×.
     */
    fun locateTapped(oldOrMissing: Boolean) {
        panned = false
        if (oldOrMissing) {
            tapped = true
            dismissed = false
        }
        update()
    }

    /** Once or Always was tapped and a request starts: it counts for the interval, and the map goes there. */
    fun userAsked() {
        lastAskAt = now()
        update()
    }

    /** × on the bar: hidden until the next old position (after a current GPS fix). */
    fun dismiss() {
        dismissed = true
        update()
    }

    /** The user dragged the map: a request by itself no longer moves it there. */
    fun panned() {
        panned = true
    }

    /**
     * Whether the map goes to the network's position after [outcome] ([NetworkAuto.focuses]); a tap
     * ([byUser]) always does. Going there counts: the next position by itself in this stretch does not.
     */
    fun mayFocus(outcome: NetworkFix.Outcome, byUser: Boolean): Boolean {
        val yes = NetworkAuto.focuses(outcome, byUser, focused, panned)
        if (yes) {
            focused = true
            panned = false
        }
        return yes
    }

    private fun gpsCurrent(): Boolean = newest?.live == true && !old

    private fun situation(): NetworkAuto.Situation {
        val base = watching && !privateMode && !gpsCurrent()
        // Read only when the bar or a request may follow: each read asks the platform.
        val offered = base && offered()
        return NetworkAuto.Situation(
            watching = watching,
            privateMode = privateMode,
            offered = offered,
            ready = offered && always && ready(),
            gpsCurrent = gpsCurrent(),
            searchedMs = if (watching) now() - watchedSince else 0L,
            tapped = tapped,
            always = always,
        )
    }

    private fun update() {
        val s = situation()
        val waiting = NetworkAuto.waiting(s)
        if (waiting && !stretch) focused = false
        stretch = waiting
        _bar.value = NetworkAuto.bar(s, newest, old, dismissed, asking)
        val delay = when {
            NetworkAuto.asksByItself(s) -> NetworkAuto.nextAskInMs(lastAskAt, now())
            else -> NetworkAuto.msUntilWaiting(s)
        }
        if (delay == null) {
            unschedule()
            return
        }
        val at = now() + delay
        if (pending != null && at == pendingAt) return
        unschedule()
        pendingAt = at
        pending = schedule(delay) {
            pending = null
            pendingAt = Long.MIN_VALUE
            due()
        }
    }

    private fun due() {
        if (NetworkAuto.asksByItself(situation()) && NetworkAuto.nextAskInMs(lastAskAt, now()) == 0L) {
            lastAskAt = now()
            if (!asking && ask()) _autoAsks.value += 1
        }
        update()
    }

    private fun unschedule() {
        pending?.invoke()
        pending = null
        pendingAt = Long.MIN_VALUE
    }
}
