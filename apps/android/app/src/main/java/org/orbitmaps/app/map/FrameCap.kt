package org.orbitmaps.app.map

import org.orbitmaps.app.nav.TravelMode

/**
 * The map's frame cap ([MapController.setMaxFps]) for what the screen is doing.
 * MapLibre draws only when something changes; the cap limits the rate while
 * something does. While the car moves the follow camera glides from fix to fix
 * without a pause, so on the drive screens the cap is the rate the map draws at.
 */
object FrameCap {
    /** Browsing: pans and flings stay fluid. */
    const val BROWSE = 60
    const val BROWSE_SAVER = 30

    /** The mini-map window (Picture-in-Picture) never draws faster than this. */
    const val PIP = 30

    /**
     * @param navigating a trip is active (also on its arrival screen, where nothing moves).
     * @param mode the trip's travel mode.
     * @param freeDrive a free drive is running: the same eased follow camera as a car trip,
     *   so the car trip's cap (30 fps, 20 in battery saver), not browsing's 60.
     * @param compact drawn in the mini-map window.
     * @param saver Orbit's battery saver or the phone's power-save mode.
     */
    fun maxFps(navigating: Boolean, mode: TravelMode, freeDrive: Boolean, compact: Boolean, saver: Boolean): Int = when {
        compact -> minOf(PIP, mode.navigationMaxFps(saver))
        navigating -> mode.navigationMaxFps(saver)
        freeDrive -> TravelMode.DRIVE.navigationMaxFps(saver)
        else -> if (saver) BROWSE_SAVER else BROWSE
    }
}
