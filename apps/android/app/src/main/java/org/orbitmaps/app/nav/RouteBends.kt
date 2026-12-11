package org.orbitmaps.app.nav

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.bearing
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.haversine
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep
import kotlin.math.abs
import kotlin.math.max

/**
 * A sharp bend inside one step of a route: the road itself turns, with no
 * maneuver of its own (no junction, so the router says nothing), and it turns
 * the other way from the maneuver that ends the step.
 *
 * Seen from the driver's seat it is the next thing to do, so the turn card and
 * the voice say it first ([BendCue]): "Follow the road right, then turn left",
 * not just "Turn left" while the road ahead swings right.
 *
 * @property right the bend turns right (else left).
 * @property beforeManeuverM where the bend is, in metres along the step before
 *   its maneuver: the units of Ferrostar's distance to the next maneuver, so the
 *   bend is ahead exactly while that distance is larger.
 * @property degrees how far the road turns there (positive).
 */
data class Bend(val right: Boolean, val beforeManeuverM: Double, val degrees: Double) {
    val side: String get() = if (right) "right" else "left"
}

/**
 * The [Bend]s of every step of one route, found once per route ([of]): when it
 * is set and on every reroute, never per GPS fix. Per fix the HUD, the
 * notification and the voice only compare Ferrostar's distance to the next
 * maneuver with [Bend.beforeManeuverM] ([ahead]).
 */
class RouteBends private constructor(private val byStep: List<List<Bend>>) {
    /** The bends of step [i], in driving order. */
    fun onStep(i: Int): List<Bend> = byStep.getOrNull(i).orEmpty()

    /** The first bend of step [i] the car has not passed, [toManeuverM] metres before the step's maneuver; null when none. */
    fun ahead(i: Int, toManeuverM: Double): Bend? = onStep(i).firstOrNull { toManeuverM > it.beforeManeuverM }

    /** How many steps the route has (0 for [NONE]): with Ferrostar's remaining steps, the current step's index. */
    val stepCount: Int get() = byStep.size

    /** How many bends the route has. */
    val count: Int get() = byStep.sumOf { it.size }

    /** A bend found in a step's line: [atM] metres from its start, turning [degrees] (right positive). */
    data class Raw(val atM: Double, val degrees: Double)

