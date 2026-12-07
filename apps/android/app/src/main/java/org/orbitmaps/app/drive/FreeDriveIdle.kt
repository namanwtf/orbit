package org.orbitmaps.app.drive

import org.orbitmaps.app.trip.BreakTimer

/**
 * When a free drive ends by itself: the car has not moved for [END_AFTER_MS]
 * (parked with the phone in the mount or a pocket, or no GPS fix at all, as in
 * an underground garage). The same "long stop" as the break reminder's.
 * Judged on the fixes the drive already gets and its one GPS-lost timer; no
 * polling.
 */
object FreeDriveIdle {
    /** Not moving this long ends the drive. */
    const val END_AFTER_MS = BreakTimer.RESET_STOP_MS

    /** A fix counts as moving when the positioner does not hold it and the speed is at least [BreakTimer.MOVING_MPS]. */
    fun moving(held: Boolean, speedMps: Double): Boolean = !held && speedMps >= BreakTimer.MOVING_MPS

    /** True once [nowMs] is [END_AFTER_MS] or more after [lastMovingAtMs] (the last moving fix, or the start). */
    fun ended(nowMs: Long, lastMovingAtMs: Long): Boolean = leftMs(nowMs, lastMovingAtMs) <= 0L

    /** How long until the drive ends if the car stays still. */
    fun leftMs(nowMs: Long, lastMovingAtMs: Long): Long = lastMovingAtMs + END_AFTER_MS - nowMs
}
