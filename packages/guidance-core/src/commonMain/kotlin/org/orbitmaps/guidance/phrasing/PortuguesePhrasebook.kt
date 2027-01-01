package org.orbitmaps.guidance.phrasing

import org.orbitmaps.guidance.TurnDirection

/**
 * Portuguese (pt) turn phrases. A first pass by the app, NOT reviewed by a
 * native speaker: gendered articles, "de o"→"do" / "em o"→"no" contractions and
 * number agreement are approximated and should be checked, as should the split
 * between European and Brazilian usage. Distances use the shared dot-decimal
 * number formatting.
 */
public object PortuguesePhrasebook : Phrasebook {
    override val language: String = "pt"

    private val templates: Map<PhraseKey, String> = mapOf(
        PhraseKey.DEPART to "Inicie o trajeto",
        PhraseKey.CONTINUE to "Continue",
        PhraseKey.CONTINUE_STRAIGHT to "Siga em frente",
        PhraseKey.TURN to "Vire à {side}",
        PhraseKey.TURN_SLIGHT to "Mantenha-se ligeiramente à {side}",
        PhraseKey.TURN_SHARP to "Vire acentuadamente à {side}",
        PhraseKey.UTURN to "Faça o retorno",
        PhraseKey.KEEP to "Mantenha-se à {side}",
        PhraseKey.KEEP_STRAIGHT to "Mantenha-se em frente",
        PhraseKey.MERGE to "Entre na via",
        PhraseKey.MERGE_SIDE to "Entre na via pela {side}",
        PhraseKey.ON_RAMP to "Pegue o acesso",
        PhraseKey.ON_RAMP_SIDE to "Pegue o acesso à {side}",
        PhraseKey.OFF_RAMP to "Pegue a saída",
        PhraseKey.OFF_RAMP_SIDE to "Pegue a saída à {side}",
        PhraseKey.OFF_RAMP_NUMBERED to "Pegue a saída {exit}",
        PhraseKey.ROUNDABOUT to "Entre na rotatória",
        PhraseKey.ROUNDABOUT_EXIT_N to "Na rotatória, pegue a {ordinal} saída",
        PhraseKey.ROUNDABOUT_LEAVE to "Saia da rotatória",
        PhraseKey.END_OF_ROAD to "No fim da via, vire à {side}",
        PhraseKey.FERRY to "Pegue a balsa",
        PhraseKey.ARRIVE to "Seu destino está à frente",
        PhraseKey.ARRIVE_SIDE to "Seu destino está à {side}",
        PhraseKey.ARRIVED to "Você chegou",
        PhraseKey.ARRIVED_SIDE to "Você chegou. Seu destino está à {side}",
        PhraseKey.ONTO to "para {road}",
        PhraseKey.ON to "na {road}",
        PhraseKey.TOWARDS to "em direção a {towards}",
        PhraseKey.ONTO_TOWARDS to "para {road} em direção a {towards}",
        PhraseKey.EXIT_NUMBER_BANNER to "Saída {exit}",
        PhraseKey.ROAD_SERVICE to "para a via marginal",
        PhraseKey.ROAD_SLIP to "para a via de acesso",
        PhraseKey.ROAD_FLYOVER to "pelo viaduto",
        PhraseKey.ROAD_UNDERPASS to "pela passagem inferior",
        PhraseKey.ROAD_STAY_EXPRESSWAY to "para permanecer na via expressa",
        PhraseKey.ROAD_STAY_MAIN to "para permanecer na via principal",
        PhraseKey.ROAD_KIND_TOWARDS to "{kind} em direção a {towards}",
        PhraseKey.IN_DISTANCE to "Em {distance}, {instruction}",
        PhraseKey.NOW to "{instruction} agora",
        PhraseKey.THEN to "Depois {instruction}",
        PhraseKey.WITH_LANDMARK to "{instruction} {landmark}",
        PhraseKey.WITH_LANES to "{instruction}. {lanes}",
        PhraseKey.LANDMARK_AFTER to "depois de {thing}",
        PhraseKey.LANDMARK_BEFORE to "antes de {thing}",
        PhraseKey.LANDMARK_AT to "junto a {thing}",
        PhraseKey.LANDMARK_NAMED_THING to "{thing} {name}",
        PhraseKey.LANDMARK_AFTER_PLACE to "depois de {name}",
        PhraseKey.LANDMARK_BEFORE_PLACE to "antes de {name}",
        PhraseKey.LANDMARK_AT_PLACE to "junto a {name}",
        PhraseKey.LANES_EDGE_ONE to "Use a faixa da {side}",
        PhraseKey.LANES_EDGE_MANY to "Use as {count} faixas da {side}",
        PhraseKey.LANES_MIDDLE_ONE to "Use a faixa central",
        PhraseKey.LANES_MIDDLE_MANY to "Use as {count} faixas centrais",
    )