    companion object {
        /** A bend turns at least this much ... */
        const val MIN_TURN_DEG = 70.0

        /** ... within this length of road. A long sweeping curve turns as much over far more road and is no bend. */
        const val WINDOW_M = 40.0

        /** Closer than this to the maneuver, the bend is part of the turn itself. */
        const val MIN_BEFORE_MANEUVER_M = 25.0

        /**
         * Farther than this from the maneuver, the card's arrow is not yet what the driver acts on
         * (the "Then" window, `RouteGuidance.THEN_WINDOW_M`): a bend a kilometre before a turn is
         * just the road. Keeps ordinary winding roads quiet.
         */
        const val MAX_BEFORE_MANEUVER_M = 300.0

        /** Closer than this to the step's start, the bend is the end of the previous maneuver (a slip road's curve). */
        const val MIN_AFTER_START_M = 30.0

        /** Points closer together than this are one point for the road's heading. */
        private const val MIN_SEGMENT_M = 0.5

        val NONE = RouteBends(emptyList())

        private val ROUNDABOUT = setOf("roundabout", "rotary", "roundabout turn", "exit roundabout", "exit rotary")

        /** The last few routes' bends, by identity: built once per route, looked up per fix. */
        private val cache = ArrayDeque<Pair<Route, RouteBends>>()
        private const val CACHE_SIZE = 4

        /** [route]'s bends: found on the first call for it, a lookup after that. */
        fun of(route: Route): RouteBends {
            synchronized(cache) { cache.firstOrNull { it.first === route }?.let { return it.second } }
            val built = runCatching { build(route.steps) }.getOrDefault(NONE)
            synchronized(cache) {
                cache.firstOrNull { it.first === route }?.let { return it.second }
                cache.addFirst(route to built)
                while (cache.size > CACHE_SIZE) cache.removeLast()
            }
            return built
        }

        /** The bends of [steps]. A step's banner describes the maneuver at its end. */
        fun build(steps: List<RouteStep>): RouteBends {
            if (steps.isEmpty()) return NONE
            val out = steps.mapIndexed { i, step ->
                val primary = step.visualInstructions.firstOrNull()?.primaryContent
                val start = steps.getOrNull(i - 1)?.visualInstructions?.firstOrNull()?.primaryContent?.maneuverType
                stepBends(
                    line = step.geometry.map { LngLat(it.lng, it.lat) },
                    maneuverType = primary?.let { Maneuver.typeName(it.maneuverType) },
                    maneuverModifier = primary?.let { Maneuver.modifierName(it.maneuverModifier) },
                    startType = start?.let { Maneuver.typeName(it) },
                )
            }
            return if (out.all { it.isEmpty() }) NONE else RouteBends(out)
        }

        /**
         * The bends worth saying on one step: [line] its geometry, ending at the maneuver of
         * [maneuverType] / [maneuverModifier]; [startType] the maneuver at its start (the previous
         * step's banner). Only a bend on the other side from a left or right maneuver counts, at
         * least [MIN_BEFORE_MANEUVER_M] and at most [MAX_BEFORE_MANEUVER_M] before it and
         * [MIN_AFTER_START_M] after the step's start. None in or out of a roundabout (its ring is
         * all bend), nor before an arrival, a U-turn or a maneuver with no side.
         */
        fun stepBends(line: List<LngLat>, maneuverType: String?, maneuverModifier: String?, startType: String?): List<Bend> {
            val type = maneuverType ?: return emptyList()
            if (type in ROUNDABOUT || type == "arrive" || type == "depart" || startType in ROUNDABOUT) return emptyList()
            val mod = maneuverModifier ?: return emptyList()
            val maneuverRight = when {
                mod == "uturn" -> return emptyList()
                mod.contains("right") -> true
                mod.contains("left") -> false
                else -> return emptyList()
            }
            if (line.size < 3) return emptyList()
            val length = cumulative(line).last()
            return sharpBends(line)
                .filter { (it.degrees > 0) != maneuverRight }
                .filter { it.atM >= MIN_AFTER_START_M && length - it.atM in MIN_BEFORE_MANEUVER_M..MAX_BEFORE_MANEUVER_M }
                .map { Bend(right = it.degrees > 0, beforeManeuverM = length - it.atM, degrees = abs(it.degrees)) }
        }

        /**
         * Every place along [line] where the heading turns by at least [MIN_TURN_DEG] within
         * [WINDOW_M] of road (turns to the other side within that stretch take away from it,
         * so a wobble in the geometry is no bend). One [Raw] per bend: the stretch that turns
         * most, placed where its turning is centred, with distances along [line] as Ferrostar
         * measures it (every point counted).
         */
        fun sharpBends(line: List<LngLat>): List<Raw> {
            if (line.size < 3) return emptyList()
            val cum = cumulative(line)
            // The points the heading is read between: repeated or near-repeated points dropped.
            val keep = ArrayList<Int>()
            keep.add(0)
            for (i in 1 until line.size) if (haversine(line[keep.last()], line[i]) >= MIN_SEGMENT_M) keep.add(i)
            if (keep.last() != line.size - 1) keep[keep.size - 1] = line.size - 1
            if (keep.size < 3) return emptyList()
            val pts = keep.map { line[it] }
            val at = keep.map { cum[it] }
            val headings = (0 until pts.size - 1).map { bearing(pts[it], pts[it + 1]) }
            val turn = DoubleArray(pts.size)
            for (k in 1 until pts.size - 1) turn[k] = angleDelta(headings[k - 1], headings[k])

            class Group(val sign: Int, var end: Double, var degrees: Double, var from: Int, var to: Int)
            val groups = ArrayList<Group>()
            for (a in 1 until pts.size - 1) {
                var sum = 0.0
                var last = a
                var b = a
                while (b < pts.size - 1 && at[b] - at[a] <= WINDOW_M) {
                    sum += turn[b]
                    last = b
                    b++
                }
                if (abs(sum) < MIN_TURN_DEG) continue
                val sign = if (sum > 0) 1 else -1
                val g = groups.lastOrNull()
                if (g != null && g.sign == sign && at[a] <= g.end) {
                    g.end = max(g.end, at[last])
                    if (abs(sum) > abs(g.degrees)) {
                        g.degrees = sum
                        g.from = a
                        g.to = last
                    }
                } else {
                    groups.add(Group(sign, at[last], sum, a, last))
                }
            }
            return groups.map { g ->
                var weight = 0.0
                var moment = 0.0
                for (k in g.from..g.to) {
                    val w = max(0.0, turn[k] * g.sign)
                    weight += w
                    moment += w * at[k]
                }
                Raw(if (weight > 0) moment / weight else at[g.from], g.degrees)
            }
        }
    }
}

