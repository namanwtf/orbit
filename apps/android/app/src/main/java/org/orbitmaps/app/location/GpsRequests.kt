package org.orbitmaps.app.location

/**
 * Orbit's own GPS requests, counted in memory for this run of the app (never stored, never sent):
 * how many were registered, changed in place and removed, since when the GPS has had at least one of
 * them without a break, and when a GPS fix last reached Orbit. The No GPS bar's status line reads it
 * (ui/NoGpsBar: "searching 3 min"), and so do the emulator tests (no GPS request dropped while the
 * position turns old and current again). Counting is a few integer updates per request and one per fix.
 */
object GpsRequests {
    /**
     * The counts behind [GpsRequests] (pure, unit-tested). Each request is known by its key (the
     * listener): registering a key already held is a change in place ([retunes]), not a new request.
     * Times are on a monotonic clock (ms).
     */
    class Ledger {
        private val held = HashSet<Any>()

        /** New GPS requests registered (a listener not held before). */
        var starts = 0
            private set

        /** Requests changed in place (the same listener registered again: a new interval). */
        var retunes = 0
            private set

        /** Requests removed. */
        var removals = 0
            private set

        /** Times the GPS was left with no request from Orbit at all (the engine may stop then). */
        var stops = 0
            private set

        /** Since when at least one request has been held without a break, or null with none. */
        var activeSinceMs: Long? = null
            private set

        /** When a GPS fix last reached Orbit (any of its requests), or null before the first. */
        var lastFixAtMs: Long? = null
            private set

        /** Requests held now. */
        val active: Int get() = held.size

        fun requested(key: Any, nowMs: Long) {
            if (key in held) {
                retunes++
                return
            }
            if (held.isEmpty()) activeSinceMs = nowMs
            held += key
            starts++
        }

        fun removed(key: Any) {
            if (!held.remove(key)) return
            removals++
            if (held.isEmpty()) {
                stops++
                activeSinceMs = null
            }
        }

        fun fix(nowMs: Long) {
            lastFixAtMs = nowMs
        }

        fun counts(): Counts = Counts(starts, retunes, removals, stops, active, activeSinceMs, lastFixAtMs)
    }

    /** A copy of the counts at one moment. */
    data class Counts(
        val starts: Int,
        val retunes: Int,
        val removals: Int,
        val stops: Int,
        val active: Int,
        val activeSinceMs: Long?,
        val lastFixAtMs: Long?,
    )

    private val ledger = Ledger()

    fun requested(key: Any, nowMs: Long) = synchronized(ledger) { ledger.requested(key, nowMs) }

    fun removed(key: Any) = synchronized(ledger) { ledger.removed(key) }

    fun fix(nowMs: Long) = synchronized(ledger) { ledger.fix(nowMs) }

    fun counts(): Counts = synchronized(ledger) { ledger.counts() }
}
