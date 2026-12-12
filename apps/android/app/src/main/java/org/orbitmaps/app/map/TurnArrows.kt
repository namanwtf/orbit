package org.orbitmaps.app.map

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.bearing
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * One maneuver of a route as the turn arrow sees it: [along] metres along the route line (its
 * maneuver point), [turn] whether it gets an arrow ([TurnArrows.isTurn]), [roundabout] it enters
 * a roundabout (its arrow runs on round the ring to the exit taken), and [kmh] the speed the
 * route expects on the way to it (longer arrows on faster roads, where the camera is zoomed out).
 */
data class ArrowManeuver(val along: Double, val turn: Boolean, val roundabout: Boolean = false, val kmh: Double = 0.0)

/**
 * The arrow on the route: [start]…[end] metres along the line, its head at [end] pointing along
 * the route there. [head] is the index of the last maneuver it covers (the one its head is
 * after): an arrow for the next turn that ends where the shown one ends is the same arrow.
 */
data class TurnArrow(val start: Double, val end: Double, val head: Int)

/**
 * A route's maneuvers for the turn arrow, worked out once per route ([TurnArrows.plan] in
 * map/TurnArrowRoute): the line, its cumulative metres, its levels (map/RouteLevels) and the
 * maneuvers in route order. [target] is what a GPS fix asks: a binary search, nothing allocated.
 */
class TurnArrowPlan(
    val line: List<LngLat>,
    val cum: DoubleArray,
    val maneuvers: List<ArrowManeuver>,
    val levels: List<LevelRun>,
) {
    val length: Double = cum.lastOrNull() ?: 0.0

    private val alongs = DoubleArray(maneuvers.size) { maneuvers[it].along }

    /** For each maneuver, the first maneuver at or after it with an arrow (-1: none). */
    private val nextTurn = IntArray(maneuvers.size).also { next ->
        var k = -1
        for (i in maneuvers.indices.reversed()) {
            if (maneuvers[i].turn) k = i
            next[i] = k
        }
    }

    /**
     * The maneuver whose arrow shows for the car [travelled] metres along the line: the first
     * turn it has not passed (its point is still ahead); -1 for none (past the last turn, or
     * [travelled] not a number). The arrow goes the moment the car passes the point.
     */
    fun target(travelled: Double): Int {
        if (!travelled.isFinite() || alongs.isEmpty()) return -1
        var lo = 0
        var hi = alongs.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (alongs[mid] <= travelled) lo = mid + 1 else hi = mid
        }
        return if (lo < alongs.size) nextTurn[lo] else -1
    }

    companion object {
        val EMPTY = TurnArrowPlan(emptyList(), DoubleArray(0), emptyList(), emptyList())
    }
}

/**
 * The turn arrow on the route at the next maneuver: geometry and map data. Pure Kotlin,
 * unit-tested; the map layers are map/TurnArrowLayers.
 *
 * Built from the route's own line around the maneuver, so it follows the road through the turn,
 * round a roundabout and back through a U-turn: from [before] metres before the maneuver point
 * to [after] metres after it (both longer on faster roads, from [MIN_BEFORE_M]/[MIN_AFTER_M] at
 * [SLOW_KMH] to [MAX_BEFORE_M]/[MAX_AFTER_M] at [FAST_KMH]), the head pointing along the route
 * at its end. Rules at the edges:
 *
 *  - it never starts before the previous turn (the leg between two turns is not drawn twice);
 *  - where the maneuver point lies a little past the bend it is for (up to [BEND_WINDOW_M]), it
 *    starts [BEND_LEAD_M] before the bend, so the road is always seen turning;
 *  - turns so close that their arrows would overlap are one arrow, from the first turn's start
 *    to the last one's end, with one head (at most [MAX_CHAIN] turns, [MAX_CHAIN_M] long): it
 *    never ends in the middle of the next turn; a roundabout's entry always runs on round the
 *    ring to its exit when the ring is at most [RING_MAX_M] long;
 *  - it ends at least [END_GAP_M] before the end of the route, and is not drawn when the stretch
 *    after the turn is shorter than [MIN_AFTER_SHOWN_M] (a turn onto the destination) or the
 *    whole arrow shorter than [MIN_LENGTH_M] (a very short route).
 *
 * The map data ([geoJson]) cuts the arrow at the route's levels: each piece is drawn on its own
 * level, so an arrow on a flyover is over the deck and one passing under a flyover is under it,
 * as the route is. The head is a point with the bearing ([BEARING]) and the level of the route
 * where the arrow ends. [frames] are the growing arrow of the one-shot animation, worked out at
 * once when the arrow changes, so an animation frame only hands the map a ready text.
 */
