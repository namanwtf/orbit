package org.orbitmaps.app.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.maps.ImageContent
import org.maplibre.android.maps.ImageStretches
import org.maplibre.android.maps.Style
import org.orbitmaps.app.lanes.LaneArrow
import org.orbitmaps.app.lanes.LaneGeoJson
import org.orbitmaps.app.lanes.LaneGeometry
import org.orbitmaps.guidance.signs.GuideSignStyle

/**
 * The lane view's map layers (one GeoJSON source, [SOURCE], filled by
 * MapController.setLaneView from lanes/LaneGeoJson) and their sprites.
 *
 * Order: the lane-count-only ribbon under the route line ([under], under the
 * route's ground level); the lane ribbon, markings, arrows and ✕ over the
 * route's raised level ([over]: over every bridge deck, as before the route
 * had levels, so a lane view at a junction on or under a flyover is never
 * covered); the signboard over the labels ([onTop]). Everything starts at zoom [MIN_ZOOM], where the tilted
 * navigation camera sits near maneuvers; zoomed out (overview) nothing is
 * drawn, and the layers cost nothing while the source is empty (browsing).
 * Lane surfaces are polygons in metres, so they match the road's width at
 * every zoom; markings and arrows are sized with exponential (base 2) zoom
 * interpolation, which doubles them per zoom level as the map's own scale.
 */
object LaneLayers {
    const val SOURCE = "orbit-lanes"
    const val MIN_ZOOM = 16.0

    const val UNDER_FILL = "orbit-lanes-under"
    const val UNDER_LINE = "orbit-lanes-under-line"
    const val FILL = "orbit-lanes-fill"
    const val LINE = "orbit-lanes-line"
    const val ARROW = "orbit-lanes-arrow"
    const val CROSS = "orbit-lanes-cross"
    const val SIGN = "orbit-lanes-sign"
    const val CROSS_SPRITE = "orbit-lane-cross"

    /** The colours each signboard can have (guidance-core's [GuideSignStyle]s). */
    val SIGN_STYLES = listOf(GuideSignStyle.GREEN, GuideSignStyle.BLUE, GuideSignStyle.YELLOW, GuideSignStyle.NEUTRAL)

    private const val ROUTE_BLUE = "#3b82f6"

    fun source(): JSONObject = JSONObject().put("type", "geojson").put("data", JSONObject(LaneGeoJson.EMPTY))

    /**
     * Adds the lane source and layers to a composed style (pure, JVM-tested):
     * [under] just below the route casing, [over] just above the raised route line (its bridges),
     * [onTop] below the road features, destination and puck. MapController
     * adds them to every composition, so an in-place source change
     * ([StylePlan]) sees them in both styles and leaves them alone.
     */
    fun insert(style: JSONObject, theme: MapTheme) {
        val night = theme == MapTheme.NIGHT
        (style.optJSONObject("sources") ?: JSONObject().also { style.put("sources", it) }).put(SOURCE, source())
        val layers = style.optJSONArray("layers") ?: JSONArray()
        val list = (0 until layers.length()).map { layers.getJSONObject(it) }.toMutableList()
        fun indexOf(id: String) = list.indexOfFirst { it.optString("id") == id }
        fun insertAt(i: Int, add: List<JSONObject>) = list.addAll(if (i < 0) list.size else i, add)
        insertAt(indexOf("${OrbitStyle.ROUTE}-casing"), under(night))
        indexOf(OrbitStyle.ROUTE_BRIDGE).let { insertAt(if (it < 0) -1 else it + 1, over(night)) }
        insertAt(indexOf(OrbitStyle.FEATURES), onTop())
        style.put("layers", JSONArray().apply { list.forEach { put(it) } })
    }

    private fun filter(kind: String, under: Boolean) = JSONArray("""["all",["==",["get","k"],"$kind"],["==",["get","u"],$under]]""")

    private fun asphalt(night: Boolean) = if (night) "#353c4a" else "#8b93a1"

    private fun fillColor(night: Boolean) = JSONArray(
        """["match",["get","fill"],"rec","$ROUTE_BLUE","valid","$ROUTE_BLUE","closed","#ef4444","${asphalt(night)}"]""",
    )

    private fun fillOpacity() = JSONArray("""["match",["get","fill"],"rec",0.92,"valid",0.5,"closed",0.45,"plain",0.8,0.95]""")

    /** Markings: a little wider than painted lines at zoom 16 so they stay visible, then the map's own scale. */
    private fun markWidth(edge: Double, dash: Double) =
        JSONArray(
            """["interpolate",["exponential",2],["zoom"],16,["case",$IS_EDGE,$edge,$dash],18,["case",$IS_EDGE,${edge * 2.2},${dash * 2.2}],""" +
                """22,["case",$IS_EDGE,${edge * 30},${dash * 30}]]""",
        )

    private const val IS_EDGE = """["==",["get","edge"],true]"""

