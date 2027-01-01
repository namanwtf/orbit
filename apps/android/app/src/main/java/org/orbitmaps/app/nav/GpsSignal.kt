package org.orbitmaps.app.nav

import org.orbitmaps.app.location.DeadReckoningProvider
import org.orbitmaps.app.location.fusion.DeadReckoner

/**
 * What guidance says about the GPS, the same rules as free drive (drive/FreeDriveController):
 * no measured fix for [lostAfterMs] is "GPS signal lost" (the speed shows "—", the car is
 * greyed, nothing is judged on a stale or estimated speed); while positions are dead-reckoned
 * along the route the turn card's GPS line (ui/GpsNote) says so, and only then; with the phone's location
 * switched off the driver is told to turn it back on.
 */
object GpsSignal {
    const val LOST_TEXT = "GPS signal lost"
    const val LOCATION_OFF_TEXT = "Location is off. Turn it on to keep guiding."

    /** The one GPS line under the turn card. */
    enum class Line { NONE, ESTIMATING, LOST, LOCATION_OFF }

    /**
     * No measured fix for this long at a trip's GPS interval counts as lost: the outage rule the
     * dead reckoning and free drive use (2.5 s at 1 s fixes).
     */
    fun lostAfterMs(fixIntervalMs: Long): Long =
        DeadReckoningProvider.outageAfterMs(DeadReckoner.OUTAGE_AFTER_MS, fixIntervalMs.coerceAtLeast(1_000L))

    /**
     * @param lost no measured fix for [lostAfterMs].
     * @param estimating positions are being dead-reckoned right now (not merely the last one was).
     */
    fun line(simulating: Boolean, locationOff: Boolean, lost: Boolean, estimating: Boolean): Line = when {
        simulating -> Line.NONE
        locationOff -> Line.LOCATION_OFF
        estimating -> Line.ESTIMATING
        lost -> Line.LOST
        else -> Line.NONE
    }

    /** The speed on screen (and the over-speed warning) is a measured, current one. */
    fun speedLive(simulating: Boolean, locationOff: Boolean, lost: Boolean): Boolean = simulating || (!locationOff && !lost)

    /**
     * Whether the speed meter shows a number at all. A live measured fix ([speedLive]) shows it as the
     * driven speed; while the position is being dead-reckoned through an outage ([estimating]) it shows
     * the coasting estimate instead, dimmed and never judged for over-speed, so the meter does not read
     * as broken while the car is plainly moving. Only a true loss — no fix, not even an estimated one —
     * leaves the dash.
     */
    fun speedShown(simulating: Boolean, locationOff: Boolean, lost: Boolean, estimating: Boolean): Boolean =
        speedLive(simulating, locationOff, lost) || (!locationOff && estimating)
}
