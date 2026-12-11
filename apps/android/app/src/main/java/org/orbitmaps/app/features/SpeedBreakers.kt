package org.orbitmaps.app.features

/**
 * Speed breakers on a car's route, for "Speed breaker ahead". They come from the pack's `bump`
 * rows (traffic_calming nodes: bump, hump, table, cushion, rumble strip...), which only packs
 * built since the kind was added have; with an older pack the list is empty and nothing is said.
 *
 * A bump is a node of the road itself, so a row counts only within [MATCH_M] of the route line:
 * the bump of a side street or of the other carriageway is further off. Bumps less than
 * [MERGE_M] apart along the route are one warning ([Cluster]): a street with a bump every 80 m
 * gets one "Speed breakers ahead", not one per bump. Matched and grouped once per route with the
 * other features ([RoadFeatures.matchRoute], off the main thread).
 */
object SpeedBreakers {
    const val KIND = "bump"

    /** A row counts as on the route when it is this close to the line (it is a node of the road). */
    const val MATCH_M = 10.0

    /** A bump less than this after the previous one along the route belongs to the same warning. */
    const val MERGE_M = 100.0

    /** Rows of one cluster closer than this along the route are one bump mapped twice (two nodes, both halves). */
    const val SAME_BUMP_M = 10.0

    /**
     * Bumps that make one warning: [start] and [end] are the first and last bump's metres along
     * the route, [rows] the pack rows (known by these across a reroute).
     */
    data class Cluster(val start: Double, val end: Double, val rows: List<RouteFeature>) {
        /** More than one bump: "Speed breakers ahead". */
        val several: Boolean get() = end - start >= SAME_BUMP_M
    }

    fun isBump(f: RoadFeature): Boolean = f.kind == KIND

    /** [bumps] sorted along the route, grouped: a bump less than [MERGE_M] after the previous one joins its cluster. */
    fun clusters(bumps: List<RouteFeature>): List<Cluster> {
        val out = ArrayList<Cluster>()
        var rows = ArrayList<RouteFeature>()
        for (b in bumps) {
            if (rows.isNotEmpty() && b.at - rows.last().at >= MERGE_M) {
                out.add(Cluster(rows.first().at, rows.last().at, rows))
                rows = ArrayList()
            }
            rows.add(b)
        }
        if (rows.isNotEmpty()) out.add(Cluster(rows.first().at, rows.last().at, rows))
        return out
    }
}
