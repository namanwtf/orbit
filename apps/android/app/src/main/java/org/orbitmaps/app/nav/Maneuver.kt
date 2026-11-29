package org.orbitmaps.app.nav

import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.VisualInstructionContent

/**
 * A maneuver in the OSRM vocabulary the web app uses ("turn"/"slight left"…),
 * so the icons and phrases are a straight port of apps/web/src/ui/ManeuverIcon.tsx
 * and apps/web/src/nav/phrases.ts.
 */
data class Maneuver(
    val type: String,
    val modifier: String? = null,
    /** Left-hand traffic draws clockwise roundabouts and right-side U-turns. */
    val leftHandTraffic: Boolean = false,
    /** Roundabout exit number, when known. */
    val exit: Int? = null,
) {
    /** Short driver-facing verb: "Turn right", "Keep left", "Roundabout, exit 2". */
    fun verb(): String {
        val m = modifier
        val side = side(m)
        return when (type) {
            "arrive" -> "Arrive"
            "depart" -> "Head out"
            "rotary", "roundabout", "roundabout turn" -> if (exit != null) "Roundabout, exit $exit" else "Enter the roundabout"
            "exit rotary", "exit roundabout" -> "Exit the roundabout"
            "off ramp" -> if (side.isNotEmpty()) "Exit $side" else "Take the exit"
            "on ramp" -> if (side.isNotEmpty()) "Ramp $side" else "Take the ramp"
            "fork" -> if (side.isNotEmpty()) "Keep $side" else "Keep straight"
            "merge" -> if (side.isNotEmpty()) "Merge $side" else "Merge"
            "end of road" -> if (side.isNotEmpty()) "At the end, turn $side" else "At the end of the road"
            "continue", "new name" -> if (m?.startsWith("slight") == true) "Keep $side" else "Continue"
            else -> when {
                m == "uturn" -> "Make a U-turn"
                m == "straight" -> "Go straight"
                m?.startsWith("slight") == true -> "Bear $side"
                m?.startsWith("sharp") == true -> "Sharp $side"
                side.isNotEmpty() -> "Turn $side"
                else -> "Continue"
            }
        }
    }

    /** "onto X" / "towards X" tail for the second line of the turn card. */
    fun target(road: String?, destination: String?): String {
        if (type == "arrive") return destination.orEmpty()
        if (road.isNullOrBlank()) return ""
        return if (type == "off ramp" || type == "fork") "towards $road" else "onto $road"
    }

    companion object {
        /**
         * The banner's primary text as a road or place for "onto X" / "towards X",
         * or null. Valhalla puts a whole sentence there ("Turn left onto the
         * walkway.", "Take the exit.") when the road has no name or sign, and that
         * is not a name.
         */
        fun roadText(text: String?): String? = text?.trim()?.takeIf { it.isNotEmpty() && !it.endsWith(".") }

        private fun side(m: String?) = when {
            m == null -> ""
            m.contains("left") -> "left"
            m.contains("right") -> "right"
            else -> ""
        }

        fun typeName(t: ManeuverType?): String = when (t) {
            ManeuverType.TURN -> "turn"
            ManeuverType.NEW_NAME -> "new name"
            ManeuverType.DEPART -> "depart"
            ManeuverType.ARRIVE -> "arrive"
            ManeuverType.MERGE -> "merge"
            ManeuverType.ON_RAMP -> "on ramp"
            ManeuverType.OFF_RAMP -> "off ramp"
            ManeuverType.FORK -> "fork"
            ManeuverType.END_OF_ROAD -> "end of road"
            ManeuverType.CONTINUE -> "continue"
            ManeuverType.ROUNDABOUT -> "roundabout"
            ManeuverType.ROTARY -> "rotary"
            ManeuverType.ROUNDABOUT_TURN -> "roundabout turn"
            ManeuverType.NOTIFICATION -> "notification"
            ManeuverType.EXIT_ROUNDABOUT -> "exit roundabout"
            ManeuverType.EXIT_ROTARY -> "exit rotary"
            null -> "turn"
        }

        fun modifierName(m: ManeuverModifier?): String? = when (m) {
            ManeuverModifier.U_TURN -> "uturn"
            ManeuverModifier.SHARP_RIGHT -> "sharp right"
            ManeuverModifier.RIGHT -> "right"
            ManeuverModifier.SLIGHT_RIGHT -> "slight right"
            ManeuverModifier.STRAIGHT -> "straight"
            ManeuverModifier.SLIGHT_LEFT -> "slight left"
            ManeuverModifier.LEFT -> "left"
            ManeuverModifier.SHARP_LEFT -> "sharp left"
            null -> null
        }

        fun from(content: VisualInstructionContent, drivingSide: DrivingSide?, exit: Int? = null) = Maneuver(
            type = typeName(content.maneuverType),
            modifier = modifierName(content.maneuverModifier),
            leftHandTraffic = drivingSide == DrivingSide.LEFT,
            exit = exit ?: content.exitNumbers.firstOrNull()?.toIntOrNull(),
        )
    }
}

/** One lane of a lane-guidance strip (counted from the left). */
data class Lane(
    val indications: List<String>,
    /** The route can use this lane. */
    val valid: Boolean,
    /** The indication matching the route, when the lane is valid. */
    val validIndication: String?,
    /** The map data says a car may not use this lane (lanes/LaneClosures): drawn with a ✕, never valid. */
    val restriction: org.orbitmaps.app.lanes.LaneRestriction? = null,
) {
    val closed: Boolean get() = restriction != null

    /** The arrow to draw: the route's direction for usable lanes, else the lane's first marking. */
    val shown: String get() = (if (valid) validIndication else null) ?: indications.firstOrNull() ?: "straight"
}
