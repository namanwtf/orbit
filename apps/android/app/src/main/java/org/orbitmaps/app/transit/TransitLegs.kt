package org.orbitmaps.app.transit

import org.orbitmaps.transit.Leg
import org.orbitmaps.transit.RideLeg
import org.orbitmaps.transit.RouterOptions
import org.orbitmaps.transit.WalkKind
import org.orbitmaps.transit.WalkLeg
import kotlin.math.ceil

/** What the journey's legs carry beyond the router's own fields: change times and walking times. */
object TransitLegs {
    /**
     * For each of [legs], the feed's minimum change time (seconds) of the change
     * it stands for, else 0: a change walk between two stops gets the time for
     * that pair, a ride followed directly by another ride (a change at the same
     * stop) gets the time for changing there. [minTransfer] looks a pair of pack
     * stops up (TransitPack.minTransferSec: GTFS transfers.txt only, 0 when the
     * feed gives none), so nothing is made up for feeds without such rules.
     */
    fun changeTimes(legs: List<Leg>, minTransfer: (Int, Int) -> Int): List<Int> = legs.mapIndexed { i, leg ->
        when {
            leg is WalkLeg && leg.kind == WalkKind.TRANSFER -> lookup(leg.from.stop, leg.to.stop, minTransfer)
            leg is RideLeg -> (legs.getOrNull(i + 1) as? RideLeg)?.let { next -> lookup(leg.to.stop, next.from.stop, minTransfer) } ?: 0
            else -> 0
        }
    }

    private fun lookup(from: Int, to: Int, minTransfer: (Int, Int) -> Int): Int =
        if (from < 0 || to < 0) 0 else minTransfer(from, to).coerceAtLeast(0)

    /** Walking time for [meters] (already the router's street estimate) at the router's walking speed. */
    fun estimatedWalkSec(meters: Int, options: RouterOptions = RouterOptions()): Int =
        ceil(meters.coerceAtLeast(0) / options.walkSpeedMps).toInt()

    /** "2 min" for a minimum change time: whole minutes, rounded up, so "at least" stays true. */
    fun changeMinutes(seconds: Int): Int = ((seconds + 59) / 60).coerceAtLeast(1)
}
