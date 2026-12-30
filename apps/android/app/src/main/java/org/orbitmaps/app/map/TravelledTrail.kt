package org.orbitmaps.app.map

/**
 * How quiet the already-driven part of the route is drawn behind the car
 * ([RouteExtras], map/TrailLayers): a faded trace, so the eye tracks the bright
 * line ahead and the driven tail reads as a subtle trail rather than a solid
 * slab nearly as heavy as the live route.
 *
 * The driven cells are drawn over the route in grey ([RouteExtras.travelledColor],
 * the trip rail's driven grey), covering its one colour whole. Lowering the
 * grey's opacity lets that colour show through faintly, so the tail is a muted,
 * see-through ghost of the route instead of an opaque band — the look leading
 * offline-nav apps give the part already driven. The grey still covers the line
 * (it is no thinner than the route, so no bright edge of the live colour shows
 * beside it); it is only quieter.
 *
 * A paint property set once when the layers are built, never per frame: no
 * added battery cost. Pure Kotlin, unit-tested ([TravelledTrailTest]).
 */
object TravelledTrail {
    /**
     * The driven grey's opacity on the ground and raised (bridge) levels: well
     * below the live route's opaque line, so the tail is clearly fainter, yet
     * still plainly visible over the map (the driven route is never hidden).
     */
    const val OPACITY = 0.6f

    /**
     * The opacity for [level]'s driven grey: the tunnel keeps the dimmed look of
     * the tunnel line it greys out ([OrbitStyle.TUNNEL_OPACITY], already quiet);
     * the ground and the bridges fade to [OPACITY].
     */
    fun opacity(level: RouteLevel): Float =
        if (level == RouteLevel.TUNNEL) OrbitStyle.TUNNEL_OPACITY.toFloat() else OPACITY
}
