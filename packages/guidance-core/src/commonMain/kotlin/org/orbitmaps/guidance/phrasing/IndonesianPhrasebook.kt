package org.orbitmaps.guidance.phrasing

import org.orbitmaps.guidance.TurnDirection

/**
 * Indonesian (id) turn phrases. A first pass by the app, NOT reviewed by a
 * native speaker; wording should be checked for natural spoken phrasing.
 * Distances use the shared dot-decimal number formatting.
 */
public object IndonesianPhrasebook : Phrasebook {
    override val language: String = "id"

    private val templates: Map<PhraseKey, String> = mapOf(
        PhraseKey.DEPART to "Mulai perjalanan",
        PhraseKey.CONTINUE to "Lanjutkan",
        PhraseKey.CONTINUE_STRAIGHT to "Jalan lurus",
        PhraseKey.TURN to "Belok {side}",
        PhraseKey.TURN_SLIGHT to "Sedikit ke {side}",
        PhraseKey.TURN_SHARP to "Belok tajam ke {side}",
        PhraseKey.UTURN to "Putar balik",
        PhraseKey.KEEP to "Tetap di {side}",
        PhraseKey.KEEP_STRAIGHT to "Tetap lurus",
        PhraseKey.MERGE to "Bergabung",
        PhraseKey.MERGE_SIDE to "Bergabung ke {side}",
        PhraseKey.ON_RAMP to "Ambil jalan masuk",
        PhraseKey.ON_RAMP_SIDE to "Ambil jalan masuk di {side}",
        PhraseKey.OFF_RAMP to "Ambil jalan keluar",
        PhraseKey.OFF_RAMP_SIDE to "Ambil jalan keluar di {side}",
        PhraseKey.OFF_RAMP_NUMBERED to "Ambil jalan keluar {exit}",
        PhraseKey.ROUNDABOUT to "Masuk bundaran",
        PhraseKey.ROUNDABOUT_EXIT_N to "Di bundaran, ambil jalan keluar {ordinal}",
        PhraseKey.ROUNDABOUT_LEAVE to "Keluar dari bundaran",
        PhraseKey.END_OF_ROAD to "Di ujung jalan, belok {side}",
        PhraseKey.FERRY to "Naik feri",
        PhraseKey.ARRIVE to "Tujuan Anda ada di depan",
        PhraseKey.ARRIVE_SIDE to "Tujuan Anda ada di sebelah {side}",
        PhraseKey.ARRIVED to "Anda telah tiba",
        PhraseKey.ARRIVED_SIDE to "Anda telah tiba. Tujuan ada di sebelah {side}",
        PhraseKey.ONTO to "ke {road}",
        PhraseKey.ON to "di {road}",
        PhraseKey.TOWARDS to "menuju {towards}",
        PhraseKey.ONTO_TOWARDS to "ke {road} menuju {towards}",
        PhraseKey.EXIT_NUMBER_BANNER to "Keluar {exit}",
        PhraseKey.ROAD_SERVICE to "ke jalan pendamping",
        PhraseKey.ROAD_SLIP to "ke jalan penghubung",
        PhraseKey.ROAD_FLYOVER to "melewati jalan layang",
        PhraseKey.ROAD_UNDERPASS to "masuk ke terowongan",
        PhraseKey.ROAD_STAY_EXPRESSWAY to "untuk tetap di jalan bebas hambatan",
        PhraseKey.ROAD_STAY_MAIN to "untuk tetap di jalan utama",
        PhraseKey.ROAD_KIND_TOWARDS to "{kind} menuju {towards}",
        PhraseKey.IN_DISTANCE to "Dalam {distance}, {instruction}",
        PhraseKey.NOW to "{instruction} sekarang",
        PhraseKey.THEN to "Lalu {instruction}",
        PhraseKey.WITH_LANDMARK to "{instruction} {landmark}",
        PhraseKey.WITH_LANES to "{instruction}. {lanes}",
        PhraseKey.LANDMARK_AFTER to "setelah {thing}",
        PhraseKey.LANDMARK_BEFORE to "sebelum {thing}",
        PhraseKey.LANDMARK_AT to "di {thing}",
        PhraseKey.LANDMARK_NAMED_THING to "{thing} {name}",
        PhraseKey.LANDMARK_AFTER_PLACE to "setelah {name}",
        PhraseKey.LANDMARK_BEFORE_PLACE to "sebelum {name}",
        PhraseKey.LANDMARK_AT_PLACE to "di {name}",
        PhraseKey.LANES_EDGE_ONE to "Gunakan lajur paling {side}",
        PhraseKey.LANES_EDGE_MANY to "Gunakan {count} lajur {side}",
        PhraseKey.LANES_MIDDLE_ONE to "Gunakan lajur tengah",
        PhraseKey.LANES_MIDDLE_MANY to "Gunakan {count} lajur tengah",
    )

