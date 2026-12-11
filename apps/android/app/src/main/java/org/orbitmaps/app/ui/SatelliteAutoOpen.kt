package org.orbitmaps.app.ui

/**
 * The satellite panel opens by itself once, when a real trip starts (guidance on the phone's GPS,
 * not a simulated drive), and then closes itself like a panel opened from the chip
 * ([CloseCountdown]: a touch starts the count again; with TalkBack on it waits for the user).
 *
 * It is armed by the trip's start ([onTripStart], in the view model, so it outlives the drive
 * screen) and taken once by the drive screen ([take]): a reroute, "Go there instead", the app
 * coming back to the front, the mini-map window opening out again, or a panel the user closed
 * never bring it back. A start the drive screen does not see within [WINDOW_MS] (a trip started
 * from the car screen with the phone put away) does not open it later, in the middle of the trip.
 *
 * Main thread only. No timer of its own: the panel's countdown is the one that closes it.
 */
class SatelliteAutoOpen {
    /** When the trip whose panel has not opened yet started (elapsed ms), null when there is none. */
    private var armedAtMs: Long? = null

    /** A new trip starts at [nowMs]: armed for a real one, cleared for a simulated one. */
    fun onTripStart(simulating: Boolean, nowMs: Long) {
        armedAtMs = if (simulating) null else nowMs
    }

    /** Whether the panel should open now, at [nowMs]; true at most once per trip start. */
    fun take(nowMs: Long): Boolean {
        val at = armedAtMs ?: return false
        armedAtMs = null
        return nowMs - at in 0..WINDOW_MS
    }

    companion object {
        /** A trip start older than this when the drive screen first sees it no longer opens the panel. */
        const val WINDOW_MS = 30_000L
    }
}
