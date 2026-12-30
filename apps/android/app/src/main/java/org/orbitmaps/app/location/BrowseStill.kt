package org.orbitmaps.app.location

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine

/**
 * While browsing the map (never navigating), the GPS is asked for a fix less often once the user has
 * been standing still for a while, to save battery when the position is not changing. The decision is
 * pure here; AppViewModel.updateBrowseLocation holds the state (an anchor fix and the time a move was
 * last seen) and acts on it (location/BrowseStill).
 *
 * "Still" is read from the position alone: a move is a fix farther than [STILL_RADIUS_M] from the
 * anchor (which then becomes the new anchor, and the clock restarts); the user counts as still once
 * the last move was more than [STILL_AFTER_MS] ago. The interval is only ever widened once a position
 * already exists, so a cold first fix is never delayed, and it snaps straight back to the normal rate
 * the moment a move resets the clock.
 */
object BrowseStill {
    /** A fix this far from the anchor (m) is a move; anything closer is jitter standing still. */
    const val STILL_RADIUS_M = 15f

    /** How long without a move before the user counts as still (2 min). */
    const val STILL_AFTER_MS = 120_000L

    /** Whether [fix] has moved away from [anchor] (farther than [STILL_RADIUS_M]). */
    fun moved(anchor: LngLat, fix: LngLat): Boolean = haversine(anchor, fix) >= STILL_RADIUS_M

    /**
     * Whether the user counts as still at [nowMs]: a position already exists ([hasPosition]), a move
     * has been seen at least once ([lastMoveMs] not null), and the last move was more than
     * [STILL_AFTER_MS] before [nowMs]. [lastMoveMs] and [nowMs] are the same monotonic clock
     * (elapsed real time).
     */
    fun isStill(hasPosition: Boolean, lastMoveMs: Long?, nowMs: Long): Boolean =
        hasPosition && lastMoveMs != null && nowMs - lastMoveMs >= STILL_AFTER_MS

    /**
     * The browse GPS interval to use: the widened [stillMs] once [isStill], else the normal [normalMs]
     * (5 s, or 10 s in battery saver).
     */
    fun interval(hasPosition: Boolean, lastMoveMs: Long?, nowMs: Long, normalMs: Long, stillMs: Long): Long =
        if (isStill(hasPosition, lastMoveMs, nowMs)) stillMs else normalMs
}
