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
                    // One destination per line, as on a real sign: a little air between the lines, and
                    // wide enough that a long place name stays on its line rather than reading as two.
                    .put("text-line-height", 1.2)
                    .put("text-max-width", 12)
                    .put("text-justify", "center")
                    .put("text-anchor", JSONArray("""["match",["get","side"],-1,"bottom-right",1,"bottom-left","bottom"]"""))
                    .put("text-offset", JSONArray("""["match",["get","side"],-1,["literal",[-0.5,-2.2]],1,["literal",[0.5,-2.2]],["literal",[0,-2.2]]]"""))
                    .put("text-rotation-alignment", "viewport")
                    .put("text-pitch-alignment", "viewport")
                    .put("text-allow-overlap", true)
                    .put("text-ignore-placement", true)
                    .put("icon-image", JSONArray("""["get","bg"]"""))
                    .put("icon-text-fit", "both")
                    // The content box to the text; the panel's keyline and edge lie outside it (SignPanel).
                    .put("icon-text-fit-padding", JSONArray(SignPanel.TEXT_PADDING_DP))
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

    /**
     * Every lane-view sprite, drawn once per screen density (they do not change with the theme).
     * Each bitmap carries the screen's density, which MapLibre reads as its pixel ratio: drawn
     * at so many pixels per dp, shown at its size in dp.
     */
    fun sprites(context: Context): List<Sprite> {
        val metrics = context.resources.displayMetrics
        val density = metrics.density
        cache?.let { (d, s) -> if (d == density) return s }
        val s = LaneArrow.entries.map { Sprite(it.sprite, arrowBitmap(it, density)) } +
            Sprite(CROSS_SPRITE, crossBitmap(density)) +
            SIGN_STYLES.map { signSprite(it, density) }
        for (sprite in s) sprite.bitmap.density = metrics.densityDpi
        cache = density to s
        return s
    }

    /** A sprite MapLibre must stretch around the text (a signboard's panel). */
    private val Sprite.stretchy: Boolean get() = stretchX != null && stretchY != null && content != null

    /**
     * Adds the plain sprites to a style being built. The signboards' panels
     * go in with [install] instead: MapLibre (13.8) keeps the stretch zones
     * and content box given to [Style.Builder.withImage], but adds the
     * builder's images to the loaded style without them, so a panel would be
     * scaled whole around the text (border and corners blown up and blurred,
     * the text running into the border).
     */
    fun addTo(builder: Style.Builder, context: Context) {
        for (s in sprites(context)) if (!s.stretchy) builder.withImage(s.id, s.bitmap)
    }

    /**
     * Adds the signboards' stretchable panels to a freshly loaded [style], with
     * their stretch zones and content box ([Style.addImage] keeps them). The
     * lane source is still empty then, so no signboard is drawn before they are there.
     */
    fun install(style: Style, context: Context) {
        for (s in sprites(context)) if (s.stretchy) style.addImage(s.id, s.bitmap, s.stretchX!!, s.stretchY!!, s.content!!)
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

    /**
     * A signboard's panel ([SignPanel]): the sign colour with softly rounded
     * corners, a soft shadow and a darker hairline edge, and a thin keyline in
     * the sign's border colour set in from the edge. Its middle stretches
     * around the text (icon-text-fit).
     */
    private fun signSprite(style: GuideSignStyle, density: Float): Sprite {
        val g = SignPanel.of(density)
        val bmp = Bitmap.createBitmap(g.size, g.size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        fun rect(b: SignPanel.Box) = RectF(b.left, b.top, b.right, b.bottom)
        // The panel, with its shadow (a software canvas draws a shadow layer under any shape).
        c.drawRoundRect(
            rect(g.panel), g.radius, g.radius,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = style.background.toInt()
                setShadowLayer(g.shadowBlur, 0f, g.shadowDy, SignPanel.SHADOW_ARGB.toInt())
            },
        )
        // The darker hairline at the edge, inside the panel.
        val e = g.edgeWidth
        c.drawRoundRect(
            rect(g.panel.inset(e / 2)), g.radius - e / 2, g.radius - e / 2,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SignPanel.edgeColor(style.background).toInt(); this.style = Paint.Style.STROKE; strokeWidth = e },
        )
        // The keyline, set in from the edge.
        c.drawRoundRect(
            rect(g.keyline), g.keylineRadius, g.keylineRadius,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = style.border.toInt(); this.style = Paint.Style.STROKE; strokeWidth = g.keylineWidth },
        )
        val (a, b) = g.stretch
        val stretch = listOf(ImageStretches(a, b))
        val k = g.content
        return Sprite(LaneGeometry.signSprite(style), bmp, stretch, stretch, ImageContent(k.left, k.top, k.right, k.bottom))
    }
}