    /** The feature's `s16` doubled per zoom level: a constant size on the road. */
    private fun metricIconSize() = JSONArray("""["interpolate",["exponential",2],["zoom"],16,["get","s16"],22,["*",["get","s16"],64]]""")

    private fun zoomed(layer: JSONObject) = layer.put("minzoom", MIN_ZOOM)

    /** Lane count only: plain road surface and markings, drawn under the route line. */
    fun under(night: Boolean): List<JSONObject> = listOf(
        zoomed(JSONObject().put("id", UNDER_FILL).put("type", "fill").put("source", SOURCE).put("filter", filter("lane", true)))
            .put("paint", JSONObject().put("fill-color", fillColor(night)).put("fill-opacity", fillOpacity()).put("fill-antialias", true)),
        zoomed(JSONObject().put("id", UNDER_LINE).put("type", "line").put("source", SOURCE).put("filter", filter("line", true)))
            .put("layout", JSONObject().put("line-cap", "butt").put("line-join", "round"))
            .put("paint", JSONObject().put("line-color", "#f8fafc").put("line-opacity", 0.85).put("line-width", markWidth(1.2, 1.0))),
    )

    /** Lane surfaces with the route's lanes highlighted, markings, arrows and ✕, over the route line. */
    fun over(night: Boolean): List<JSONObject> = listOf(
        zoomed(JSONObject().put("id", FILL).put("type", "fill").put("source", SOURCE).put("filter", filter("lane", false)))
            .put("paint", JSONObject().put("fill-color", fillColor(night)).put("fill-opacity", fillOpacity()).put("fill-antialias", true)),
        zoomed(JSONObject().put("id", LINE).put("type", "line").put("source", SOURCE).put("filter", filter("line", false)))
            .put("layout", JSONObject().put("line-cap", "butt").put("line-join", "round"))
            .put("paint", JSONObject().put("line-color", "#ffffff").put("line-opacity", 0.95).put("line-width", markWidth(1.4, 1.1))),
        zoomed(JSONObject().put("id", ARROW).put("type", "symbol").put("source", SOURCE).put("filter", JSONArray("""["==",["get","k"],"arrow"]""")))
            .put(
                "layout",
                JSONObject()
                    .put("icon-image", JSONArray("""["get","icon"]"""))
                    .put("icon-size", metricIconSize())
                    .put("icon-rotate", JSONArray("""["get","rot"]"""))
                    .put("icon-rotation-alignment", "map")
                    .put("icon-pitch-alignment", "map")
                    .put("icon-allow-overlap", true)
                    .put("icon-ignore-placement", true)
                    // Highlighted arrows last, so they lie on top of a lane's other markings.
                    .put("symbol-sort-key", JSONArray("""["get","hl"]""")),
            )
            .put("paint", JSONObject().put("icon-opacity", JSONArray("""["case",["==",["get","hl"],1],1,0.5]"""))),
        zoomed(JSONObject().put("id", CROSS).put("type", "symbol").put("source", SOURCE).put("filter", JSONArray("""["==",["get","k"],"cross"]""")))
            .put(
                "layout",
                JSONObject()
                    .put("icon-image", CROSS_SPRITE)
                    .put("icon-size", metricIconSize())
                    .put("icon-rotate", JSONArray("""["get","rot"]"""))
                    .put("icon-rotation-alignment", "map")
                    .put("icon-pitch-alignment", "map")
                    .put("icon-allow-overlap", true)
                    .put("icon-ignore-placement", true),
            ),
    )

    /**
     * The signboard at the gore: facing the viewer (viewport-aligned), lifted
     * above its anchor like a gantry, in the country's colours. Two branches
     * stand side by side, the route's one larger. Never hides a label and is
     * never hidden.
     */
    fun onTop(): List<JSONObject> = listOf(
        zoomed(JSONObject().put("id", SIGN).put("type", "symbol").put("source", SOURCE).put("filter", JSONArray("""["==",["get","k"],"sign"]""")))
            .put(
                "layout",
                JSONObject()
                    .put("text-field", JSONArray("""["get","text"]"""))
                    .put("text-font", JSONArray(listOf("Noto Sans Bold")))
                    .put("text-size", JSONArray("""["case",["==",["get","em"],1],14,12]"""))
                    .put("text-line-height", 1.15)
                    .put("text-max-width", 14)
                    .put("text-justify", "center")
                    .put("text-anchor", JSONArray("""["match",["get","side"],-1,"bottom-right",1,"bottom-left","bottom"]"""))
                    .put("text-offset", JSONArray("""["match",["get","side"],-1,["literal",[-0.5,-2.2]],1,["literal",[0.5,-2.2]],["literal",[0,-2.2]]]"""))
                    .put("text-rotation-alignment", "viewport")
                    .put("text-pitch-alignment", "viewport")
                    .put("text-allow-overlap", true)
                    .put("text-ignore-placement", true)
                    .put("icon-image", JSONArray("""["get","bg"]"""))
                    .put("icon-text-fit", "both")
                    .put("icon-text-fit-padding", JSONArray(listOf(5, 8, 5, 8)))
                    .put("icon-rotation-alignment", "viewport")
                    .put("icon-pitch-alignment", "viewport")
                    .put("icon-allow-overlap", true)
                    .put("icon-ignore-placement", true),
            )
            .put(
                "paint",
                JSONObject()
                    .put("text-color", JSONArray("""["get","fg"]"""))
                    .put("text-opacity", JSONArray("""["case",["==",["get","em"],1],1,0.8]"""))
                    .put("icon-opacity", JSONArray("""["case",["==",["get","em"],1],1,0.8]""")),
            ),
    )

