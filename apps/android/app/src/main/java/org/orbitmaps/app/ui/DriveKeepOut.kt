package org.orbitmaps.app.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.map.LabelKeepOut
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Free drive's floating panels as last laid out, in root (map view) px: a plain holder like
 * [HudGeometry], so writing it never recomposes. The navigation HUD's panels come from its
 * [HudGeometry] instead ([DriveKeepOut.hudPanels]).
 */
class DrivePanels {
    private val named = HashMap<String, Slot>()

    /** Where free drive's own layout sits in the root, and what it placed, in its own px. */
    var origin: Offset = Offset.Zero
    var laidOut: List<Slot> = emptyList()

    /** A panel laid out on its own ([key]: the same one again replaces it). */
    fun put(key: String, bounds: Rect) {
        named[key] = Slot(bounds.left, bounds.top, bounds.width, bounds.height)
    }

    fun all(): List<Slot> = named.values + laidOut.map { it.copy(x = it.x + origin.x, y = it.y + origin.y) }
}

/**
 * What the map's names keep off while the drive camera follows (map/LabelKeepOut): the car's compass
 * ring round its spot on screen and the drive screen's floating panels, in dp from that spot. Worked
 * out once per GPS fix with the puck, never per frame. Pure, unit-tested (DriveKeepOutTest).
 */
object DriveKeepOut {
    /** A panel covering this share of the map or more is a page or a sheet, not a control floating over it: left out. */
    const val MAX_SHARE = 0.5f

    /** The navigation HUD's panels as last laid out ([HudFrame.slots]), in root px. */
    fun hudPanels(g: HudGeometry): List<Slot> =
        g.frame?.slots?.map { it.copy(x = it.x + g.origin.x, y = it.y + g.origin.y) } ?: emptyList()

    /**
     * The keep-out for the follow car at [car] on the map (null: none, the map puck marks the
     * position) drawn at [carX], [carY] px on a map [mapW] × [mapH] px tilted [pitchDeg]: its compass
     * ring ([ringDp] across) and each of [panels] (root px) that is on the map and smaller than
     * [MAX_SHARE] of it, widened to whole dp so a sub-pixel move rewrites nothing.
     */
    fun of(
        car: LngLat?,
        pitchDeg: Double,
        carX: Float,
        carY: Float,
        mapW: Float,
        mapH: Float,
        panels: List<Slot>,
        density: Float,
        ringDp: Double = COMPASS_RING_DP.toDouble(),
    ): LabelKeepOut.At? {
        if (car == null || density <= 0f || mapW <= 0f || mapH <= 0f) return null
        val map = Slot(0f, 0f, mapW, mapH)
        val boxes = listOf(LabelKeepOut.ring(pitchDeg, ringDp)) + panels
            .filter { it.overlaps(map) && it.w * it.h < mapW * mapH * MAX_SHARE }
            .map { p ->
                val x = floor((p.x - carX) / density.toDouble())
                val y = floor((p.y - carY) / density.toDouble())
                val r = ceil((p.right - carX) / density.toDouble())
                val b = ceil((p.bottom - carY) / density.toDouble())
                LabelKeepOut.panel(x, y, r - x, b - y)
            }
        return LabelKeepOut.At(car, boxes)
    }
}
