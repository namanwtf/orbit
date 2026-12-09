package org.orbitmaps.app.map

import android.content.Context
import android.graphics.Bitmap
import android.util.DisplayMetrics
import org.maplibre.android.maps.Style
import kotlin.math.ceil

/**
 * The Android side of a world's patterns ([PatternArt]): its pixels as a
 * bitmap the map (a style image) and the gallery's preview (a brush) draw.
 *
 * MapLibre reads a style image's pixel ratio from the bitmap's density. A
 * pattern is drawn [PatternArt.tile] style pixels across at
 * [scale] = ⌈screen density⌉ bitmap pixels per style pixel, so one repeat is
 * a power of two in style pixels and meets the next seamlessly at every
 * vector tile's edge. Pixel art is enlarged without smoothing.
 *
 * Made once per style load, only for the world in use (a few small images).
 */
object PatternBitmaps {
    /** Bitmap pixels per style pixel on a screen of [density] (1 = 160 dpi). */
    fun scale(density: Float): Int = ceil(density.toDouble()).toInt().coerceIn(1, 4)

    /** [art] as a bitmap for a screen of [density]. */
    fun bitmap(art: PatternArt, density: Float): Bitmap {
        val k = scale(density)
        val raw = Bitmap.createBitmap(art.pixels, art.width, art.height, Bitmap.Config.ARGB_8888)
        val w = art.tile * k
        val h = art.tileHeight * k
        val out = if (w == raw.width && h == raw.height) raw else Bitmap.createScaledBitmap(raw, w, h, art.smooth).also { if (it !== raw) raw.recycle() }
        out.density = DisplayMetrics.DENSITY_DEFAULT * k
        return out
    }

    /** Every pattern of [look]'s world, added with the style (nothing for a look without a world). */
    fun addTo(builder: Style.Builder, context: Context, look: MapLook) {
        val world = look.world ?: return
        val density = context.resources.displayMetrics.density
        for (spec in world.patterns) builder.withImage(spec.id, bitmap(spec.draw(), density))
    }
}
