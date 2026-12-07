package org.orbitmaps.app.nav

/**
 * When a position off the route asks Ferrostar for a new route (its route deviation handler).
 *
 * Ferrostar asks for a new route on the first position it finds off the route. One stray GPS
 * fix (a reflection between tall buildings) then replaces the route and cuts the prompt being
 * spoken. Here a reroute needs the car to stay off the route: [REQUIRED_FIXES] positions in a
 * row, or two in a row at least [REQUIRED_MS] apart (a fix every 2 s on foot).
 *
 * A session starts from the last position Ferrostar saw, which can be where the previous trip
 * ended: that position is checked before the first fix of the new trip arrives and never
 * counts ([startSession], [onFix]). Off the step but still on the route
 * (`DeviationKind.OffStepOnRoute`) never reroutes.
 *
 * Ferrostar only asks while positions are off the route, so a fix that is back on it shows up
 * here as a gap in the fix count, and the count starts again.
 *
 * Thread-safe: fixes arrive on Ferrostar's location coroutine, sessions start on the main thread.
 */
class RerouteGate(private val clockMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    /** Positions handed to Ferrostar in this session. */
    private var fixes = 0L
    /** The fix count at the last off-route position, -1 for none. */
    private var lastOffFix = -1L
    private var streak = 0
    private var offSinceMs = 0L

    /** A trip starts (or starts again on a new route): nothing counts from before. */
    @Synchronized
    fun startSession() {
        fixes = 0
        lastOffFix = -1
        streak = 0
    }

    /** A position is handed to Ferrostar (before it checks it against the route). */
    @Synchronized
    fun onFix() {
        fixes++
    }

    /**
     * Ferrostar found the position just handed over off the route; true asks for a new route.
     * [completelyOffRoute] is false when the position is only off the current step.
     */
    @Synchronized
    fun shouldReroute(completelyOffRoute: Boolean): Boolean {
        if (!completelyOffRoute) return false
        // The position the session started from, before any fix of this trip.
        if (fixes == 0L) return false
        val now = clockMs()
        if (lastOffFix >= 0 && fixes == lastOffFix + 1) {
            streak++
        } else if (fixes != lastOffFix) {
            streak = 1
            offSinceMs = now
        }
        lastOffFix = fixes
        val reroute = streak >= REQUIRED_FIXES || (streak >= 2 && now - offSinceMs >= REQUIRED_MS)
        if (reroute) {
            lastOffFix = -1
            streak = 0
        }
        return reroute
    }

    companion object {
        /** Positions in a row off the route that ask for a new route. */
        const val REQUIRED_FIXES = 3

        /** Or this long off the route, over at least two positions in a row. */
        const val REQUIRED_MS = 3_000L
    }
}
