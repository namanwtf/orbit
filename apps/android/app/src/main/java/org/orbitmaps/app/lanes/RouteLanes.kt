package org.orbitmaps.app.lanes

import org.orbitmaps.app.nav.Maneuver
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep

/** How much the route data says about a maneuver's lanes. */
enum class LaneMode {
    /** Every lane with its arrows and whether it leads where the route goes (OSM `turn:lanes` via Valhalla). */
    LANES,

    /** Only the number of lanes (on-device `trace_attributes`): the road's width, no lane advice. */
    COUNT,
}

/**
 * A direction sign's content, from Valhalla's sign elements as the OSRM
 * answer carries them: `exits` / the banner's exit-number (exit_number),
 * the part of `destinations` before ":" (exit_branch and toward refs) and
 * after it (exit_toward and exit_name).
 */
data class SignPost(val exitNumber: String?, val refs: List<String>, val toward: List<String>) {
    val isEmpty: Boolean get() = exitNumber == null && refs.isEmpty() && toward.isEmpty()

    companion object {
        /**
         * "A10: Amersfoort, Utrecht" → refs [A10], toward [Amersfoort, Utrecht];
         * "G4, G1508: 深圳, 广州" → refs [G4, G1508]; "Schiphol, Haarlem" → toward only.
         */
        fun parse(destinations: String?, exitNumber: String?): SignPost? {
            val text = destinations?.trim().orEmpty()
            val colon = text.indexOf(": ").takeIf { it > 0 } ?: text.indexOf('：').takeIf { it > 0 }
            val refPart = if (colon != null) text.substring(0, colon) else ""
            val towardPart = if (colon != null) text.substring(colon + 1).trimStart(' ', '：') else text
            // Route numbers listed among the places ("A10" alone on an exit's banner) are refs.
            val (refLike, places) = split(towardPart).partition(::looksLikeRef)
            val refs = (split(refPart) + refLike).distinct()
            val exit = exitNumber?.split(';')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            return SignPost(exit, refs, places).takeIf { !it.isEmpty }
        }

        private val REF = Regex("""^[A-Z]{1,4}[- ]?\d{1,4}[A-Za-z]?( (North|South|East|West|[NSEW]))?$""")

        /** "A10", "E 19", "G1508", "NH44", "I-95", "OR 213 South": a route number, not a place. */
        fun looksLikeRef(s: String): Boolean = REF.matches(s.trim())

        private fun split(s: String): List<String> =
            s.split(", ", "; ", ";", "，", "、").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }
}

/**
 * Everything the lane view knows about the maneuver at the end of one route
 * step, from the route data only (nothing guessed).
 *
 * @property along the maneuver point, metres along the route line (`RouteInfo.cum`).
 * @property start where the lane ribbon starts: the lane count holds from
 *   here to the maneuver (as far as the data shows), never before the
 *   previous maneuver.
 * @property lanes the lanes at the maneuver, left to right ([LaneMode.LANES]; empty for [LaneMode.COUNT]).
 * @property oneWay the route line runs down the middle of a one-way
 *   carriageway (motorways, dual carriageways); false on a two-way road
 *   (the lanes lie on the driving side of the line); null when unknown
 *   (drawn centred).
 * @property fast a motorway-like approach (exit, fork, high expected speed):
 *   longer ribbon, arrows further back, motorway sign colours.
 * @property turnSide -1 the maneuver bears left, 1 right, 0 straight on.
 * @property otherSign the branch the route does not take, when the data
 *   names it (see [RouteLanes.otherBranch]).
 */
data class ManeuverLanes(
    val step: Int,
    val along: Double,
    val start: Double,
    val mode: LaneMode,
    val lanes: List<RouteLane>,
    val count: Int,
    val oneWay: Boolean?,
    val fast: Boolean,
    val leftHandTraffic: Boolean,
    val turnSide: Int,
    val sign: SignPost?,
    val otherSign: SignPost? = null,
) {
    val length: Double get() = along - start
}

