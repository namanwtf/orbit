package org.orbitmaps.app.e2e

import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.geojson.Feature
import org.orbitmaps.app.map.Borders
import java.util.Locale

/**
 * What the map's symbol layers (street and place names, POI icons, road
 * shields) draw now, read back from MapLibre: the symbol layers shown in the
 * live style and the symbol features MapLibre placed on screen. A symbol is
 * only placed once its glyphs (or its icon) are loaded and laid out, so no
 * placed feature means no label could be drawn at all, whatever the GPU does.
 */
data class LabelsDrawn(
    /** Symbol layers in the style that are not hidden. */
    val layers: Int,
    /** Symbol features placed in the whole map view. */
    val placed: Int,
    /** Placed features per template layer (the source prefix dropped), most first. */
    val byLayer: List<Pair<String, Int>>,
    /** The names of the street names placed (the style's [STREET_LAYERS]). */
    val streetNames: Set<String> = emptySet(),
) {
    fun describe(): String = String.format(
        Locale.ROOT, "%d symbol layer(s) shown, %d symbol feature(s) placed%s",
        layers, placed, if (byLayer.isEmpty()) "" else " (" + byLayer.take(6).joinToString(", ") { "${it.first} ${it.second}" } + ")",
    )

    companion object {
        /** The map style's street name layers (template ids): minor streets from zoom 15, major roads from 12. */
        val STREET_LAYERS = setOf("road-label", "road-label-major")

        /** Read on the main thread from [frames]' map; null while it has no map or style. */
        fun read(frames: MapFrames): LabelsDrawn? {
            var result: LabelsDrawn? = null
            Device.instrumentation.runOnMainSync {
                val map = frames.map ?: return@runOnMainSync
                val style = map.style ?: return@runOnMainSync
                val ids = style.layers.filterIsInstance<SymbolLayer>().filter { it.visibility.value != "none" }.map { it.id }
                val view = RectF(0f, 0f, frames.view.width.toFloat(), frames.view.height.toFloat())
                val counts = LinkedHashMap<String, Int>()
                val streets = LinkedHashSet<String>()
                var placed = 0
                // One query per layer, so each feature is counted for the layer that placed it.
                for (id in ids) {
                    val features = map.queryRenderedFeatures(view, id)
                    val n = features.size
                    if (n == 0) continue
                    placed += n
                    val key = Borders.templateId(id)
                    counts[key] = (counts[key] ?: 0) + n
                    if (key in STREET_LAYERS) features.mapNotNullTo(streets, ::name)
                }
                result = LabelsDrawn(ids.size, placed, counts.entries.sortedByDescending { it.value }.map { it.key to it.value }, streets)
            }
            return result
        }

        /**
         * Only the street names placed now ([streetNames] of a [read]), in a single query of the
         * street layers; null while there is no map or style. MapLibre answers each query on its
         * render thread between two frames, so on the CI emulator, whose frames take 10 to 20 s, a
         * query made while a frame is under way waits for it, and a [read] of every symbol layer (a
         * query per layer, 25) spans two or three frames. One query waits for one at most.
         */
        fun streetNames(frames: MapFrames): Set<String>? {
            var result: Set<String>? = null
            Device.instrumentation.runOnMainSync {
                val map = frames.map ?: return@runOnMainSync
                val style = map.style ?: return@runOnMainSync
                val ids = style.layers.filterIsInstance<SymbolLayer>()
                    .filter { it.visibility.value != "none" && Borders.templateId(it.id) in STREET_LAYERS }.map { it.id }
                // Without layer ids a query asks every layer.
                if (ids.isEmpty()) {
                    result = emptySet()
                    return@runOnMainSync
                }
                val view = RectF(0f, 0f, frames.view.width.toFloat(), frames.view.height.toFloat())
                result = map.queryRenderedFeatures(view, *ids.toTypedArray()).mapNotNullTo(LinkedHashSet(), ::name)
            }
            return result
        }

        private fun name(f: Feature): String? =
            f.properties()?.get("name")?.takeIf { it.isJsonPrimitive }?.asString
    }
}

/**
 * Label ink on the day map: the share of pixels in an area that are the grey
 * of Orbit Day's street and place names (#4B5563, #111827 and their
 * anti-aliased edges over a light map). Nothing else on the day map is this
 * dark and this grey: roads are white or yellow, land, parks and buildings are
 * light, water is blue (ScreenColoursTest).
 */
object LabelInk {
    /** Dark (luminance under 0.45) and grey (no channel more than 0.13 from another). */
    fun isInk(r: Double, g: Double, b: Double): Boolean =
        0.2126 * r + 0.7152 * g + 0.0722 * b < 0.45 && maxOf(r, g, b) - minOf(r, g, b) <= 0.13

    /** Share (0 to 1) of [area] of [b] that is label ink, every [step]th pixel in both directions. */
    fun share(b: Bitmap, area: Rect, step: Int = 2): Double {
        val r = Rect(area)
        if (!r.intersect(0, 0, b.width, b.height) || r.isEmpty) return 0.0
        val row = IntArray(r.width())
        var n = 0
        var ink = 0
        var y = r.top
        while (y < r.bottom) {
            b.getPixels(row, 0, r.width(), r.left, y, r.width(), 1)
            var i = 0
            while (i < row.size) {
                val p = ScreenColours.shown(row[i])
                if (isInk(((p shr 16) and 0xFF) / 255.0, ((p shr 8) and 0xFF) / 255.0, (p and 0xFF) / 255.0)) ink++
                n++
                i += step
            }
            y += step
        }
        return if (n == 0) 0.0 else ink.toDouble() / n
    }

    /** [share] of the map area ([ScreenColours.mapArea]) of the screen now; null when no screenshot could be taken. */
    fun now(): Double? {
        val shot = ScreenColours.grab() ?: return null
        return try {
            share(shot, ScreenColours.mapArea(shot.width, shot.height))
        } finally {
            shot.recycle()
        }
    }
}
