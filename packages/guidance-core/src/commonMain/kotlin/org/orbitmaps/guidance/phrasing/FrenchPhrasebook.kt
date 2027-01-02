package org.orbitmaps.guidance.phrasing

import org.orbitmaps.guidance.TurnDirection

/**
 * French (fr) turn phrases. A first pass by the app, NOT reviewed by a native
 * speaker: gendered articles, "de le"→"du" / "à le"→"au" contractions, elisions
 * ("de la" vs "de l'") and number agreement are approximated and should be
 * checked. Distances use the shared dot-decimal number formatting.
 */
public object FrenchPhrasebook : Phrasebook {
    override val language: String = "fr"

    private val templates: Map<PhraseKey, String> = mapOf(
        PhraseKey.DEPART to "Prenez la route",
        PhraseKey.CONTINUE to "Continuez",
        PhraseKey.CONTINUE_STRAIGHT to "Continuez tout droit",
        PhraseKey.TURN to "Tournez à {side}",
        PhraseKey.TURN_SLIGHT to "Serrez à {side}",
        PhraseKey.TURN_SHARP to "Tournez franchement à {side}",
        PhraseKey.UTURN to "Faites demi-tour",
        PhraseKey.KEEP to "Gardez votre {side}",
        PhraseKey.KEEP_STRAIGHT to "Restez tout droit",
        PhraseKey.MERGE to "Insérez-vous",
        PhraseKey.MERGE_SIDE to "Insérez-vous à {side}",
        PhraseKey.ON_RAMP to "Prenez la bretelle",
        PhraseKey.ON_RAMP_SIDE to "Prenez la bretelle à {side}",
        PhraseKey.OFF_RAMP to "Prenez la sortie",
        PhraseKey.OFF_RAMP_SIDE to "Prenez la sortie à {side}",
        PhraseKey.OFF_RAMP_NUMBERED to "Prenez la sortie {exit}",
        PhraseKey.ROUNDABOUT to "Entrez dans le rond-point",
        PhraseKey.ROUNDABOUT_EXIT_N to "Au rond-point, prenez la {ordinal} sortie",
        PhraseKey.ROUNDABOUT_LEAVE to "Quittez le rond-point",
        PhraseKey.END_OF_ROAD to "Au bout de la route, tournez à {side}",
        PhraseKey.FERRY to "Prenez le ferry",
        PhraseKey.ARRIVE to "Votre destination est droit devant",
        PhraseKey.ARRIVE_SIDE to "Votre destination est sur votre {side}",
        PhraseKey.ARRIVED to "Vous êtes arrivé",
        PhraseKey.ARRIVED_SIDE to "Vous êtes arrivé. Votre destination est sur votre {side}",
        PhraseKey.ONTO to "sur {road}",
        PhraseKey.ON to "sur {road}",
        PhraseKey.TOWARDS to "en direction de {towards}",
        PhraseKey.ONTO_TOWARDS to "sur {road} en direction de {towards}",
        PhraseKey.EXIT_NUMBER_BANNER to "Sortie {exit}",
        PhraseKey.ROAD_SERVICE to "sur la voie de desserte",
        PhraseKey.ROAD_SLIP to "sur la bretelle",
        PhraseKey.ROAD_FLYOVER to "sur le saut-de-mouton",
        PhraseKey.ROAD_UNDERPASS to "dans le passage souterrain",
        PhraseKey.ROAD_STAY_EXPRESSWAY to "pour rester sur la voie rapide",
        PhraseKey.ROAD_STAY_MAIN to "pour rester sur la route principale",
        PhraseKey.ROAD_KIND_TOWARDS to "{kind} en direction de {towards}",
        PhraseKey.IN_DISTANCE to "Dans {distance}, {instruction}",
        PhraseKey.NOW to "{instruction} maintenant",
        PhraseKey.THEN to "Puis {instruction}",
        PhraseKey.WITH_LANDMARK to "{instruction} {landmark}",
        PhraseKey.WITH_LANES to "{instruction}. {lanes}",
        PhraseKey.LANDMARK_AFTER to "après {thing}",
        PhraseKey.LANDMARK_BEFORE to "avant {thing}",
        PhraseKey.LANDMARK_AT to "au niveau de {thing}",
        PhraseKey.LANDMARK_NAMED_THING to "{thing} {name}",
        PhraseKey.LANDMARK_AFTER_PLACE to "après {name}",
        PhraseKey.LANDMARK_BEFORE_PLACE to "avant {name}",
        PhraseKey.LANDMARK_AT_PLACE to "au niveau de {name}",
        PhraseKey.LANES_EDGE_ONE to "Empruntez la voie de {side}",
        PhraseKey.LANES_EDGE_MANY to "Empruntez les {count} voies de {side}",
        PhraseKey.LANES_MIDDLE_ONE to "Empruntez la voie centrale",
        PhraseKey.LANES_MIDDLE_MANY to "Empruntez les {count} voies centrales",
    )