/**
 * Builds [ManeuverLanes] for every step of a route, once per route (and
 * reroute): from Ferrostar's banners (the lane strip the turn card shows,
 * exit numbers, banner text) and, when the answer went through Orbit's
 * route provider, the [RouteExtras] (the intersections' lane lists, the
 * steps' `destinations` and `exits`, and on device the lane counts from
 * `trace_attributes`). A maneuver without a lane count gets no lanes
 * (`null` per step when there is no sign either): the map keeps the plain
 * route line there.
 */
object RouteLanes {
    /** A lane in metres (≈ 3.5 m, the usual motorway and arterial lane). */
    const val LANE_WIDTH_M = 3.5

    /** Ribbon length limits before a maneuver (motorway-like / other). */
    const val MAX_FAST_M = 300.0
    const val MAX_URBAN_M = 150.0

    /** Ribbon length when only the maneuver's own lane list is known (no lane data further back). */
    const val DEFAULT_FAST_M = 250.0
    const val DEFAULT_URBAN_M = 80.0

    /** Shorter than this, a ribbon is not drawn. */
    const val MIN_M = 25.0

    /** Expected speed (km/h) from which an approach counts as motorway-like. */
    const val FAST_KMH = 70.0

    /** A fork's other branch is read from a sign at most this far before it. */
    const val BRANCH_WINDOW_M = 1_500.0

    /**
     * @param cum the cumulative metres of the route line (`RouteInfo.cum`), one per route geometry point.
     */
    fun build(route: Route, cum: DoubleArray, extras: RouteExtras?): List<ManeuverLanes?> {
        val steps = route.steps
        if (steps.isEmpty() || cum.isEmpty()) return emptyList()
        val usable = extras?.takeIf { it.steps.size == steps.size }
        val ends = stepEnds(route, cum.size)
        val out = ArrayList<ManeuverLanes?>(steps.size)
        for (i in steps.indices) {
            out.add(runCatching { maneuver(i, steps, ends, cum, usable) }.getOrNull())
        }
        // Two signs at a fork: the branch not taken, from the sign shortly before it.
        for (i in out.indices) {
            val m = out[i] ?: continue
            val other = otherBranch(out, i) ?: continue
            out[i] = m.copy(otherSign = other)
        }
        return out
    }

    /**
     * Index in the route geometry where each step ends (its maneuver point).
     * Steps share their end points, so the indices add up; the arrival step
     * repeats its point, hence the clamp.
     */
    fun stepEnds(route: Route, points: Int): IntArray {
        val ends = IntArray(route.steps.size)
        var at = 0
        for ((i, s) in route.steps.withIndex()) {
            at = (at + (s.geometry.size - 1).coerceAtLeast(0)).coerceAtMost((points - 1).coerceAtLeast(0))
            ends[i] = at
        }
        return ends
    }

    /** Line metres of every step's maneuver point. */
    fun maneuverAlongs(route: Route, cum: DoubleArray): DoubleArray {
        if (cum.isEmpty()) return DoubleArray(0)
        val ends = stepEnds(route, cum.size)
        return DoubleArray(ends.size) { cum[ends[it]] }
    }

