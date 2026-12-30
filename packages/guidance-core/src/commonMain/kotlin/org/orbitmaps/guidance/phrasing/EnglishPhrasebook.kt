package org.orbitmaps.guidance.phrasing

import org.orbitmaps.guidance.TurnDirection

/**
 * English phrases. International spelling ("metres"); imperial users hear
 * feet/yards/miles from the distance rules, so no separate US variant is needed.
 */
public object EnglishPhrasebook : Phrasebook {
    override val language: String = "en"

    private val templates: Map<PhraseKey, String> = mapOf(
        PhraseKey.DEPART to "Head out",
        PhraseKey.CONTINUE to "Continue",
        PhraseKey.CONTINUE_STRAIGHT to "Go straight",
        PhraseKey.TURN to "Turn {side}",
        PhraseKey.TURN_SLIGHT to "Bear {side}",
        PhraseKey.TURN_SHARP to "Turn sharp {side}",
        PhraseKey.UTURN to "Make a U-turn",
        PhraseKey.KEEP to "Keep {side}",
        PhraseKey.KEEP_STRAIGHT to "Keep straight",
        PhraseKey.MERGE to "Merge",
        PhraseKey.MERGE_SIDE to "Merge {side}",
        PhraseKey.ON_RAMP to "Take the ramp",
        PhraseKey.ON_RAMP_SIDE to "Take the ramp on the {side}",
        PhraseKey.OFF_RAMP to "Take the exit",
        PhraseKey.OFF_RAMP_SIDE to "Take the exit on the {side}",
        PhraseKey.OFF_RAMP_NUMBERED to "Take exit {exit}",
        PhraseKey.ROUNDABOUT to "Enter the roundabout",
        PhraseKey.ROUNDABOUT_EXIT_N to "At the roundabout, take the {ordinal} exit",
        PhraseKey.ROUNDABOUT_LEAVE to "Exit the roundabout",
        PhraseKey.END_OF_ROAD to "At the end of the road, turn {side}",
        PhraseKey.FERRY to "Take the ferry",
        PhraseKey.ARRIVE to "Your destination is ahead",
        PhraseKey.ARRIVE_SIDE to "Your destination is on the {side}",
        PhraseKey.ARRIVED to "You have arrived",
        PhraseKey.ARRIVED_SIDE to "You have arrived. Your destination is on the {side}",
        PhraseKey.ONTO to "onto {road}",
        PhraseKey.ON to "on {road}",
        PhraseKey.TOWARDS to "towards {towards}",
        PhraseKey.ONTO_TOWARDS to "onto {road} towards {towards}",
        PhraseKey.EXIT_NUMBER_BANNER to "Exit {exit}",
        PhraseKey.ROAD_SERVICE to "onto the service road",
        PhraseKey.ROAD_SLIP to "onto the slip road",
        PhraseKey.ROAD_FLYOVER to "up the flyover",
        PhraseKey.ROAD_UNDERPASS to "into the underpass",
        PhraseKey.ROAD_STAY_EXPRESSWAY to "to stay on the expressway",
        PhraseKey.ROAD_STAY_MAIN to "to stay on the main road",
        PhraseKey.ROAD_KIND_TOWARDS to "{kind} towards {towards}",
        PhraseKey.IN_DISTANCE to "In {distance}, {instruction}",
        PhraseKey.NOW to "{instruction} now",
        PhraseKey.THEN to "Then {instruction}",
        PhraseKey.WITH_LANDMARK to "{instruction} {landmark}",
        PhraseKey.WITH_LANES to "{instruction}. {lanes}",
        PhraseKey.LANDMARK_AFTER to "after the {thing}",
        PhraseKey.LANDMARK_BEFORE to "before the {thing}",
        PhraseKey.LANDMARK_AT to "at the {thing}",
        PhraseKey.LANDMARK_NAMED_THING to "{name} {thing}",
        PhraseKey.LANDMARK_AFTER_PLACE to "after {name}",
        PhraseKey.LANDMARK_BEFORE_PLACE to "before {name}",
        PhraseKey.LANDMARK_AT_PLACE to "at {name}",
        PhraseKey.LANES_EDGE_ONE to "Use the {side} lane",
        PhraseKey.LANES_EDGE_MANY to "Use the {count} {side} lanes",
        PhraseKey.LANES_MIDDLE_ONE to "Use the middle lane",
        PhraseKey.LANES_MIDDLE_MANY to "Use the {count} middle lanes",
    )

