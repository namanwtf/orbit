package org.orbitmaps.app.features

import org.orbitmaps.app.geo.LngLat

/**
 * Debug builds only: lets the end-to-end test lay a motorway stretch and places on the route being
 * guided, so the highway-ahead sheet and its add-as-stop choice can be shown on the city test route
 * (which has no motorway). It is read only behind `BuildConfig.DEBUG` (ui/HighwayMode
 * [org.orbitmaps.app.ui.highwayAheadOf]), so a release build never looks at it, and only the
 * androidTest code sets it.
 */
object HighwaySeam {
    /** The stretch and the places for a route (its line and cumulative metres), or null for none. */
    class Lay(val profile: HighwayProfile, val features: List<RouteFeature>)

    @Volatile
    var lay: ((line: List<LngLat>, cum: DoubleArray) -> Lay?)? = null
}
