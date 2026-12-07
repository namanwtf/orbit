package org.orbitmaps.app.nav

/**
 * What the drive screen makes of Ferrostar's "completely off the route".
 *
 * Ferrostar measures the position one fix late against its mode's distance (50 m by car). The
 * app's own judgement ([OffRouteJudge]) checks the fix itself against the route still ahead and
 * keeps a car 50–78 m beside a stretch it is driving along (a service road, the other
 * carriageway) on its route, so no reroute comes for it. The car on the map and the turn card
 * follow the app's judgement, not Ferrostar's, so neither says "off the route" while guidance
 * carries on along it.
 */
object RerouteShown {
    /**
     * The HUD for one fix with [HudState.offRoute] the app's judgement: Ferrostar finds the car off
     * the route and [judgedOff] (asked only then) agrees. The same object when nothing changes.
     */
    fun hud(fresh: HudState, judgedOff: () -> Boolean): HudState =
        if (fresh.offRoute && !judgedOff()) fresh.copy(offRoute = false) else fresh

    /**
     * "Rerouting…" on the turn card: a new route is being fetched ([recalculating]), or one was
     * asked for on this route ([asked]: the reroute gate let it through) and the car is still off
     * the route ([offRoute], the app's judgement), as after a reroute that found nothing and is
     * tried again as the car moves on. Never for a car the app keeps on its route.
     */
    fun card(recalculating: Boolean, asked: Boolean, offRoute: Boolean): Boolean = recalculating || (asked && offRoute)
}