    init {
        check(templates.keys == PhraseKey.entries.toSet()) { "French phrasebook is missing a template" }
    }

    override fun template(key: PhraseKey): String = templates.getValue(key)

    override fun side(direction: TurnDirection): String = when (direction.side) {
        -1 -> "gauche"
        1 -> "droite"
        else -> "tout droit"
    }

    private val ordinals = listOf(
        "première", "deuxième", "troisième", "quatrième", "cinquième",
        "sixième", "septième", "huitième", "neuvième", "dixième",
    )

    override fun ordinal(n: Int): String = ordinals.getOrNull(n - 1) ?: "${n}e"

    private val counts = listOf("une", "deux", "trois", "quatre", "cinq", "six", "sept", "huit", "neuf")

    override fun count(n: Int): String = counts.getOrNull(n - 1) ?: n.toString()

    override fun spokenDistance(d: RoundedDistance): String {
        d.fraction?.let {
            return when (it) {
                MileFraction.QUARTER -> "un quart de mile"
                MileFraction.HALF -> "un demi-mile"
                MileFraction.THREE_QUARTERS -> "trois quarts de mile"
            }
        }
        val n = d.number()
        val one = n == "1"
        return when (d.unit) {
            DistanceUnit.METRE -> if (one) "1 mètre" else "$n mètres"
            DistanceUnit.KILOMETRE -> if (one) "1 kilomètre" else "$n kilomètres"
            DistanceUnit.FOOT -> if (one) "1 pied" else "$n pieds"
            DistanceUnit.YARD -> if (one) "1 yard" else "$n yards"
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
        LandmarkKind.TRAFFIC_SIGNALS -> "le feu"
        LandmarkKind.STOP_SIGN -> "le stop"
        LandmarkKind.FUEL -> "la station-service"
        LandmarkKind.CHARGING -> "la borne de recharge"
        LandmarkKind.TOLL -> "le péage"
        LandmarkKind.SERVICES -> "l'aire de service"
        LandmarkKind.REST_AREA -> "l'aire de repos"
        LandmarkKind.PARKING -> "le parking"
        LandmarkKind.BRIDGE -> "le pont"
        LandmarkKind.TUNNEL -> "le tunnel"
        LandmarkKind.RAILWAY_CROSSING -> "le passage à niveau"
        LandmarkKind.NAMED_PLACE -> ""
        LandmarkKind.BANK -> "la banque"
        LandmarkKind.ATM -> "le distributeur"
        LandmarkKind.TEMPLE -> "le temple"
        LandmarkKind.MOSQUE -> "la mosquée"
        LandmarkKind.CHURCH -> "l'église"
        LandmarkKind.GURDWARA -> "le gurdwara"
        LandmarkKind.PLACE_OF_WORSHIP -> "le lieu de culte"
        LandmarkKind.METRO_STATION -> "la station de métro"
        LandmarkKind.RAIL_STATION -> "la gare"
        LandmarkKind.HOSPITAL -> "l'hôpital"
        LandmarkKind.SCHOOL -> "l'école"
        LandmarkKind.COLLEGE -> "l'université"
        LandmarkKind.MALL -> "le centre commercial"
        LandmarkKind.POLICE_STATION -> "le commissariat"
        LandmarkKind.POST_OFFICE -> "la poste"
        LandmarkKind.PARK -> "le parc"
        LandmarkKind.RESTAURANT -> "le restaurant"
    }

    override fun embed(fragment: String): String =
        if (fragment.isEmpty()) fragment else fragment.replaceFirstChar { it.lowercaseChar() }

    override fun sentence(fragment: String): String = fragment.replaceFirstChar { it.uppercaseChar() }
}
