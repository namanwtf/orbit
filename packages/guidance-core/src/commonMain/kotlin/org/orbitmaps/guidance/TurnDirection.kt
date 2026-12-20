package org.orbitmaps.guidance

/**
 * Direction of a maneuver relative to the direction of travel, matching the
 * OSRM/Valhalla `modifier` values that Ferrostar and the web prototype use.
 */
public enum class TurnDirection(public val osrm: String) {
    UTURN("uturn"),
    SHARP_LEFT("sharp left"),
    LEFT("left"),
    SLIGHT_LEFT("slight left"),
    STRAIGHT("straight"),
    SLIGHT_RIGHT("slight right"),
    RIGHT("right"),
    SHARP_RIGHT("sharp right"),
    ;

    /** -1 for left-hand directions, +1 for right-hand ones, 0 for straight and U-turn. */
    public val side: Int
        get() = when (this) {
            SHARP_LEFT, LEFT, SLIGHT_LEFT -> -1
            SLIGHT_RIGHT, RIGHT, SHARP_RIGHT -> 1
            STRAIGHT, UTURN -> 0
        }

    public val isSlight: Boolean get() = this == SLIGHT_LEFT || this == SLIGHT_RIGHT

    public companion object {
        /** Parses an OSRM modifier ("slight left") or an OSM-style value ("slight_left"). */
        public fun parse(value: String?): TurnDirection? {
            val v = value?.trim()?.lowercase()?.replace('_', ' ') ?: return null
            return when (v) {
                "uturn", "u-turn", "u turn", "reverse" -> UTURN
                "through", "straight" -> STRAIGHT
                else -> entries.firstOrNull { it.osrm == v }
            }
        }

        /**
         * Classifies a turn angle in degrees (signed, negative = left, as
         * `normalized outgoing bearing - incoming bearing`) with the usual
         * Valhalla-like thresholds.
         */
        public fun fromAngle(deltaDeg: Double): TurnDirection {
            val d = normDeg(deltaDeg)
            val a = kotlin.math.abs(d)
            val right = d > 0
            return when {
                a < 15 -> STRAIGHT
                a < 50 -> if (right) SLIGHT_RIGHT else SLIGHT_LEFT
                a < 125 -> if (right) RIGHT else LEFT
                a < 165 -> if (right) SHARP_RIGHT else SHARP_LEFT
                else -> UTURN
            }
        }
    }
}
