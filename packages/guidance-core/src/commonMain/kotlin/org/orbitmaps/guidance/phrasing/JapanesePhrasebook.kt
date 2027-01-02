package org.orbitmaps.guidance.phrasing

import org.orbitmaps.guidance.TurnDirection

/**
 * Japanese (ja) turn phrases, polite form. A first pass by the app, NOT reviewed
 * by a native speaker. Japanese is verb-final, but the instruction builder
 * appends the road tail after the verb; the tails are written as trailing noun
 * phrases so the result stays intelligible when spoken. Distances use the shared
 * number formatting (Western digits with a dot decimal). No sentence/embed
 * casing: Japanese script has no case.
 */
public object JapanesePhrasebook : Phrasebook {
    override val language: String = "ja"

    private val templates: Map<PhraseKey, String> = mapOf(
        PhraseKey.DEPART to "出発します",
        PhraseKey.CONTINUE to "そのまま進みます",
        PhraseKey.CONTINUE_STRAIGHT to "直進します",
        PhraseKey.TURN to "{side}に曲がります",
        PhraseKey.TURN_SLIGHT to "やや{side}に進みます",
        PhraseKey.TURN_SHARP to "{side}に鋭く曲がります",
        PhraseKey.UTURN to "Uターンします",
        PhraseKey.KEEP to "{side}側に進みます",
        PhraseKey.KEEP_STRAIGHT to "そのまま直進します",
        PhraseKey.MERGE to "合流します",
        PhraseKey.MERGE_SIDE to "{side}に合流します",
        PhraseKey.ON_RAMP to "ランプに入ります",
        PhraseKey.ON_RAMP_SIDE to "{side}側のランプに入ります",
        PhraseKey.OFF_RAMP to "出口に進みます",
        PhraseKey.OFF_RAMP_SIDE to "{side}側の出口に進みます",
        PhraseKey.OFF_RAMP_NUMBERED to "出口{exit}に進みます",
        PhraseKey.ROUNDABOUT to "ロータリーに入ります",
        PhraseKey.ROUNDABOUT_EXIT_N to "ロータリーで{ordinal}番目の出口に進みます",
        PhraseKey.ROUNDABOUT_LEAVE to "ロータリーを出ます",
        PhraseKey.END_OF_ROAD to "突き当たりを{side}に曲がります",
        PhraseKey.FERRY to "フェリーに乗ります",
        PhraseKey.ARRIVE to "目的地は前方です",
        PhraseKey.ARRIVE_SIDE to "目的地は{side}側です",
        PhraseKey.ARRIVED to "到着しました",
        PhraseKey.ARRIVED_SIDE to "到着しました。目的地は{side}側です",
        PhraseKey.ONTO to "{road}へ",
        PhraseKey.ON to "{road}を",
        PhraseKey.TOWARDS to "{towards}方面へ",
        PhraseKey.ONTO_TOWARDS to "{road}、{towards}方面へ",
        PhraseKey.EXIT_NUMBER_BANNER to "出口{exit}",
        PhraseKey.ROAD_SERVICE to "側道へ",
        PhraseKey.ROAD_SLIP to "連絡路へ",
        PhraseKey.ROAD_FLYOVER to "高架へ",
        PhraseKey.ROAD_UNDERPASS to "地下道へ",
        PhraseKey.ROAD_STAY_EXPRESSWAY to "高速道路を直進するため",
        PhraseKey.ROAD_STAY_MAIN to "幹線道路を直進するため",
        PhraseKey.ROAD_KIND_TOWARDS to "{towards}方面の{kind}",
        PhraseKey.IN_DISTANCE to "{distance}先、{instruction}",
        PhraseKey.NOW to "まもなく{instruction}",
        PhraseKey.THEN to "その後{instruction}",
        PhraseKey.WITH_LANDMARK to "{landmark}{instruction}",
        PhraseKey.WITH_LANES to "{instruction}。{lanes}",
        PhraseKey.LANDMARK_AFTER to "{thing}を過ぎたら",
        PhraseKey.LANDMARK_BEFORE to "{thing}の手前で",
        PhraseKey.LANDMARK_AT to "{thing}で",
        PhraseKey.LANDMARK_NAMED_THING to "{name}{thing}",
        PhraseKey.LANDMARK_AFTER_PLACE to "{name}を過ぎたら",
        PhraseKey.LANDMARK_BEFORE_PLACE to "{name}の手前で",
        PhraseKey.LANDMARK_AT_PLACE to "{name}で",
        PhraseKey.LANES_EDGE_ONE to "一番{side}の車線を進みます",
        PhraseKey.LANES_EDGE_MANY to "{side}側の{count}車線を進みます",
        PhraseKey.LANES_MIDDLE_ONE to "中央の車線を進みます",
        PhraseKey.LANES_MIDDLE_MANY to "中央の{count}車線を進みます",
    )