    init {
        check(templates.keys == PhraseKey.entries.toSet()) { "English phrasebook is missing a template" }
    }

    override fun template(key: PhraseKey): String = templates.getValue(key)

    override fun side(direction: TurnDirection): String = when (direction.side) {
        -1 -> "left"
        1 -> "right"
        else -> "straight"
    }

    private val ordinals = listOf(
        "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth",
    )

    override fun ordinal(n: Int): String = ordinals.getOrNull(n - 1) ?: when {
        n % 100 in 11..13 -> "${n}th"
        n % 10 == 1 -> "${n}st"
        n % 10 == 2 -> "${n}nd"
        n % 10 == 3 -> "${n}rd"
        else -> "${n}th"
    }

    private val counts = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine")

    override fun count(n: Int): String = counts.getOrNull(n - 1) ?: n.toString()

    override fun spokenDistance(d: RoundedDistance): String {
        d.fraction?.let {
            return when (it) {
                MileFraction.QUARTER -> "a quarter mile"
                MileFraction.HALF -> "half a mile"
                MileFraction.THREE_QUARTERS -> "three quarters of a mile"
            }
        }
        val n = d.number()
        val one = n == "1"
        return when (d.unit) {
            DistanceUnit.METRE -> "$n metres"
            DistanceUnit.KILOMETRE -> if (one) "1 kilometre" else "$n kilometres"
            DistanceUnit.FOOT -> "$n feet"
            DistanceUnit.YARD -> "$n yards"
            DistanceUnit.MILE -> if (one) "1 mile" else "$n miles"
        }
    }

    override fun displayDistance(d: RoundedDistance): String {
        val n = d.number()
        return when (d.unit) {
            DistanceUnit.METRE -> "$n m"
            DistanceUnit.KILOMETRE -> "$n km"
            DistanceUnit.FOOT -> "$n ft"
            DistanceUnit.YARD -> "$n yd"
            DistanceUnit.MILE -> "$n mi"
        }
    }

    override fun landmarkThing(kind: LandmarkKind): String = when (kind) {
        LandmarkKind.TRAFFIC_SIGNALS -> "traffic lights"
        LandmarkKind.STOP_SIGN -> "stop sign"
        LandmarkKind.FUEL -> "fuel station"
        LandmarkKind.CHARGING -> "charging station"
        LandmarkKind.TOLL -> "toll plaza"
        LandmarkKind.SERVICES -> "service area"
        LandmarkKind.REST_AREA -> "rest area"
        LandmarkKind.PARKING -> "car park"
        LandmarkKind.BRIDGE -> "bridge"
        LandmarkKind.TUNNEL -> "tunnel"
        LandmarkKind.RAILWAY_CROSSING -> "level crossing"
        LandmarkKind.NAMED_PLACE -> ""
        LandmarkKind.BANK -> "bank"
        LandmarkKind.ATM -> "ATM"
        LandmarkKind.TEMPLE -> "temple"
        LandmarkKind.MOSQUE -> "mosque"
        LandmarkKind.CHURCH -> "church"
        LandmarkKind.GURDWARA -> "gurdwara"
        LandmarkKind.PLACE_OF_WORSHIP -> "place of worship"
        LandmarkKind.METRO_STATION -> "metro station"
        LandmarkKind.RAIL_STATION -> "railway station"
        LandmarkKind.HOSPITAL -> "hospital"
        LandmarkKind.SCHOOL -> "school"
        LandmarkKind.COLLEGE -> "college"
        LandmarkKind.MALL -> "mall"
        LandmarkKind.POLICE_STATION -> "police station"
        LandmarkKind.POST_OFFICE -> "post office"
        LandmarkKind.PARK -> "park"
        LandmarkKind.RESTAURANT -> "restaurant"
    }

    override fun embed(fragment: String): String {
        if (fragment.isEmpty()) return fragment
        // Lower-case the leading verb, but not "U-turn" style words or names.
        val first = fragment.substringBefore(' ')
        return if (first.length > 1 && first[1].isUpperCase()) fragment else fragment.replaceFirstChar { it.lowercaseChar() }
    }

    override fun sentence(fragment: String): String = fragment.replaceFirstChar { it.uppercaseChar() }
}
