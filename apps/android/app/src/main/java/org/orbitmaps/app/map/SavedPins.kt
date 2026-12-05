package org.orbitmaps.app.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import org.json.JSONObject
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.orbitmaps.app.places.ListColors
import org.orbitmaps.app.places.PlaceRole
import org.orbitmaps.app.places.PlacesData
import org.orbitmaps.app.places.SavedPlace
import org.orbitmaps.app.ui.theme.DayColors
import org.orbitmaps.app.ui.theme.NightColors
import java.util.Locale

/**
 * The user's saved places (Home, Work and starred places) as pins on the map,
 * so they are findable at a glance. Added to the style at runtime next to the
 * route extras (map/RouteExtras), without touching the exported style or its
 * layer plan: one GeoJSON source and one symbol layer whose pin sprite is
 * picked by each feature's `role`, with the place's name as a small label
 * underneath.
 *
 * The source is set through [MapController.setRuntimeSource] like the route's:
 * recorded, sent through the map gate, and applied again after a style reload
 * ([install] runs on every load, before the data goes back in). Nothing
 * animates and nothing runs in the background — the source changes only when
 * the saved places do, and MainScreen clears it while navigating so the pins
 * never clutter the route (no layer or icon work when nothing is saved).
 */
object SavedPins {
    const val SOURCE = "orbit-saved-places"
    const val LAYER = "orbit-saved-places"
    private const val HOME_IMAGE = "orbit-saved-home"
    private const val WORK_IMAGE = "orbit-saved-work"
    private const val STAR_IMAGE = "orbit-saved-star"
    private const val LIST_IMAGE = "orbit-saved-list-"

    /** The same empty collection as the other runtime sources, so a load skips re-sending it. */
    const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

    /** Teal home, indigo work, amber star: distinct from the route's destination pink. */
    private fun color(role: PlaceRole): String = when (role) {
        PlaceRole.HOME -> "#0d9488"
        PlaceRole.WORK -> "#4f46e5"
        PlaceRole.STARRED -> "#f59e0b"
    }

    private fun image(role: PlaceRole): String = when (role) {
        PlaceRole.HOME -> HOME_IMAGE
        PlaceRole.WORK -> WORK_IMAGE
        PlaceRole.STARRED -> STAR_IMAGE
    }

    /**
     * The three pins, given to the style before it loads ([Style.Builder.withImage]),
     * like the route extras': added to the loaded style they would each be one more
     * change to it right after the load.
     */
    fun addImages(builder: Style.Builder, context: Context) {
        for (role in PlaceRole.entries) builder.withImage(image(role), pin(context, role))
        for ((id, hex) in ListColors.PALETTE) builder.withImage(LIST_IMAGE + id, pin(context, hex, PlaceRole.STARRED))
    }

