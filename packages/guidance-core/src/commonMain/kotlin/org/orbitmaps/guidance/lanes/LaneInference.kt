package org.orbitmaps.guidance.lanes

import org.orbitmaps.guidance.DrivingSide
import org.orbitmaps.guidance.TurnDirection
import org.orbitmaps.guidance.speed.TravelDirection

/**
 * Everything lane inference looks at for one maneuver.
 *
 * @property approachTags OSM tags of the way the driver is on before the maneuver
 *   (`lanes`, `lanes:forward`, `lanes:backward`, `turn:lanes*`, `oneway`, `highway`).
 * @property direction travel direction along that way.
 * @property maneuver where the route goes at the maneuver.
 * @property exitIsLink the route leaves on a `highway=*_link` (slip road, ramp).
 * @property exitLanes lane count of the road the route takes, if known.
 * @property otherBranchLanes at a fork, lane count of the branch the route does
 *   not take, if known.
 * @property passingBranchSide for a straight maneuver: side (-1 left / +1 right)
 *   of a branch the route passes (e.g. an exit it does not take), whose edge
 *   lane may be an exit-only lane.
 * @property isRoundabout the maneuver enters a roundabout; [maneuver] is the
 *   overall direction of the exit taken.
 * @property next the maneuver after this one, when it follows closely (it
 *   narrows the recommendation to the lanes that also suit it).
 */
public data class LaneQuery(
    val approachTags: Map<String, String>,
    val maneuver: TurnDirection,
    val drivingSide: DrivingSide,
    val direction: TravelDirection = TravelDirection.FORWARD,
    val exitIsLink: Boolean = false,
    val exitLanes: Int? = null,
    val otherBranchLanes: Int? = null,
    val passingBranchSide: Int = 0,
    val isRoundabout: Boolean = false,
    val next: TurnDirection? = null,
)

/**
 * Lane guidance from OSM lane tags, with conservative inference when
 * `turn:lanes` is missing (most roads outside Europe and North America).
 *
 * Inference rules, all deliberately narrow — a wrong "use the left lane" is
 * worse than none, so when in doubt fewer lanes are recommended and the
 * confidence is low enough for the HUD to draw the strip in a muted style:
 * - straight on: every lane works; if the route passes a branch, its edge lane
 *   is only VALID (it may be an exit-only lane);
 * - left/right turn: only the edge lane on the turn side;
 * - keep/slight onto a link (exit, slip road): the edge lanes on that side, as
 *   many as the link has (default one), never all;
 * - fork between two roads: split by the branches' lane counts when known,
 *   else the half on that side;
 * - U-turn: the lane nearest the centre line (left in right-hand traffic);
 * - roundabouts: near-side exits from the near-side lane, far-side exits and
 *   U-turns from the inner lane, straight on from the near-side half.
 */
public object LaneGuidance {
    /** Returns null when the road has fewer than two lanes or the lane count is unknown. */
    public fun infer(q: LaneQuery): LaneStrip? {
        val tags = q.approachTags
        val oneway = isOneway(tags)
        val turnLanes = turnLanesFor(tags, oneway, q.direction)
        val count = laneCount(tags, oneway, q.direction) ?: turnLanes?.size ?: return null
        if (turnLanes != null && turnLanes.size >= 2) {
            return fromTurnLanes(turnLanes, q)
        }
        if (count < 2) return null
        return inferFromCount(count, q)
    }

    // ---- tags ----

    internal fun isOneway(tags: Map<String, String>): Boolean {
        val o = tags["oneway"]
        if (o == "yes" || o == "1" || o == "true" || o == "-1") return true
        if (o == "no") return false
        if (tags["junction"] == "roundabout" || tags["junction"] == "circular") return true
        // OSM: motorway and motorway_link imply oneway=yes.
        val hw = tags["highway"] ?: return false
        return hw == "motorway" || hw == "motorway_link"
    }

    /** Lanes in the direction of travel, or null if the tags do not say. */
    internal fun laneCount(tags: Map<String, String>, oneway: Boolean, dir: TravelDirection): Int? {
        if (oneway) return tags["lanes"]?.toIntOrNull()
        val key = if (dir == TravelDirection.FORWARD) "lanes:forward" else "lanes:backward"
        tags[key]?.toIntOrNull()?.let { return it }
        val total = tags["lanes"]?.toIntOrNull() ?: return null
        val other = tags[if (dir == TravelDirection.FORWARD) "lanes:backward" else "lanes:forward"]?.toIntOrNull()
        val centre = tags["lanes:both_ways"]?.toIntOrNull() ?: 0
        if (other != null) return (total - other - centre).takeIf { it > 0 }
        // Two-way road without a split: only an even total splits unambiguously.
        return if ((total - centre) % 2 == 0) (total - centre) / 2 else null
    }

