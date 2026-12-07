package org.orbitmaps.app.nav

import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.RouteStep

/**
 * When a trip has arrived. The travel mode's radius ([TravelMode.arrivalRadiusM], 40 m by car)
 * is measured along the route, so near the end it can still hold a turn or two (a car park
 * entrance, a side street): the trip arrives only once no maneuver other than the arrival is
 * left. Pure.
 */
object Arrival {
    /** Said once the trip has arrived, after the guidance has stopped (screen on or off; silent when muted). */
    const val SPOKEN = "You have arrived"

    /**
     * Whether a trip with [remainingM] metres left along the route, and [remainingSteps] (Ferrostar's
     * steps still ahead, the current one first), has arrived in [mode].
     */
    fun arrived(mode: TravelMode, remainingM: Double, remainingSteps: List<RouteStep>): Boolean =
        mode.arrived(remainingM) && !maneuverAhead(remainingSteps)

    /**
     * A maneuver still to make among [steps]: each step's banner describes the maneuver at its end.
     * The arrival, a notice and going straight on do not count; a step without a banner (the
     * route's last, zero-length one) neither.
     */
    fun maneuverAhead(steps: List<RouteStep>): Boolean = steps.any { isManeuver(it) }

    private fun isManeuver(step: RouteStep): Boolean {
        val content = step.visualInstructions.firstOrNull()?.primaryContent ?: return false
        val modifier = content.maneuverModifier
        return when (content.maneuverType) {
            null, ManeuverType.ARRIVE, ManeuverType.DEPART, ManeuverType.NOTIFICATION -> false
            ManeuverType.CONTINUE, ManeuverType.NEW_NAME -> modifier != null && modifier != ManeuverModifier.STRAIGHT
            else -> true
        }
    }
}
