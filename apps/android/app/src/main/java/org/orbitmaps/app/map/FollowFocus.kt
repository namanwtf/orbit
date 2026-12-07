package org.orbitmaps.app.map

import kotlin.math.roundToInt

/**
 * Where the following car sits on screen, in whole pixels, for both halves of the drive screen:
 * the map camera's top padding ([paddingTop], MapController's follow moves) and the car, its
 * shadow and compass ring drawn over the map ([px], the drive screen). The camera target, which
 * is the car's point on the route, is projected at the centre of the padded viewport
 * ([targetY]); with both worked out here that centre is exactly the row the car is drawn on, so
 * the car never sits a few pixels ahead of or behind its point (which at a bend would put it
 * beside the line).
 */
object FollowFocus {
    /** The car's row (px from the top of a map [heightPx] tall) for the focal fraction [focalY]; never above the middle. */
    fun px(focalY: Float, heightPx: Int): Int = (heightPx * focalY.coerceIn(0.5f, 1f).toDouble()).roundToInt()

    /** The camera's top padding (px) that projects its target onto row [px]. */
    fun paddingTop(focalY: Float, heightPx: Int): Double = (2 * px(focalY, heightPx) - heightPx).coerceAtLeast(0).toDouble()

    /** The row (px) a camera with [top] padding projects its target onto: the centre of the padded viewport. */
    fun targetY(top: Double, heightPx: Int): Double = top + (heightPx - top) / 2
}
