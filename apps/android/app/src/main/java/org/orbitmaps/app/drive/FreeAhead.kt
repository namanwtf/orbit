package org.orbitmaps.app.drive

import org.orbitmaps.app.features.CameraFit
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RoadFeatures
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.geo.LngLat
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * What lies ahead when there is no route (free drive): speed cameras,
 * average-speed zone starts, toll gates, petrol and charging stations and
 * service areas that sit in front of the car, from the pack's features index.
 *
 * Without a route the road ahead is not known, so it is taken to be the line
 * straight on along the heading: a narrow corridor in front of the car that
 * widens a little with distance (heading error and gentle bends), never wider
 * than [CORRIDOR_MAX_M]. Cameras, tolls and zone gates are points on the road
 * itself, so they need a tight corridor (this keeps out the parallel road and
 * the other carriageway); stations and service areas sit beside the road and
 * get a wider one. Features are returned as [RouteFeature]s with `at` =
 * metres ahead and `offset` = metres to the side, so the HUD parts that read
 * route features (camera chip, callout pill) work on them unchanged, with
 * "travelled" = 0.
 */
object FreeAhead {
    /** Cameras, tolls and average-speed gates are looked for this far ahead. */
    const val RANGE_M = 2_000.0

    /** Petrol, charging and service areas are looked for this far ahead. */
    const val STATION_RANGE_M = 5_000.0

    /** Nothing nearer than this counts as ahead (the one under the car, or just passed). */
    const val MIN_AHEAD_M = 8.0

    /** Corridor half-width at the car and how fast it widens (m per m ahead) for features on the road. */
    private const val ROAD_BASE_M = 22.0
    private const val ROAD_SPREAD = 0.05

    /** The same for features beside the road. */
    private const val SIDE_BASE_M = 90.0
    private const val SIDE_SPREAD = 0.06

    /** The corridor never gets wider than this half-width. */
    const val CORRIDOR_MAX_M = 260.0

    private val ON_ROAD = setOf("camera", "toll", "avgspeed_start")
    private val BESIDE_ROAD = setOf("fuel", "charging", "services", "rest_area")

    /** The kinds that are looked for at all (traffic signals, exits and parking are not part of free drive). */
    val KINDS: Set<String> = ON_ROAD + BESIDE_ROAD

    /** Two rows of one kind this close along the road are one thing (the two nodes of one gantry or plaza). */
    private const val SAME_THING_M = 60.0

    private const val M_PER_DEG_LAT = 111_195.0

    /** The rows worth looking at, kept once per features list so a fix only filters a few thousand rows. */
    fun relevant(all: List<RoadFeature>): List<RoadFeature> = all.filter { it.kind in KINDS }

    /**
     * Features in front of the car at [here] heading [headingDeg] (degrees from north),
     * nearest first. [candidates] are the rows from [relevant].
     */
    fun select(candidates: List<RoadFeature>, here: LngLat, headingDeg: Double): List<RouteFeature> {
        if (candidates.isEmpty() || !headingDeg.isFinite()) return emptyList()
        val h = Math.toRadians(headingDeg)
        val sinH = sin(h)
        val cosH = cos(h)
        val kx = M_PER_DEG_LAT * cos(Math.toRadians(here.lat)).coerceAtLeast(0.01)
        val dLat = STATION_RANGE_M / M_PER_DEG_LAT + 0.002
        val dLon = (STATION_RANGE_M + CORRIDOR_MAX_M) / kx + 0.002
        val found = ArrayList<RouteFeature>()
        for (f in candidates) {
            val p = f.position
            if (abs(p.lat - here.lat) > dLat || abs(p.lon - here.lon) > dLon) continue
            val east = (p.lon - here.lon) * kx
            val north = (p.lat - here.lat) * M_PER_DEG_LAT
            val ahead = east * sinH + north * cosH
            if (ahead < MIN_AHEAD_M) continue
            val side = abs(east * cosH - north * sinH)
            val beside = f.kind in BESIDE_ROAD
            if (ahead > (if (beside) STATION_RANGE_M else RANGE_M)) continue
            val half = (if (beside) SIDE_BASE_M + SIDE_SPREAD * ahead else ROAD_BASE_M + ROAD_SPREAD * ahead).coerceAtMost(CORRIDOR_MAX_M)
            if (side > half) continue
            // A camera tagged for the other direction (the other carriageway's) is not ahead of this car.
            if (f.kind == "camera" && !CameraFit.facesAlong(f.extra, headingDeg)) continue
            found += RouteFeature(f, ahead, side)
        }
        found.sortBy { it.at }
        // The same gantry or plaza mapped twice, then the two carriageways' service areas.
        val deduped = found.filterIndexed { i, f -> (0 until i).none { j -> same(found[j], f) } }
        return RoadFeatures.oneSidePerServiceArea(deduped)
    }

    private fun same(a: RouteFeature, b: RouteFeature): Boolean {
        if (a.feature.kind != b.feature.kind || abs(a.at - b.at) >= SAME_THING_M) return false
        return a.feature.kind != "avgspeed_start" || a.feature.extra == b.feature.extra
    }

    /** The first of [kinds] in [ahead] (already nearest first). */
    fun next(ahead: List<RouteFeature>, vararg kinds: String): RouteFeature? = ahead.firstOrNull { it.feature.kind in kinds }
}
