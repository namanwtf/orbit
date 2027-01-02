package org.orbitmaps.guidance.phrasing

import org.orbitmaps.guidance.TurnDirection

/**
 * Spanish (es) turn phrases. A first pass by the app, NOT reviewed by a native
 * speaker: gendered articles, "de el"→"del" / "a el"→"al" contractions and
 * number agreement are approximated and should be checked. Distances fall back
 * to the shared number formatting (a dot decimal), so "1.5 km" is spoken with a
 * dot rather than the Spanish comma.
 */
public object SpanishPhrasebook : Phrasebook {
    override val language: String = "es"

    private val templates: Map<PhraseKey, String> = mapOf(
        PhraseKey.DEPART to "Comience la ruta",
        PhraseKey.CONTINUE to "Continúe",
        PhraseKey.CONTINUE_STRAIGHT to "Siga recto",
        PhraseKey.TURN to "Gire a la {side}",
        PhraseKey.TURN_SLIGHT to "Gire ligeramente a la {side}",
        PhraseKey.TURN_SHARP to "Gire bruscamente a la {side}",
        PhraseKey.UTURN to "Haga un cambio de sentido",
        PhraseKey.KEEP to "Manténgase a la {side}",
        PhraseKey.KEEP_STRAIGHT to "Manténgase recto",
        PhraseKey.MERGE to "Incorpórese",
        PhraseKey.MERGE_SIDE to "Incorpórese por la {side}",
        PhraseKey.ON_RAMP to "Tome la rampa",
        PhraseKey.ON_RAMP_SIDE to "Tome la rampa de la {side}",
        PhraseKey.OFF_RAMP to "Tome la salida",
        PhraseKey.OFF_RAMP_SIDE to "Tome la salida de la {side}",
        PhraseKey.OFF_RAMP_NUMBERED to "Tome la salida {exit}",
        PhraseKey.ROUNDABOUT to "Entre en la rotonda",
        PhraseKey.ROUNDABOUT_EXIT_N to "En la rotonda, tome la {ordinal} salida",
        PhraseKey.ROUNDABOUT_LEAVE to "Salga de la rotonda",
        PhraseKey.END_OF_ROAD to "Al final de la vía, gire a la {side}",
        PhraseKey.FERRY to "Tome el ferry",
        PhraseKey.ARRIVE to "Su destino está más adelante",
        PhraseKey.ARRIVE_SIDE to "Su destino está a la {side}",
        PhraseKey.ARRIVED to "Ha llegado",
        PhraseKey.ARRIVED_SIDE to "Ha llegado. Su destino está a la {side}",
        PhraseKey.ONTO to "por {road}",
        PhraseKey.ON to "por {road}",
        PhraseKey.TOWARDS to "en dirección a {towards}",
        PhraseKey.ONTO_TOWARDS to "por {road} en dirección a {towards}",
        PhraseKey.EXIT_NUMBER_BANNER to "Salida {exit}",
        PhraseKey.ROAD_SERVICE to "por la vía de servicio",
        PhraseKey.ROAD_SLIP to "por la vía de acceso",
        PhraseKey.ROAD_FLYOVER to "por el paso elevado",
        PhraseKey.ROAD_UNDERPASS to "por el paso inferior",
        PhraseKey.ROAD_STAY_EXPRESSWAY to "para seguir por la autovía",
        PhraseKey.ROAD_STAY_MAIN to "para seguir por la vía principal",
        PhraseKey.ROAD_KIND_TOWARDS to "{kind} en dirección a {towards}",
        PhraseKey.IN_DISTANCE to "En {distance}, {instruction}",
        PhraseKey.NOW to "{instruction} ahora",
        PhraseKey.THEN to "Luego {instruction}",
        PhraseKey.WITH_LANDMARK to "{instruction} {landmark}",
        PhraseKey.WITH_LANES to "{instruction}. {lanes}",
        PhraseKey.LANDMARK_AFTER to "después de {thing}",
        PhraseKey.LANDMARK_BEFORE to "antes de {thing}",
        PhraseKey.LANDMARK_AT to "junto a {thing}",
        PhraseKey.LANDMARK_NAMED_THING to "{thing} {name}",
        PhraseKey.LANDMARK_AFTER_PLACE to "después de {name}",
        PhraseKey.LANDMARK_BEFORE_PLACE to "antes de {name}",
        PhraseKey.LANDMARK_AT_PLACE to "junto a {name}",
        PhraseKey.LANES_EDGE_ONE to "Use el carril de la {side}",
        PhraseKey.LANES_EDGE_MANY to "Use los {count} carriles de la {side}",
        PhraseKey.LANES_MIDDLE_ONE to "Use el carril central",
        PhraseKey.LANES_MIDDLE_MANY to "Use los {count} carriles centrales",
    )

