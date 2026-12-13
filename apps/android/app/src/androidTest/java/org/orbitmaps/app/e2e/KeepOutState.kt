package org.orbitmaps.app.e2e

import android.graphics.RectF
import android.view.View
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.PropertyValue
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.orbitmaps.app.map.LabelKeepOut
import org.orbitmaps.app.map.OrbitStyle
import java.util.Locale

/**
 * What MapLibre holds of the keep-out boxes (map/LabelKeepOut) at one moment, read on the main
 * thread: the boxes in the position puck's source, their images in the style, the layer as the
 * style has it, and what of the layer the latest placement put on screen. Reported next to the
 * check (CarLabels), so a box not placed says where it went missing.
 */
class KeepOutState(
    val source: String,
    val images: String,
    val layer: String,
    val rendered: String,
) {
    fun report(report: E2eReport, what: String) {
        report.metric("${what}_keep_out_source", source)
        report.metric("${what}_keep_out_images", images)
        report.metric("${what}_keep_out_layer", layer)
        report.metric("${what}_keep_out_rendered", rendered)
    }

    companion object {
        private fun pv(p: PropertyValue<*>): String = when {
            p.isExpression -> p.expression.toString()
            p.value is Array<*> -> (p.value as Array<*>).contentToString()
            else -> p.value.toString()
        }

        private fun boxes(list: List<Feature>): String {
            if (list.isEmpty()) return "none"
            val byBox = list.groupBy { runCatching { it.getNumberProperty(LabelKeepOut.BOX_PROP)?.toInt() }.getOrNull() }
            return "${list.size}: " + byBox.entries.sortedBy { it.key ?: -1 }.joinToString(", ") { (b, fs) ->
                val f = fs.first()
                val img = runCatching { f.getStringProperty(LabelKeepOut.IMAGE_PROP) }.getOrNull()
                val size = runCatching { f.getNumberProperty(LabelKeepOut.SIZE_PROP) }.getOrNull()
                val off = runCatching { f.getProperty(LabelKeepOut.OFFSET_PROP)?.toString() }.getOrNull()
                "b=$b ×${fs.size} ($img s=$size o=$off)"
            }
        }

        /** What of the keep-out layer the latest placement put on the whole [view]. */
        fun rendered(map: MapLibreMap, view: View): String = runCatching {
            boxes(map.queryRenderedFeatures(RectF(0f, 0f, view.width.toFloat(), view.height.toFloat()), LabelKeepOut.LAYER))
        }.getOrElse { "query failed: $it" }

        fun read(map: MapLibreMap, style: Style, view: View): KeepOutState {
            val kind = Expression.eq(Expression.get(OrbitStyle.PUCK_KIND), Expression.literal(LabelKeepOut.KIND))
            val source = runCatching {
                val src = style.getSourceAs<GeoJsonSource>(OrbitStyle.PUCK) ?: return@runCatching "no source ${OrbitStyle.PUCK}"
                val all = src.querySourceFeatures(null)
                "${all.size} feature(s) in the loaded tiles; keep-out ${boxes(src.querySourceFeatures(kind))}"
            }.getOrElse { "read failed: $it" }
            val images = LabelKeepOut.IMAGES.joinToString(", ") { (w, h) ->
                val name = LabelKeepOut.imageName(w, h)
                val b = runCatching { style.getImage(name) }.getOrNull()
                "${w}x$h " + (b?.let { "${it.width}×${it.height} px" } ?: "missing")
            }
            val layers = style.layers
            val index = layers.indexOfFirst { it.id == LabelKeepOut.LAYER }
            val l = style.getLayer(LabelKeepOut.LAYER)
            val layer = if (l == null) {
                "missing (${layers.size} layers)"
            } else {
                val labels = layers.withIndex().filter { it.value is SymbolLayer && !DriveLabelInk.appLayer(it.value.id) }
                val firstLabel = labels.firstOrNull()?.index ?: -1
                val lastLabel = labels.lastOrNull()?.index ?: -1
                val sym = l as? SymbolLayer
                String.format(
                    Locale.ROOT,
                    "%s at %d of %d (the style's symbol layers at %d to %d); source %s; visibility %s; zoom %.2f–%.2f (camera %.2f); filter %s; icon-image %s; icon-size %s; icon-offset %s; allow-overlap %s; ignore-placement %s",
                    l.javaClass.simpleName, index, layers.size, firstLabel, lastLabel, sym?.sourceId, l.visibility.value, l.minZoom, l.maxZoom, map.cameraPosition.zoom,
                    sym?.filter, sym?.let { pv(it.iconImage) }, sym?.let { pv(it.iconSize) }, sym?.let { pv(it.iconOffset) },
                    sym?.let { pv(it.iconAllowOverlap) }, sym?.let { pv(it.iconIgnorePlacement) },
                )
            }
            val whole = RectF(0f, 0f, view.width.toFloat(), view.height.toFloat())
            val rendered = runCatching {
                val keepOut = map.queryRenderedFeatures(whole, LabelKeepOut.LAYER)
                val puck = map.queryRenderedFeatures(whole, OrbitStyle.PUCK, OrbitStyle.PUCK_CAR_LAYER)
                "keep-out layer ${boxes(keepOut)}; puck layers ${puck.size}"
            }.getOrElse { "query failed: $it" }
            return KeepOutState(source, images, layer, rendered)
        }
    }
}