object TurnArrows {
    const val MIN_BEFORE_M = 30.0
    const val MAX_BEFORE_M = 60.0
    const val MIN_AFTER_M = 20.0
    const val MAX_AFTER_M = 40.0
    const val SLOW_KMH = 30.0
    const val FAST_KMH = 80.0

    /** Turns whose arrows overlap become one arrow: of at most this many turns... */
    const val MAX_CHAIN = 3

    /** ...and at most this long (a roundabout's ring with the way in and out fits). */
    const val MAX_CHAIN_M = 400.0

    /** A roundabout's arrow goes round to its exit when the ring is no longer than this. */
    const val RING_MAX_M = 250.0

    /** The arrow ends this far before the end of the route, at the latest. */
    const val END_GAP_M = 3.0

    /** No arrow when less than this is left of the route after the turn... */
    const val MIN_AFTER_SHOWN_M = 6.0

    /** ...or when the whole arrow would be shorter than this. */
    const val MIN_LENGTH_M = 15.0

    /** A bend of at least [BEND_DEG] (read over [BEND_SPAN_M] each side) up to [BEND_WINDOW_M] before the maneuver point starts the arrow [BEND_LEAD_M] before it. */
    const val BEND_DEG = 35.0
    const val BEND_SPAN_M = 8.0
    const val BEND_WINDOW_M = 45.0
    const val BEND_LEAD_M = 15.0

    /** The head's bearing is read over this much of the route before the end. */
    const val HEAD_BASE_M = 6.0

    /** Feature properties: kind ([TAIL], [STRETCH] or [HEAD]), level (RouteLevel.code), the head's bearing. */
    const val KIND = "k"
    const val LEVEL = RouteLevels.LEVEL
    const val BEARING = "r"

    /** The arrow's tail on one level: it fades in along its length. */
    const val TAIL = "f"

    /** The rest of its body on one level, solid. */
    const val STRETCH = "s"

    /** Its head: a point. */
    const val HEAD = "h"

    const val EMPTY = RouteExtras.EMPTY

    /**
     * Whether a maneuver of [type] and [modifier] (the OSRM words nav/Maneuver uses) gets an
     * arrow: every turn, end of the road, fork, ramp, roundabout entry and exit and U-turn; a
     * "continue" or new road name only when it turns (left, right, sharp, U-turn: never straight
     * on or a slight bend of the road). Never the departure, the arrival, a merge or a notice.
     */
    fun isTurn(type: String?, modifier: String?): Boolean {
        if (modifier == "uturn") return type != "depart" && type != "arrive"
        return when (type) {
            "turn", "end of road" -> modifier != "straight"
            "fork", "off ramp", "on ramp" -> true
            "roundabout", "rotary", "roundabout turn", "exit roundabout", "exit rotary" -> true
            "continue", "new name" -> modifier != null && modifier != "straight" && !modifier.startsWith("slight")
            else -> false
        }
    }

    private fun speedShare(kmh: Double): Double =
        if (!kmh.isFinite()) 0.0 else ((kmh - SLOW_KMH) / (FAST_KMH - SLOW_KMH)).coerceIn(0.0, 1.0)

    /** How far before the maneuver the arrow starts, on a road where the route expects [kmh]. */
    fun before(kmh: Double): Double = MIN_BEFORE_M + (MAX_BEFORE_M - MIN_BEFORE_M) * speedShare(kmh)

    /** How far after the maneuver the arrow's head is, on a road where the route expects [kmh]. */
    fun after(kmh: Double): Double = MIN_AFTER_M + (MAX_AFTER_M - MIN_AFTER_M) * speedShare(kmh)

