package org.orbitmaps.app.nav

import org.orbitmaps.app.drive.RoadHere
import org.orbitmaps.app.location.roads.RoadJudge
import org.orbitmaps.app.location.roads.RoadPart

/**
 * The road beside the route that the car is settled on ([OtherRoadSettle]): the
 * path the road judge chose and the [part] of it at the car (its name, class and
 * what its limit comes from), null when the match describes none.
 */
data class OtherRoad(val pathId: String, val part: RoadPart?)

/**
 * When a car judged on a road beside its route (the expressway next to the service
 * road it was routed along, the flyover over it) counts as being on that road for
 * the speed limit sign: with the same confidence a new route is asked for from
 * there ([ParallelReroute]: [ParallelReroute.MIN_FIXES] fixes and
 * [ParallelReroute.MIN_MS] on it, at least [ParallelReroute.MIN_APART_M] from the
 * route or on another level). Once settled it stays settled until the judge puts
 * the car back on its route, so the sign does not swap back and forth while the
 * distance between the roads wobbles; the judge's own weighing of the evidence is
 * what keeps that from flickering. A dead-reckoned fix (no verdict) changes nothing.
 *
 * Pure, one instance per trip (in [ParallelRoads]).
 */
class OtherRoadSettle {
    private var settled: OtherRoad? = null

    fun reset() {
        settled = null
    }

    /** After a fix at [nowMs] (the fix's time) judged [v]: the other road the car is settled on, null on its route. */
    fun update(v: RoadJudge.Verdict?, nowMs: Long): OtherRoad? {
        if (v == null) return settled
        if (v.onRoute) {
            settled = null
            return null
        }
        if (settled != null || settles(v, nowMs)) settled = OtherRoad(v.path.id, v.part)
        return settled
    }

    companion object {
        /** [v] puts the car on another road firmly enough to take that road's limit. */
        fun settles(v: RoadJudge.Verdict, nowMs: Long): Boolean {
            if (v.onRoute) return false
            if (v.fixes < ParallelReroute.MIN_FIXES || nowMs - v.sinceMs < ParallelReroute.MIN_MS) return false
            val apart = v.routeApartM ?: return false
            // A deck over the route (or the road under it) lies on top of it on the map: its level tells it apart.
            val otherLevel = (v.part?.bridge == true) != (v.routePart?.bridge == true)
            return apart >= ParallelReroute.MIN_APART_M || otherLevel
        }
    }
}

/**
 * The speed limit the navigation HUD shows: the route's at the car, or, while the
 * car is settled on another road beside it ([OtherRoad]), that road's own: its
 * posted limit, else its estimated one (drawn and described as an estimate), else
 * none. Never the route's limit for a road the car is not on.
 *
 * Reads only what the road match already holds; the estimate is worked out once
 * per matched road part, not per fix. One instance per view model.
 */
class OtherRoadLimit {
    private var lastPart: RoadPart? = null
    private var lastKey: String? = null
    private var lastLimits: Pair<SpeedLimit?, SpeedLimit?> = null to null

    /**
     * [hud] with the limits to show: [route]'s (the HUD worked out from the route for this fix) unless the car
     * is settled on [other]; [country] for the estimate, [speedUnit] the unit the speed is shown in. [hud]
     * itself when nothing changes.
     */
    fun hud(hud: HudState, route: HudState, other: OtherRoad?, country: String?, speedUnit: String): HudState {
        val (posted, estimated) = if (other == null) route.speedLimit to route.inferredSpeedLimit else limits(other.part, country, speedUnit)
        if (hud.speedLimit == posted && hud.inferredSpeedLimit == estimated) return hud
        return hud.copy(speedLimit = posted, inferredSpeedLimit = estimated)
    }

    private fun limits(part: RoadPart?, country: String?, speedUnit: String): Pair<SpeedLimit?, SpeedLimit?> {
        val key = "$country|$speedUnit"
        if (part === lastPart && key == lastKey) return lastLimits
        lastPart = part
        lastKey = key
        lastLimits = of(part, country, speedUnit)
        return lastLimits
    }

    companion object {
        /**
         * The posted and the estimated limit of [part] (one of them at most), as free drive works them
         * out for the road under the car ([RoadHere]); both null for no part.
         */
        fun of(part: RoadPart?, country: String?, speedUnit: String): Pair<SpeedLimit?, SpeedLimit?> {
            if (part == null) return null to null
            val road = RoadHere(
                name = part.name,
                limitKmh = part.limitKmh,
                expectedKmh = part.expectedKmh,
                roadClass = part.roadClass,
                ramp = part.use == "ramp",
                use = part.use,
                density = part.density,
            )
            road.limit(speedUnit)?.let { return it to null }
            return null to country?.let { road.estimatedLimit(it) }
        }
    }
}
