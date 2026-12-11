package org.orbitmaps.app.car

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.CameraModel

/**
 * The map camera on the car screen. Pure, so it is unit-tested: where to look, how far out, and how much
 * of the surface the host's own panels cover.
 *
 * While navigating the map follows the car heading-up, tilted, at the speed-based zoom the phone uses
 * ([CameraModel.zoomFor]), a little further out because a car screen shows far more ground than a phone.
 * Browsing (no trip) it stays north-up and flat. Panning leaves the camera where the driver put it.
 */
object CarCamera {
    data class Pose(val center: LngLat, val bearing: Double, val zoom: Double, val tilt: Double)

    /** Screen pixels of the surface the host's panels cover on each side (map padding). */
    data class Insets(val left: Int, val top: Int, val right: Int, val bottom: Int)

    /** A car screen shows more ground than a phone at the same zoom; sit this much further out. */
    const val ZOOM_OFFSET = -0.4
    const val BROWSE_ZOOM = 15.0
    const val NAV_TILT = 40.0

    /**
     * @param heading the direction of travel in degrees from north, or null when none can be trusted;
     *   the camera then keeps [lastBearing].
     */
    fun pose(position: LngLat, heading: Double?, speedMps: Double, navigating: Boolean, lastBearing: Double): Pose {
        if (!navigating) return Pose(position, 0.0, BROWSE_ZOOM, 0.0)
        val bearing = heading?.let(::normalize) ?: lastBearing
        val zoom = (CameraModel.zoomFor(speedMps) + ZOOM_OFFSET).coerceIn(CameraModel.MIN_FOLLOW_ZOOM, CameraModel.MAX_FOLLOW_ZOOM)
        return Pose(position, bearing, zoom, NAV_TILT)
    }

    /**
     * The insets for a host-reported visible area ([left], [top], [right], [bottom] of the part of a
     * [width] x [height] surface that no panel covers). When [lowerCar], the car sits in the lower part of
     * what is left (more road ahead), as on the phone.
     */
    fun insets(left: Int, top: Int, right: Int, bottom: Int, width: Int, height: Int, lowerCar: Boolean): Insets {
        if (width <= 0 || height <= 0 || right <= left || bottom <= top) return Insets(0, 0, 0, 0)
        val l = left.coerceIn(0, width)
        val t = top.coerceIn(0, height)
        val r = (width - right).coerceIn(0, width)
        val b = (height - bottom).coerceIn(0, height)
        val extra = if (lowerCar) ((bottom - top) * LOWER_SHARE).toInt() else 0
        return Insets(l, t + extra, r, b)
    }

    /**
     * The share of the free height the car is moved down by while following: its centre then sits
     * (1 + share) / 2 = 70 % of the way down the free area, 30 % above its bottom, like the phone's
     * heading-up drive (CameraModel.headingUpFocalY) on the car screen's shorter, wider map.
     */
    const val LOWER_SHARE = 0.4

    private fun normalize(deg: Double): Double = ((deg % 360) + 360) % 360
}
