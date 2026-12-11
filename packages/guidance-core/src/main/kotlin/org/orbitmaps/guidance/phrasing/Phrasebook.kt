package org.orbitmaps.guidance.phrasing

import org.orbitmaps.guidance.TurnDirection

/**
 * Keys of every phrase template. Templates use `{name}` placeholders:
 * `{side}` direction word, `{road}`, `{towards}`, `{exit}`, `{ordinal}`,
 * `{distance}`, `{instruction}`, `{landmark}`, `{thing}`, `{name}`, `{count}`,
 * `{kind}`.
 *
 * A language is a [Phrasebook]: one template per key plus a few functions for
 * the parts that are grammar rather than text (ordinals, numbers, distances).
 * Adding a language means adding one Phrasebook; no builder code changes.
 */
public enum class PhraseKey {
    DEPART, CONTINUE, CONTINUE_STRAIGHT,
    TURN, TURN_SLIGHT, TURN_SHARP, UTURN,
    KEEP, KEEP_STRAIGHT,
    MERGE, MERGE_SIDE,
    ON_RAMP, ON_RAMP_SIDE,
    OFF_RAMP, OFF_RAMP_SIDE, OFF_RAMP_NUMBERED,
    ROUNDABOUT, ROUNDABOUT_EXIT_N, ROUNDABOUT_LEAVE,
    END_OF_ROAD, FERRY,
    ARRIVE, ARRIVE_SIDE, ARRIVED, ARRIVED_SIDE,

    // Second line / tails.
    ONTO, ON, TOWARDS, ONTO_TOWARDS, EXIT_NUMBER_BANNER,

    // Tails for a road with no name, by its kind ([RoadKind]); {kind} is one of them.
    ROAD_SERVICE, ROAD_SLIP, ROAD_FLYOVER, ROAD_UNDERPASS, ROAD_STAY_EXPRESSWAY, ROAD_STAY_MAIN, ROAD_KIND_TOWARDS,

    // Composition.
    IN_DISTANCE, NOW, THEN, WITH_LANDMARK, WITH_LANES,

    // Landmarks: {thing} is the landmark noun phrase.
    LANDMARK_AFTER, LANDMARK_BEFORE, LANDMARK_AT, LANDMARK_NAMED_THING,
    LANDMARK_AFTER_PLACE, LANDMARK_BEFORE_PLACE, LANDMARK_AT_PLACE,

    // Lanes.
    LANES_EDGE_ONE, LANES_EDGE_MANY, LANES_MIDDLE_ONE, LANES_MIDDLE_MANY,
}

/** One language. See [EnglishPhrasebook]. */
public interface Phrasebook {
    /** BCP 47 tag, e.g. "en". */
    public val language: String

    public fun template(key: PhraseKey): String

    /** Word for a side or direction as used in `{side}`: "left", "right". */
    public fun side(direction: TurnDirection): String

    /** "first", "second" … for roundabout exits. */
    public fun ordinal(n: Int): String

    /** Small counts for lanes: "two", "three". */
    public fun count(n: Int): String

    /** A spoken distance: "300 metres", "half a mile". */
    public fun spokenDistance(d: RoundedDistance): String

    /** A displayed distance: "300 m", "1.2 km", "0.3 mi". */
    public fun displayDistance(d: RoundedDistance): String

    /** Noun phrase for a landmark kind: "fuel station", "traffic lights". */
    public fun landmarkThing(kind: LandmarkKind): String

    /** How a sentence fragment looks when embedded after "In 300 metres, …". */
    public fun embed(fragment: String): String = fragment

    /** How a fragment looks at the start of a sentence. */
    public fun sentence(fragment: String): String = fragment
}

/** Fills `{name}` placeholders; unknown placeholders are left empty and spacing is tidied. */
internal fun fill(template: String, values: Map<String, String?>): String {
    val out = PLACEHOLDER.replace(template) { m -> values[m.groupValues[1]].orEmpty() }
    return out.replace(SPACES, " ").replace(" ,", ",").trim()
}

// Both braces escaped: Android's ICU regex engine rejects a bare "}" that the JVM accepts.
private val PLACEHOLDER = Regex("""\{(\w+)\}""")
private val SPACES = Regex(" {2,}")
