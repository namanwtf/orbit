package org.orbitmaps.app.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.orbitmaps.app.geo.LngLat
import java.util.Locale

/**
 * The numbered stop markers of a multi-stop route: a coloured disc with the
 * stop's number (1, 2, 3...) at each stop before the destination. Added to the
 * style at runtime like the saved-place pins ([SavedPins]): one GeoJSON source,
 * one symbol layer, one drawn sprite per number (no glyph fonts needed), the
 * source set through [MapController.setRuntimeSource]. Nothing is added to the
 * exported style, and the source stays empty (no work) without stops.
 */
object StopMarkers {
    const val SOURCE = "orbit-stops"
    const val LAYER = "orbit-stops"
    private const val IMAGE = "orbit-stop-"

    /** Numbers 1..[MAX_NUMBER] have a sprite (a route has at most 7 stops before the destination). */
    const val MAX_NUMBER = 9

    const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

    private const val DISC = "#0ea5e9"

    private fun imageId(n: Int) = IMAGE + n

    /** The sprites, given to the style before it loads (as the saved pins'). */
    fun addImages(builder: Style.Builder, context: Context) {
        for (n in 1..MAX_NUMBER) builder.withImage(imageId(n), sprite(context, n))
    }

    fun install(style: Style, @Suppress("UNUSED_PARAMETER") context: Context) {
        val added = ArrayList<String>()
        if (style.getSource(SOURCE) == null) style.addSource(GeoJsonSource(SOURCE, EMPTY)).also { added += "source $SOURCE" }
        for (n in 1..MAX_NUMBER) {
            if (style.getImage(imageId(n)) == null) style.addImage(imageId(n), sprite(context, n)).also { added += "image ${imageId(n)}" }
        }
        if (style.getLayer(LAYER) == null) {
            added += "layer $LAYER"
            val layer = SymbolLayer(LAYER, SOURCE).withProperties(
                PropertyFactory.iconImage(Expression.concat(Expression.literal(IMAGE), Expression.toString(Expression.get("n")))),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_CENTER),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
                PropertyFactory.iconSize(
                    Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(8, 0.75f), Expression.stop(14, 1f)),
                ),
            )
            when {
                style.getLayer("${OrbitStyle.DESTINATION}-halo") != null -> style.addLayerBelow(layer, "${OrbitStyle.DESTINATION}-halo")
                style.getLayer(OrbitStyle.PUCK) != null -> style.addLayerBelow(layer, OrbitStyle.PUCK)
                else -> style.addLayer(layer)
            }
        }
        MapTrace.record("stop-markers") { added.joinToString(", ").ifEmpty { "already there" } }
    }

    /** A feature per numbered stop (number, position), or an empty collection for none. Numbers above [MAX_NUMBER] are left out. */
    fun features(stops: List<Pair<Int, LngLat>>): String {
        val shown = stops.filter { it.first in 1..MAX_NUMBER }
        if (shown.isEmpty()) return EMPTY
        val sb = StringBuilder(shown.size * 90 + 48)
        sb.append("""{"type":"FeatureCollection","features":[""")
        shown.forEachIndexed { i, (n, p) ->
            if (i > 0) sb.append(',')
            sb.append("""{"type":"Feature","properties":{"n":""").append(n).append("""},"geometry":{"type":"Point","coordinates":""")
                .append(String.format(Locale.ROOT, "[%.6f,%.6f]", p.lon, p.lat)).append("}}")
        }
        sb.append("]}")
        return sb.toString()
    }

    /** A disc with a white rim and the number in white, centred on the stop. */
    fun sprite(context: Context, n: Int): Bitmap {
        val d = context.resources.displayMetrics.density
        val size = (30 * d).toInt().coerceAtLeast(16)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = size / 2f
        c.drawCircle(r, r, r - 1f * d, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() })
        c.drawCircle(r, r, r - 3f * d, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.parseColor(DISC) })
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
            textSize = size * 0.5f
        }
        c.drawText(n.toString(), r, r - (text.descent() + text.ascent()) / 2f, text)
        return bmp
    }
}

/** The numbered stop markers ([number], position); empty hides them. */
fun MapController.setStopMarkers(stops: List<Pair<Int, LngLat>>) = setRuntimeSource(StopMarkers.SOURCE, StopMarkers.features(stops))