    private fun maneuver(i: Int, steps: List<RouteStep>, ends: IntArray, cum: DoubleArray, extras: RouteExtras?): ManeuverLanes? {
        val step = steps[i]
        val next = steps.getOrNull(i + 1) ?: return null // the arrival has no junction
        val visual = step.visualInstructions.lastOrNull() ?: return null
        val primary = visual.primaryContent
        val type = primary.maneuverType
        if (type == ManeuverType.ARRIVE || type == ManeuverType.DEPART) return null
        // Leaving a roundabout: its "approach" is the circle itself, no lanes to draw.
        val inRoundabout = type == ManeuverType.EXIT_ROUNDABOUT || type == ManeuverType.EXIT_ROTARY
        val endIdx = ends[i]
        val startIdx = if (i == 0) 0 else ends[i - 1]
        val m = cum[endIdx]
        val stepStart = cum[startIdx]
        val lht = (step.drivingSide ?: next.drivingSide) == DrivingSide.LEFT
        val modifier = Maneuver.modifierName(primary.maneuverModifier)
        val turnSide = when {
            modifier == null -> 0
            modifier == "uturn" -> if (lht) 1 else -1
            "left" in modifier -> -1
            "right" in modifier -> 1
            else -> 0
        }
        val runs = extras?.laneCounts
        val touching = runs?.lastOrNull { it.beginIndex < endIdx && it.endIndex >= endIdx }
            ?: runs?.lastOrNull { it.endIndex == endIdx }
        val kmh = if (step.duration > 0) step.distance / step.duration * 3.6 else 0.0
        val ramp = type == ManeuverType.OFF_RAMP || type == ManeuverType.FORK || type == ManeuverType.ON_RAMP || type == ManeuverType.MERGE
        val motorway = touching?.roadClass == "motorway" || touching?.roadClass == "trunk"
        val fast = motorway || (ramp && primary.exitNumbers.isNotEmpty()) || kmh >= FAST_KMH

        // Lanes at the maneuver: the next OSRM step's first intersection (the maneuver's own), else the banner.
        val fromExtras = extras?.steps?.getOrNull(i + 1)?.lanePoints?.firstOrNull { kotlin.math.abs(it.geometryIndex - endIdx) <= 1 }?.lanes
        val fromBanner = bannerLanes(step)
        val lanes = (fromExtras ?: fromBanner).takeIf { it.size >= 2 && !inRoundabout }
        val sign = signOf(step, extras?.steps?.getOrNull(i + 1), type)

        val maxLen = if (fast) MAX_FAST_M else MAX_URBAN_M
        val lo = maxOf(stepStart + 2.0, m - maxLen)
        if (lanes != null) {
            val n = lanes.size
            // Evidence along the approach: intersections passed on this step, and the trace's lane counts.
            val points = extras?.steps?.getOrNull(i)?.lanePoints.orEmpty()
                .filter { it.geometryIndex < endIdx - 1 }
                .map { cum[it.geometryIndex.coerceIn(0, cum.size - 1)] to it.lanes.size }
            // The trace counts lanes from OSM `lanes`; where it disagrees right at the
            // junction with the turn lanes the router gave, the turn lanes win and the
            // trace is not used for this maneuver.
            val traceAgrees = touching == null || touching.lanes == n
            val spans = if (traceAgrees) runs?.filter { it.endIndex <= endIdx && it.endIndex > startIdx }.orEmpty() else emptyList()
            var disagree = Double.NEGATIVE_INFINITY
            var supported = Double.POSITIVE_INFINITY
            for ((x, c) in points) {
                if (x < lo || x >= m) continue
                if (c == n) supported = minOf(supported, x) else disagree = maxOf(disagree, x)
            }
            // Runs, from the junction back: contiguous ones with the same count support, the first other count stops.
            for (r in spans.sortedByDescending { it.endIndex }) {
                val b = cum[r.beginIndex.coerceIn(0, cum.size - 1)]
                val e = cum[r.endIndex.coerceIn(0, cum.size - 1)]
                if (e <= lo) break
                if (r.lanes == n) {
                    supported = minOf(supported, b)
                } else {
                    disagree = maxOf(disagree, e)
                    break
                }
            }
            val candidate = minOf(m - if (fast) DEFAULT_FAST_M else DEFAULT_URBAN_M, supported)
            val start = maxOf(lo, disagree, candidate)
            val oneWay = touching?.takeIf { traceAgrees }?.oneWay ?: if (fast || ramp) true else null
            if (m - start < MIN_M) return sign?.let { onlySign(i, m, fast, lht, turnSide, it) }
            return ManeuverLanes(i, m, start, LaneMode.LANES, lanes, n, oneWay, fast, lht, turnSide, sign)
        }
        // No lane list: the trace's lane count, as far back as it holds.
        if (touching != null && touching.lanes >= 2 && runs != null && !inRoundabout) {
            var start = maxOf(lo, cum[touching.beginIndex.coerceIn(0, cum.size - 1)])
            for (r in runs.filter { it.endIndex <= touching.beginIndex && it.endIndex > startIdx }.sortedByDescending { it.endIndex }) {
                if (r.lanes != touching.lanes || r.oneWay != touching.oneWay) break
                start = maxOf(lo, cum[r.beginIndex.coerceIn(0, cum.size - 1)])
                if (start <= lo) break
            }
            if (m - start >= MIN_M) {
                return ManeuverLanes(i, m, start, LaneMode.COUNT, emptyList(), touching.lanes, touching.oneWay, fast, lht, turnSide, sign)
            }
        }
        return sign?.let { onlySign(i, m, fast, lht, turnSide, it) }
    }

