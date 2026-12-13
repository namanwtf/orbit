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
import org.orbitmaps.app.geo.haversine
import java.util.Locale

/**
 * The numbered stop markers of a multi-stop route: a coloured disc with the
 * stop's number (1, 2, 3...) at each stop before the destination. Added to the
 * style at runtime like the saved-place pins ([SavedPins]): one GeoJSON source,
 * one symbol layer, one drawn sprite per number (no glyph fonts needed), the
 * source set through [MapController.setRuntimeSource]. Nothing is added to the
 * exported style, and the source stays empty (no work) without stops.
 *
 * With the destination marks ([place]): the discs are drawn over the
 * destination dot (a stop beside it is never hidden under it) and under the
 * navigating pin. A stop the pin stands on (while navigating the pin marks the
 * next stop) is merged into the pin, which then shows that stop's number in its
 * head (RouteExtras.pinNumbered); the stop's feature stays in the source, only
 * its disc is filtered out. A stop on the destination itself is drawn a little
 * up and to the right of it ([BADGE_OFFSET]), like a badge, so the number and
 * the destination dot both show. All of it is style properties and feature
 * properties set with the data: no extra layer, nothing per frame.
 */
object StopMarkers {
    const val SOURCE = "orbit-stops"
    const val LAYER = "orbit-stops"
    private const val IMAGE = "orbit-stop-"

    /** Numbers 1..[MAX_NUMBER] have a sprite (a route has at most 7 stops before the destination). */
    const val MAX_NUMBER = 9

    const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

    /** A stop this close to the pin is the pin's own stop: one combined marker (the pin with its number). */
    const val MERGE_M = 25.0

    /** A stop this close to the destination dot is drawn beside it ([BADGE_OFFSET]) instead of over it. */
    const val BADGE_M = 100.0

    /** Where a badge disc goes from its stop (dp, scaled with the icon): up and right, clear of most of the dot. */
    val BADGE_OFFSET: Array<Float> = arrayOf(16f, -16f)

    /** Feature properties: the number, merged into the pin, drawn as a badge. */
    const val NUMBER = "n"
    const val MERGED = "m"
    const val BADGE = "b"

    /** One numbered stop as drawn: on its own, merged into the pin ([merged]), or beside the destination dot ([badge]). */
    data class Marker(val n: Int, val at: LngLat, val merged: Boolean = false, val badge: Boolean = false)

    /** The stops' markers and the number the pin shows (null: the plain pin). */
    data class Placement(val stops: List<Marker>, val pinNumber: Int?)

    /**
     * Places the numbered [stops] (number, position) with the navigating [pin] (null when not
     * navigating) and the [destination] dot: the first stop within [MERGE_M] of the pin is merged
     * into it, and a stop within [BADGE_M] of the destination is drawn as a badge beside it.
     * Numbers without a sprite are left out, as in [features].
     */
    fun place(stops: List<Pair<Int, LngLat>>, pin: LngLat?, destination: LngLat?): Placement {
        val shown = stops.filter { it.first in 1..MAX_NUMBER }
        val mergedAt = if (pin == null) -1 else shown.indexOfFirst { haversine(it.second, pin) <= MERGE_M }
        val markers = shown.mapIndexed { i, (n, p) ->
            val merged = i == mergedAt
            Marker(n, p, merged = merged, badge = !merged && destination != null && haversine(p, destination) <= BADGE_M)
        }
        return Placement(markers, shown.getOrNull(mergedAt)?.first)
    }

    /** The discs' colour (also the number's on a pin that stands on a stop). */
    const val DISC = "#0ea5e9"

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
                PropertyFactory.iconImage(Expression.concat(Expression.literal(IMAGE), Expression.toString(Expression.get(NUMBER)))),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_CENTER),
                // Beside the destination dot when on it (feature property, set with the data).
                PropertyFactory.iconOffset(
                    Expression.switchCase(Expression.has(BADGE), Expression.literal(BADGE_OFFSET), Expression.literal(arrayOf(0f, 0f))),
                ),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
                PropertyFactory.iconSize(
                    Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(8, 0.75f), Expression.stop(14, 1f)),
                ),
            ).withFilter(Expression.not(Expression.has(MERGED))) // its number shows in the pin
            // Over the destination dot (a stop near the destination stays readable), under the pin and the puck.
            when {
                style.getLayer(OrbitStyle.DESTINATION) != null -> style.addLayerAbove(layer, OrbitStyle.DESTINATION)
                style.getLayer(RouteExtras.PIN) != null -> style.addLayerBelow(layer, RouteExtras.PIN)
                style.getLayer(OrbitStyle.PUCK) != null -> style.addLayerBelow(layer, OrbitStyle.PUCK)
                else -> style.addLayer(layer)
            }
        }
        MapTrace.record("stop-markers") { added.joinToString(", ").ifEmpty { "already there" } }
    }

    /** A feature per numbered stop (number, position), or an empty collection for none. Numbers above [MAX_NUMBER] are left out. */
    fun features(stops: List<Pair<Int, LngLat>>): String = markerFeatures(place(stops, null, null).stops)

    /** A feature per placed marker: its number, and [MERGED] / [BADGE] when so drawn. */
    fun markerFeatures(markers: List<Marker>): String {
        val shown = markers.filter { it.n in 1..MAX_NUMBER }
        if (shown.isEmpty()) return EMPTY
        val sb = StringBuilder(shown.size * 100 + 48)
        sb.append("""{"type":"FeatureCollection","features":[""")
        shown.forEachIndexed { i, m ->
            if (i > 0) sb.append(',')
            sb.append("""{"type":"Feature","properties":{"$NUMBER":""").append(m.n)
            if (m.merged) sb.append(""","$MERGED":1""")
            if (m.badge) sb.append(""","$BADGE":1""")
            sb.append("""},"geometry":{"type":"Point","coordinates":""")
                .append(String.format(Locale.ROOT, "[%.6f,%.6f]", m.at.lon, m.at.lat)).append("}}")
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

/**
 * The numbered stops with the navigating [pin] (null hides it) and the [destination] dot
 * ([StopMarkers.place]): two small source updates, made only when one of them changes.
 */
fun MapController.setStopsAndPin(stops: List<Pair<Int, LngLat>>, pin: LngLat?, destination: LngLat?) {
    val placed = StopMarkers.place(stops, pin, destination)
    setRuntimeSource(StopMarkers.SOURCE, StopMarkers.markerFeatures(placed.stops))
    setRuntimeSource(RouteExtras.PIN, RouteExtras.pinFeature(pin, placed.pinNumber))
}
