package org.orbitmaps.guidance.phrasing

import org.orbitmaps.guidance.TurnDirection

/**
 * Hindi (hi) turn phrases. A first pass by the app, NOT reviewed by a native
 * speaker. Hindi is verb-final, but the instruction builder appends the road
 * tail after the verb ("दाएँ मुड़ें मुख्य मार्ग पर" rather than the more natural
 * "मुख्य मार्ग पर दाएँ मुड़ें"); the wording is chosen to still be clear when
 * spoken in that order. Distances use the shared dot-decimal number formatting.
 * No sentence/embed casing: Devanagari has no letter case.
 */
public object HindiPhrasebook : Phrasebook {
    override val language: String = "hi"

    private val templates: Map<PhraseKey, String> = mapOf(
        PhraseKey.DEPART to "चलना शुरू करें",
        PhraseKey.CONTINUE to "चलते रहें",
        PhraseKey.CONTINUE_STRAIGHT to "सीधे चलते रहें",
        PhraseKey.TURN to "{side} मुड़ें",
        PhraseKey.TURN_SLIGHT to "थोड़ा {side} मुड़ें",
        PhraseKey.TURN_SHARP to "तीखा {side} मुड़ें",
        PhraseKey.UTURN to "यू-टर्न लें",
        PhraseKey.KEEP to "{side} ओर रहें",
        PhraseKey.KEEP_STRAIGHT to "सीधे रहें",
        PhraseKey.MERGE to "यातायात में मिलें",
        PhraseKey.MERGE_SIDE to "{side} ओर से यातायात में मिलें",
        PhraseKey.ON_RAMP to "रैंप लें",
        PhraseKey.ON_RAMP_SIDE to "{side} ओर की रैंप लें",
        PhraseKey.OFF_RAMP to "निकास लें",
        PhraseKey.OFF_RAMP_SIDE to "{side} ओर का निकास लें",
        PhraseKey.OFF_RAMP_NUMBERED to "निकास {exit} लें",
        PhraseKey.ROUNDABOUT to "चक्कर में प्रवेश करें",
        PhraseKey.ROUNDABOUT_EXIT_N to "चक्कर पर, {ordinal} निकास लें",
        PhraseKey.ROUNDABOUT_LEAVE to "चक्कर से बाहर निकलें",
        PhraseKey.END_OF_ROAD to "सड़क के अंत पर, {side} मुड़ें",
        PhraseKey.FERRY to "फ़ेरी लें",
        PhraseKey.ARRIVE to "आपका गंतव्य आगे है",
        PhraseKey.ARRIVE_SIDE to "आपका गंतव्य {side} ओर है",
        PhraseKey.ARRIVED to "आप पहुँच गए हैं",
        PhraseKey.ARRIVED_SIDE to "आप पहुँच गए हैं। आपका गंतव्य {side} ओर है",
        PhraseKey.ONTO to "{road} पर",
        PhraseKey.ON to "{road} पर",
        PhraseKey.TOWARDS to "{towards} की ओर",
        PhraseKey.ONTO_TOWARDS to "{road} पर, {towards} की ओर",
        PhraseKey.EXIT_NUMBER_BANNER to "निकास {exit}",
        PhraseKey.ROAD_SERVICE to "सर्विस रोड पर",
        PhraseKey.ROAD_SLIP to "स्लिप रोड पर",
        PhraseKey.ROAD_FLYOVER to "फ्लाईओवर पर",
        PhraseKey.ROAD_UNDERPASS to "अंडरपास में",
        PhraseKey.ROAD_STAY_EXPRESSWAY to "एक्सप्रेसवे पर बने रहने के लिए",
        PhraseKey.ROAD_STAY_MAIN to "मुख्य मार्ग पर बने रहने के लिए",
        PhraseKey.ROAD_KIND_TOWARDS to "{towards} की ओर {kind}",
        PhraseKey.IN_DISTANCE to "{distance} में, {instruction}",
        PhraseKey.NOW to "अभी {instruction}",
        PhraseKey.THEN to "फिर {instruction}",
        PhraseKey.WITH_LANDMARK to "{landmark} {instruction}",
        PhraseKey.WITH_LANES to "{instruction}. {lanes}",
        PhraseKey.LANDMARK_AFTER to "{thing} के बाद",
        PhraseKey.LANDMARK_BEFORE to "{thing} से पहले",
        PhraseKey.LANDMARK_AT to "{thing} के पास",
        PhraseKey.LANDMARK_NAMED_THING to "{name} {thing}",
        PhraseKey.LANDMARK_AFTER_PLACE to "{name} के बाद",
        PhraseKey.LANDMARK_BEFORE_PLACE to "{name} से पहले",
        PhraseKey.LANDMARK_AT_PLACE to "{name} के पास",
        PhraseKey.LANES_EDGE_ONE to "सबसे {side} लेन का उपयोग करें",
        PhraseKey.LANES_EDGE_MANY to "{side} ओर की {count} लेन का उपयोग करें",
        PhraseKey.LANES_MIDDLE_ONE to "बीच की लेन का उपयोग करें",
        PhraseKey.LANES_MIDDLE_MANY to "बीच की {count} लेन का उपयोग करें",
    )

