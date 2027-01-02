package org.orbitmaps.guidance.phrasing

import org.orbitmaps.guidance.TurnDirection

/**
 * German (de) turn phrases, using the infinitive style common in German
 * navigation ("links abbiegen"). A first pass by the app, NOT reviewed by a
 * native speaker: case endings, gendered articles and word order (the builder
 * keeps the verb before the road, so "abbiegen auf die Hauptstraße" rather than
 * the more natural "auf die Hauptstraße abbiegen") should be checked. Distances
 * use the shared dot-decimal number formatting.
 */
public object GermanPhrasebook : Phrasebook {
    override val language: String = "de"

    private val templates: Map<PhraseKey, String> = mapOf(
        PhraseKey.DEPART to "Losfahren",
        PhraseKey.CONTINUE to "Weiterfahren",
        PhraseKey.CONTINUE_STRAIGHT to "Geradeaus weiterfahren",
        PhraseKey.TURN to "{side} abbiegen",
        PhraseKey.TURN_SLIGHT to "Leicht {side} abbiegen",
        PhraseKey.TURN_SHARP to "Scharf {side} abbiegen",
        PhraseKey.UTURN to "Wenden",
        PhraseKey.KEEP to "{side} halten",
        PhraseKey.KEEP_STRAIGHT to "Geradeaus halten",
        PhraseKey.MERGE to "Einfädeln",
        PhraseKey.MERGE_SIDE to "{side} einfädeln",
        PhraseKey.ON_RAMP to "Auffahrt nehmen",
        PhraseKey.ON_RAMP_SIDE to "Auffahrt {side} nehmen",
        PhraseKey.OFF_RAMP to "Ausfahrt nehmen",
        PhraseKey.OFF_RAMP_SIDE to "Ausfahrt {side} nehmen",
        PhraseKey.OFF_RAMP_NUMBERED to "Ausfahrt {exit} nehmen",
        PhraseKey.ROUNDABOUT to "In den Kreisverkehr einfahren",
        PhraseKey.ROUNDABOUT_EXIT_N to "Im Kreisverkehr die {ordinal} Ausfahrt nehmen",
        PhraseKey.ROUNDABOUT_LEAVE to "Den Kreisverkehr verlassen",
        PhraseKey.END_OF_ROAD to "Am Ende der Straße {side} abbiegen",
        PhraseKey.FERRY to "Die Fähre nehmen",
        PhraseKey.ARRIVE to "Ihr Ziel liegt vor Ihnen",
        PhraseKey.ARRIVE_SIDE to "Ihr Ziel liegt auf der {side} Seite",
        PhraseKey.ARRIVED to "Sie haben Ihr Ziel erreicht",
        PhraseKey.ARRIVED_SIDE to "Sie haben Ihr Ziel erreicht. Es liegt auf der {side} Seite",
        PhraseKey.ONTO to "auf {road}",
        PhraseKey.ON to "auf {road}",
        PhraseKey.TOWARDS to "Richtung {towards}",
        PhraseKey.ONTO_TOWARDS to "auf {road} Richtung {towards}",
        PhraseKey.EXIT_NUMBER_BANNER to "Ausfahrt {exit}",
        PhraseKey.ROAD_SERVICE to "auf die Seitenstraße",
        PhraseKey.ROAD_SLIP to "auf die Auffahrt",
        PhraseKey.ROAD_FLYOVER to "über die Überführung",
        PhraseKey.ROAD_UNDERPASS to "in die Unterführung",
        PhraseKey.ROAD_STAY_EXPRESSWAY to "um auf der Schnellstraße zu bleiben",
        PhraseKey.ROAD_STAY_MAIN to "um auf der Hauptstraße zu bleiben",
        PhraseKey.ROAD_KIND_TOWARDS to "{kind} Richtung {towards}",
        PhraseKey.IN_DISTANCE to "In {distance} {instruction}",
        PhraseKey.NOW to "Jetzt {instruction}",
        PhraseKey.THEN to "Danach {instruction}",
        PhraseKey.WITH_LANDMARK to "{instruction} {landmark}",
        PhraseKey.WITH_LANES to "{instruction}. {lanes}",
        PhraseKey.LANDMARK_AFTER to "nach {thing}",
        PhraseKey.LANDMARK_BEFORE to "vor {thing}",
        PhraseKey.LANDMARK_AT to "an {thing}",
        PhraseKey.LANDMARK_NAMED_THING to "{thing} {name}",
        PhraseKey.LANDMARK_AFTER_PLACE to "nach {name}",
        PhraseKey.LANDMARK_BEFORE_PLACE to "vor {name}",
        PhraseKey.LANDMARK_AT_PLACE to "bei {name}",
        PhraseKey.LANES_EDGE_ONE to "Die {side} Spur benutzen",
        PhraseKey.LANES_EDGE_MANY to "Die {count} {side} Spuren benutzen",
        PhraseKey.LANES_MIDDLE_ONE to "Die mittlere Spur benutzen",
        PhraseKey.LANES_MIDDLE_MANY to "Die {count} mittleren Spuren benutzen",
    )