    init {
        check(templates.keys == PhraseKey.entries.toSet()) { "Spanish phrasebook is missing a template" }
    }

    override fun template(key: PhraseKey): String = templates.getValue(key)

    override fun side(direction: TurnDirection): String = when (direction.side) {
        -1 -> "izquierda"
        1 -> "derecha"
        else -> "recto"
    }

    private val ordinals = listOf(
        "primera", "segunda", "tercera", "cuarta", "quinta",
        "sexta", "séptima", "octava", "novena", "décima",
    )

    override fun ordinal(n: Int): String = ordinals.getOrNull(n - 1) ?: "${n}.ª"

    private val counts = listOf("uno", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve")

    override fun count(n: Int): String = counts.getOrNull(n - 1) ?: n.toString()

    override fun spokenDistance(d: RoundedDistance): String {
        d.fraction?.let {
            return when (it) {
                MileFraction.QUARTER -> "un cuarto de milla"
                MileFraction.HALF -> "media milla"
                MileFraction.THREE_QUARTERS -> "tres cuartos de milla"
            }
        }
        val n = d.number()
        val one = n == "1"
        return when (d.unit) {
            DistanceUnit.METRE -> if (one) "1 metro" else "$n metros"
            DistanceUnit.KILOMETRE -> if (one) "1 kilómetro" else "$n kilómetros"
            DistanceUnit.FOOT -> if (one) "1 pie" else "$n pies"
            DistanceUnit.YARD -> if (one) "1 yarda" else "$n yardas"
            DistanceUnit.MILE -> if (one) "1 milla" else "$n millas"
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
        LandmarkKind.TRAFFIC_SIGNALS -> "el semáforo"
        LandmarkKind.STOP_SIGN -> "la señal de stop"
        LandmarkKind.FUEL -> "la gasolinera"
        LandmarkKind.CHARGING -> "la estación de carga"
        LandmarkKind.TOLL -> "el peaje"
        LandmarkKind.SERVICES -> "el área de servicio"
        LandmarkKind.REST_AREA -> "el área de descanso"
        LandmarkKind.PARKING -> "el aparcamiento"
        LandmarkKind.BRIDGE -> "el puente"
        LandmarkKind.TUNNEL -> "el túnel"
        LandmarkKind.RAILWAY_CROSSING -> "el paso a nivel"
        LandmarkKind.NAMED_PLACE -> ""
        LandmarkKind.BANK -> "el banco"
        LandmarkKind.ATM -> "el cajero"
        LandmarkKind.TEMPLE -> "el templo"
        LandmarkKind.MOSQUE -> "la mezquita"
        LandmarkKind.CHURCH -> "la iglesia"
        LandmarkKind.GURDWARA -> "el gurdwara"
        LandmarkKind.PLACE_OF_WORSHIP -> "el lugar de culto"
        LandmarkKind.METRO_STATION -> "la estación de metro"
        LandmarkKind.RAIL_STATION -> "la estación de tren"
        LandmarkKind.HOSPITAL -> "el hospital"
        LandmarkKind.SCHOOL -> "la escuela"
        LandmarkKind.COLLEGE -> "la universidad"
        LandmarkKind.MALL -> "el centro comercial"
        LandmarkKind.POLICE_STATION -> "la comisaría"
        LandmarkKind.POST_OFFICE -> "la oficina de correos"
        LandmarkKind.PARK -> "el parque"
        LandmarkKind.RESTAURANT -> "el restaurante"
    }

    override fun embed(fragment: String): String =
        if (fragment.isEmpty()) fragment else fragment.replaceFirstChar { it.lowercaseChar() }

    override fun sentence(fragment: String): String = fragment.replaceFirstChar { it.uppercaseChar() }
}
