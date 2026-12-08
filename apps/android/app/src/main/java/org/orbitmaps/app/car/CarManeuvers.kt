package org.orbitmaps.app.car

import androidx.car.app.navigation.model.LaneDirection
import androidx.car.app.navigation.model.Maneuver as CarManeuver
import org.orbitmaps.app.nav.Lane
import org.orbitmaps.app.nav.Maneuver

/** A maneuver as the car host names it: a `Maneuver.TYPE_*` constant and, for a roundabout, the exit to take. */
data class CarManeuverKind(val type: Int, val roundaboutExit: Int? = null)

/** One lane marking as the car host names it: a `LaneDirection.SHAPE_*` constant, and whether the route uses it. */
data class CarLaneShape(val shape: Int, val recommended: Boolean)

/**
 * Orbit's maneuver vocabulary (the OSRM-style words of [Maneuver]) in the car app library's
 * `Maneuver.TYPE_*` and `LaneDirection.SHAPE_*` constants. Pure, so it runs in plain JVM tests: the
 * constants are compile-time ints.
 *
 * The host draws its own icon from the type; Orbit also hands it the arrow it draws on the phone
 * (car/CarIcons), so the two screens show the same glyph.
 */
object CarManeuvers {
    fun kind(m: Maneuver): CarManeuverKind {
        val mod = m.modifier
        val left = mod?.contains("left") == true
        val right = mod?.contains("right") == true
        val lht = m.leftHandTraffic
        return when (m.type) {
            "arrive" -> CarManeuverKind(
                when {
                    left -> CarManeuver.TYPE_DESTINATION_LEFT
                    right -> CarManeuver.TYPE_DESTINATION_RIGHT
                    else -> CarManeuver.TYPE_DESTINATION
                },
            )
            "depart" -> CarManeuverKind(CarManeuver.TYPE_DEPART)
            "roundabout", "rotary", "roundabout turn" -> roundabout(m.exit, clockwise = lht)
            "exit roundabout", "exit rotary" ->
                CarManeuverKind(if (lht) CarManeuver.TYPE_ROUNDABOUT_EXIT_CW else CarManeuver.TYPE_ROUNDABOUT_EXIT_CCW)
            "off ramp" -> CarManeuverKind(
                when (mod) {
                    "slight left" -> CarManeuver.TYPE_OFF_RAMP_SLIGHT_LEFT
                    "slight right" -> CarManeuver.TYPE_OFF_RAMP_SLIGHT_RIGHT
                    else -> when {
                        left -> CarManeuver.TYPE_OFF_RAMP_NORMAL_LEFT
                        right -> CarManeuver.TYPE_OFF_RAMP_NORMAL_RIGHT
                        else -> CarManeuver.TYPE_STRAIGHT
                    }
                },
            )
            "on ramp" -> CarManeuverKind(
                when (mod) {
                    "slight left" -> CarManeuver.TYPE_ON_RAMP_SLIGHT_LEFT
                    "slight right" -> CarManeuver.TYPE_ON_RAMP_SLIGHT_RIGHT
                    "sharp left" -> CarManeuver.TYPE_ON_RAMP_SHARP_LEFT
                    "sharp right" -> CarManeuver.TYPE_ON_RAMP_SHARP_RIGHT
                    "uturn" -> if (m.uturnToLeft) CarManeuver.TYPE_ON_RAMP_U_TURN_LEFT else CarManeuver.TYPE_ON_RAMP_U_TURN_RIGHT
                    else -> when {
                        left -> CarManeuver.TYPE_ON_RAMP_NORMAL_LEFT
                        right -> CarManeuver.TYPE_ON_RAMP_NORMAL_RIGHT
                        else -> CarManeuver.TYPE_STRAIGHT
                    }
                },
            )
            "fork" -> CarManeuverKind(
                when {
                    left -> CarManeuver.TYPE_FORK_LEFT
                    right -> CarManeuver.TYPE_FORK_RIGHT
                    else -> CarManeuver.TYPE_STRAIGHT
                },
            )
            "merge" -> CarManeuverKind(
                when {
                    left -> CarManeuver.TYPE_MERGE_LEFT
                    right -> CarManeuver.TYPE_MERGE_RIGHT
                    else -> CarManeuver.TYPE_MERGE_SIDE_UNSPECIFIED
                },
            )
            // "turn", "end of road", "continue", "new name", "notification": the modifier says which way.
            else -> CarManeuverKind(turn(m.type, mod, m.uturnToLeft))
        }
    }