    init {
        check(templates.keys == PhraseKey.entries.toSet()) { "Indonesian phrasebook is missing a template" }
    }

    override fun template(key: PhraseKey): String = templates.getValue(key)

    override fun side(direction: TurnDirection): String = when (direction.side) {
        -1 -> "kiri"
        1 -> "kanan"
        else -> "lurus"
    }

    private val ordinals = listOf(
        "pertama", "kedua", "ketiga", "keempat", "kelima",
        "keenam", "ketujuh", "kedelapan", "kesembilan", "kesepuluh",
    )

    override fun ordinal(n: Int): String = ordinals.getOrNull(n - 1) ?: "ke-$n"

    private val counts = listOf("satu", "dua", "tiga", "empat", "lima", "enam", "tujuh", "delapan", "sembilan")

    override fun count(n: Int): String = counts.getOrNull(n - 1) ?: n.toString()

    override fun spokenDistance(d: RoundedDistance): String {
        d.fraction?.let {
            return when (it) {
                MileFraction.QUARTER -> "seperempat mil"
                MileFraction.HALF -> "setengah mil"
                MileFraction.THREE_QUARTERS -> "tiga perempat mil"
            }
        }
        val n = d.number()
        return when (d.unit) {
            DistanceUnit.METRE -> "$n meter"
            DistanceUnit.KILOMETRE -> "$n kilometer"
            DistanceUnit.FOOT -> "$n kaki"
            DistanceUnit.YARD -> "$n yard"
            DistanceUnit.MILE -> "$n mil"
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
        LandmarkKind.TRAFFIC_SIGNALS -> "lampu lalu lintas"
        LandmarkKind.STOP_SIGN -> "rambu berhenti"
        LandmarkKind.FUEL -> "SPBU"
        LandmarkKind.CHARGING -> "stasiun pengisian"
        LandmarkKind.TOLL -> "gerbang tol"
        LandmarkKind.SERVICES -> "rest area"
        LandmarkKind.REST_AREA -> "rest area"
        LandmarkKind.PARKING -> "tempat parkir"
        LandmarkKind.BRIDGE -> "jembatan"
        LandmarkKind.TUNNEL -> "terowongan"
        LandmarkKind.RAILWAY_CROSSING -> "perlintasan kereta"
        LandmarkKind.NAMED_PLACE -> ""
        LandmarkKind.BANK -> "bank"
        LandmarkKind.ATM -> "ATM"
        LandmarkKind.TEMPLE -> "pura"
        LandmarkKind.MOSQUE -> "masjid"
        LandmarkKind.CHURCH -> "gereja"
        LandmarkKind.GURDWARA -> "gurdwara"
        LandmarkKind.PLACE_OF_WORSHIP -> "tempat ibadah"
        LandmarkKind.METRO_STATION -> "stasiun MRT"
        LandmarkKind.RAIL_STATION -> "stasiun kereta"
        LandmarkKind.HOSPITAL -> "rumah sakit"
        LandmarkKind.SCHOOL -> "sekolah"
        LandmarkKind.COLLEGE -> "universitas"
        LandmarkKind.MALL -> "mal"
        LandmarkKind.POLICE_STATION -> "kantor polisi"
        LandmarkKind.POST_OFFICE -> "kantor pos"
        LandmarkKind.PARK -> "taman"
        LandmarkKind.RESTAURANT -> "restoran"
    }

    override fun embed(fragment: String): String =
        if (fragment.isEmpty()) fragment else fragment.replaceFirstChar { it.lowercaseChar() }

    override fun sentence(fragment: String): String = fragment.replaceFirstChar { it.uppercaseChar() }
}