    init {
        check(templates.keys == PhraseKey.entries.toSet()) { "Japanese phrasebook is missing a template" }
    }

    override fun template(key: PhraseKey): String = templates.getValue(key)

    override fun side(direction: TurnDirection): String = when (direction.side) {
        -1 -> "左"
        1 -> "右"
        else -> "直進"
    }

    override fun ordinal(n: Int): String = n.toString()

    override fun count(n: Int): String = n.toString()

    override fun spokenDistance(d: RoundedDistance): String {
        d.fraction?.let {
            return when (it) {
                MileFraction.QUARTER -> "4分の1マイル"
                MileFraction.HALF -> "半マイル"
                MileFraction.THREE_QUARTERS -> "4分の3マイル"
            }
        }
        val n = d.number()
        return when (d.unit) {
            DistanceUnit.METRE -> "${n}メートル"
            DistanceUnit.KILOMETRE -> "${n}キロメートル"
            DistanceUnit.FOOT -> "${n}フィート"
            DistanceUnit.YARD -> "${n}ヤード"
            DistanceUnit.MILE -> "${n}マイル"
        }
    }

    override fun displayDistance(d: RoundedDistance): String {
        val n = d.number()
        return when (d.unit) {
            DistanceUnit.METRE -> "${n}m"
            DistanceUnit.KILOMETRE -> "${n}km"
            DistanceUnit.FOOT -> "${n}ft"
            DistanceUnit.YARD -> "${n}yd"
            DistanceUnit.MILE -> "${n}mi"
        }
    }

    override fun landmarkThing(kind: LandmarkKind): String = when (kind) {
        LandmarkKind.TRAFFIC_SIGNALS -> "信号"
        LandmarkKind.STOP_SIGN -> "一時停止標識"
        LandmarkKind.FUEL -> "ガソリンスタンド"
        LandmarkKind.CHARGING -> "充電スタンド"
        LandmarkKind.TOLL -> "料金所"
        LandmarkKind.SERVICES -> "サービスエリア"
        LandmarkKind.REST_AREA -> "休憩所"
        LandmarkKind.PARKING -> "駐車場"
        LandmarkKind.BRIDGE -> "橋"
        LandmarkKind.TUNNEL -> "トンネル"
        LandmarkKind.RAILWAY_CROSSING -> "踏切"
        LandmarkKind.NAMED_PLACE -> ""
        LandmarkKind.BANK -> "銀行"
        LandmarkKind.ATM -> "ATM"
        LandmarkKind.TEMPLE -> "寺院"
        LandmarkKind.MOSQUE -> "モスク"
        LandmarkKind.CHURCH -> "教会"
        LandmarkKind.GURDWARA -> "グルドワラ"
        LandmarkKind.PLACE_OF_WORSHIP -> "礼拝所"
        LandmarkKind.METRO_STATION -> "地下鉄駅"
        LandmarkKind.RAIL_STATION -> "駅"
        LandmarkKind.HOSPITAL -> "病院"
        LandmarkKind.SCHOOL -> "学校"
        LandmarkKind.COLLEGE -> "大学"
        LandmarkKind.MALL -> "ショッピングモール"
        LandmarkKind.POLICE_STATION -> "警察署"
        LandmarkKind.POST_OFFICE -> "郵便局"
        LandmarkKind.PARK -> "公園"
        LandmarkKind.RESTAURANT -> "レストラン"
    }
}
