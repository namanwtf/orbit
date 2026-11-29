package org.orbitmaps.app.features

/**
 * Traffic lights and toll gates still ahead on the route, for the overview
 * sheet. [lights] is null when the pack was built before traffic signals were
 * in the features index (its "kinds" does not list `signals`): the sheet then
 * leaves the count out instead of showing a misleading 0. Toll gates have no
 * price: there is no open data for it, and none is made up.
 */
data class AheadCounts(val lights: Int?, val tolls: Int) {
    companion object {
        val NONE = AheadCounts(null, 0)

        /** Recount after this much driving (and on a new route): the overview sheet does not need it per fix. */
        const val RECOUNT_M = 50.0

        /**
         * Counts over the route's matched features ([RoadFeatures.matchRoute]:
         * one row per junction or toll plaza within 60 m) ahead of [travelled]
         * (line metres).
         */
        fun of(ahead: List<RouteFeature>, travelled: Double, signalsKnown: Boolean): AheadCounts {
            var lights = 0
            var tolls = 0
            for (f in ahead) {
                if (f.at <= travelled) continue
                when (f.feature.kind) {
                    "signals" -> lights++
                    "toll" -> tolls++
                }
            }
            return AheadCounts(if (signalsKnown) lights else null, tolls)
        }

        /** The recount key for [travelled]: changes every [RECOUNT_M] m. */
        fun bucket(travelled: Double): Long = (travelled / RECOUNT_M).toLong()
    }
}
