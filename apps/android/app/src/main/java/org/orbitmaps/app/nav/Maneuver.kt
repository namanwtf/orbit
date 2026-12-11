package org.orbitmaps.app.nav

import org.orbitmaps.guidance.phrasing.EnglishPhrasebook
import org.orbitmaps.guidance.phrasing.RoadKind
import org.orbitmaps.guidance.phrasing.roadKindTail
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.RouteStep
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
    /** Which way a U-turn turns, from the route's own line ([UTurnSide]); null when it does not say. */
    val uturnLeft: Boolean? = null,
    /**
     * The kind of road the maneuver leads onto ([org.orbitmaps.app.guidance.RoadKinds]), named in
     * [target] when the road has no name: "onto the service road", "up the flyover".
     */
    val roadKind: RoadKind? = null,
    /**
     * At a roundabout, the exit's real angle from straight on (degrees, right positive), from the
     * route's line ([RoundaboutExitAngle]); null when the line does not say. The turn card draws
     * the exit there.
     */
    val exitAngle: Double? = null,
) {
    /** A U-turn turns to the left: the route's own bend when known, else towards the centre of the road. */
    val uturnToLeft: Boolean get() = uturnLeft ?: !leftHandTraffic

    /** Short driver-facing verb: "Turn right", "Keep left", "Take the 2nd exit" (at a roundabout). */
    fun verb(): String {
        val m = modifier
        val side = side(m)
        return when (type) {
            "arrive" -> "Arrive"
            "depart" -> "Head out"
            "rotary", "roundabout", "roundabout turn" -> if (exit != null && exit > 0) "Take the ${ordinal(exit)} exit" else "Enter the roundabout"
            "exit rotary", "exit roundabout" -> "Exit the roundabout"
            "off ramp" -> if (side.isNotEmpty()) "Exit $side" else "Take the exit"
            "on ramp" -> if (side.isNotEmpty()) "Ramp $side" else "Take the ramp"
            "fork" -> if (side.isNotEmpty()) "Keep $side" else "Keep straight"
            "merge" -> if (side.isNotEmpty()) "Merge $side" else "Merge"
            "end of road" -> if (side.isNotEmpty()) "At the end, turn $side" else "At the end of the road"
            // A sharp bend with no junction before the maneuver (RouteBends): the road turns, the driver follows it.
            BEND -> if (side.isNotEmpty()) "Follow the road $side" else "Follow the road"
            // A continue/new-name step can still carry a real turn: label the modifier, never a flat "Continue".
            "continue", "new name" -> when {
                m == "uturn" -> "Make a U-turn"
                m?.startsWith("slight") == true -> "Keep $side"
                m?.startsWith("sharp") == true -> "Sharp $side"
                side.isNotEmpty() -> "Turn $side"
                else -> "Continue"
            }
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

    /**
     * "onto X" / "towards X" tail for the second line of the turn card; for a road with no name,
     * its kind when known ("onto the service road", the voice's words: [roadKindTail]).
     */
    fun target(road: String?, destination: String?): String {
        if (type == "arrive") return destination.orEmpty()
        if (road.isNullOrBlank()) return roadKind?.let { EnglishPhrasebook.roadKindTail(it) }.orEmpty()
        return if (type == "off ramp" || type == "fork") "towards $road" else "onto $road"
    }

    companion object {
        /** Not an OSRM type: a sharp bend of the road before the step's maneuver ([RouteBends], [BendCue]). */
        const val BEND = "bend"

        /**
         * The banner's primary text as a road or place for "onto X" / "towards X",
         * or null. Valhalla puts a whole sentence there ("Turn left onto the
         * walkway.", "Take the exit.") when the road has no name or sign, and
         * sometimes the bare maneuver phrase itself ("Bear left", "Keep right");
         * neither is a name, so "Keep right onto Bear left." never happens.
         */
        fun roadText(text: String?): String? =
            text?.trim()?.takeIf { it.isNotEmpty() && !it.endsWith(".") && !isManeuverPhrase(it) }

        /**
         * True when [text] is itself one of the maneuver phrases Orbit renders as
         * the verb ("Bear left", "Keep right", "Turn left", "Merge left", "Take the
         * exit", "Make a U-turn"…) rather than a road or place name. Routers
         * sometimes drop the maneuver phrase into the banner's road slot for an
         * unnamed road; used as "onto X" it reads as nonsense ("Keep right onto
         * Bear left.").
         *
         * The whole string is matched (trimmed, case-insensitive, trailing
         * punctuation ignored), so a real road that merely contains a direction
         * word — "Bear Left Road", "West Street", "Keep Street" — is kept.
         */
        fun isManeuverPhrase(text: String?): Boolean {
            val normalized = text?.let(::normalizePhrase) ?: return false
            return normalized.isNotEmpty() && normalized in MANEUVER_PHRASES
        }

        /** Trimmed, trailing sentence punctuation dropped, lower-cased: "Bear left." -> "bear left". */
        private fun normalizePhrase(s: String): String =
            s.trim().trimEnd('.', ',', ';', ':', '!', '?').trim().lowercase()

        /**
         * Every phrase [verb] can produce, across every maneuver type and modifier
         * (and each roundabout exit): the vocabulary [isManeuverPhrase] matches
         * against. Built once from a small fixed enumeration, so it stays in step
         * with [verb] automatically — no hand-kept list to drift.
         */
        private val MANEUVER_PHRASES: Set<String> = buildSet {
            val types = listOf(
                "turn", "new name", "depart", "arrive", "merge", "on ramp", "off ramp",
                "fork", "end of road", "continue", "roundabout", "rotary",
                "roundabout turn", "notification", "exit roundabout", "exit rotary", BEND,
            )
            val modifiers = listOf(
                null, "uturn", "sharp right", "right", "slight right", "straight",
                "slight left", "left", "sharp left",
            )
            for (type in types) {
                for (modifier in modifiers) {
                    add(normalizePhrase(Maneuver(type, modifier).verb()))
                    for (exit in 1..12) add(normalizePhrase(Maneuver(type, modifier, exit = exit).verb()))
                }
            }
        }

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

        /** "1st", "2nd", "3rd", "11th": short enough for the turn card and the car screen. */
        fun ordinal(n: Int): String = n.toString() + when {
            n % 100 in 11..13 -> "th"
            n % 10 == 1 -> "st"
            n % 10 == 2 -> "nd"
            n % 10 == 3 -> "rd"
            else -> "th"
        }

        /** Banner types where the driver counts exits. */
        fun isRoundabout(type: String): Boolean = type == "roundabout" || type == "rotary" || type == "roundabout turn"

        /** Banner types of the short step inside a roundabout, from its entry to the exit taken. */
        fun isRoundaboutExit(type: String): Boolean = type == "exit roundabout" || type == "exit rotary"

        /** The banner type of the maneuver ending [step] ("rotary", "turn"…), null when it has no banner. */
        fun bannerType(step: RouteStep?): String? =
            step?.visualInstructions?.firstOrNull()?.primaryContent?.let { typeName(it.maneuverType) }

        /**
         * Whether a maneuver of [nextType] may follow one of [type] as "Then …", on the turn card's
         * pill and in the voice alike. Never a roundabout's own exit right after its entry: the entry
         * already says which exit, and "take the third exit. Then exit the roundabout" can be heard
         * as "leave at the next exit".
         */
        fun chainsThen(type: String?, nextType: String?): Boolean =
            !(type != null && nextType != null && isRoundabout(type) && isRoundaboutExit(nextType))

        /**
         * The road for "onto X" / "towards X" at the maneuver whose banner says [primaryText]: that
         * text when it is a name ([roadText]), else the next step's road [nextRoad] when that is one.
         * The turn card and the voice share it, so neither says "onto Take the exit on the right.".
         */
        fun bannerRoad(primaryText: String?, nextRoad: String?): String? =
            roadText(primaryText) ?: nextRoad?.let(::roadText)

        /**
         * The exit to take at a roundabout that ends the current step, whose banner is [content].
         * OSRM and Valhalla put the count on the step that starts at the roundabout entry, which is
         * [next] (the step after the one whose banner announces the roundabout), never on the step
         * driving up to it. Null for any other maneuver or when the router gave no count.
         */
        fun roundaboutExit(content: VisualInstructionContent?, next: RouteStep?): Int? {
            if (content == null || !isRoundabout(typeName(content.maneuverType))) return null
            return next?.roundaboutExitNumber?.toInt()?.takeIf { it > 0 }
        }

        /**
         * [current] is the step driving up to the maneuver and [next] the step starting at it: for a
         * U-turn their lines say which way it turns ([UTurnSide]). At a roundabout [afterExit] is the
         * step after [next], which starts at the exit taken: with [current] it gives the exit's angle
         * ([RoundaboutExitAngle]).
         */
        fun from(
            content: VisualInstructionContent,
            drivingSide: DrivingSide?,
            exit: Int? = null,
            current: RouteStep? = null,
            next: RouteStep? = null,
            afterExit: RouteStep? = null,
        ): Maneuver {
            val modifier = modifierName(content.maneuverModifier)
            val type = typeName(content.maneuverType)
            return Maneuver(
                type = type,
                modifier = modifier,
                leftHandTraffic = drivingSide == DrivingSide.LEFT,
                exit = exit ?: content.exitNumbers.firstOrNull()?.toIntOrNull(),
                uturnLeft = if (modifier == "uturn") UTurnSide.of(current, next) else null,
                exitAngle = if (isRoundabout(type)) RoundaboutExitAngle.of(current, afterExit) else null,
            )
        }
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
