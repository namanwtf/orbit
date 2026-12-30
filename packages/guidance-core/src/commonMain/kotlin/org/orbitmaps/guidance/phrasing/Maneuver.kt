package org.orbitmaps.guidance.phrasing

import org.orbitmaps.guidance.TurnDirection
import org.orbitmaps.guidance.lanes.LaneStrip

/** What the driver does at a maneuver, independent of language. */
public enum class ManeuverKind {
    DEPART,
    CONTINUE,
    TURN,
    UTURN,

    /** Fork / keep left or right. */
    KEEP,
    MERGE,
    ON_RAMP,

    /** Leave a motorway or expressway by an exit. */
    OFF_RAMP,

    /** Enter a roundabout and take exit number [Maneuver.roundaboutExit]. */
    ROUNDABOUT,
    ROUNDABOUT_EXIT,
    END_OF_ROAD,
    FERRY,
    ARRIVE,
    ;

    public companion object {
        /**
         * Maps an OSRM/Valhalla maneuver `type` (as in Ferrostar's route steps and
         * the web prototype's NavStep) plus `modifier` to a kind.
         */
        public fun fromOsrm(type: String, modifier: String? = null): ManeuverKind {
            val dir = TurnDirection.parse(modifier)
            return when (type.trim().lowercase()) {
                "depart" -> DEPART
                "arrive" -> ARRIVE
                "turn", "roundabout turn" -> when (dir) {
                    TurnDirection.UTURN -> UTURN
                    TurnDirection.STRAIGHT, null -> CONTINUE
                    else -> TURN
                }
                "continue", "new name", "notification", "use lane" ->
                    when {
                        dir == TurnDirection.UTURN -> UTURN
                        dir?.isSlight == true -> KEEP
                        else -> CONTINUE
                    }
                "fork" -> KEEP
                "merge" -> MERGE
                "on ramp" -> ON_RAMP
                "off ramp" -> OFF_RAMP
                "roundabout", "rotary" -> ROUNDABOUT
                "exit roundabout", "exit rotary" -> ROUNDABOUT_EXIT
                "end of road" -> END_OF_ROAD
                "ferry" -> FERRY
                else -> if (dir == null || dir == TurnDirection.STRAIGHT) CONTINUE else TURN
            }
        }
    }
}

/**
 * One maneuver, with everything the phrasing needs. All fields but [kind]
 * are optional; phrases degrade gracefully ("Turn right" without a name).
 *
 * @property towards signposted destination(s), e.g. "Utrecht" or "A10 Ring".
 * @property exitNumber motorway junction number ("12", "5B").
 * @property roundaboutExit exit count at a roundabout (1 = first exit).
 * @property arrivalSide -1 left, +1 right, 0 unknown / ahead.
 * @property roadKind the kind of road the maneuver leads onto; said only when
 *   it has no [roadName] or [roadRef] ("Keep left onto the service road").
 */
public data class Maneuver(
    val kind: ManeuverKind,
    val direction: TurnDirection? = null,
    val roadName: String? = null,
    val roadRef: String? = null,
    val towards: String? = null,
    val exitNumber: String? = null,
    val roundaboutExit: Int? = null,
    val arrivalSide: Int = 0,
    val landmark: Landmark? = null,
    val lanes: LaneStrip? = null,
    val roadKind: RoadKind? = null,
) {
    public companion object {
        /** Convenience for OSRM-style steps. */
        public fun fromOsrm(
            type: String,
            modifier: String? = null,
            roadName: String? = null,
            roadRef: String? = null,
            towards: String? = null,
            exitNumber: String? = null,
            roundaboutExit: Int? = null,
        ): Maneuver = Maneuver(
            ManeuverKind.fromOsrm(type, modifier), TurnDirection.parse(modifier),
            roadName?.takeIf { it.isNotBlank() }, roadRef?.takeIf { it.isNotBlank() },
            towards?.takeIf { it.isNotBlank() }, exitNumber?.takeIf { it.isNotBlank() }, roundaboutExit,
        )
    }
}
