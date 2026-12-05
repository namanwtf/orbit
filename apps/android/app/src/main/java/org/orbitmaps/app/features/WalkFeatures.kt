package org.orbitmaps.app.features

import kotlin.math.abs

/**
 * Steps, footbridges, underpasses and level crossings along a walking route,
 * from the pack's features index (kinds `steps`, `footbridge`, `underpass`,
 * `level_crossing`; extra `len=45` in metres). They are drawn as small markers
 * and said as a short note on the turn card: "Take the footbridge", "Steps
 * ahead". Packs built before these kinds have none of them and show nothing.
 */
object WalkFeatures {
    val KINDS = setOf("steps", "footbridge", "underpass", "level_crossing")

    /** A row counts as on the walking route when it lies this close to it (the way's middle is on the line). */
    const val MATCH_M = 14.0

    /** Two rows of one kind this close along the route are one flight, bridge or crossing. */
    private const val MERGE_M = 25.0

    /** The note starts this far before the feature. */
    const val NOTE_RANGE_M = 80.0

    /** What a row says, shown for [distance] ("Take the footbridge", "Steps in 40 m"). */
    data class Note(val kind: String, val distanceM: Double, val feature: RouteFeature)

    /** [walk] (sorted along the route) with rows of one kind within [MERGE_M] of each other reduced to the one nearest the line. */
    fun dedupe(walk: List<RouteFeature>): List<RouteFeature> {
        val out = ArrayList<RouteFeature>(walk.size)
        for (f in walk) {
            val i = out.indexOfLast { it.feature.kind == f.feature.kind && abs(f.at - it.at) < MERGE_M }
            if (i < 0) out.add(f) else if (f.offset < out[i].offset) out[i] = f
        }
        return out
    }

    /** The route's features for a walk: [ahead] plus the walking rows, in route order; [ahead] alone for other modes. */
    fun merge(ahead: List<RouteFeature>, walk: List<RouteFeature>, walking: Boolean): List<RouteFeature> =
        if (!walking || walk.isEmpty()) ahead else (ahead + walk).sortedBy { it.at }

    /** Metres of the feature itself ("len=45"), 0 when unknown. */
    fun length(f: RoadFeature): Double =
        Regex("len=(\\d+)").find(f.extra)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0

    /**
     * The next walking feature within [NOTE_RANGE_M] of [travelled] (metres along the route), or one
     * the walker is on right now. [ahead] is sorted along the route.
     */
    fun next(ahead: List<RouteFeature>, travelled: Double): Note? {
        for (f in ahead) {
            if (f.feature.kind !in KINDS) continue
            val start = f.at - length(f.feature) / 2
            if (travelled > f.at) continue
            val distance = (start - travelled).coerceAtLeast(0.0)
            if (distance <= NOTE_RANGE_M) return Note(f.feature.kind, distance, f)
            if (start - travelled > NOTE_RANGE_M) return null
        }
        return null
    }

    /** The note as a line for the turn card; [distance] is the formatted distance, used when the feature is not yet at hand. */
    fun line(note: Note, distance: String): String {
        val near = note.distanceM <= NEAR_M
        return when (note.kind) {
            "steps" -> if (near) "Steps ahead" else "Steps in $distance"
            "footbridge" -> if (near) "Take the footbridge" else "Footbridge in $distance"
            "underpass" -> if (near) "Take the underpass" else "Underpass in $distance"
            else -> if (near) "Level crossing ahead" else "Level crossing in $distance"
        }
    }

    private const val NEAR_M = 20.0
}
