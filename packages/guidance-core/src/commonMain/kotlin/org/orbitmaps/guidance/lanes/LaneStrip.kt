package org.orbitmaps.guidance.lanes

import org.orbitmaps.guidance.DrivingSide
import org.orbitmaps.guidance.TurnDirection

/** One arrow painted on a lane, as in OSM `turn:lanes`. */
public enum class LaneIndication(public val osm: String) {
    SHARP_LEFT("sharp_left"),
    LEFT("left"),
    SLIGHT_LEFT("slight_left"),
    THROUGH("through"),
    SLIGHT_RIGHT("slight_right"),
    RIGHT("right"),
    SHARP_RIGHT("sharp_right"),
    REVERSE("reverse"),
    MERGE_TO_LEFT("merge_to_left"),
    MERGE_TO_RIGHT("merge_to_right"),

    /** No marking (`none` or empty in `turn:lanes`). */
    NONE("none"),
    ;

    /** -1 left family, +1 right family, 0 otherwise. */
    public val side: Int
        get() = when (this) {
            SHARP_LEFT, LEFT, SLIGHT_LEFT -> -1
            SLIGHT_RIGHT, RIGHT, SHARP_RIGHT -> 1
            else -> 0
        }

    public companion object {
        /** Parses OSM (`slight_left`) and OSRM/Valhalla (`slight left`, `straight`, `uturn`) spellings. */
        public fun parse(value: String): LaneIndication? {
            val v = value.trim().lowercase().replace(' ', '_')
            return when (v) {
                "", "none" -> NONE
                "straight", "through" -> THROUGH
                "uturn", "reverse" -> REVERSE
                else -> entries.firstOrNull { it.osm == v }
            }
        }

        /** The arrow that best depicts a maneuver direction. */
        public fun of(dir: TurnDirection): LaneIndication = when (dir) {
            TurnDirection.UTURN -> REVERSE
            TurnDirection.SHARP_LEFT -> SHARP_LEFT
            TurnDirection.LEFT -> LEFT
            TurnDirection.SLIGHT_LEFT -> SLIGHT_LEFT
            TurnDirection.STRAIGHT -> THROUGH
            TurnDirection.SLIGHT_RIGHT -> SLIGHT_RIGHT
            TurnDirection.RIGHT -> RIGHT
            TurnDirection.SHARP_RIGHT -> SHARP_RIGHT
        }
    }
}

/** How a lane relates to the upcoming maneuver. */
public enum class LaneState {
    /** Best lane(s) to be in: drawn highlighted. */
    RECOMMENDED,

    /** Usable for the maneuver, but not the best choice (e.g. a shared lane before the next turn). */
    VALID,

    /** Does not lead where the route goes: drawn dimmed. */
    NOT_VALID,
}

/** Where a strip came from. */
public enum class LaneSource {
    /** From `turn:lanes` (or a router that read it). */
    TAGGED,

    /** From the lane count, link roads and the maneuver direction only. */
    INFERRED,
}

/**
 * One lane in a [LaneStrip].
 *
 * @property indications the arrows to draw, left to right inside the lane.
 * @property highlight the arrow that matches the route, drawn in the accent
 *   colour (null for [LaneState.NOT_VALID] lanes).
 * @property markingKnown false when the arrows are a depiction we chose (the
 *   road has no `turn:lanes`), so the UI can draw them lighter or outlined.
 */
public data class LaneCell(
    val indications: List<LaneIndication>,
    val state: LaneState,
    val highlight: LaneIndication?,
    val markingKnown: Boolean,
)

/**
 * The lane strip the HUD draws under the turn card: lanes ordered left to
 * right as the driver sees them, each with its arrows and state.
 */
public data class LaneStrip(
    val lanes: List<LaneCell>,
    val source: LaneSource,
    /** 0..1: tagged and exactly matched ≈ 0.9, inferred 0.35-0.6. */
    val confidence: Double,
    val drivingSide: DrivingSide,
) {
    val size: Int get() = lanes.size

    /** Indices (0 = leftmost) of the recommended lanes. */
    val recommended: List<Int> get() = lanes.indices.filter { lanes[it].state == LaneState.RECOMMENDED }

    /** Indices of lanes that can be used (recommended or valid). */
    val usable: List<Int> get() = lanes.indices.filter { lanes[it].state != LaneState.NOT_VALID }

    /** True when every lane works, i.e. there is nothing worth telling the driver. */
    val allLanesWork: Boolean get() = lanes.all { it.state == LaneState.RECOMMENDED }

    public companion object {
        /**
         * Builds a strip from a router's lane list (Valhalla/OSRM `intersections[].lanes`,
         * as exposed by Ferrostar): `indications` per lane, `valid` and the
         * optional `active` (preferred) flag and `valid_indication`.
         */
        public fun fromRouter(
            indications: List<List<String>>,
            valid: List<Boolean>,
            active: List<Boolean?> = emptyList(),
            validIndication: List<String?> = emptyList(),
            drivingSide: DrivingSide,
        ): LaneStrip {
            val anyActive = active.any { it == true }
            val cells = indications.mapIndexed { i, ind ->
                val arrows = ind.mapNotNull(LaneIndication::parse).ifEmpty { listOf(LaneIndication.NONE) }
                val isValid = valid.getOrElse(i) { false }
                val state = when {
                    !isValid -> LaneState.NOT_VALID
                    !anyActive || active.getOrNull(i) == true -> LaneState.RECOMMENDED
                    else -> LaneState.VALID
                }
                val hl = if (isValid) {
                    validIndication.getOrNull(i)?.let(LaneIndication::parse) ?: arrows.firstOrNull { it != LaneIndication.NONE }
                } else {
                    null
                }
                LaneCell(arrows, state, hl, markingKnown = arrows.any { it != LaneIndication.NONE })
            }
            return LaneStrip(cells, LaneSource.TAGGED, 0.9, drivingSide)
        }
    }
}
