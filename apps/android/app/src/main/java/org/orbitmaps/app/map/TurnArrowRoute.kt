package org.orbitmaps.app.map

import org.orbitmaps.app.lanes.RouteLanes
import org.orbitmaps.app.nav.Maneuver
import org.orbitmaps.app.nav.RouteInfo

/**
 * A route's maneuvers for the turn arrow ([TurnArrowPlan]): where each step's maneuver is along
 * the line (lanes/RouteLanes.maneuverAlongs: the steps' own points, so it is exactly on the
 * line), whether it is a turn ([TurnArrows.isTurn], from the step's banner, which describes the
 * maneuver at its end), and the speed the step expects. Once per route (a new route, a reroute),
 * never per fix; the last few by identity, so the phone and the car screen share one.
 */
object TurnArrowRoute {
    private val cache = ArrayDeque<Pair<RouteInfo, TurnArrowPlan>>()
    private const val CACHE_SIZE = 3

    /** [route]'s plan: worked out on the first call for it, a lookup after that. */
    fun of(route: RouteInfo): TurnArrowPlan {
        synchronized(cache) { cache.firstOrNull { it.first === route }?.let { return it.second } }
        val built = runCatching { build(route) }.getOrDefault(TurnArrowPlan.EMPTY)
        synchronized(cache) {
            cache.firstOrNull { it.first === route }?.let { return it.second }
            cache.addFirst(route to built)
            while (cache.size > CACHE_SIZE) cache.removeLast()
        }
        return built
    }

    private fun build(route: RouteInfo): TurnArrowPlan {
        val steps = route.route.steps
        if (steps.isEmpty() || route.line.size < 2) return TurnArrowPlan.EMPTY
        val alongs = RouteLanes.maneuverAlongs(route.route, route.cum)
        val maneuvers = steps.mapIndexed { i, step ->
            val primary = step.visualInstructions.firstOrNull()?.primaryContent
            val type = primary?.let { Maneuver.typeName(it.maneuverType) }
            val modifier = primary?.let { Maneuver.modifierName(it.maneuverModifier) }
            val kmh = if (step.duration > 0) step.distance / step.duration * 3.6 else 0.0
            ArrowManeuver(
                along = alongs.getOrElse(i) { route.lineLength },
                turn = primary != null && TurnArrows.isTurn(type, modifier),
                roundabout = type != null && Maneuver.isRoundabout(type),
                kmh = kmh,
            )
        }
        // Draw the arrow on the smoothed display line (map/RouteSmoothing), so it rides the same
        // rounded curve as the ribbon; the maneuver metres ([alongs]) and [target] stay on the raw
        // line's metres, which [displayCum] preserves vertex for vertex.
        return TurnArrowPlan(route.displayLine, route.displayCum, maneuvers, route.levels)
    }
}