    init {
        check(templates.keys == PhraseKey.entries.toSet()) { "German phrasebook is missing a template" }
    }

    override fun template(key: PhraseKey): String = templates.getValue(key)

    override fun side(direction: TurnDirection): String = when (direction.side) {
        -1 -> "links"
        1 -> "rechts"
        else -> "geradeaus"
    }

    private val ordinals = listOf(
        "erste", "zweite", "dritte", "vierte", "fünfte",
        "sechste", "siebte", "achte", "neunte", "zehnte",
    )

    override fun ordinal(n: Int): String = ordinals.getOrNull(n - 1) ?: "${n}."

    private val counts = listOf("eine", "zwei", "drei", "vier", "fünf", "sechs", "sieben", "acht", "neun")

    override fun count(n: Int): String = counts.getOrNull(n - 1) ?: n.toString()

    override fun spokenDistance(d: RoundedDistance): String {
        d.fraction?.let {
            return when (it) {
                MileFraction.QUARTER -> "eine Viertelmeile"
                MileFraction.HALF -> "eine halbe Meile"
                MileFraction.THREE_QUARTERS -> "drei viertel Meilen"
            }
        }
        val n = d.number()
        val one = n == "1"
        return when (d.unit) {
            DistanceUnit.METRE -> if (one) "1 Meter" else "$n Metern"
            DistanceUnit.KILOMETRE -> if (one) "1 Kilometer" else "$n Kilometern"
            DistanceUnit.FOOT -> if (one) "1 Fuß" else "$n Fuß"
            DistanceUnit.YARD -> if (one) "1 Yard" else "$n Yards"
            DistanceUnit.MILE -> if (one) "1 Meile" else "$n Meilen"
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
        LandmarkKind.TRAFFIC_SIGNALS -> "der Ampel"
        LandmarkKind.STOP_SIGN -> "dem Stoppschild"
        LandmarkKind.FUEL -> "der Tankstelle"
        LandmarkKind.CHARGING -> "der Ladestation"
        LandmarkKind.TOLL -> "der Mautstelle"
        LandmarkKind.SERVICES -> "der Raststätte"
        LandmarkKind.REST_AREA -> "dem Rastplatz"
        LandmarkKind.PARKING -> "dem Parkplatz"
        LandmarkKind.BRIDGE -> "der Brücke"
        LandmarkKind.TUNNEL -> "dem Tunnel"
        LandmarkKind.RAILWAY_CROSSING -> "dem Bahnübergang"
        LandmarkKind.NAMED_PLACE -> ""
        LandmarkKind.BANK -> "der Bank"
        LandmarkKind.ATM -> "dem Geldautomaten"
        LandmarkKind.TEMPLE -> "dem Tempel"
        LandmarkKind.MOSQUE -> "der Moschee"
        LandmarkKind.CHURCH -> "der Kirche"
        LandmarkKind.GURDWARA -> "dem Gurdwara"
        LandmarkKind.PLACE_OF_WORSHIP -> "der Andachtsstätte"
        LandmarkKind.METRO_STATION -> "der U-Bahn-Station"
        LandmarkKind.RAIL_STATION -> "dem Bahnhof"
        LandmarkKind.HOSPITAL -> "dem Krankenhaus"
        LandmarkKind.SCHOOL -> "der Schule"
        LandmarkKind.COLLEGE -> "der Hochschule"
        LandmarkKind.MALL -> "dem Einkaufszentrum"
        LandmarkKind.POLICE_STATION -> "der Polizeiwache"
        LandmarkKind.POST_OFFICE -> "der Post"
        LandmarkKind.PARK -> "dem Park"
        LandmarkKind.RESTAURANT -> "dem Restaurant"
    }

    // No embed() override: German capitalizes all nouns, so lowercasing the first
    // word would be wrong for noun-initial instructions ("Auffahrt nehmen"). The
    // templates already lowercase the side words ("links", "rechts") that can sit
    // mid-sentence, so the default identity embed reads correctly.

    override fun sentence(fragment: String): String = fragment.replaceFirstChar { it.uppercaseChar() }
}
