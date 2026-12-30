package org.orbitmaps.guidance.phrasing

import org.orbitmaps.guidance.TurnDirection
import org.orbitmaps.guidance.UnitSystem
import org.orbitmaps.guidance.lanes.LaneStrip

/** Text for one maneuver, ready for the turn card and the voice. */
public data class Instruction(
    /** Turn card, first line: "Turn right", "Take exit 12". */
    val banner: String,
    /** Turn card, second line: "onto Main Street", "towards Utrecht"; null if nothing to add. */
    val detail: String?,
    /** Full voice prompt: "In 300 metres, turn right onto Main Street after the fuel station". */
    val spoken: String,
    /** Small line under the banner: "After the HDFC Bank"; null without a landmark. */
    val landmark: String? = null,
)

/**
 * Builds maneuver phrases from a [Phrasebook] (English by default) in the
 * driver's [units].
 *
 * @param laneConfidence lane strips below this confidence are drawn but not
 *   spoken: a wrong spoken lane is worse than none.
 * @param nowDistanceMeters at or below this distance the prompt drops the
 *   "In … ," prefix.
 */
public class InstructionBuilder(
    public val units: UnitSystem,
    public val phrasebook: Phrasebook = EnglishPhrasebook,
    public val laneConfidence: Double = 0.6,
    public val nowDistanceMeters: Double = 25.0,
) {
    private val pb = phrasebook

    public fun build(m: Maneuver, distanceMeters: Double? = null, then: Maneuver? = null): Instruction =
        Instruction(banner(m), detail(m), spoken(m, distanceMeters, then), landmarkLine(m))

    /** The landmark of [m] as a short line for the turn card ("After the HDFC Bank"), or null. */
    public fun landmarkLine(m: Maneuver): String? {
        if (m.kind == ManeuverKind.ARRIVE) return null
        val text = m.landmark?.let(::landmark) ?: return null
        return text.replaceFirstChar { it.uppercase() }
    }

    /** First line of the turn card. Motorway exits show the number ("Exit 12") when known. */
    public fun banner(m: Maneuver): String {
        if (m.kind == ManeuverKind.OFF_RAMP && m.exitNumber != null) {
            return pb.sentence(fill(pb.template(PhraseKey.EXIT_NUMBER_BANNER), mapOf("exit" to m.exitNumber)))
        }
        return pb.sentence(action(m, arrived = false))
    }

    /** Second line of the turn card. */
    public fun detail(m: Maneuver): String? = tail(m, displayRoad(m))

    /**
     * The voice prompt. [distanceMeters] null or within [nowDistanceMeters]
     * gives the at-the-maneuver form ("Turn right onto …", "You have arrived").
     * [then] adds a short "Then …" for a maneuver that follows closely.
     */
    public fun spoken(m: Maneuver, distanceMeters: Double? = null, then: Maneuver? = null, includeLanes: Boolean = true): String {
        val atManeuver = distanceMeters == null || distanceMeters <= nowDistanceMeters
        var text = action(m, arrived = atManeuver)
        if (m.kind != ManeuverKind.ARRIVE) {
            tail(m, spokenRoad(m))?.let { text += " $it" }
            m.landmark?.let { lm ->
                text = fill(pb.template(PhraseKey.WITH_LANDMARK), mapOf("instruction" to text, "landmark" to landmark(lm)))
            }
        }
        text = if (atManeuver) {
            pb.sentence(text)
        } else {
            val d = pb.spokenDistance(Distances.spoken(distanceMeters, units))
            fill(pb.template(PhraseKey.IN_DISTANCE), mapOf("distance" to d, "instruction" to pb.embed(text)))
        }
        if (includeLanes) {
            m.lanes?.let(::lanes)?.let { lanePhrase ->
                text = fill(pb.template(PhraseKey.WITH_LANES), mapOf("instruction" to text, "lanes" to pb.sentence(lanePhrase)))
            }
        }
        if (then != null) {
            val next = fill(pb.template(PhraseKey.THEN), mapOf("instruction" to pb.embed(action(then, arrived = false))))
            text = "$text. $next"
        }
        return text
    }

    /** Short distance for the turn card: "300 m", "1.2 km", "500 ft", "0.3 mi". */
    public fun displayDistance(meters: Double): String = pb.displayDistance(Distances.display(meters, units))

    /** Spoken distance alone: "300 metres", "half a mile". */
    public fun spokenDistance(meters: Double): String = pb.spokenDistance(Distances.spoken(meters, units))

    /** "after the fuel station", "at the traffic lights", "after the Shell fuel station". */
    public fun landmark(l: Landmark): String {
        if (l.kind == LandmarkKind.NAMED_PLACE) {
            val key = when (l.relation) {
                LandmarkRelation.AFTER -> PhraseKey.LANDMARK_AFTER_PLACE
                LandmarkRelation.BEFORE -> PhraseKey.LANDMARK_BEFORE_PLACE
                LandmarkRelation.AT -> PhraseKey.LANDMARK_AT_PLACE
            }
            return fill(pb.template(key), mapOf("name" to l.name.orEmpty()))
        }
        val thing = pb.landmarkThing(l.kind)
        if (l.kind.isEveryday) return everydayLandmark(l, thing)
        // Short names only ("Shell"), not "Indian Oil Corporation Fuel Station No. 4".
        val name = l.name?.takeIf { it.length <= 24 && it.split(' ').size <= 3 }
        val phrase = if (name != null) {
            fill(pb.template(PhraseKey.LANDMARK_NAMED_THING), mapOf("name" to name, "thing" to thing))
        } else {
            thing
        }
        val key = when (l.relation) {
            LandmarkRelation.AFTER -> PhraseKey.LANDMARK_AFTER
            LandmarkRelation.BEFORE -> PhraseKey.LANDMARK_BEFORE
            LandmarkRelation.AT -> PhraseKey.LANDMARK_AT
        }
        return fill(pb.template(key), mapOf("thing" to phrase))
    }

    /**
     * "after the HDFC Bank", "at the temple", "before the Hanuman Mandir": the name when it is short,
     * with the noun added unless the name already says it ("SBI" gives "SBI bank", "HDFC Bank" stays),
     * else just the noun.
     */
    private fun everydayLandmark(l: Landmark, thing: String): String {
        val name = l.name?.trim()?.takeIf { it.isNotEmpty() && it.length <= EVERYDAY_NAME_MAX && it.split(' ').size <= EVERYDAY_WORDS_MAX }
        val phrase = when {
            name == null -> thing
            l.kind == LandmarkKind.RESTAURANT || LandmarkNouns.says(l.kind, name) -> name
            else -> fill(pb.template(PhraseKey.LANDMARK_NAMED_THING), mapOf("name" to name, "thing" to thing))
        }
        val key = when (l.relation) {
            LandmarkRelation.AFTER -> PhraseKey.LANDMARK_AFTER
            LandmarkRelation.BEFORE -> PhraseKey.LANDMARK_BEFORE
            LandmarkRelation.AT -> PhraseKey.LANDMARK_AT
        }
        return fill(pb.template(key), mapOf("thing" to phrase))
    }

    /**
     * Lane advice ("Use the two left lanes"), or null when every lane works,
     * the recommendation is not a single block of lanes, or the strip is not
     * confident enough to speak.
     */
    public fun lanes(strip: LaneStrip): String? {
        if (strip.confidence < laneConfidence || strip.allLanesWork) return null
        val rec = strip.recommended
        if (rec.isEmpty() || rec.last() - rec.first() + 1 != rec.size) return null
        val n = strip.size
        val k = rec.size
        val left = rec.first() == 0
        val right = rec.last() == n - 1
        return when {
            left && !right -> edge(TurnDirection.LEFT, k)
            right && !left -> edge(TurnDirection.RIGHT, k)
            !left && !right -> if (k == 1) {
                pb.template(PhraseKey.LANES_MIDDLE_ONE)
            } else {
                fill(pb.template(PhraseKey.LANES_MIDDLE_MANY), mapOf("count" to pb.count(k)))
            }
            else -> null
        }
    }

    private fun edge(side: TurnDirection, k: Int): String =
        if (k == 1) {
            fill(pb.template(PhraseKey.LANES_EDGE_ONE), mapOf("side" to pb.side(side)))
        } else {
            fill(pb.template(PhraseKey.LANES_EDGE_MANY), mapOf("side" to pb.side(side), "count" to pb.count(k)))
        }

    /** The verb phrase without road or distance: "Turn right", "Take exit 12". */
    private fun action(m: Maneuver, arrived: Boolean): String {
        val dir = m.direction
        val side = dir?.side ?: 0
        val key = when (m.kind) {
            ManeuverKind.DEPART -> PhraseKey.DEPART
            ManeuverKind.CONTINUE -> if (dir == TurnDirection.STRAIGHT) PhraseKey.CONTINUE_STRAIGHT else PhraseKey.CONTINUE
            ManeuverKind.TURN -> when (dir) {
                TurnDirection.SLIGHT_LEFT, TurnDirection.SLIGHT_RIGHT -> PhraseKey.TURN_SLIGHT
                TurnDirection.SHARP_LEFT, TurnDirection.SHARP_RIGHT -> PhraseKey.TURN_SHARP
                TurnDirection.LEFT, TurnDirection.RIGHT -> PhraseKey.TURN
                TurnDirection.UTURN -> PhraseKey.UTURN
                TurnDirection.STRAIGHT -> PhraseKey.CONTINUE_STRAIGHT
                null -> PhraseKey.CONTINUE
            }
            ManeuverKind.UTURN -> PhraseKey.UTURN
            ManeuverKind.KEEP -> if (side == 0) PhraseKey.KEEP_STRAIGHT else PhraseKey.KEEP
            ManeuverKind.MERGE -> if (side == 0) PhraseKey.MERGE else PhraseKey.MERGE_SIDE
            ManeuverKind.ON_RAMP -> if (side == 0) PhraseKey.ON_RAMP else PhraseKey.ON_RAMP_SIDE
            ManeuverKind.OFF_RAMP -> when {
                m.exitNumber != null -> PhraseKey.OFF_RAMP_NUMBERED
                side != 0 -> PhraseKey.OFF_RAMP_SIDE
                else -> PhraseKey.OFF_RAMP
            }
            ManeuverKind.ROUNDABOUT -> if (m.roundaboutExit != null && m.roundaboutExit > 0) PhraseKey.ROUNDABOUT_EXIT_N else PhraseKey.ROUNDABOUT
            ManeuverKind.ROUNDABOUT_EXIT -> PhraseKey.ROUNDABOUT_LEAVE
            ManeuverKind.END_OF_ROAD -> if (side == 0) PhraseKey.CONTINUE else PhraseKey.END_OF_ROAD
            ManeuverKind.FERRY -> PhraseKey.FERRY
            ManeuverKind.ARRIVE -> when {
                arrived && m.arrivalSide != 0 -> PhraseKey.ARRIVED_SIDE
                arrived -> PhraseKey.ARRIVED
                m.arrivalSide != 0 -> PhraseKey.ARRIVE_SIDE
                else -> PhraseKey.ARRIVE
            }
        }
        val sideWord = when {
            m.kind == ManeuverKind.ARRIVE -> pb.side(if (m.arrivalSide < 0) TurnDirection.LEFT else TurnDirection.RIGHT)
            dir != null -> pb.side(dir)
            else -> ""
        }
        return fill(
            pb.template(key),
            mapOf("side" to sideWord, "exit" to m.exitNumber, "ordinal" to m.roundaboutExit?.let(pb::ordinal)),
        )
    }

    /**
     * "onto X" / "towards Y" after the verb, [road] being the name as shown or said; for a road with
     * no name or number, its kind when known ("onto the service road", "up the flyover").
     */
    private fun tail(m: Maneuver, road: String?): String? {
        kindTail(m)?.let { return it }
        val key = detailKey(m) ?: return null
        return fill(pb.template(key), mapOf("road" to road, "towards" to m.towards))
    }

    /** The [RoadKind] tail for a maneuver onto a road with no name or number, null otherwise. */
    private fun kindTail(m: Maneuver): String? {
        val kind = m.roadKind ?: return null
        if (m.roadName != null || m.roadRef != null || m.kind in NO_KIND_TAIL) return null
        return pb.roadKindTail(kind, m.towards)
    }

    private fun detailKey(m: Maneuver): PhraseKey? {
        val road = m.roadName ?: m.roadRef
        val towards = m.towards
        return when (m.kind) {
            ManeuverKind.ARRIVE, ManeuverKind.UTURN, ManeuverKind.FERRY -> null
            ManeuverKind.DEPART, ManeuverKind.CONTINUE -> when {
                road != null -> PhraseKey.ON
                towards != null -> PhraseKey.TOWARDS
                else -> null
            }
            ManeuverKind.OFF_RAMP, ManeuverKind.KEEP, ManeuverKind.ON_RAMP -> when {
                towards != null -> PhraseKey.TOWARDS
                road != null -> PhraseKey.ONTO
                else -> null
            }
            else -> when {
                road != null && towards != null -> PhraseKey.ONTO_TOWARDS
                road != null -> PhraseKey.ONTO
                towards != null -> PhraseKey.TOWARDS
                else -> null
            }
        }
    }

    /** Name and number on screen: "Ring West (A10)". */
    private fun displayRoad(m: Maneuver): String? = when {
        m.roadName != null && m.roadRef != null && m.roadRef != m.roadName -> "${m.roadName} (${m.roadRef})"
        else -> m.roadName ?: m.roadRef
    }

    /** One of them when speaking: the name if there is one. */
    private fun spokenRoad(m: Maneuver): String? = m.roadName ?: m.roadRef
}

/** Maneuvers that never name the road they lead onto by its kind: nothing to tell apart there. */
private val NO_KIND_TAIL = setOf(
    ManeuverKind.ARRIVE, ManeuverKind.DEPART, ManeuverKind.UTURN, ManeuverKind.FERRY, ManeuverKind.MERGE,
    ManeuverKind.ROUNDABOUT, ManeuverKind.ROUNDABOUT_EXIT, ManeuverKind.CONTINUE,
)

private const val EVERYDAY_NAME_MAX = 28
private const val EVERYDAY_WORDS_MAX = 4
