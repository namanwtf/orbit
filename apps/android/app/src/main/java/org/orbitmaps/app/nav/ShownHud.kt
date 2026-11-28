package org.orbitmaps.app.nav

import org.orbitmaps.app.location.fusion.Positioned

/**
 * The HUD the screen shows for one navigation fix: Ferrostar's HUD
 * ([HudState.from], for steps, distances and prompts) with the position the
 * positioning pipeline chose ([Positioned]: snapped, raw off the route line,
 * held at a stop, dead-reckoned).
 *
 * Units: [HudState.travelled] is always metres along the route geometry
 * (`RouteInfo.cum`). Snapped, it is the snapper's along-distance on that
 * line; not snapped (off the line, a deviation), it stays Ferrostar's
 * progress, which [HudState.from] already converted to the line's metres. It
 * never switches between Ferrostar's and the geometry's metres from one fix
 * to the next.
 */
object ShownHud {
    /**
     * @param fresh Ferrostar's HUD for this fix.
     * @param previous the HUD shown for the previous fix on the same route, if any.
     * @param p the positioning pipeline's answer for this fix.
     * @return held still, [previous] itself when nothing it shows changed (so the camera,
     *   which follows the HUD, does not move and the map does not redraw).
     */
    fun of(fresh: HudState, previous: HudState?, p: Positioned): HudState {
        if (p.held && previous != null) {
            if (previous.maneuver == fresh.maneuver && previous.offRoute == fresh.offRoute) {
                return if (previous.heading == p.heading && previous.estimated == p.estimated) {
                    previous
                } else {
                    previous.copy(heading = p.heading, estimated = p.estimated, held = true)
                }
            }
            // Ferrostar moved on to another step while standing: new instructions, same place.
            return fresh.copy(
                travelled = previous.travelled,
                position = previous.position,
                onRouteLine = previous.onRouteLine,
                heading = p.heading,
                estimated = p.estimated,
                held = true,
            )
        }
        return fresh.copy(
            travelled = p.along ?: fresh.travelled,
            position = p.position,
            heading = p.heading,
            estimated = p.estimated,
            onRouteLine = p.snapped,
            held = false,
        )
    }
}
