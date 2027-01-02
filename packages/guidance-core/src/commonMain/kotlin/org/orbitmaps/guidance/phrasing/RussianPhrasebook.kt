package org.orbitmaps.guidance.phrasing

import org.orbitmaps.guidance.TurnDirection

/**
 * Russian (ru) turn phrases. A first pass by the app, NOT reviewed by a native
 * speaker: Russian numeral–noun agreement has three plural forms (метр / метра /
 * метров) and this book uses a single genitive-plural form for counts above one,
 * so e.g. "2 метров" is not perfectly declined. Case endings on nouns after
 * prepositions are approximated and should be checked. Distances use the shared
 * dot-decimal number formatting.
 */
public object RussianPhrasebook : Phrasebook {
    override val language: String = "ru"

    private val templates: Map<PhraseKey, String> = mapOf(
        PhraseKey.DEPART to "Начните движение",
        PhraseKey.CONTINUE to "Продолжайте движение",
        PhraseKey.CONTINUE_STRAIGHT to "Двигайтесь прямо",
        PhraseKey.TURN to "Поверните {side}",
        PhraseKey.TURN_SLIGHT to "Плавно поверните {side}",
        PhraseKey.TURN_SHARP to "Резко поверните {side}",
        PhraseKey.UTURN to "Развернитесь",
        PhraseKey.KEEP to "Держитесь {side}",
        PhraseKey.KEEP_STRAIGHT to "Держитесь прямо",
        PhraseKey.MERGE to "Перестройтесь в поток",
        PhraseKey.MERGE_SIDE to "Перестройтесь {side}",
        PhraseKey.ON_RAMP to "Съезжайте на съезд",
        PhraseKey.ON_RAMP_SIDE to "Съезжайте на съезд {side}",
        PhraseKey.OFF_RAMP to "Уходите на съезд",
        PhraseKey.OFF_RAMP_SIDE to "Уходите на съезд {side}",
        PhraseKey.OFF_RAMP_NUMBERED to "Уходите на съезд {exit}",
        PhraseKey.ROUNDABOUT to "Въезжайте на кольцо",
        PhraseKey.ROUNDABOUT_EXIT_N to "На кольце сверните на {ordinal} съезд",
        PhraseKey.ROUNDABOUT_LEAVE to "Съезжайте с кольца",
        PhraseKey.END_OF_ROAD to "В конце дороги поверните {side}",
        PhraseKey.FERRY to "Воспользуйтесь паромом",
        PhraseKey.ARRIVE to "Пункт назначения впереди",
        PhraseKey.ARRIVE_SIDE to "Пункт назначения {side}",
        PhraseKey.ARRIVED to "Вы прибыли",
        PhraseKey.ARRIVED_SIDE to "Вы прибыли. Пункт назначения {side}",
        PhraseKey.ONTO to "на {road}",
        PhraseKey.ON to "по {road}",
        PhraseKey.TOWARDS to "в сторону {towards}",
        PhraseKey.ONTO_TOWARDS to "на {road} в сторону {towards}",
        PhraseKey.EXIT_NUMBER_BANNER to "Съезд {exit}",
        PhraseKey.ROAD_SERVICE to "на дублёр",
        PhraseKey.ROAD_SLIP to "на съезд",
        PhraseKey.ROAD_FLYOVER to "на эстакаду",
        PhraseKey.ROAD_UNDERPASS to "в тоннель",
        PhraseKey.ROAD_STAY_EXPRESSWAY to "чтобы остаться на скоростной дороге",
        PhraseKey.ROAD_STAY_MAIN to "чтобы остаться на главной дороге",
        PhraseKey.ROAD_KIND_TOWARDS to "{kind} в сторону {towards}",
        PhraseKey.IN_DISTANCE to "Через {distance} {instruction}",
        PhraseKey.NOW to "{instruction} сейчас",
        PhraseKey.THEN to "Затем {instruction}",
        PhraseKey.WITH_LANDMARK to "{instruction} {landmark}",
        PhraseKey.WITH_LANES to "{instruction}. {lanes}",
        PhraseKey.LANDMARK_AFTER to "после {thing}",
        PhraseKey.LANDMARK_BEFORE to "не доезжая до {thing}",
        PhraseKey.LANDMARK_AT to "у {thing}",
        PhraseKey.LANDMARK_NAMED_THING to "{thing} {name}",
        PhraseKey.LANDMARK_AFTER_PLACE to "после {name}",
        PhraseKey.LANDMARK_BEFORE_PLACE to "не доезжая до {name}",
        PhraseKey.LANDMARK_AT_PLACE to "у {name}",
        PhraseKey.LANES_EDGE_ONE to "Займите {side} полосу",
        PhraseKey.LANES_EDGE_MANY to "Займите {count} {side} полосы",
        PhraseKey.LANES_MIDDLE_ONE to "Займите среднюю полосу",
        PhraseKey.LANES_MIDDLE_MANY to "Займите {count} средние полосы",
    )