    private fun onlySign(i: Int, m: Double, fast: Boolean, lht: Boolean, side: Int, sign: SignPost) =
        ManeuverLanes(i, m, m, LaneMode.COUNT, emptyList(), 0, null, fast, lht, side, sign)

    /**
     * The banner's lane strip as [RouteLane]s. Ferrostar keeps Valhalla's banner
     * lane components: `active` (the preferred lanes) and `active_direction`,
     * which Valhalla writes for every lane that leads where the route goes.
     */
    fun bannerLanes(step: RouteStep): List<RouteLane> {
        val info = step.visualInstructions.asReversed().firstNotNullOfOrNull { v ->
            (v.subContent?.laneInfo ?: v.primaryContent.laneInfo)?.takeIf { it.isNotEmpty() }
        } ?: return emptyList()
        return info.map { RouteLane(it.directions, valid = it.active || it.activeDirection != null, active = it.active, validIndication = it.activeDirection) }
    }

    /**
     * The maneuver's direction sign: with the OSRM step after the maneuver,
     * its `destinations` and `exits` (written only from sign elements); with
     * Ferrostar's banner alone, an exit number, the banner's secondary text,
     * or a ramp's or fork's "refs: destinations" text. A plain street name is
     * not a sign.
     */
    private fun signOf(step: RouteStep, nextExtras: StepExtras?, type: ManeuverType?): SignPost? {
        val visual = step.visualInstructions.lastOrNull() ?: return null
        val primary = visual.primaryContent
        val exit = nextExtras?.exits ?: primary.exitNumbers.firstOrNull()
        val ramp = type == ManeuverType.OFF_RAMP || type == ManeuverType.ON_RAMP || type == ManeuverType.FORK
        if (nextExtras != null) {
            val sign = SignPost.parse(nextExtras.destinations, exit) ?: return null
            // An exit signed only by number: the route number the banner shows ("A10") belongs on it.
            val ref = primary.text.trim().takeIf { ramp && sign.refs.isEmpty() && SignPost.looksLikeRef(it) }
            return if (ref != null) sign.copy(refs = listOf(ref)) else sign
        }
        val secondary = visual.secondaryContent?.text?.takeIf { it.isNotBlank() }
        val text = when {
            secondary != null -> secondary
            ramp && (exit != null || primary.text.contains(": ")) -> primary.text
            else -> null
        }
        return if (text == null && exit == null) null else SignPost.parse(text, exit)
    }

    /**
     * A fork's other branch, when the data shows it: a sign shortly before
     * the fork listed more places than the fork's own sign (the A9 exit's
     * "Schiphol, Haarlem, Badhoevedorp, Utrecht, Amstelveen", then a fork
     * whose branch signs "Schiphol, Haarlem, Badhoevedorp"): the places left
     * over are the other branch. Nothing is shown when they do not add up.
     */
    fun otherBranch(all: List<ManeuverLanes?>, i: Int): SignPost? {
        val m = all[i] ?: return null
        val own = m.sign ?: return null
        if (own.toward.isEmpty()) return null
        for (j in i - 1 downTo 0) {
            val prev = all[j] ?: continue
            if (m.along - prev.along > BRANCH_WINDOW_M) return null
            val before = prev.sign ?: continue
            if (!before.toward.containsAll(own.toward)) return null
            val rest = before.toward.filter { it !in own.toward }
            if (rest.isEmpty()) return null
            return SignPost(null, before.refs.filter { it !in own.refs }.ifEmpty { before.refs }, rest)
        }
        return null
    }
}