    /** The arrow for maneuver [index] of [plan] (it must be a turn); null when none is drawn there. */
    fun arrow(plan: TurnArrowPlan, index: Int): TurnArrow? {
        val ms = plan.maneuvers
        val m = ms.getOrNull(index) ?: return null
        if (!m.turn || plan.line.size < 2 || plan.length <= 0) return null
        val at = m.along.coerceIn(0.0, plan.length)
        var prevTurn = 0.0
        for (k in index - 1 downTo 0) {
            if (ms[k].turn) {
                prevTurn = ms[k].along
                break
            }
        }
        // A maneuver point some way past the bend it is for (a junction mapped a little on): the
        // arrow starts before the bend all the same, so it always shows the road turning.
        val lead = bendBefore(plan, at)?.let { minOf(at - before(m.kmh), it - BEND_LEAD_M) } ?: (at - before(m.kmh))
        val start = maxOf(lead, prevTurn.coerceAtMost(at), 0.0)
        var last = index
        var end = at + after(m.kmh)
        var chained = 1
        while (chained < MAX_CHAIN) {
            val n = nextTurnAfter(ms, last) ?: break
            val next = ms[n]
            val ring = ms[last].roundabout && n == last + 1 && next.along - ms[last].along <= RING_MAX_M
            val overlaps = next.along - before(next.kmh) <= end
            val nextEnd = next.along + after(next.kmh)
            if (!(ring || overlaps) || nextEnd - start > MAX_CHAIN_M) break
            last = n
            end = nextEnd
            chained++
        }
        // A chain that stopped short of a close next turn ends before it, never in the middle of it.
        nextTurnAfter(ms, last)?.let { n -> end = minOf(end, maxOf(ms[last].along, ms[n].along - 1.0)) }
        end = minOf(end, plan.length - END_GAP_M)
        val lastAt = ms[last].along
        if (end - lastAt < MIN_AFTER_SHOWN_M || end - start < MIN_LENGTH_M) return null
        return TurnArrow(start, end, last)
    }

    /**
     * The first sharp bend of the route (at least [BEND_DEG], read over [BEND_SPAN_M] each side of
     * a point of the line) in the [BEND_WINDOW_M] before [at], not counting the maneuver point
     * itself; null for none.
     */
    fun bendBefore(plan: TurnArrowPlan, at: Double): Double? {
        val line = plan.line
        val cum = plan.cum
        val from = at - BEND_WINDOW_M
        fun p(d: Double) = RouteLevels.clip(line, cum, d, d).last()
        for (i in 1 until line.size - 1) {
            val d = cum[i]
            if (d < from) continue
            if (d >= at - BEND_SPAN_M) break
            val turn = angleDelta(bearing(p(d - BEND_SPAN_M), p(d)), bearing(p(d), p(d + BEND_SPAN_M)))
            if (abs(turn) >= BEND_DEG) return d
        }
        return null
    }

    private fun nextTurnAfter(ms: List<ArrowManeuver>, i: Int): Int? {
        for (k in i + 1 until ms.size) if (ms[k].turn) return k
        return null
    }

    /** The bearing of the route at [d] metres along it, read over the [HEAD_BASE_M] before. */
    fun headBearing(plan: TurnArrowPlan, from: Double, d: Double): Double {
        val a = maxOf(from, d - HEAD_BASE_M)
        val pts = RouteLevels.clip(plan.line, plan.cum, if (d - a < 0.5) maxOf(0.0, d - HEAD_BASE_M) else a, d)
        return bearing(pts.first(), pts.last())
    }

    /** The level of the route at [d] metres along it (the raised level when the levels are not known). */
    fun levelAt(levels: List<LevelRun>, d: Double): RouteLevel {
        for (r in levels) if (d >= r.start && d <= r.end) return r.level
        return levels.lastOrNull { it.start <= d }?.level ?: RouteLevel.RAISED
    }

    /** The tail fades in over this share of the arrow's length, from fully see-through to solid. */
    const val TAIL_SHARE = 0.4

    /** The cut where the car is on the arrow moves in steps of this many metres (a new cut, new data). */
    const val CUT_STEP_M = 2.0

    /**
     * Where the shown arrow for maneuver [target] of [plan] starts for the car [travelled] metres
     * along the line: its own start until the car reaches it, then the car's place in steps of
     * [CUT_STEP_M] (the part driven over goes, and the driven grey shows there as on the rest of
     * the route). New data only on a new step, a few times per turn; -1.0 for no arrow.
     */
    fun cut(plan: TurnArrowPlan, target: Int, travelled: Double): Double {
        val arrow = if (target >= 0) arrow(plan, target) ?: return -1.0 else return -1.0
        if (!travelled.isFinite() || travelled <= arrow.start) return arrow.start
        return minOf(Math.floor(travelled / CUT_STEP_M) * CUT_STEP_M, arrow.end).coerceAtLeast(arrow.start)
    }

