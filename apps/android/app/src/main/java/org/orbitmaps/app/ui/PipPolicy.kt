package org.orbitmaps.app.ui

/**
 * When the activity shrinks into a floating mini-map window (Picture-in-Picture)
 * and what it draws there, kept apart from Compose and the activity so it is
 * unit-tested. The window is only ever entered while a trip is running, so
 * leaving the app any other time behaves as it always has.
 *
 * `navigating` is the live "guiding right now" flag the caller passes: a trip is
 * active and the user has not yet arrived. Arrival is not navigating, so the
 * window is never entered on the arrival screen and a trip that ends while the
 * window is up is taken back to full screen ([exitPip]).
 */
object PipPolicy {
    /**
     * Enter the mini-map window when the user leaves Orbit (Home, app switch):
     * only while guiding, never otherwise.
     */
    fun enterOnLeave(navigating: Boolean): Boolean = navigating

    /**
     * Android 12+ auto-enter arming: on only while guiding, so the shrink is
     * smooth when the user leaves, and off otherwise so leaving outside a trip
     * does nothing.
     */
    fun autoEnter(navigating: Boolean): Boolean = navigating

    /**
     * Draw the compact mini-map (map, car and route filling the window with a
     * small next-turn chip) instead of the full UI: only inside the window, and
     * only while guiding.
     */
    fun compact(inPip: Boolean, navigating: Boolean): Boolean = inPip && navigating

    /**
     * Take the activity back to full screen: the trip ended or arrived while the
     * window was up, so it never gets stuck as a tiny window with no guidance.
     */
    fun exitPip(inPip: Boolean, navigating: Boolean): Boolean = inPip && !navigating
}
