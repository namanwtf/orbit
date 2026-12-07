package org.orbitmaps.app.features

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.bearing
import org.orbitmaps.app.geo.pointAlong
import kotlin.math.abs

/**
 * Whether a speed camera near the route is for the traffic on it, or for the other way.
 *
 * On a dual carriageway the two directions are separate one-way ways 8 to 30 m apart, so a camera
 * mapped on the other carriageway (or beside it) lies within the distance that counts a camera as
 * "on" the route and used to be announced. Two things tell it apart, both pure:
 *
 *  - a `direction` tag (the direction of the traffic it checks, which the pack keeps as
 *    `direction=<degrees>` in the row's extra): kept only when it points roughly along the route;
 *  - otherwise where it lies: on the line or right beside it ([ON_ROAD_M]) it is ours; further out
 *    on the oncoming side (right of the route where traffic keeps left, left where it keeps right)
 *    it belongs to the other carriageway. On the kerb side it is a roadside pole and stays.
 *
 * With neither (no tag, driving side unknown) a camera is kept as before.
 */
object CameraFit {
    /** A camera this close to the route line is on it, whichever side: the route's own way, its edge or its median. */
    const val ON_ROAD_M = 8.0

    /** A tagged camera whose direction is within this of the route's heading is for this direction. */
    const val ALONG_MAX_DEG = 90.0

    private val DIRECTION = Regex("(?:^|;)direction=(\\d{1,3})(?:;|$)")

    /** The direction of the traffic the camera checks (degrees from north), from a camera row's extra, or null. */
    fun direction(extra: String): Double? =
        DIRECTION.find(extra)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 0..359 }?.toDouble()

    /** False when [extra] tags a direction more than [ALONG_MAX_DEG] off [headingDeg]; true when it agrees or has none. */
    fun facesAlong(extra: String, headingDeg: Double): Boolean {
        val dir = direction(extra) ?: return true
        if (!headingDeg.isFinite()) return true
        return abs(angleDelta(headingDeg, dir)) <= ALONG_MAX_DEG
    }

    /**
     * Whether [camera], [offset] m from [line] at [at] m along it (cumulative distances [cum]),
     * is for traffic on the route. [leftHandTraffic]: the route's driving side, null when unknown.
     */
    fun onRoute(camera: RoadFeature, offset: Double, at: Double, line: List<LngLat>, cum: DoubleArray, leftHandTraffic: Boolean?): Boolean {
        val (foot, heading) = pointAlong(line, cum, at)
        if (direction(camera.extra) != null) return facesAlong(camera.extra, heading)
        if (offset <= ON_ROAD_M || leftHandTraffic == null) return true
        val rightOfRoute = angleDelta(heading, bearing(foot, camera.position)) > 0
        // Oncoming traffic passes on the right where it keeps left, on the left where it keeps right.
        val oncomingSide = rightOfRoute == leftHandTraffic
        return !oncomingSide
    }
}