    init {
        check(templates.keys == PhraseKey.entries.toSet()) { "Portuguese phrasebook is missing a template" }
    }

    override fun template(key: PhraseKey): String = templates.getValue(key)

    override fun side(direction: TurnDirection): String = when (direction.side) {
        -1 -> "esquerda"
        1 -> "direita"
        else -> "em frente"
    }

    private val ordinals = listOf(
        "primeira", "segunda", "terceira", "quarta", "quinta",
        "sexta", "sétima", "oitava", "nona", "décima",
    )

    override fun ordinal(n: Int): String = ordinals.getOrNull(n - 1) ?: "${n}.ª"

    private val counts = listOf("uma", "duas", "três", "quatro", "cinco", "seis", "sete", "oito", "nove")

    override fun count(n: Int): String = counts.getOrNull(n - 1) ?: n.toString()

    override fun spokenDistance(d: RoundedDistance): String {
        d.fraction?.let {
            return when (it) {
                MileFraction.QUARTER -> "um quarto de milha"
                MileFraction.HALF -> "meia milha"
                MileFraction.THREE_QUARTERS -> "três quartos de milha"
            }
        }
        val n = d.number()
        val one = n == "1"
        return when (d.unit) {
            DistanceUnit.METRE -> if (one) "1 metro" else "$n metros"
            DistanceUnit.KILOMETRE -> if (one) "1 quilômetro" else "$n quilômetros"
            DistanceUnit.FOOT -> if (one) "1 pé" else "$n pés"
            DistanceUnit.YARD -> if (one) "1 jarda" else "$n jardas"
            DistanceUnit.MILE -> if (one) "1 milha" else "$n milhas"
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
        LandmarkKind.TRAFFIC_SIGNALS -> "o semáforo"
        LandmarkKind.STOP_SIGN -> "a placa de pare"
        LandmarkKind.FUEL -> "o posto de combustível"
        LandmarkKind.CHARGING -> "o posto de recarga"
        LandmarkKind.TOLL -> "o pedágio"
        LandmarkKind.SERVICES -> "a área de serviço"
        LandmarkKind.REST_AREA -> "a área de descanso"
        LandmarkKind.PARKING -> "o estacionamento"
        LandmarkKind.BRIDGE -> "a ponte"
        LandmarkKind.TUNNEL -> "o túnel"
        LandmarkKind.RAILWAY_CROSSING -> "a passagem de nível"
        LandmarkKind.NAMED_PLACE -> ""
        LandmarkKind.BANK -> "o banco"
        LandmarkKind.ATM -> "o caixa eletrônico"
        LandmarkKind.TEMPLE -> "o templo"
        LandmarkKind.MOSQUE -> "a mesquita"
        LandmarkKind.CHURCH -> "a igreja"
        LandmarkKind.GURDWARA -> "o gurdwara"
        LandmarkKind.PLACE_OF_WORSHIP -> "o local de culto"
        LandmarkKind.METRO_STATION -> "a estação de metrô"
        LandmarkKind.RAIL_STATION -> "a estação de trem"
        LandmarkKind.HOSPITAL -> "o hospital"
        LandmarkKind.SCHOOL -> "a escola"
        LandmarkKind.COLLEGE -> "a faculdade"
        LandmarkKind.MALL -> "o shopping"
        LandmarkKind.POLICE_STATION -> "a delegacia"
        LandmarkKind.POST_OFFICE -> "os correios"
        LandmarkKind.PARK -> "o parque"
        LandmarkKind.RESTAURANT -> "o restaurante"
    }

    override fun embed(fragment: String): String =
        if (fragment.isEmpty()) fragment else fragment.replaceFirstChar { it.lowercaseChar() }

    override fun sentence(fragment: String): String = fragment.replaceFirstChar { it.uppercaseChar() }
}
