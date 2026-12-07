package org.orbitmaps.app.nav

import org.orbitmaps.app.settings.SpeedWarning
import kotlin.math.roundToInt

/**
 * The over-speed warning as a small state machine, fed once per fix with the
 * speed the bubble shows and the limit the sign shows (posted, else
 * estimated), both in the unit of the speed display.
 *
 * - On: the shown speed is above the limit plus the tolerance
 *   ([SpeedWarning]) on [ENTER_FIXES] fixes in a row, or by [JUMP_UNITS] or
 *   more on one fix. One noisy fix does not set it off.
 * - Off: as soon as the speed is back to [HYSTERESIS_UNITS] below that
 *   line (or there is no limit). Speeds in between keep the state, so a car
 *   driving right at the line does not flicker on and off.
 * - [State.chime] is true on the fix the warning comes on, at most once per
 *   [CHIME_GAP_MS]: crossing the line again within that time turns the bubble
 *   red without another tone.
 */
class OverSpeedMonitor {
    data class State(
        val over: Boolean,
        /** The warning came on with this fix (and the chime is not in its quiet gap). */
        val chime: Boolean = false,
        /** The warning came on with this fix (TalkBack says so once). */
        val started: Boolean = false,
    )

    private var over = false
    private var pending = 0
    private var lastChimeMs: Long? = null

    /** How often the warning came on this trip (for tests and the TalkBack announcement). */
    var crossings: Int = 0
        private set

    fun reset() {
        over = false
        pending = 0
        lastChimeMs = null
        crossings = 0
    }

    /**
     * @param speed the shown speed (km/h or mph, as the bubble).
     * @param limit the shown limit in the same unit, or null when there is none.
     * @param nowMs a monotonic clock (elapsed realtime).
     */
    fun update(speed: Int, limit: Int?, warning: SpeedWarning, nowMs: Long): State {
        if (limit == null || limit <= 0) {
            over = false
            pending = 0
            return State(false)
        }
        val line = warning.threshold(limit)
        if (over) {
            if (speed <= line - hysteresis(limit)) over = false
            return State(over)
        }
        if (speed > line) pending++ else pending = 0
        if (pending >= ENTER_FIXES || speed >= line + JUMP_UNITS) {
            over = true
            pending = 0
            crossings++
            val chime = lastChimeMs.let { it == null || nowMs - it >= CHIME_GAP_MS }
            if (chime) lastChimeMs = nowMs
            return State(true, chime = chime, started = true)
        }
        return State(false)
    }

    companion object {
        /** Fixes in a row above the line before the warning comes on (about 2 s while driving). */
        const val ENTER_FIXES = 2

        /** This far above the line the warning comes on at once. */
        const val JUMP_UNITS = 5

        /** Back this far below the line turns it off: at least 2 km/h (mph), 2 % of the limit on fast roads. */
        const val HYSTERESIS_UNITS = 2

        /** No second tone within this time (crossing back and forth at the line). */
        const val CHIME_GAP_MS = 20_000L

        fun hysteresis(limit: Int): Double = maxOf(HYSTERESIS_UNITS.toDouble(), limit * 0.02)

        /**
         * How far over an estimated limit (no `maxspeed` in the data, the sign drawn
         * dashed) before its softer edge glow comes on, on top of the driver's
         * [SpeedWarning] tolerance: 10 km/h, 6 mph. The estimate may be a class or two
         * off, so the bubble alone turns red first and the glow only clearly over it.
         */
        const val ESTIMATE_MARGIN_KMH = 10
        const val ESTIMATE_MARGIN_MPH = 6

        fun estimateMargin(speedUnit: String): Int = if (speedUnit == "mph") ESTIMATE_MARGIN_MPH else ESTIMATE_MARGIN_KMH

        /**
         * The line for the estimated-limit glow, as a limit for a second [OverSpeedMonitor]
         * (in the speed display's unit): the estimate plus [estimateMargin]. Null for a
         * posted limit or none, so that monitor stays off.
         */
        fun estimateLine(limit: SpeedLimit?, speedUnit: String): Int? =
            limit?.takeIf { it.inferred }?.let { inUnit(it, speedUnit) + estimateMargin(speedUnit) }

        /** A limit in the unit the speed is shown in (km/h or mph), as the sign would read there. */
        fun inUnit(limit: SpeedLimit, speedUnit: String): Int = when {
            limit.unit == speedUnit -> limit.value
            limit.unit == "mph" -> (limit.value * 1.609344).roundToInt()
            else -> (limit.value / 1.609344).roundToInt()
        }
    }
}