    // ---- Sprites ---------------------------------------------------------------

    private var cache: Pair<Float, List<Sprite>>? = null

    /** One sprite: a stretchable sign background has [stretch] set. */
    class Sprite(val id: String, val bitmap: Bitmap, val stretchX: List<ImageStretches>? = null, val stretchY: List<ImageStretches>? = null, val content: ImageContent? = null)

    /** Every lane-view sprite, drawn once per screen density (they do not change with the theme). */
    fun sprites(context: Context): List<Sprite> {
        val density = context.resources.displayMetrics.density
        cache?.let { (d, s) -> if (d == density) return s }
        val s = LaneArrow.entries.map { Sprite(it.sprite, arrowBitmap(it, density)) } +
            Sprite(CROSS_SPRITE, crossBitmap(density)) +
            SIGN_STYLES.map { signSprite(it, density) }
        cache = density to s
        return s
    }

    /** Adds the sprites to a style being built. */
    fun addTo(builder: Style.Builder, context: Context) {
        for (s in sprites(context)) {
            if (s.stretchX != null && s.stretchY != null && s.content != null) builder.withImage(s.id, s.bitmap, false, s.stretchX, s.stretchY, s.content)
            else builder.withImage(s.id, s.bitmap)
        }
    }

    /** White road-marking arrow, [LaneArrow.W] × [LaneArrow.H] box at 32 × 96 dp. */
    private fun arrowBitmap(a: LaneArrow, density: Float): Bitmap {
        val wPx = (LaneGeoJson.ARROW_SPRITE_DP / LaneArrow.H * LaneArrow.W * density).toInt().coerceAtLeast(8)
        val hPx = (LaneGeoJson.ARROW_SPRITE_DP * density).toInt().coerceAtLeast(24)
        val bmp = Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val k = hPx / LaneArrow.H.toFloat()
        val shape = a.shape
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeWidth = (LaneArrow.STROKE * k).toFloat()
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.BUTT
        }
        val path = Path()
        shape.stroke.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo((x * k).toFloat(), (y * k).toFloat()) else path.lineTo((x * k).toFloat(), (y * k).toFloat()) }
        c.drawPath(path, stroke)
        val head = Path()
        shape.head.forEachIndexed { i, (x, y) -> if (i == 0) head.moveTo((x * k).toFloat(), (y * k).toFloat()) else head.lineTo((x * k).toFloat(), (y * k).toFloat()) }
        head.close()
        c.drawPath(head, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.FILL })
        return bmp
    }

    /** Red ✕ with a white outline, 32 dp square. */
    private fun crossBitmap(density: Float): Bitmap {
        val px = (LaneGeoJson.CROSS_SPRITE_DP * density).toInt().coerceAtLeast(16)
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = px.toFloat()
        val inset = p * 0.18f
        fun cross(paint: Paint) {
            c.drawLine(inset, inset, p - inset, p - inset, paint)
            c.drawLine(p - inset, inset, inset, p - inset, paint)
        }
        cross(Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); strokeWidth = p * 0.26f; strokeCap = Paint.Cap.ROUND })
        cross(Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEF4444.toInt(); strokeWidth = p * 0.16f; strokeCap = Paint.Cap.ROUND })
        return bmp
    }

    /** A rounded sign panel with a border; its middle stretches around the text (icon-text-fit). */
    private fun signSprite(style: GuideSignStyle, density: Float): Sprite {
        val px = (24 * density).toInt().coerceAtLeast(12)
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = 5 * density
        val border = 2 * density
        val outer = RectF(0f, 0f, px.toFloat(), px.toFloat())
        c.drawRoundRect(outer, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = style.border.toInt() })
        val inner = RectF(border, border, px - border, px - border)
        c.drawRoundRect(inner, r - border / 2, r - border / 2, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = style.background.toInt() })
        val edge = (r + border).coerceAtMost(px / 2f - 1)
        val stretch = listOf(ImageStretches(edge, px - edge))
        return Sprite(LaneGeometry.signSprite(style), bmp, stretch, stretch, ImageContent(edge, edge, px - edge, px - edge))
    }
}
