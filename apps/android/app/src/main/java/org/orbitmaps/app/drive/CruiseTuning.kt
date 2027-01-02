package org.orbitmaps.app.drive

/**
 * How hard the cruise layer works, picked from the battery state. Cruise adds
 * an ambient awareness layer on top of free drive (what lies ahead on the road
 * and the nearest essentials); battery is the first concern, so battery saver
 * widens every threshold and trims the layer rather than turning it off.
 *
 * Nothing here runs on its own clock: the cadence is judged on the fixes the
 * free drive already gets ([CruiseCadence]), so a wider cadence means fewer
 * recomputes per kilometre, not a slower timer.
 */
data class CruiseTuning(
    /** Work out what is ahead again only after this much driving. */
    val recomputeM: Double,
    /** …or this much turning (a new road after a junction). */
    val recomputeTurnDeg: Double,
    /** …and never more often than this (a hard rate limit, whatever the distance). */
    val minIntervalMs: Long,
    /** At most this many essentials on screen (fuel, charging, rest). */
    val maxEssentials: Int,
    /** How far ahead a junction or exit is looked for. */
    val exitRangeM: Double,
    /** How far ahead essentials are looked for. */
    val essentialsRangeM: Double,
) {
    companion object {
        /** On mains of battery: responsive, the full ambient layer. */
        val NORMAL = CruiseTuning(
            recomputeM = 80.0,
            recomputeTurnDeg = 20.0,
            minIntervalMs = 2_000L,
            maxEssentials = 3,
            exitRangeM = 3_000.0,
            essentialsRangeM = FreeAhead.STATION_RANGE_M,
        )

        /**
         * Battery saver (Orbit's switch or the system's): recompute a quarter as
         * often, hold to one essential, and look a little less far ahead. The
         * layer stays on — the rider still sees the road ahead and the next
         * essential — but it costs far less work per kilometre.
         */
        val SAVER = CruiseTuning(
            recomputeM = 220.0,
            recomputeTurnDeg = 35.0,
            minIntervalMs = 6_000L,
            maxEssentials = 1,
            exitRangeM = 2_000.0,
            essentialsRangeM = FreeAhead.STATION_RANGE_M * 0.6,
        )

        fun of(batterySaver: Boolean): CruiseTuning = if (batterySaver) SAVER else NORMAL
    }
}