    internal fun turnLanesFor(tags: Map<String, String>, oneway: Boolean, dir: TravelDirection): List<List<LaneIndication>>? {
        val key = when {
            oneway -> "turn:lanes"
            dir == TravelDirection.FORWARD -> "turn:lanes:forward"
            else -> "turn:lanes:backward"
        }
        return tags[key]?.let(::parseTurnLanes)
    }

    /** "left|through;right|" → [[LEFT], [THROUGH, RIGHT], [NONE]]. Unknown values count as no marking. */
    public fun parseTurnLanes(raw: String): List<List<LaneIndication>> =
        raw.split('|').map { lane ->
            lane.split(';').map { LaneIndication.parse(it) ?: LaneIndication.NONE }
                .distinct()
                .let { l -> if (l.size > 1) l.filter { it != LaneIndication.NONE } else l }
        }

    // ---- tagged lanes ----

    /** How well an arrow fits a maneuver: 3 exact, 2 same family, 1 plausible, 0 no. */
    internal fun score(ind: LaneIndication, m: TurnDirection, side: DrivingSide): Int {
        val want = LaneIndication.of(m)
        if (ind == want) return 3
        return when (m) {
            TurnDirection.STRAIGHT -> if (ind == LaneIndication.SLIGHT_LEFT || ind == LaneIndication.SLIGHT_RIGHT) 1 else 0
            TurnDirection.UTURN -> {
                // U-turns are made from the turn lane nearest the centre line.
                val farSide = if (side == DrivingSide.RIGHT) -1 else 1
                if (ind.side == farSide && ind != LaneIndication.SLIGHT_LEFT && ind != LaneIndication.SLIGHT_RIGHT) 1 else 0
            }
            else -> when {
                ind.side == m.side -> 2
                // A slight maneuver at a fork is often painted as through.
                m.isSlight && ind == LaneIndication.THROUGH -> 1
                else -> 0
            }
        }
    }

    private fun fromTurnLanes(lanes: List<List<LaneIndication>>, q: LaneQuery): LaneStrip {
        val n = lanes.size
        val scores = lanes.map { arrows -> arrows.maxOf { score(it, q.maneuver, q.drivingSide) } }
        val best = scores.max()
        var confidence: Double
        val valid: List<Int>
        if (best >= 2) {
            valid = scores.indices.filter { scores[it] == best }
            confidence = if (best == 3) 0.9 else 0.8
        } else {
            // Nothing painted for this maneuver: use unmarked lanes by position.
            val unmarked = lanes.indices.filter { lanes[it] == listOf(LaneIndication.NONE) }
            val plausible = scores.indices.filter { scores[it] == 1 }
            valid = when {
                q.maneuver == TurnDirection.STRAIGHT -> unmarked.ifEmpty { plausible }
                q.maneuver.side != 0 -> {
                    val edge = edgeIndex(q.maneuver.side, n)
                    when {
                        edge in unmarked -> listOf(edge)
                        // Fork painted as through|through|...: take the edge lanes on that side.
                        q.maneuver.isSlight && plausible.isNotEmpty() ->
                            edgeLanes(q.maneuver.side, n, branchLaneCount(n, q)).filter { it in plausible }
                        else -> emptyList()
                    }
                }
                else -> plausible
            }
            confidence = if (valid.isEmpty()) 0.3 else 0.6
        }
        val recommended = narrowForNext(valid, lanes, q)
        if (recommended.size < valid.size) confidence -= 0.05
        val cells = lanes.mapIndexed { i, arrows ->
            val state = when (i) {
                in recommended -> LaneState.RECOMMENDED
                in valid -> LaneState.VALID
                else -> LaneState.NOT_VALID
            }
            val hl = if (state == LaneState.NOT_VALID) {
                null
            } else {
                arrows.maxBy { score(it, q.maneuver, q.drivingSide) }.let {
                    if (it == LaneIndication.NONE) LaneIndication.of(q.maneuver) else it
                }
            }
            LaneCell(arrows, state, hl, markingKnown = arrows != listOf(LaneIndication.NONE))
        }
        return LaneStrip(cells, LaneSource.TAGGED, confidence.coerceIn(0.1, 0.95), q.drivingSide)
    }

