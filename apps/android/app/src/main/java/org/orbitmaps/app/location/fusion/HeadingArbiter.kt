package org.orbitmaps.app.location.fusion

import org.orbitmaps.app.geo.angleDelta
import kotlin.math.abs
import kotlin.math.exp

/**
 * Picks the heading to show, best source first, and smooths it:
 *
 *  1. [HeadingSource.COURSE]: course over ground, when the car moves fast
 *     enough and the chip says the bearing is good (≥ [minCourseSpeedMps] with
 *     a bearing accuracy within [maxCourseAccuracyDeg]; phones and simulators
 *     that report no bearing accuracy need [minCourseSpeedNoAccuracyMps]);
 *  2. [HeadingSource.ROUTE]: the route's bearing at the snapped position, while
 *     navigating on the route;
 *  3. [HeadingSource.COMPASS]: the rotation-vector sensor, only when the
 *     caller passes a fresh reading (it registers the sensor only while
 *     [wantsCompass], the map is heading-up and the screen is on);
 *  4. [HeadingSource.NONE]: no heading. The UI draws none ("—") rather than
 *     an arrow pointing somewhere random.
 *
 * On foot ([compassFirstBelowMps] set) a fresh compass reading comes before
 * the route bearing below that speed: a walker turns on the spot and may walk
 * the wrong way along the route, and only the compass shows which way they
 * face. Then [wantsCompass] stays true while walking, not only off the route.
 *
 * Smoothing is an angular low-pass (exponential, time constant per source)
 * that turns the short way round. While the car is held still
 * ([StationaryDeadband]) the heading is kept — a standing car does not turn —
 * unless the compass reports a turn of more than [heldTurnDeg].
 */
class HeadingArbiter(
    private val minCourseSpeedMps: Double = 2.5,
    private val minCourseSpeedNoAccuracyMps: Double = 5.0,
    private val maxCourseAccuracyDeg: Double = 25.0,
    private val maxCompassAccuracyDeg: Double = 45.0,
    private val heldTurnDeg: Double = 20.0,
    /** Below this speed a fresh compass reading outranks the route bearing (on foot); null: never (a vehicle). */
    private val compassFirstBelowMps: Double? = null,
) {
    var heading: Double? = null
        private set
    var source: HeadingSource = HeadingSource.NONE
        private set

    /** The last fix had no usable course, and no route bearing or one the compass outranks: a compass reading would be used. */
    var wantsCompass: Boolean = false
        private set

    private var lastTimeMs: Long? = null

    fun reset() {
        heading = null
        source = HeadingSource.NONE
        wantsCompass = false
        lastTimeMs = null
    }

    /** True when the course over ground of a fix moving at [speedMps] can be trusted. */
    fun courseUsable(speedMps: Double?, courseDeg: Double?, courseAccuracyDeg: Double?): Boolean {
        if (courseDeg == null || speedMps == null || !courseDeg.isFinite()) return false
        return if (courseAccuracyDeg != null && courseAccuracyDeg > 0) {
            speedMps >= minCourseSpeedMps && courseAccuracyDeg <= maxCourseAccuracyDeg
        } else {
            speedMps >= minCourseSpeedNoAccuracyMps
        }
    }

    fun update(
        timeMs: Long,
        speedMps: Double?,
        courseDeg: Double?,
        courseAccuracyDeg: Double?,
        routeBearing: Double?,
        compass: CompassReading? = null,
        held: Boolean = false,
    ): Double? {
        val dt = lastTimeMs?.let { ((timeMs - it) / 1000.0).coerceIn(0.05, MAX_DT_S) } ?: MAX_DT_S
        lastTimeMs = timeMs
        val courseOk = courseUsable(speedMps, courseDeg, courseAccuracyDeg)
        val compassFirst = compassFirstBelowMps != null && (speedMps ?: 0.0) < compassFirstBelowMps
        wantsCompass = !courseOk && (routeBearing == null || compassFirst)
        val freshCompass = compass?.takeIf {
            abs(timeMs - it.timeMs) <= COMPASS_MAX_AGE_MS && (it.accuracyDeg == null || it.accuracyDeg <= maxCompassAccuracyDeg)
        }
        val (target, from) = when {
            courseOk -> courseDeg!! to HeadingSource.COURSE
            compassFirst && freshCompass != null -> freshCompass.degrees to HeadingSource.COMPASS
            routeBearing != null -> routeBearing to HeadingSource.ROUTE
            freshCompass != null -> freshCompass.degrees to HeadingSource.COMPASS
            else -> null to HeadingSource.NONE
        }
        val current = heading
        if (held && current != null) {
            // Standing still: keep the heading, except a clear turn on the compass.
            if (from == HeadingSource.COMPASS && target != null && abs(angleDelta(current, target)) > heldTurnDeg) {
                heading = norm(target)
                source = from
            }
            return heading
        }
        if (target == null) {
            heading = null
            source = HeadingSource.NONE
            return null
        }
        heading = if (current == null) {
            norm(target)
        } else {
            val alpha = 1 - exp(-dt / tau(from))
            norm(current + alpha * angleDelta(current, target))
        }
        source = from
        return heading
    }

    private fun tau(s: HeadingSource): Double = when (s) {
        HeadingSource.COURSE -> 0.6
        HeadingSource.ROUTE -> 0.5
        HeadingSource.COMPASS -> 1.5
        HeadingSource.NONE -> 1.0
    }

    companion object {
        private const val MAX_DT_S = 3.0
        private const val COMPASS_MAX_AGE_MS = 3_000L

        fun norm(deg: Double): Double = ((deg % 360) + 360) % 360
    }
}
