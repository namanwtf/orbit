package org.orbitmaps.guidance.phrasing

import org.orbitmaps.guidance.TurnDirection

/**
 * Arabic (ar) turn phrases, right-to-left. A first pass by the app, NOT reviewed
 * by a native speaker: case endings (i'rab), the dual form and numeral–noun
 * agreement are approximated and should be checked. Distances use the shared
 * number formatting (Western digits with a dot decimal). No sentence/embed
 * casing: the Arabic script has no letter case.
 */
public object ArabicPhrasebook : Phrasebook {
    override val language: String = "ar"

    private val templates: Map<PhraseKey, String> = mapOf(
        PhraseKey.DEPART to "ابدأ القيادة",
        PhraseKey.CONTINUE to "تابع",
        PhraseKey.CONTINUE_STRAIGHT to "تابع مستقيماً",
        PhraseKey.TURN to "انعطف إلى {side}",
        PhraseKey.TURN_SLIGHT to "انعطف قليلاً إلى {side}",
        PhraseKey.TURN_SHARP to "انعطف بحدة إلى {side}",
        PhraseKey.UTURN to "قم بالدوران للخلف",
        PhraseKey.KEEP to "الزم {side}",
        PhraseKey.KEEP_STRAIGHT to "الزم المسار المستقيم",
        PhraseKey.MERGE to "اندمج في المسار",
        PhraseKey.MERGE_SIDE to "اندمج إلى {side}",
        PhraseKey.ON_RAMP to "اسلك المنحدر",
        PhraseKey.ON_RAMP_SIDE to "اسلك المنحدر على {side}",
        PhraseKey.OFF_RAMP to "اسلك المخرج",
        PhraseKey.OFF_RAMP_SIDE to "اسلك المخرج على {side}",
        PhraseKey.OFF_RAMP_NUMBERED to "اسلك المخرج {exit}",
        PhraseKey.ROUNDABOUT to "ادخل الدوار",
        PhraseKey.ROUNDABOUT_EXIT_N to "عند الدوار، اسلك المخرج {ordinal}",
        PhraseKey.ROUNDABOUT_LEAVE to "اخرج من الدوار",
        PhraseKey.END_OF_ROAD to "في نهاية الطريق، انعطف إلى {side}",
        PhraseKey.FERRY to "استقل العبّارة",
        PhraseKey.ARRIVE to "وجهتك في الأمام",
        PhraseKey.ARRIVE_SIDE to "وجهتك على {side}",
        PhraseKey.ARRIVED to "لقد وصلت",
        PhraseKey.ARRIVED_SIDE to "لقد وصلت. وجهتك على {side}",
        PhraseKey.ONTO to "إلى {road}",
        PhraseKey.ON to "على {road}",
        PhraseKey.TOWARDS to "باتجاه {towards}",
        PhraseKey.ONTO_TOWARDS to "إلى {road} باتجاه {towards}",
        PhraseKey.EXIT_NUMBER_BANNER to "المخرج {exit}",
        PhraseKey.ROAD_SERVICE to "إلى الطريق الخدمي",
        PhraseKey.ROAD_SLIP to "إلى الطريق الفرعي",
        PhraseKey.ROAD_FLYOVER to "عبر الجسر العلوي",
        PhraseKey.ROAD_UNDERPASS to "إلى النفق السفلي",
        PhraseKey.ROAD_STAY_EXPRESSWAY to "للبقاء على الطريق السريع",
        PhraseKey.ROAD_STAY_MAIN to "للبقاء على الطريق الرئيسي",
        PhraseKey.ROAD_KIND_TOWARDS to "{kind} باتجاه {towards}",
        PhraseKey.IN_DISTANCE to "بعد {distance}، {instruction}",
        PhraseKey.NOW to "{instruction} الآن",
        PhraseKey.THEN to "ثم {instruction}",
        PhraseKey.WITH_LANDMARK to "{instruction} {landmark}",
        PhraseKey.WITH_LANES to "{instruction}. {lanes}",
        PhraseKey.LANDMARK_AFTER to "بعد {thing}",
        PhraseKey.LANDMARK_BEFORE to "قبل {thing}",
        PhraseKey.LANDMARK_AT to "عند {thing}",
        PhraseKey.LANDMARK_NAMED_THING to "{thing} {name}",
        PhraseKey.LANDMARK_AFTER_PLACE to "بعد {name}",
        PhraseKey.LANDMARK_BEFORE_PLACE to "قبل {name}",
        PhraseKey.LANDMARK_AT_PLACE to "عند {name}",
        PhraseKey.LANES_EDGE_ONE to "استخدم المسار {side}",
        PhraseKey.LANES_EDGE_MANY to "استخدم المسارات {count} على {side}",
        PhraseKey.LANES_MIDDLE_ONE to "استخدم المسار الأوسط",
        PhraseKey.LANES_MIDDLE_MANY to "استخدم المسارات {count} الوسطى",
    )