    /**
     * Adds the source, the three sprites and the symbol layer to a freshly
     * loaded [style] (a no-op for those already there). The source starts as
     * [EMPTY], as the controller expects, and the layer sits below the puck
     * and the live destination pin so neither is ever hidden.
     */
    fun install(style: Style, theme: MapTheme, context: Context) {
        val added = ArrayList<String>()
        if (style.getSource(SOURCE) == null) style.addSource(GeoJsonSource(SOURCE, EMPTY)).also { added += "source $SOURCE" }
        for (role in PlaceRole.entries) {
            val id = image(role)
            if (style.getImage(id) == null) style.addImage(id, pin(context, role)).also { added += "image $id" }
        }
        for ((colorId, hex) in ListColors.PALETTE) {
            val id = LIST_IMAGE + colorId
            if (style.getImage(id) == null) style.addImage(id, pin(context, hex, PlaceRole.STARRED)).also { added += "image $id" }
        }
        if (style.getLayer(LAYER) == null) {
            added += "layer $LAYER"
            val label = (if (theme == MapTheme.NIGHT) NightColors else DayColors).text
            val halo = if (theme == MapTheme.NIGHT) "#0b0f14" else "#ffffff"
            val layer = SymbolLayer(LAYER, SOURCE).withProperties(
                // The sprite is named per feature: the role's pin, or a list's colour.
                PropertyFactory.iconImage(Expression.get("icon")),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
                PropertyFactory.iconSize(
                    Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(8, 0.72f), Expression.stop(14, 1f)),
                ),
                // The name under the pin, optional so a missing glyph never hides the pin.
                PropertyFactory.textField(Expression.get("name")),
                PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
                PropertyFactory.textOffset(arrayOf(0f, 0.25f)),
                PropertyFactory.textSize(12f),
                PropertyFactory.textMaxWidth(7f),
                PropertyFactory.textOptional(true),
                PropertyFactory.textAllowOverlap(false),
                PropertyFactory.textColor(hex(label)),
                PropertyFactory.textHaloColor(halo),
                PropertyFactory.textHaloWidth(1.4f),
            ).apply { minZoom = 8f }
            when {
                style.getLayer("${OrbitStyle.DESTINATION}-halo") != null -> style.addLayerBelow(layer, "${OrbitStyle.DESTINATION}-halo")
                style.getLayer(OrbitStyle.PUCK) != null -> style.addLayerBelow(layer, OrbitStyle.PUCK)
                else -> style.addLayer(layer)
            }
        }
        MapTrace.record("saved-pins") { added.joinToString(", ").ifEmpty { "already there" } }
    }

    // ---- GeoJSON ---------------------------------------------------------------

    private fun coord(lon: Double, lat: Double) = String.format(Locale.ROOT, "[%.6f,%.6f]", lon, lat)

    /** The sprite a place is drawn with, or null for none: Home and Work always; a starred place in no list as a star; a place in lists in the colour of its first list that is on the map (none: hidden). */
    fun iconOf(data: PlacesData, p: SavedPlace): String? = when {
        p.role == PlaceRole.HOME || p.role == PlaceRole.WORK -> image(p.role)
        p.lists.isEmpty() -> STAR_IMAGE
        else -> p.lists.mapNotNull { data.list(it) }.firstOrNull { it.onMap }?.let { LIST_IMAGE + it.color }
    }

    fun features(places: List<SavedPlace>): String = features(PlacesData(saved = places))

    /** A feature per saved place that is on the map (role, name, sprite), or an empty collection for none. */
    fun features(data: PlacesData): String {
        val shown = data.saved.mapNotNull { p -> iconOf(data, p)?.let { p to it } }
        if (shown.isEmpty()) return EMPTY
        val sb = StringBuilder(shown.size * 112 + 48)
        sb.append("""{"type":"FeatureCollection","features":[""")
        shown.forEachIndexed { i, (p, icon) ->
            if (i > 0) sb.append(',')
            sb.append("""{"type":"Feature","properties":{"role":"""").append(p.role.id).append("\",\"icon\":\"").append(icon).append("\",\"name\":")
                .append(JSONObject.quote(p.name)).append("""},"geometry":{"type":"Point","coordinates":""")
                .append(coord(p.lon, p.lat)).append("}}")
        }
        sb.append("]}")
        return sb.toString()
    }

    private fun hex(c: androidx.compose.ui.graphics.Color): String =
        String.format(Locale.ROOT, "#%06x", c.let { (it.red * 255).toInt() shl 16 or ((it.green * 255).toInt() shl 8) or (it.blue * 255).toInt() })

    // ---- Sprites (drawn here: no image files) -----------------------------------

    private fun density(context: Context) = context.resources.displayMetrics.density

    /** A teardrop in the role's colour with a white rim and a white role glyph, its tip on the place. */
    fun pin(context: Context, role: PlaceRole): Bitmap = pin(context, color(role), role)

    /** The same pin in any colour (a list's), with [role]'s glyph. */
    fun pin(context: Context, colorHex: String, role: PlaceRole): Bitmap {
        val d = density(context)
        val w = (26 * d).toInt().coerceAtLeast(13)
        val h = (34 * d).toInt().coerceAtLeast(17)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(w / 26f, h / 34f)
        val drop = Path().apply {
            addCircle(13f, 12f, 10.5f, Path.Direction.CW)
            op(Path().apply { moveTo(4.6f, 17f); lineTo(13f, 32.5f); lineTo(21.4f, 17f); close() }, Path.Op.UNION)
        }
        c.drawPath(drop, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = android.graphics.Color.parseColor(colorHex) })
        c.drawPath(drop, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 2f })
        glyph(c, role)
        return bmp
    }

    /** The role's white glyph centred in the drop's head (around 13, 12 at radius ~10). */
    private fun glyph(c: Canvas, role: PlaceRole) {
        val white = 0xFFFFFFFF.toInt()
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = white }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = white; style = Paint.Style.STROKE; strokeWidth = 1.7f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        when (role) {
            PlaceRole.HOME -> c.drawPath(
                Path().apply {
                    moveTo(7.5f, 12.3f); lineTo(13f, 7.3f); lineTo(18.5f, 12.3f)
                    moveTo(9f, 11f); lineTo(9f, 17f); lineTo(17f, 17f); lineTo(17f, 11f)
                },
                line,
            )
            PlaceRole.WORK -> {
                c.drawPath(
                    Path().apply {
                        moveTo(7f, 10.5f); lineTo(19f, 10.5f); lineTo(19f, 17.5f); lineTo(7f, 17.5f); close()
                        moveTo(10.5f, 10.5f); lineTo(10.5f, 8.7f); lineTo(15.5f, 8.7f); lineTo(15.5f, 10.5f)
                    },
                    line,
                )
            }
            PlaceRole.STARRED -> {
                val star = Path()
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) 5.6f else 2.5f
                    val a = Math.toRadians(-90.0 + i * 36.0)
                    val x = 13f + (r * Math.cos(a)).toFloat()
                    val y = 12f + (r * Math.sin(a)).toFloat()
                    if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
                }
                star.close()
                c.drawPath(star, fill)
            }
        }
    }
}

/** The user's saved places as pins on the map (map/SavedPins); an empty list clears them. */
fun MapController.setSavedPlaces(places: List<SavedPlace>) = setRuntimeSource(SavedPins.SOURCE, SavedPins.features(places))

/** The saved places that are on the map: Home, Work, stars, and the places of the lists switched on, in their colours. */
fun MapController.setSavedPlaces(data: PlacesData) = setRuntimeSource(SavedPins.SOURCE, SavedPins.features(data))