    init {
        check(templates.keys == PhraseKey.entries.toSet()) { "Russian phrasebook is missing a template" }
    }

    override fun template(key: PhraseKey): String = templates.getValue(key)

    override fun side(direction: TurnDirection): String = when (direction.side) {
        -1 -> "налево"
        1 -> "направо"
        else -> "прямо"
    }

    private val ordinals = listOf(
        "первый", "второй", "третий", "четвёртый", "пятый",
        "шестой", "седьмой", "восьмой", "девятый", "десятый",
    )

    override fun ordinal(n: Int): String = ordinals.getOrNull(n - 1) ?: "${n}-й"

    private val counts = listOf("одну", "две", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять")

    override fun count(n: Int): String = counts.getOrNull(n - 1) ?: n.toString()

    override fun spokenDistance(d: RoundedDistance): String {
        d.fraction?.let {
            return when (it) {
                MileFraction.QUARTER -> "четверть мили"
                MileFraction.HALF -> "полмили"
                MileFraction.THREE_QUARTERS -> "три четверти мили"
            }
        }
        val n = d.number()
        val one = n == "1"
        return when (d.unit) {
            DistanceUnit.METRE -> if (one) "1 метр" else "$n метров"
            DistanceUnit.KILOMETRE -> if (one) "1 километр" else "$n километров"
            DistanceUnit.FOOT -> if (one) "1 фут" else "$n футов"
            DistanceUnit.YARD -> if (one) "1 ярд" else "$n ярдов"
            DistanceUnit.MILE -> if (one) "1 миля" else "$n миль"
        }
    }

    override fun displayDistance(d: RoundedDistance): String {
        val n = d.number()
        return when (d.unit) {
            DistanceUnit.METRE -> "$n м"
            DistanceUnit.KILOMETRE -> "$n км"
            DistanceUnit.FOOT -> "$n фт"
            DistanceUnit.YARD -> "$n ярд"
            DistanceUnit.MILE -> "$n миль"
        }
    }

    override fun landmarkThing(kind: LandmarkKind): String = when (kind) {
        LandmarkKind.TRAFFIC_SIGNALS -> "светофора"
        LandmarkKind.STOP_SIGN -> "знака стоп"
        LandmarkKind.FUEL -> "заправки"
        LandmarkKind.CHARGING -> "зарядной станции"
        LandmarkKind.TOLL -> "пункта оплаты"
        LandmarkKind.SERVICES -> "зоны обслуживания"
        LandmarkKind.REST_AREA -> "зоны отдыха"
        LandmarkKind.PARKING -> "парковки"
        LandmarkKind.BRIDGE -> "моста"
        LandmarkKind.TUNNEL -> "тоннеля"
        LandmarkKind.RAILWAY_CROSSING -> "переезда"
        LandmarkKind.NAMED_PLACE -> ""
        LandmarkKind.BANK -> "банка"
        LandmarkKind.ATM -> "банкомата"
        LandmarkKind.TEMPLE -> "храма"
        LandmarkKind.MOSQUE -> "мечети"
        LandmarkKind.CHURCH -> "церкви"
        LandmarkKind.GURDWARA -> "гурдвары"
        LandmarkKind.PLACE_OF_WORSHIP -> "места поклонения"
        LandmarkKind.METRO_STATION -> "станции метро"
        LandmarkKind.RAIL_STATION -> "вокзала"
        LandmarkKind.HOSPITAL -> "больницы"
        LandmarkKind.SCHOOL -> "школы"
        LandmarkKind.COLLEGE -> "университета"
        LandmarkKind.MALL -> "торгового центра"
        LandmarkKind.POLICE_STATION -> "полицейского участка"
        LandmarkKind.POST_OFFICE -> "почты"
        LandmarkKind.PARK -> "парка"
        LandmarkKind.RESTAURANT -> "ресторана"
    }

    override fun embed(fragment: String): String =
        if (fragment.isEmpty()) fragment else fragment.replaceFirstChar { it.lowercaseChar() }

    override fun sentence(fragment: String): String = fragment.replaceFirstChar { it.uppercaseChar() }
}
