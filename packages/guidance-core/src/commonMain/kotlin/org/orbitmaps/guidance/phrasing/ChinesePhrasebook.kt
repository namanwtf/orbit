package org.orbitmaps.guidance.phrasing

import org.orbitmaps.guidance.TurnDirection

/**
 * Simplified Chinese (zh) turn phrases. A first pass by the app, NOT reviewed by
 * a native speaker. The instruction builder joins the verb and the road tail
 * with a space, which Chinese does not normally use between words; it is
 * harmless when spoken. Distances use the shared number formatting (Western
 * digits with a dot decimal). No sentence/embed casing: Han script has no case.
 */
public object ChinesePhrasebook : Phrasebook {
    override val language: String = "zh"

    private val templates: Map<PhraseKey, String> = mapOf(
        PhraseKey.DEPART to "开始导航",
        PhraseKey.CONTINUE to "继续行驶",
        PhraseKey.CONTINUE_STRAIGHT to "直行",
        PhraseKey.TURN to "向{side}转",
        PhraseKey.TURN_SLIGHT to "稍向{side}转",
        PhraseKey.TURN_SHARP to "急向{side}转",
        PhraseKey.UTURN to "掉头",
        PhraseKey.KEEP to "靠{side}行驶",
        PhraseKey.KEEP_STRAIGHT to "保持直行",
        PhraseKey.MERGE to "并入车道",
        PhraseKey.MERGE_SIDE to "向{side}并线",
        PhraseKey.ON_RAMP to "驶入匝道",
        PhraseKey.ON_RAMP_SIDE to "驶入{side}侧匝道",
        PhraseKey.OFF_RAMP to "驶出匝道",
        PhraseKey.OFF_RAMP_SIDE to "从{side}侧驶出",
        PhraseKey.OFF_RAMP_NUMBERED to "从{exit}号出口驶出",
        PhraseKey.ROUNDABOUT to "驶入环岛",
        PhraseKey.ROUNDABOUT_EXIT_N to "在环岛，从第{ordinal}个出口驶出",
        PhraseKey.ROUNDABOUT_LEAVE to "驶出环岛",
        PhraseKey.END_OF_ROAD to "在道路尽头，向{side}转",
        PhraseKey.FERRY to "乘坐渡轮",
        PhraseKey.ARRIVE to "目的地在前方",
        PhraseKey.ARRIVE_SIDE to "目的地在您的{side}侧",
        PhraseKey.ARRIVED to "您已到达",
        PhraseKey.ARRIVED_SIDE to "您已到达。目的地在您的{side}侧",
        PhraseKey.ONTO to "驶入{road}",
        PhraseKey.ON to "沿{road}",
        PhraseKey.TOWARDS to "朝{towards}方向",
        PhraseKey.ONTO_TOWARDS to "驶入{road}，朝{towards}方向",
        PhraseKey.EXIT_NUMBER_BANNER to "{exit}号出口",
        PhraseKey.ROAD_SERVICE to "驶入辅路",
        PhraseKey.ROAD_SLIP to "驶入匝道",
        PhraseKey.ROAD_FLYOVER to "驶上高架",
        PhraseKey.ROAD_UNDERPASS to "驶入地下通道",
        PhraseKey.ROAD_STAY_EXPRESSWAY to "以继续行驶在快速路上",
        PhraseKey.ROAD_STAY_MAIN to "以继续行驶在主路上",
        PhraseKey.ROAD_KIND_TOWARDS to "{kind}，朝{towards}方向",
        PhraseKey.IN_DISTANCE to "{distance}后，{instruction}",
        PhraseKey.NOW to "现在{instruction}",
        PhraseKey.THEN to "然后{instruction}",
        PhraseKey.WITH_LANDMARK to "{landmark}{instruction}",
        PhraseKey.WITH_LANES to "{instruction}。{lanes}",
        PhraseKey.LANDMARK_AFTER to "过了{thing}后",
        PhraseKey.LANDMARK_BEFORE to "到{thing}前",
        PhraseKey.LANDMARK_AT to "在{thing}处",
        PhraseKey.LANDMARK_NAMED_THING to "{name}{thing}",
        PhraseKey.LANDMARK_AFTER_PLACE to "过了{name}后",
        PhraseKey.LANDMARK_BEFORE_PLACE to "到{name}前",
        PhraseKey.LANDMARK_AT_PLACE to "在{name}处",
        PhraseKey.LANES_EDGE_ONE to "请走最{side}侧车道",
        PhraseKey.LANES_EDGE_MANY to "请走{side}侧的{count}条车道",
        PhraseKey.LANES_MIDDLE_ONE to "请走中间车道",
        PhraseKey.LANES_MIDDLE_MANY to "请走中间的{count}条车道",
    )

