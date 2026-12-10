package org.orbitmaps.app.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.json.JSONObject
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Point
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.search.categories.CategoryPlace
import org.orbitmaps.app.search.categories.SearchCategory
import org.orbitmaps.app.ui.drawCategory
import org.orbitmaps.app.ui.theme.DayColors
import org.orbitmaps.app.ui.theme.NightColors

/**
 * The places of the picked category chip as pins on the browse map
 * (search/categories/CategoryPins): a blue disc with the chip's own white
 * glyph (ui/SearchCategories), the place's name under it from zoom
 * [LABEL_ZOOM]. Added at runtime like the saved-place pins ([SavedPins]): one
 * GeoJSON source and one symbol layer, set through
 * [MapController.setRuntimeSource], so the data is applied again after a
 * style reload and an unchanged list is not sent twice.
 *
 * Dense places are thinned by MapLibre's own symbol placement (no clustering
 * pass): pins do not overlap, and the pin nearest the view's centre wins a
 * collision (`symbol-sort-key` is its rank). The source is [EMPTY] whenever no
 * chip is on, so the layer costs nothing at rest.
 */
object CategoryPinMarkers {
    const val SOURCE = "orbit-category-pins"
    const val LAYER = "orbit-category-pins"
    private const val IMAGE = "orbit-category-"

    /** The same empty collection as the other runtime sources. */
    const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

    /** Names under the pins from this zoom (a city overview stays a field of glyphs). */
    const val LABEL_ZOOM = 15f

    /** The chips' selected blue (OrbitColors.accentDeep), with a white rim for both map themes. */
    private val DISC = Color(0xFF2563EB)

    /** The sprite of [category]: "orbit-category-atm". */
    fun imageId(category: SearchCategory): String = IMAGE + category.name.lowercase()

    /** The sprites, given to the style before it loads (as the saved pins'). */
    fun addImages(builder: Style.Builder, context: Context) {
        for (cat in SearchCategory.entries) builder.withImage(imageId(cat), sprite(context, cat))
    }

    /** Adds the source, sprites and layer to a freshly loaded [style] (a no-op for those already there), below the destination pin. */
    fun install(style: Style, theme: MapTheme, context: Context) {
        val added = ArrayList<String>()
        if (style.getSource(SOURCE) == null) style.addSource(GeoJsonSource(SOURCE, EMPTY)).also { added += "source $SOURCE" }
        for (cat in SearchCategory.entries) {
            val id = imageId(cat)
            if (style.getImage(id) == null) style.addImage(id, sprite(context, cat)).also { added += "image $id" }
        }
        if (style.getLayer(LAYER) == null) {
            added += "layer $LAYER"
            val label = (if (theme == MapTheme.NIGHT) NightColors else DayColors).text
            val halo = if (theme == MapTheme.NIGHT) "#0b0f14" else "#ffffff"
            val layer = SymbolLayer(LAYER, SOURCE).withProperties(
                PropertyFactory.iconImage(Expression.concat(Expression.literal(IMAGE), Expression.get("c"))),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_CENTER),
                // Pins never overlap each other; the nearest to the centre is placed first.
                PropertyFactory.iconAllowOverlap(false),
                PropertyFactory.symbolSortKey(Expression.get("r")),
                PropertyFactory.iconSize(
                    Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(8, 0.7f), Expression.stop(14, 1f)),
                ),
                PropertyFactory.textField(Expression.step(Expression.zoom(), Expression.literal(""), Expression.stop(LABEL_ZOOM, Expression.get("name")))),
                PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
                PropertyFactory.textOffset(arrayOf(0f, 1.1f)),
                PropertyFactory.textSize(12f),
                PropertyFactory.textMaxWidth(7f),
                PropertyFactory.textOptional(true),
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
        MapTrace.record("category-pins") { added.joinToString(", ").ifEmpty { "already there" } }
    }

    // ---- GeoJSON ---------------------------------------------------------------

    /**
     * A feature per place: its index in [places] (`i`, to find it again on a
     * tap), its rank for placement (`r`, the list is nearest first), the
     * category's sprite (`c`) and its name; [EMPTY] for none.
     */
    fun features(places: List<CategoryPlace>): String {
        if (places.isEmpty()) return EMPTY
        val sb = StringBuilder(places.size * 128 + 48)
        sb.append("""{"type":"FeatureCollection","features":[""")
        places.forEachIndexed { i, p ->
            if (i > 0) sb.append(',')
            sb.append("""{"type":"Feature","properties":{"i":""").append(i).append(""","r":""").append(i)
                .append(""","c":"""").append(p.category.name.lowercase()).append("""","name":""").append(JSONObject.quote(p.name))
                .append("""},"geometry":{"type":"Point","coordinates":""")
            GeoJsonText.coord(sb, p.position)
            sb.append("}}")
        }
        sb.append("]}")
        return sb.toString()
    }

    /** The pin under a tap ([box] in screen pixels): its index in the list drawn and its position, or null for none. */
    fun hit(map: MapLibreMap, style: Style, box: RectF): Pair<Int, LngLat>? {
        if (style.getLayer(LAYER) == null) return null
        val f = runCatching { map.queryRenderedFeatures(box, LAYER) }.getOrNull()?.firstOrNull() ?: return null
        val p = f.geometry() as? Point ?: return null
        val i = runCatching { f.getNumberProperty("i")?.toInt() }.getOrNull() ?: -1
        return i to LngLat(p.longitude(), p.latitude())
    }

    // ---- Sprites (drawn here, with the chips' glyphs) ------------------------------

    /** A 30 dp blue disc with a white rim and [category]'s white glyph. */
    fun sprite(context: Context, category: SearchCategory): Bitmap {
        val d = context.resources.displayMetrics.density
        val px = (30 * d).toInt().coerceAtLeast(15)
        val image = ImageBitmap(px, px)
        val canvas = androidx.compose.ui.graphics.Canvas(image)
        val size = Size(px.toFloat(), px.toFloat())
        CanvasDrawScope().draw(Density(d), LayoutDirection.Ltr, canvas, size) {
            scale(px / 30f, px / 30f, pivot = Offset.Zero) {
                drawCircle(Color(0x33000000), 14.5f, Offset(15f, 15.6f))
                drawCircle(DISC, 13f, Offset(15f, 15f))
                drawCircle(Color.White, 13f, Offset(15f, 15f), style = Stroke(width = 2f))
                // The 24-unit glyph at 16 units, centred.
                translate(7f, 7f) { scale(16f / 24f, 16f / 24f, pivot = Offset.Zero) { drawCategory(category, Color.White) } }
            }
        }
        return image.asAndroidBitmap()
    }

    private fun hex(c: Color): String =
        String.format(java.util.Locale.ROOT, "#%06x", (c.red * 255).toInt() shl 16 or ((c.green * 255).toInt() shl 8) or (c.blue * 255).toInt())
}

/** The picked category's places as pins on the map ([CategoryPinMarkers]); an empty list clears them. */
fun MapController.setCategoryPins(places: List<CategoryPlace>) = setRuntimeSource(CategoryPinMarkers.SOURCE, CategoryPinMarkers.features(places))
