package org.orbitmaps.app.drive

import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.geo.LngLat
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The next notable thing on the road ahead when there is no route: the coming
 * junction or motorway exit, with its name and how far off it is. Free drive
 * already surfaces cameras, tolls, zones and stations ([FreeAhead]); cruise
 * adds the one piece it leaves out — the junction the rider is driving towards
 * — so the ambient HUD can say "what's next" without a destination.
 *
 * The road ahead is not known without a route, so (as [FreeAhead]) the coming
 * stretch is taken to be the line straight on along the heading: the nearest
 * `exit` node of the offline features index that sits in a tight corridor in
 * front of the car. The corridor is tight because a junction is a point on the
 * road itself — a wide one would pick up the parallel carriageway's exits.
 * One point lookup over a few rows; nothing heavier runs per fix.
 */
object CruiseAhead {
    /** Junctions and exits are looked for at most this far ahead. */
    const val RANGE_M = 3_000.0

    /** Nothing nearer than this counts as ahead (the one under the car, or just passed). */
    const val MIN_AHEAD_M = FreeAhead.MIN_AHEAD_M

    /** Corridor half-width at the car and how fast it widens (m per m ahead). */
    private const val BASE_M = 20.0
    private const val SPREAD = 0.04

    /** The corridor never gets wider than this half-width. */
    const val CORRIDOR_MAX_M = 60.0

    private const val M_PER_DEG_LAT = 111_195.0

    /** The index rows worth looking at, kept once per features list (the junctions and exits). */
    fun relevant(all: List<RoadFeature>): List<RoadFeature> = all.filter { it.kind == "exit" }

    /**
     * The nearest junction or exit in front of the car at [here] heading
     * [headingDeg] (degrees from north), within [rangeM], or null when none is
     * ahead. [candidates] are the rows from [relevant].
     */
    fun next(candidates: List<RoadFeature>, here: LngLat, headingDeg: Double, rangeM: Double = RANGE_M): CruiseAheadItem? {
        if (candidates.isEmpty() || !headingDeg.isFinite()) return null
        val h = Math.toRadians(headingDeg)
        val sinH = sin(h)
        val cosH = cos(h)
        val kx = M_PER_DEG_LAT * cos(Math.toRadians(here.lat)).coerceAtLeast(0.01)
        val dLat = rangeM / M_PER_DEG_LAT + 0.002
        val dLon = (rangeM + CORRIDOR_MAX_M) / kx + 0.002
        var best: RoadFeature? = null
        var bestAt = Double.MAX_VALUE
        for (f in candidates) {
            val p = f.position
            if (abs(p.lat - here.lat) > dLat || abs(p.lon - here.lon) > dLon) continue
            val east = (p.lon - here.lon) * kx
            val north = (p.lat - here.lat) * M_PER_DEG_LAT
            val ahead = east * sinH + north * cosH
            if (ahead < MIN_AHEAD_M || ahead > rangeM) continue
            val side = abs(east * cosH - north * sinH)
            val half = (BASE_M + SPREAD * ahead).coerceAtMost(CORRIDOR_MAX_M)
            if (side > half) continue
            if (ahead < bestAt) {
                best = f
                bestAt = ahead
            }
        }
        return best?.let { CruiseAheadItem(label(it), bestAt, it.extra.trim()) }
    }

    /**
     * What the HUD shows for an exit row. The index writes the junction's name
     * as the label and its number as the extra (`ref`): prefer the name, keep
     * the number with it when both are there, and fall back to a plain word.
     */
    internal fun label(f: RoadFeature): String {
        val name = f.label.trim()
        val ref = f.extra.trim()
        return when {
            name.isNotEmpty() && ref.isNotEmpty() && !name.equals(ref, ignoreCase = true) && !name.contains(ref) -> "Exit $ref · $name"
            name.isNotEmpty() -> name
            ref.isNotEmpty() -> "Exit $ref"
            else -> "Junction ahead"
        }
    }
}

/** The coming junction or exit: what to call it, how far ahead (m), and its number when known. */
data class CruiseAheadItem(val label: String, val distanceM: Double, val ref: String = "")