/**
 * What a [Bend] ahead does to the guidance: the turn card shows it first, with the real
 * maneuver as "Then", and a turn prompt said before it starts with it.
 */
object BendCue {
    /** The card's maneuver for [bend]: drawn as an arrow to its side, said as "Follow the road right". */
    fun maneuver(bend: Bend, leftHandTraffic: Boolean = false): Maneuver = Maneuver(Maneuver.BEND, bend.side, leftHandTraffic)

    /**
     * [state] (the HUD for the maneuver ending the current step, [toManeuverM] metres ahead)
     * with [bend] ahead first: "Follow the road right" at the distance to the bend, the real
     * maneuver as "Then" (the one after it no longer fits). No lanes, landmark or road name:
     * those are the turn's, and come back once the bend is passed.
     */
    fun hud(state: HudState, bend: Bend, toManeuverM: Double): HudState {
        val m = maneuver(bend, state.maneuver.leftHandTraffic)
        return state.copy(
            maneuver = m,
            distanceToNext = (toManeuverM - bend.beforeManeuverM).coerceAtLeast(0.0),
            verb = m.verb(),
            target = "",
            lanes = emptyList(),
            laneStrip = null,
            lanesEstimated = false,
            instruction = null,
            then = state.maneuver,
            bend = BendAhead(bend, state.maneuver, toManeuverM),
        )
    }

    /**
     * A turn prompt said while [bend] is still ahead: "Follow the road right, then " and the
     * prompt as it was, its distance kept ("Follow the road right, then in 200 metres, turn
     * left."). No prompt of its own: the bend rides on the maneuver's.
     */
    fun spoken(bend: Bend, text: String): String {
        val t = text.trim()
        if (t.isEmpty()) return t
        // "In 200 metres" → "in 200 metres"; a name or an acronym ("A10", "NH 24") keeps its capital.
        val first = if (t.length > 1 && t[0].isUpperCase() && t[1].isLowerCase()) t[0].lowercaseChar() + t.substring(1) else t
        return "${Maneuver(Maneuver.BEND, bend.side).verb()}, then $first"
    }

    /** Whether a prompt [triggerBeforeManeuverM] metres before the step's maneuver comes before [bend]. */
    fun saidBefore(bend: Bend, triggerBeforeManeuverM: Double): Boolean = triggerBeforeManeuverM > bend.beforeManeuverM
}

/**
 * The HUD shows a [bend] first: [maneuver] is the real maneuver ending the step,
 * [toManeuverM] metres ahead (Ferrostar's distance), for the junction picture.
 */
data class BendAhead(val bend: Bend, val maneuver: Maneuver, val toManeuverM: Double)