    init {
        check(templates.keys == PhraseKey.entries.toSet()) { "Chinese phrasebook is missing a template" }
    }

    override fun template(key: PhraseKey): String = templates.getValue(key)

    override fun side(direction: TurnDirection): String = when (direction.side) {
        -1 -> "左"
        1 -> "右"
        else -> "前"
    }

    override fun ordinal(n: Int): String = n.toString()

    private val counts = listOf("一", "两", "三", "四", "五", "六", "七", "八", "九")

    override fun count(n: Int): String = counts.getOrNull(n - 1) ?: n.toString()

    override fun spokenDistance(d: RoundedDistance): String {
        d.fraction?.let {
            return when (it) {
                MileFraction.QUARTER -> "四分之一英里"
                MileFraction.HALF -> "半英里"
                MileFraction.THREE_QUARTERS -> "四分之三英里"
            }
        }
        val n = d.number()
        return when (d.unit) {
            DistanceUnit.METRE -> "$n 米"
            DistanceUnit.KILOMETRE -> "$n 公里"
            DistanceUnit.FOOT -> "$n 英尺"
            DistanceUnit.YARD -> "$n 码"
            DistanceUnit.MILE -> "$n 英里"
        }
    }

    override fun displayDistance(d: RoundedDistance): String {
        val n = d.number()
        return when (d.unit) {
            DistanceUnit.METRE -> "$n 米"
            DistanceUnit.KILOMETRE -> "$n 公里"
            DistanceUnit.FOOT -> "$n 英尺"
            DistanceUnit.YARD -> "$n 码"
            DistanceUnit.MILE -> "$n 英里"
        }
    }

    override fun landmarkThing(kind: LandmarkKind): String = when (kind) {
        LandmarkKind.TRAFFIC_SIGNALS -> "红绿灯"
        LandmarkKind.STOP_SIGN -> "停车标志"
        LandmarkKind.FUEL -> "加油站"
        LandmarkKind.CHARGING -> "充电站"
        LandmarkKind.TOLL -> "收费站"
        LandmarkKind.SERVICES -> "服务区"
        LandmarkKind.REST_AREA -> "休息区"
        LandmarkKind.PARKING -> "停车场"
        LandmarkKind.BRIDGE -> "桥"
        LandmarkKind.TUNNEL -> "隧道"
        LandmarkKind.RAILWAY_CROSSING -> "铁路道口"
        LandmarkKind.NAMED_PLACE -> ""
        LandmarkKind.BANK -> "银行"
        LandmarkKind.ATM -> "自动取款机"
        LandmarkKind.TEMPLE -> "寺庙"
        LandmarkKind.MOSQUE -> "清真寺"
        LandmarkKind.CHURCH -> "教堂"
        LandmarkKind.GURDWARA -> "锡克教谒师所"
        LandmarkKind.PLACE_OF_WORSHIP -> "宗教场所"
        LandmarkKind.METRO_STATION -> "地铁站"
        LandmarkKind.RAIL_STATION -> "火车站"
        LandmarkKind.HOSPITAL -> "医院"
        LandmarkKind.SCHOOL -> "学校"
        LandmarkKind.COLLEGE -> "大学"
        LandmarkKind.MALL -> "购物中心"
        LandmarkKind.POLICE_STATION -> "警察局"
        LandmarkKind.POST_OFFICE -> "邮局"
        LandmarkKind.PARK -> "公园"
        LandmarkKind.RESTAURANT -> "餐厅"
    }
}