    /** With a close follow-up maneuver, prefer the valid lanes that also suit it. */
    private fun narrowForNext(valid: List<Int>, lanes: List<List<LaneIndication>>?, q: LaneQuery): List<Int> {
        val next = q.next ?: return valid
        if (valid.size < 2) return valid
        if (lanes != null) {
            val fits = valid.filter { i -> lanes[i].any { score(it, next, q.drivingSide) >= 2 } }
            if (fits.isNotEmpty() && fits.size < valid.size) return fits
        }
        if (next.side == 0) return valid
        // Keep the half of the valid lanes nearest the next maneuver's side.
        val keep = (valid.size + 1) / 2
        return if (next.side < 0) valid.take(keep) else valid.takeLast(keep)
    }

    // ---- inference from lane count ----

    private fun edgeIndex(side: Int, n: Int) = if (side < 0) 0 else n - 1

    private fun edgeLanes(side: Int, n: Int, k: Int): List<Int> {
        val kk = k.coerceIn(1, n)
        return if (side < 0) (0 until kk).toList() else ((n - kk) until n).toList()
    }

    /** Lanes that lead into the branch taken at a fork or exit. */
    private fun branchLaneCount(n: Int, q: LaneQuery): Int {
        val max = n - 1 // never claim every lane leaves
        if (q.exitIsLink) return (q.exitLanes ?: 1).coerceIn(1, max)
        // Lanes shared with the other branch count here; the caller narrows the
        // recommendation to the dedicated ones.
        q.exitLanes?.let { return it.coerceIn(1, max) }
        q.otherBranchLanes?.let { return (n - it).coerceIn(1, max) }
        return (n / 2).coerceIn(1, max)
    }

    private fun inferFromCount(n: Int, q: LaneQuery): LaneStrip {
        val m = q.maneuver
        val near = if (q.drivingSide == DrivingSide.RIGHT) 1 else -1
        val far = -near
        var valid: List<Int>
        var recommended: List<Int>? = null
        var confidence: Double
        when {
            q.isRoundabout -> {
                when {
                    m == TurnDirection.UTURN || m.side == far -> {
                        valid = edgeLanes(far, n, 1); confidence = 0.45
                    }
                    m.side == near -> {
                        valid = edgeLanes(near, n, 1); confidence = 0.5
                    }
                    else -> {
                        valid = edgeLanes(near, n, (n + 1) / 2)
                        recommended = edgeLanes(near, n, 1); confidence = 0.4
                    }
                }
            }
            m == TurnDirection.STRAIGHT -> {
                valid = (0 until n).toList()
                confidence = 0.6
                if (q.passingBranchSide != 0) {
                    val edge = edgeIndex(q.passingBranchSide, n)
                    recommended = valid - edge
                    confidence = 0.5
                }
            }
            m == TurnDirection.UTURN -> {
                valid = edgeLanes(far, n, 1); confidence = 0.5
            }
            m.isSlight -> {
                val k = branchLaneCount(n, q)
                valid = edgeLanes(m.side, n, k)
                val known = q.exitIsLink || q.exitLanes != null || q.otherBranchLanes != null
                confidence = if (known) 0.6 else 0.4
                q.otherBranchLanes?.let { other ->
                    // Lanes shared between both branches are valid but not recommended.
                    val dedicated = n - other
                    if (dedicated in 1 until valid.size) recommended = edgeLanes(m.side, n, dedicated)
                }
            }
            else -> {
                // Turns: only the edge lane on that side. Near-side turns are almost always
                // made from the outer lane; far-side turns may use a pocket lane that `lanes`
                // does not count, hence the lower confidence.
                valid = edgeLanes(m.side, n, 1)
                confidence = if (m.side == near) 0.55 else 0.45
            }
        }
        val rec = recommended ?: narrowForNext(valid, null, q)
        if (rec.size < valid.size && recommended == null) confidence -= 0.05
        val arrow = LaneIndication.of(m)
        val cells = (0 until n).map { i ->
            val state = when (i) {
                in rec -> LaneState.RECOMMENDED
                in valid -> LaneState.VALID
                else -> LaneState.NOT_VALID
            }
            val depicted = if (state == LaneState.NOT_VALID) LaneIndication.THROUGH else arrow
            LaneCell(listOf(depicted), state, if (state == LaneState.NOT_VALID) null else arrow, markingKnown = false)
        }
        return LaneStrip(cells, LaneSource.INFERRED, confidence.coerceIn(0.1, 0.95), q.drivingSide)
    }
}
