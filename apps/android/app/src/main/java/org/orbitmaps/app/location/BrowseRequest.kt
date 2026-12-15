package org.orbitmaps.app.location

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine

/**
 * When the browse map's GPS request changes (pure; the view model's updateBrowseLocation acts on it).
 *
 * One GPS request runs for the whole time browsing wants the position
 * (GpsLocationProvider.browseWanted). It is never dropped and asked for again because the shown
 * position turned old or current again (location/StaleWatch), because a passive, cached or network
 * position was shown, because the screen changed without browsing stopping, or because the first
 * position arrived. Each such restart used to remove Orbit's GPS request and register a new one: with
 * no other app using the GPS, Android stops the GPS engine and starts a new search, which after a long
 * journey needs minutes of uninterrupted tracking to get its first fix.
 *
 * Only a change of interval (battery saver: 5 s ↔ 10 s) changes the running request, and it is
 * changed in place ([Change.RETUNE]: the same listener registered again, which the platform replaces
 * in one step), so there is never a moment without a GPS request.
 */
object BrowseRequest {
    enum class Change {
        /** Nothing runs: start the stream (a real start of browsing: the positioner starts afresh, the cache is read). */
        START,

        /** The running request stays exactly as it is. */
        KEEP,

        /** The running request gets the new interval, replaced in place: no gap, no new search. */
        RETUNE,
    }

    /**
     * What to do while browsing wants the position: [running] whether the browse stream runs, with
     * [runningIntervalMs]; [intervalMs] the interval wanted now. Whether the shown position is old is
     * deliberately not an input.
     */
    fun change(running: Boolean, runningIntervalMs: Long, intervalMs: Long): Change = when {
        !running -> Change.START
        runningIntervalMs != intervalMs -> Change.RETUNE
        else -> Change.KEEP
    }
}

/**
 * The browse stream's distance filter, in the app instead of on the GPS request (pure).
 *
 * The browse GPS request asks for every fix (no distance filter), so it never has to be replaced when
 * the shown position turns old and the first fix at the same spot must come through. A fix within
 * [minMetres] of the last one let through is skipped before any positioning work, as the platform's
 * filter did, but only while the shown position is a current GPS fix ([pass]'s `shownIsCurrentGps`):
 * with nothing shown, an old position, or a passive, cached or network position shown, every fix
 * comes through. The filter only thins what reaches the positioning: the GPS works the same either
 * way, and the platform wakes the phone for each fix whether or not it hands it to Orbit.
 */
class SameSpot(private val minMetres: Double = MIN_METRES) {
    private var last: LngLat? = null

    /** Whether the fix at [p] goes on to the positioning; a fix that goes on becomes the one to compare with. */
    fun pass(p: LngLat, shownIsCurrentGps: Boolean): Boolean {
        val l = last
        if (!shownIsCurrentGps || l == null || haversine(l, p) >= minMetres) {
            last = p
            return true
        }
        return false
    }

    /** Browsing starts afresh: the next fix goes on whatever it is. */
    fun reset() {
        last = null
    }

    companion object {
        /** As the platform filter the browse request had: fixes a few metres apart are jitter standing still. */
        const val MIN_METRES = 5.0
    }
}