    /**
     * [arrow] grown up to [upTo] metres along [plan]'s line and cut at [from] (the car, [cut]) as
     * the arrow source's data:
     *
     *  - its tail, the first [TAIL_SHARE] of the whole arrow ([TAIL], one per level it is on): the
     *    layers fade it in along its length (a line gradient), so the arrow rises out of the route;
     *  - the rest of its body, solid, one line per level ([STRETCH]): flat ends, so the stretches
     *    and the tail abut with nothing drawn twice, and the body stops at the head's base;
     *  - the head at [upTo] ([HEAD]), with the bearing of the route there and its level.
     *
     * Each part is drawn on its own level (map/TurnArrowLayers).
     */
    fun geoJson(plan: TurnArrowPlan, arrow: TurnArrow, upTo: Double = arrow.end, from: Double = arrow.start): String {
        val a = from.coerceIn(arrow.start, arrow.end)
        val b = upTo.coerceAtMost(arrow.end)
        if (plan.line.size < 2 || b - arrow.start <= 0.0) return EMPTY
        val fadeEnd = arrow.start + TAIL_SHARE * (arrow.end - arrow.start)
        val sb = StringBuilder(2048)
        sb.append("{\"type\":\"FeatureCollection\",\"features\":[")
        val levels = plan.levels.ifEmpty { RouteLevels.unknown(plan.length) }
        var n = 0
        fun line(p: Double, q: Double, kind: String) {
            n = appendLines(sb, plan, levels, p, q, kind, "", n)
        }
        line(a, minOf(fadeEnd, b), TAIL)
        line(maxOf(a, fadeEnd), b, STRETCH)
        val tip = RouteLevels.clip(plan.line, plan.cum, b, b).last()
        val heading = (headBearing(plan, arrow.start, b) * 10).roundToInt() / 10.0
        if (n > 0) sb.append(',')
        sb.append("{\"type\":\"Feature\",\"properties\":{\"$KIND\":\"$HEAD\",\"$LEVEL\":\"").append(levelAt(levels, b - 0.25).code)
        sb.append("\",\"$BEARING\":").append(heading)
        sb.append("},\"geometry\":{\"type\":\"Point\",\"coordinates\":")
        GeoJsonText.coord(sb, tip)
        sb.append("}}]}")
        return sb.toString()
    }

    /**
     * Appends the route from [p] to [q] metres along [plan]'s line as one LineString feature of
     * [kind] per level of [levels] it crosses (with [extra] properties, `,"x":1` style, after the
     * level), each after a comma when [n] features came before; returns the new count.
     */
    internal fun appendLines(sb: StringBuilder, plan: TurnArrowPlan, levels: List<LevelRun>, p: Double, q: Double, kind: String, extra: String, n: Int): Int {
        var count = n
        for (r in levels) {
            val x = maxOf(p, r.start)
            val y = minOf(q, r.end)
            if (y - x < 0.05) continue
            if (count++ > 0) sb.append(',')
            sb.append("{\"type\":\"Feature\",\"properties\":{\"$KIND\":\"").append(kind)
            sb.append("\",\"$LEVEL\":\"").append(r.level.code).append('"').append(extra)
            sb.append("},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[")
            for ((i, pt) in RouteLevels.clip(plan.line, plan.cum, x, y).withIndex()) {
                if (i > 0) sb.append(',')
                GeoJsonText.coord(sb, pt)
            }
            sb.append("]}}")
        }
        return count
    }

    /** How far the growing arrow has got at [t] (0…1) of the animation: fast at first, easing to rest. */
    fun grown(t: Double): Double {
        val x = 1 - t.coerceIn(0.0, 1.0)
        return 1 - x * x * x
    }

    /**
     * The one-shot animation of [arrow]: [count] frames of the arrow growing from its start to its
     * head (the last one the whole arrow), as the arrow source's data.
     */
    fun frames(plan: TurnArrowPlan, arrow: TurnArrow, count: Int): List<String> {
        val n = count.coerceAtLeast(1)
        val len = arrow.end - arrow.start
        return List(n) { i -> geoJson(plan, arrow, if (i == n - 1) arrow.end else arrow.start + len * grown((i + 1).toDouble() / n)) }
    }

    /** How many frames an animation of [durationMs] takes at [fps] frames a second (at least one). */
    fun frameCount(durationMs: Long, fps: Int): Int = ((durationMs * fps.coerceAtLeast(1) + 999) / 1000).toInt().coerceAtLeast(1)
}
