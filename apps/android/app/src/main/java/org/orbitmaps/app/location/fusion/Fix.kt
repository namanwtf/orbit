package org.orbitmaps.app.location.fusion

import org.orbitmaps.app.geo.LngLat

/**
 * One position fix, free of Android types so the positioning pipeline runs in
 * plain JVM tests. Built from a platform `Location` (browsing) or from
 * Ferrostar's `UserLocation` (navigating).
 *
 * @property timeMs fix time in milliseconds (UTC or monotonic: only differences are used).
 * @property accuracyM horizontal accuracy (68 %), null when the provider gave none.
 * @property speedMps Doppler speed from the GNSS chip, null when the provider gave none.
 * @property courseDeg course over ground, degrees clockwise from true north.
 * @property courseAccuracyDeg accuracy of [courseDeg]; null on older phones and in simulation.
 * @property estimated dead-reckoned through a GPS outage (see [DeadReckoner]), not measured.
 */
data class Fix(
    val position: LngLat,
    val timeMs: Long,
    val accuracyM: Double? = null,
    val speedMps: Double? = null,
    val courseDeg: Double? = null,
    val courseAccuracyDeg: Double? = null,
    val estimated: Boolean = false,
)

/** Where the heading shown on screen comes from, best first. */
enum class HeadingSource {
    /** Course over ground from the GNSS chip: moving fast enough, with a good bearing accuracy. */
    COURSE,

    /** The route's bearing at the snapped position, while navigating on the route. */
    ROUTE,

    /** The rotation-vector sensor (heading-up map, screen on, nothing better). */
    COMPASS,

    /** No trustworthy heading: the UI shows none rather than a guess. */
    NONE,
}

/** A compass sample: true-north heading of the phone (or of its back when upright in a mount). */
data class CompassReading(val degrees: Double, val accuracyDeg: Double?, val timeMs: Long)

/**
 * What the map shows for one fix.
 *
 * @property along metres along the route geometry when [snapped] (the same
 *   units as `RouteInfo.cum`, so `pointAlong` lands exactly on [position]).
 * @property held the stationary deadband is holding the car still: this is
 *   the position shown when it stopped, and nothing on the map should move.
 * @property estimated dead-reckoned through a GPS outage.
 * @property snapped [position] lies on the route line; false off the route or
 *   when the fix is farther from it than its accuracy allows.
 */
data class Positioned(
    val position: LngLat,
    val along: Double?,
    val heading: Double?,
    val headingSource: HeadingSource,
    val speedMps: Double,
    val held: Boolean,
    val estimated: Boolean,
    val snapped: Boolean,
)
