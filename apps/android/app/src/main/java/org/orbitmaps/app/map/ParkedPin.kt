package org.orbitmaps.app.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.orbitmaps.app.trip.ParkedCar
import org.orbitmaps.app.ui.theme.DayColors
import org.orbitmaps.app.ui.theme.NightColors
import java.util.Locale

/**
 * The "Your car" marker: where the car was left (trip/ParkedCar). Added to the
 * style at runtime like the saved-place pins (map/SavedPins): one GeoJSON
 * source and one symbol layer with a drawn sprite and a small label, set only
 * when the spot changes. Nothing animates and nothing runs while idle.
 */
object ParkedPin {
    const val SOURCE = "orbit-parked-car"
    const val LAYER = "orbit-parked-car"
    private const val IMAGE = "orbit-parked-car-pin"
    private const val COLOR = "#475569"

    /** The sprite goes in with the style (see [SavedPins.addImages]). */
    fun addImages(builder: Style.Builder, context: Context) {
        builder.withImage(IMAGE, pin(context))
    }

    /** Adds the source and the layer to a freshly loaded [style]; a no-op for those already there. */
    fun install(style: Style, theme: MapTheme, context: Context) {
        if (style.getSource(SOURCE) == null) style.addSource(GeoJsonSource(SOURCE, SavedPins.EMPTY))
        if (style.getImage(IMAGE) == null) style.addImage(IMAGE, pin(context))
        if (style.getLayer(LAYER) != null) return
        val label = (if (theme == MapTheme.NIGHT) NightColors else DayColors).text
        val halo = if (theme == MapTheme.NIGHT) "#0b0f14" else "#ffffff"
        val layer = SymbolLayer(LAYER, SOURCE).withProperties(
            PropertyFactory.iconImage(IMAGE),
            PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
            PropertyFactory.textField("Your car"),
            PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
            PropertyFactory.textOffset(arrayOf(0f, 0.25f)),
            PropertyFactory.textSize(12f),
            PropertyFactory.textOptional(true),
            PropertyFactory.textAllowOverlap(false),
            PropertyFactory.textColor(hex(label)),
            PropertyFactory.textHaloColor(halo),
            PropertyFactory.textHaloWidth(1.4f),
        )
        when {
            style.getLayer("${OrbitStyle.DESTINATION}-halo") != null -> style.addLayerBelow(layer, "${OrbitStyle.DESTINATION}-halo")
            style.getLayer(OrbitStyle.PUCK) != null -> style.addLayerBelow(layer, OrbitStyle.PUCK)
            else -> style.addLayer(layer)
        }
    }

    /** A point feature for the car, or an empty collection for none. */
    fun features(car: ParkedCar?): String =
        if (car == null) {
            SavedPins.EMPTY
        } else {
            String.format(
                Locale.ROOT,
                """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{},"geometry":{"type":"Point","coordinates":[%.6f,%.6f]}}]}""",
                car.lon, car.lat,
            )
        }

    private fun hex(c: androidx.compose.ui.graphics.Color): String =
        String.format(Locale.ROOT, "#%06x", c.let { (it.red * 255).toInt() shl 16 or ((it.green * 255).toInt() shl 8) or (it.blue * 255).toInt() })

    /** A slate teardrop with a white rim and a small white car, its tip on the spot. */
    fun pin(context: Context): Bitmap {
        val d = context.resources.displayMetrics.density
        val w = (26 * d).toInt().coerceAtLeast(13)
        val h = (34 * d).toInt().coerceAtLeast(17)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(w / 26f, h / 34f)
        val drop = Path().apply {
            addCircle(13f, 12f, 10.5f, Path.Direction.CW)
            op(Path().apply { moveTo(4.6f, 17f); lineTo(13f, 32.5f); lineTo(21.4f, 17f); close() }, Path.Op.UNION)
        }
        c.drawPath(drop, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.parseColor(COLOR) })
        c.drawPath(drop, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 2f })
        val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
        // Car: body, cabin and two wheels.
        c.drawRoundRect(RectF(6.5f, 11.5f, 19.5f, 16f), 1.6f, 1.6f, white)
        c.drawPath(Path().apply { moveTo(8.8f, 11.5f); lineTo(10.4f, 8f); lineTo(15.6f, 8f); lineTo(17.2f, 11.5f); close() }, white)
        val wheel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.parseColor(COLOR) }
        c.drawCircle(9.8f, 16.2f, 1.7f, white)
        c.drawCircle(16.2f, 16.2f, 1.7f, white)
        c.drawCircle(9.8f, 16.2f, 0.8f, wheel)
        c.drawCircle(16.2f, 16.2f, 0.8f, wheel)
        return bmp
    }
}

/** The "Your car" marker on the map (map/ParkedPin); null clears it. */
fun MapController.setParkedCar(car: ParkedCar?) = setRuntimeSource(ParkedPin.SOURCE, ParkedPin.features(car))