    private fun roundabout(exit: Int?, clockwise: Boolean): CarManeuverKind =
        if (exit != null && exit >= 1) {
            CarManeuverKind(
                if (clockwise) CarManeuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CW else CarManeuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW,
                exit,
            )
        } else {
            CarManeuverKind(if (clockwise) CarManeuver.TYPE_ROUNDABOUT_ENTER_CW else CarManeuver.TYPE_ROUNDABOUT_ENTER_CCW)
        }

    private fun turn(type: String, modifier: String?, uturnToLeft: Boolean): Int = when (modifier) {
        "slight left" -> CarManeuver.TYPE_TURN_SLIGHT_LEFT
        "slight right" -> CarManeuver.TYPE_TURN_SLIGHT_RIGHT
        "left" -> CarManeuver.TYPE_TURN_NORMAL_LEFT
        "right" -> CarManeuver.TYPE_TURN_NORMAL_RIGHT
        "sharp left" -> CarManeuver.TYPE_TURN_SHARP_LEFT
        "sharp right" -> CarManeuver.TYPE_TURN_SHARP_RIGHT
        "uturn" -> if (uturnToLeft) CarManeuver.TYPE_U_TURN_LEFT else CarManeuver.TYPE_U_TURN_RIGHT
        "straight" -> CarManeuver.TYPE_STRAIGHT
        else -> if (type == "new name") CarManeuver.TYPE_NAME_CHANGE else CarManeuver.TYPE_STRAIGHT
    }

    /** The lane marking [indication] ("left", "slight right", "merge_to_left", "uturn"…) as a car lane shape. */
    fun laneShape(indication: String, leftHandTraffic: Boolean): Int {
        val ind = indication.replace('_', ' ').trim()
        return when {
            ind == "straight" || ind == "through" -> LaneDirection.SHAPE_STRAIGHT
            ind == "slight left" || ind == "merge to left" -> LaneDirection.SHAPE_SLIGHT_LEFT
            ind == "slight right" || ind == "merge to right" -> LaneDirection.SHAPE_SLIGHT_RIGHT
            ind == "left" -> LaneDirection.SHAPE_NORMAL_LEFT
            ind == "right" -> LaneDirection.SHAPE_NORMAL_RIGHT
            ind == "sharp left" -> LaneDirection.SHAPE_SHARP_LEFT
            ind == "sharp right" -> LaneDirection.SHAPE_SHARP_RIGHT
            ind == "uturn" || ind == "reverse" -> if (leftHandTraffic) LaneDirection.SHAPE_U_TURN_RIGHT else LaneDirection.SHAPE_U_TURN_LEFT
            else -> LaneDirection.SHAPE_UNKNOWN
        }
    }

    /**
     * One lane's markings for the host. A lane the map data closes to cars is never recommended (the
     * phone draws it with a cross; the car host has no such mark), and a marking the host has no shape
     * for is a plain straight arrow, not "unknown".
     *
     * In a lane the route uses, the marking recommended is the route's ([Lane.validIndication]); where
     * the router names none (or one the lane does not carry), the first marking, the arrow the phone's
     * strip lights up ([Lane.shown]), so a usable lane is never drawn as one to avoid.
     */
    fun laneShapes(lane: Lane, leftHandTraffic: Boolean): List<CarLaneShape> {
        val marks = lane.indications.ifEmpty { listOf("straight") }
        val usable = lane.valid && !lane.closed
        val wanted = lane.validIndication?.let(::spelling)
        val pick = if (wanted != null && marks.any { spelling(it) == wanted }) wanted else spelling(marks.first())
        return marks.map { ind ->
            val shape = laneShape(ind, leftHandTraffic).let { if (it == LaneDirection.SHAPE_UNKNOWN) LaneDirection.SHAPE_STRAIGHT else it }
            CarLaneShape(shape, recommended = usable && spelling(ind) == pick)
        }
    }

    /** "slight_right" and "slight right" are the same marking. */
    private fun spelling(indication: String): String = indication.replace('_', ' ').trim()
}