    init {
        check(templates.keys == PhraseKey.entries.toSet()) { "Arabic phrasebook is missing a template" }
    }

    override fun template(key: PhraseKey): String = templates.getValue(key)

    override fun side(direction: TurnDirection): String = when (direction.side) {
        -1 -> "اليسار"
        1 -> "اليمين"
        else -> "الأمام"
    }

    private val ordinals = listOf(
        "الأول", "الثاني", "الثالث", "الرابع", "الخامس",
        "السادس", "السابع", "الثامن", "التاسع", "العاشر",
    )

    override fun ordinal(n: Int): String = ordinals.getOrNull(n - 1) ?: "رقم $n"

    private val counts = listOf("واحد", "اثنين", "ثلاثة", "أربعة", "خمسة", "ستة", "سبعة", "ثمانية", "تسعة")

    override fun count(n: Int): String = counts.getOrNull(n - 1) ?: n.toString()

    override fun spokenDistance(d: RoundedDistance): String {
        d.fraction?.let {
            return when (it) {
                MileFraction.QUARTER -> "ربع ميل"
                MileFraction.HALF -> "نصف ميل"
                MileFraction.THREE_QUARTERS -> "ثلاثة أرباع ميل"
            }
        }
        val n = d.number()
        return when (d.unit) {
            DistanceUnit.METRE -> "$n متر"
            DistanceUnit.KILOMETRE -> "$n كيلومتر"
            DistanceUnit.FOOT -> "$n قدم"
            DistanceUnit.YARD -> "$n ياردة"
            DistanceUnit.MILE -> "$n ميل"
        }
    }

    override fun displayDistance(d: RoundedDistance): String {
        val n = d.number()
        return when (d.unit) {
            DistanceUnit.METRE -> "$n م"
            DistanceUnit.KILOMETRE -> "$n كم"
            DistanceUnit.FOOT -> "$n قدم"
            DistanceUnit.YARD -> "$n ياردة"
            DistanceUnit.MILE -> "$n ميل"
        }
    }

    override fun landmarkThing(kind: LandmarkKind): String = when (kind) {
        LandmarkKind.TRAFFIC_SIGNALS -> "الإشارة الضوئية"
        LandmarkKind.STOP_SIGN -> "علامة التوقف"
        LandmarkKind.FUEL -> "محطة الوقود"
        LandmarkKind.CHARGING -> "محطة الشحن"
        LandmarkKind.TOLL -> "بوابة الرسوم"
        LandmarkKind.SERVICES -> "منطقة الخدمات"
        LandmarkKind.REST_AREA -> "منطقة الاستراحة"
        LandmarkKind.PARKING -> "موقف السيارات"
        LandmarkKind.BRIDGE -> "الجسر"
        LandmarkKind.TUNNEL -> "النفق"
        LandmarkKind.RAILWAY_CROSSING -> "مزلقان القطار"
        LandmarkKind.NAMED_PLACE -> ""
        LandmarkKind.BANK -> "البنك"
        LandmarkKind.ATM -> "الصراف الآلي"
        LandmarkKind.TEMPLE -> "المعبد"
        LandmarkKind.MOSQUE -> "المسجد"
        LandmarkKind.CHURCH -> "الكنيسة"
        LandmarkKind.GURDWARA -> "المعبد السيخي"
        LandmarkKind.PLACE_OF_WORSHIP -> "دار العبادة"
        LandmarkKind.METRO_STATION -> "محطة المترو"
        LandmarkKind.RAIL_STATION -> "محطة القطار"
        LandmarkKind.HOSPITAL -> "المستشفى"
        LandmarkKind.SCHOOL -> "المدرسة"
        LandmarkKind.COLLEGE -> "الجامعة"
        LandmarkKind.MALL -> "المركز التجاري"
        LandmarkKind.POLICE_STATION -> "مركز الشرطة"
        LandmarkKind.POST_OFFICE -> "مكتب البريد"
        LandmarkKind.PARK -> "الحديقة"
        LandmarkKind.RESTAURANT -> "المطعم"
    }
}
