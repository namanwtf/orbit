package org.orbitmaps.app.nav

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.location.roads.RoadJudge
import org.orbitmaps.app.location.roads.RoadPart
import org.orbitmaps.app.location.roads.RoadPath

/**
 * When a car judged on a road beside its route ([RoadJudge]: the service road
 * next to the expressway it was routed along, the road under the flyover the
 * route takes, or the other way round) gets a new route at once, instead of
 * waiting until the roads are 50–75 m apart and Ferrostar finds it off
 * (nav/OffRouteJudge), by which time the turn it needed may be behind it.
 *
 * The other road must have been the car's for [MIN_FIXES] fixes and [MIN_MS],
 * lie at least [MIN_APART_M] from the route (two lanes of one road are not two
 * roads), the car must be moving and no new route already on its way; after
 * one, the next waits [COOLDOWN_MS]. The point it starts from must lie on the
 * matched road, not on a poor guess of how it carries on past its end (the
 * match ends where the car was when it was asked): at most [BEYOND_M] past
 * it, or [STRAIGHT_BEYOND_M] while the car's course keeps the road's last
 * bearing ([STRAIGHT_DEG]). Valhalla starts the new route on the road nearest
 * that point, so the point is what puts it on the right one. A car the judge keeps on its route never
 * gets one, so "Rerouting…" never shows for it.
 *
 * Pure, one instance per trip.
 */
class ParallelReroute(private val cooldownMs: Long = COOLDOWN_MS) {
    /** Ask for a new route from [from] (on the road the car is on) heading [bearing]; say [notice]. */
    data class Ask(val from: LngLat, val bearing: Double, val notice: String)

    private var lastAt: Long? = null

    fun reset() {
        lastAt = null
    }

    /**
     * After one fix at [nowMs] (the fix's time) with the judge's [v], the car at [speedMps]:
     * the reroute to ask for, or null. [busy]: a new route is already being fetched.
     */
    fun decide(v: RoadJudge.Verdict?, nowMs: Long, speedMps: Double, busy: Boolean, courseDeg: Double? = null): Ask? {
        if (v == null || v.onRoute) return null
        if (v.fixes < MIN_FIXES || nowMs - v.sinceMs < MIN_MS) return null
        val apart = v.routeApartM ?: return null
        if (apart < MIN_APART_M) return null
        // Past the end of the matched road the point is a guess (the road carried on straight): the next match first.
        if (!onPath(v, courseDeg, BEYOND_M)) return null
        if (speedMps < MIN_SPEED_MPS || busy) return null
        lastAt?.let { if (nowMs - it < cooldownMs) return null }
        lastAt = nowMs
        return Ask(v.measure.point, v.measure.bearing, notice(v))
    }

    companion object {
        const val MIN_FIXES = 3
        const val MIN_MS = 2_000L
        const val MIN_APART_M = 8.0
        const val MIN_SPEED_MPS = 3.0
        const val COOLDOWN_MS = 30_000L

        /** The point a new route starts from may lie this far past the end of the matched road (carried on straight)... */
        const val BEYOND_M = 25.0

        /** ...or this far while the car's course keeps the road's last bearing within [STRAIGHT_DEG]. */
        const val STRAIGHT_BEYOND_M = 120.0
        const val STRAIGHT_DEG = 4.0

        /** Where the car is drawn on the other road may lie this far past its end (as far again on a straight road). */
        const val SHOWN_BEYOND_M = 40.0

        /**
         * The car's point on its road lies on the road as matched, or past either end of it by at most
         * [beyondM], [STRAIGHT_BEYOND_M] while [courseDeg] runs along the road's bearing there.
         */
        fun onPath(v: RoadJudge.Verdict, courseDeg: Double?, beyondM: Double): Boolean {
            val straight = courseDeg != null && kotlin.math.abs(org.orbitmaps.app.geo.angleDelta(v.measure.bearing, courseDeg)) <= STRAIGHT_DEG
            val beyond = if (straight) maxOf(beyondM, STRAIGHT_BEYOND_M) else beyondM
            return v.measure.along in -beyond..v.path.length + beyond
        }
        private const val RAMP = "ramp"

        /** The part of [path] at [along], or on a slip road or a ramp the road it leads onto. */
        private fun leadsOnto(path: RoadPath, along: Double): RoadPart? {
            val here = path.partAt(along)
            if (here == null || here.use != RAMP) return here
            return path.parts.firstOrNull { it.startM >= along && it.use != RAMP } ?: here
        }

        /** What is said as the new route is asked for: which road the car is on, then "Rerouting." */
        fun notice(v: RoadJudge.Verdict): String {
            // On a slip road or a ramp, the road it leads onto.
            val mine = leadsOnto(v.path, v.measure.along)
            val route = v.routePath?.let { r -> v.route?.let { leadsOnto(r, it.along) } }
            val name = mine?.name?.trim().orEmpty()
            return when {
                mine?.bridge == true && route?.bridge != true -> "On the flyover. Rerouting."
                route?.bridge == true && mine?.bridge != true -> "On the road below the flyover. Rerouting."
                name.isNotEmpty() && name != route?.name?.trim() -> "On $name. Rerouting."
                mine?.slow == true -> "On the service road. Rerouting."
                else -> "On the road beside the route. Rerouting."
            }
        }
    }
}