    init {
        check(templates.keys == PhraseKey.entries.toSet()) { "Hindi phrasebook is missing a template" }
    }

    override fun template(key: PhraseKey): String = templates.getValue(key)

    override fun side(direction: TurnDirection): String = when (direction.side) {
        -1 -> "बाएँ"
        1 -> "दाएँ"
        else -> "सीधे"
    }

    private val ordinals = listOf(
        "पहला", "दूसरा", "तीसरा", "चौथा", "पाँचवाँ",
        "छठा", "सातवाँ", "आठवाँ", "नौवाँ", "दसवाँ",
    )

    override fun ordinal(n: Int): String = ordinals.getOrNull(n - 1) ?: "${n}वाँ"

    private val counts = listOf("एक", "दो", "तीन", "चार", "पाँच", "छह", "सात", "आठ", "नौ")

    override fun count(n: Int): String = counts.getOrNull(n - 1) ?: n.toString()

    override fun spokenDistance(d: RoundedDistance): String {
        d.fraction?.let {
            return when (it) {
                MileFraction.QUARTER -> "एक चौथाई मील"
                MileFraction.HALF -> "आधा मील"
                MileFraction.THREE_QUARTERS -> "पौन मील"
            }
        }
        val n = d.number()
        return when (d.unit) {
            DistanceUnit.METRE -> "$n मीटर"
            DistanceUnit.KILOMETRE -> "$n किलोमीटर"
            DistanceUnit.FOOT -> "$n फुट"
            DistanceUnit.YARD -> "$n गज़"
            DistanceUnit.MILE -> "$n मील"
        }
    }

    override fun displayDistance(d: RoundedDistance): String {
        val n = d.number()
        return when (d.unit) {
            DistanceUnit.METRE -> "$n मी"
            DistanceUnit.KILOMETRE -> "$n किमी"
            DistanceUnit.FOOT -> "$n फुट"
            DistanceUnit.YARD -> "$n गज़"
            DistanceUnit.MILE -> "$n मील"
        }
    }

    override fun landmarkThing(kind: LandmarkKind): String = when (kind) {
        LandmarkKind.TRAFFIC_SIGNALS -> "ट्रैफिक सिग्नल"
        LandmarkKind.STOP_SIGN -> "स्टॉप साइन"
        LandmarkKind.FUEL -> "पेट्रोल पंप"
        LandmarkKind.CHARGING -> "चार्जिंग स्टेशन"
        LandmarkKind.TOLL -> "टोल प्लाज़ा"
        LandmarkKind.SERVICES -> "सर्विस एरिया"
        LandmarkKind.REST_AREA -> "विश्राम स्थल"
        LandmarkKind.PARKING -> "पार्किंग"
        LandmarkKind.BRIDGE -> "पुल"
        LandmarkKind.TUNNEL -> "सुरंग"
        LandmarkKind.RAILWAY_CROSSING -> "रेलवे क्रॉसिंग"
        LandmarkKind.NAMED_PLACE -> ""
        LandmarkKind.BANK -> "बैंक"
        LandmarkKind.ATM -> "एटीएम"
        LandmarkKind.TEMPLE -> "मंदिर"
        LandmarkKind.MOSQUE -> "मस्जिद"
        LandmarkKind.CHURCH -> "चर्च"
        LandmarkKind.GURDWARA -> "गुरुद्वारा"
        LandmarkKind.PLACE_OF_WORSHIP -> "पूजा स्थल"
        LandmarkKind.METRO_STATION -> "मेट्रो स्टेशन"
        LandmarkKind.RAIL_STATION -> "रेलवे स्टेशन"
        LandmarkKind.HOSPITAL -> "अस्पताल"
        LandmarkKind.SCHOOL -> "स्कूल"
        LandmarkKind.COLLEGE -> "कॉलेज"
        LandmarkKind.MALL -> "मॉल"
        LandmarkKind.POLICE_STATION -> "पुलिस स्टेशन"
        LandmarkKind.POST_OFFICE -> "डाकघर"
        LandmarkKind.PARK -> "पार्क"
        LandmarkKind.RESTAURANT -> "रेस्तराँ"
    }
}
