package org.orbitmaps.app.features

import kotlin.math.abs

/**
 * Railway level crossings on a car's route, for "Railway crossing ahead". They come from the
 * pack's `level_crossing` rows, the same rows a walk shows as notes ([WalkFeatures]), so a pack
 * already on the phone has them.
 *
 * Packs tell a road crossing (`railway=level_crossing`, extra "road") from a footpath over the
 * tracks (`railway=crossing`, extra "foot"); a footpath one is never a car's. Packs built before
 * that write "" on both, so a row counts only when it lies on the route line itself: a road
 * crossing is a node of the road, within [MATCH_M] of the line, while a footpath crossing beside
 * the road is usually further off. Matched once per route with the other features
 * ([RoadFeatures.matchRoute], off the main thread).
 */
object RailCrossings {
    const val KIND = "level_crossing"

    /** A row counts as on the route when it is this close to the line (it is a node of the road). */
    const val MATCH_M = 12.0

    /** Rows this close along the route are one crossing (several tracks, or a footpath crossing beside the road's). */
    const val MERGE_M = 50.0

    /** A row a car may meet: a level crossing that is not marked as a footpath's. */
    fun isRoad(f: RoadFeature): Boolean = f.kind == KIND && f.extra.split(';').none { it.trim() == "foot" }

    /** [rail] (sorted along the route) with rows within [MERGE_M] of each other reduced to the one nearest the line. */
    fun dedupe(rail: List<RouteFeature>): List<RouteFeature> {
        val out = ArrayList<RouteFeature>(rail.size)
        for (f in rail) {
            val last = out.lastOrNull()
            if (last == null || abs(f.at - last.at) >= MERGE_M) out.add(f) else if (f.offset < last.offset) out[out.size - 1] = f
        }
        return out
    }
}
