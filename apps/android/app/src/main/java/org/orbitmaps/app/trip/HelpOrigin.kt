package org.orbitmaps.app.trip

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine

/**
 * Where the emergency card measures "nearest help" from: the measured position the app already
 * has (no location request of its own), looked at again when the first one arrives and after
 * every [MOVE_M] metres, so a card opened before a fix, or while parked before driving on, does
 * not keep a list for somewhere else. Small movements and repeats change nothing (no rescans).
 * Pure, so it is tested without a phone.
 */
object HelpOrigin {
    /** Moving farther than this from where the list was measured measures it again. */
    const val MOVE_M = 200.0

    /** Whether a list measured from [from] (null: none yet) is out of date with the position [now]. */
    fun outdated(from: LngLat?, now: LngLat?): Boolean = when {
        // The position lost (never, for a measured fix): the list stays.
        now == null -> false
        from == null -> true
        else -> haversine(from, now) > MOVE_M
    }

    /** The positions to measure from: the first of [positions] (null while there is none), then each that is [outdated]. */
    fun origins(positions: Flow<LngLat?>): Flow<LngLat?> = flow {
        var from: LngLat? = null
        var first = true
        positions.collect { p ->
            if (first || outdated(from, p)) {
                first = false
                from = p
                emit(p)
            }
        }
    }
}
