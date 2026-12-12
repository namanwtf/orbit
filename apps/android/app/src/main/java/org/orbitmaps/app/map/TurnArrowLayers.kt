package org.orbitmaps.app.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import kotlinx.coroutines.delay
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource

/**
 * The turn arrow's map layers (map/TurnArrows, its colours [TurnArrowInk]): one GeoJSON source,
 * and on each of the route's levels (map/RouteLevels), bottom to top, a soft shadow, a glow, the
 * rim, the body and the head, just over the route's chevrons on that level and under the part
 * already driven:
 *
 *  - on the ground, over the ground chevrons (RouteExtras.CHEVRONS), so over the route line, its
 *    gloss and chevrons there: a flyover the route passes under covers the arrow as it covers
 *    the route;
 *  - raised, over the raised chevrons (RouteExtras.CHEVRONS_RAISED), so over the route's bridge
 *    layers: an arrow on a flyover is drawn over the deck, with the route there (and the whole
 *    arrow, when the route's levels are not known, where the whole route is drawn then);
 *  - in a tunnel, over the tunnel line, see-through like it.
 *
 * Its shape is the turn card's maneuver glyph (ui/ManeuverGlyph: a round-capped stroke into a
 * head of about 36° each side) laid on the map: a body [BODY_SHARE] of the route's width, so it
 * covers the route under it, in a rim as wide as the route's own; one solid fill, its tail
 * fading in over the first part (a line gradient on [TurnArrows.TAIL]); a head [HEAD_WIDTH] of
 * the body's width across and [HEAD_LENGTH] long, its corners rounded ([HEAD_ROUND]), its base
 * where the body ends, and the body's fill running on into it with no rim between (one outline).
 * All widths follow the route line's own over the zoom ([ROUTE_W]).
 *
 * The part driven over is cut from the arrow ([TurnArrows.cut]) and the driven grey of the route
 * (map/TrailLayers, over these layers) shows there. Added on every style load ([install]), its
 * data sent again after it like every runtime source (MapController); the colours follow the
 * route's ink ([paint], at the start and end of a trip and after a load); the glow is dropped in
 * battery saver ([setGlow], with the bridge shadows).
 */
object TurnArrowLayers {
    const val SOURCE = "orbit-turn-arrow"
    private const val HEAD_IMAGE = "orbit-turn-arrow-head"

    /** The levels, each with its own layers. */
    private val LEVELS = listOf(RouteLevel.GROUND, RouteLevel.RAISED, RouteLevel.TUNNEL)

    private fun id(level: RouteLevel, part: String) = when (level) {
        RouteLevel.GROUND -> "$SOURCE-$part"
        RouteLevel.RAISED -> "$SOURCE-raised-$part"
        RouteLevel.TUNNEL -> "$SOURCE-tunnel-$part"
    }

    fun shadowTail(level: RouteLevel) = id(level, "shadow-tail")
    fun shadow(level: RouteLevel) = id(level, "shadow")
    fun glow(level: RouteLevel) = id(level, "glow")
    fun rimTail(level: RouteLevel) = id(level, "rim-tail")
    fun rim(level: RouteLevel) = id(level, "rim")
    fun bodyTail(level: RouteLevel) = id(level, "body-tail")
    fun body(level: RouteLevel) = id(level, "body")
    fun head(level: RouteLevel) = id(level, "head")

    /** Every glow layer: shown except in battery saver. */
    val GLOW_IDS: List<String> = LEVELS.map(::glow)

    /** The layer the level's arrow goes just over (its chevrons; the tunnel line's speed band). */
    fun anchor(level: RouteLevel): String = when (level) {
        RouteLevel.GROUND -> RouteExtras.CHEVRONS
        RouteLevel.RAISED -> RouteExtras.CHEVRONS_RAISED
        RouteLevel.TUNNEL -> RouteExtras.SPEED_BAND_TUNNEL
    }

    /** Below this zoom no arrow is drawn (it would be a speck). */
    const val MIN_ZOOM = 13f

    /** The arrow in a tunnel is as see-through as the tunnel line. */
    const val TUNNEL_OPACITY = 0.85f

    /** The zooms of the route line's width stops, and its width there (OrbitStyle.routeWidth). */
    val ZOOMS = floatArrayOf(10f, 15f, 18f)
    val ROUTE_W = doubleArrayOf(4.0, 11.0, 29.0)

    /** The body, its rim (outside edge to outside edge), shadow and glow as shares of the route line's width. */
    const val BODY_SHARE = 1.3
    const val RIM_SHARE = 1.7
    const val SHADOW_SHARE = 2.2
    const val SHADOW_BLUR_SHARE = 0.5
    const val GLOW_SHARE = 2.8
    const val GLOW_BLUR_SHARE = 1.3

    /** The head as shares of the body's width: across, long (base to tip), the rounding of its corners. */
    const val HEAD_WIDTH = 2.4
    const val HEAD_LENGTH = 1.7
    const val HEAD_ROUND = 0.3

    /** The body's width (logical pixels) at route width stop [i] ([ZOOMS]). */
    fun bodyWidth(i: Int): Double = ROUTE_W[i] * BODY_SHARE

    /** The rim's (outside edge to outside edge) at stop [i]. */
    fun rimWidth(i: Int): Double = ROUTE_W[i] * RIM_SHARE

    /** The head's, across, at stop [i]. */
    fun headWidth(i: Int): Double = bodyWidth(i) * HEAD_WIDTH

    /** The head sprite is drawn for a body this wide (logical pixels) and scaled with the route line. */
    private const val SPRITE_BODY = 24.0

    private fun widths(share: Double, of: Double = 1.0): Expression = Expression.interpolate(
        Expression.exponential(1.5f), Expression.zoom(),
        *Array(ZOOMS.size) { Expression.stop(ZOOMS[it], (ROUTE_W[it] * share / of).toFloat()) },
    )

    private fun filter(kind: String, level: RouteLevel) = Expression.Converter.convert(
        """["all",["==",["get","${TurnArrows.KIND}"],"$kind"],["==",["get","${TurnArrows.LEVEL}"],"${level.code}"]]""",
    )

    /** A tail's colour: [rgb] from see-through at its end to solid where the body goes on. */
    private fun fadeIn(rgb: Int): Expression {
        val r = rgb shr 16 and 0xFF
        val g = rgb shr 8 and 0xFF
        val b = rgb and 0xFF
        return Expression.interpolate(
            Expression.linear(), Expression.lineProgress(),
            Expression.stop(0, Expression.rgba(r, g, b, 0f)),
            Expression.stop(1, Expression.rgba(r, g, b, 1f)),
        )
    }

    /** The head sprite, given to the style before it loads (as the route's other sprites). */
    fun addImages(builder: Style.Builder, context: Context, ink: TurnArrowInk) {
        builder.withImage(HEAD_IMAGE, headSprite(context, ink))
    }

    /** A line of the arrow: round joins; [round] caps (else flat, where two lines of it abut). */
    private fun line(id: String, color: String?, width: Expression, opacity: Float, round: Boolean) = LineLayer(id, SOURCE).withProperties(
        PropertyFactory.lineWidth(width),
        PropertyFactory.lineOpacity(opacity),
        PropertyFactory.lineCap(if (round) Property.LINE_CAP_ROUND else Property.LINE_CAP_BUTT),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
    ).apply { if (color != null) setProperties(PropertyFactory.lineColor(color)) }

    /** Adds the source and layers to a freshly loaded [style] (a no-op for those already there). */
    fun install(style: Style, ink: TurnArrowInk, context: Context) {
        val added = ArrayList<String>()
        if (style.getSource(SOURCE) == null) {
            style.addSource(GeoJsonSource(SOURCE, TurnArrows.EMPTY, GeoJsonOptions().withLineMetrics(true)))
            added += "source $SOURCE"
        }
        if (style.getImage(HEAD_IMAGE) == null) style.addImage(HEAD_IMAGE, headSprite(context, ink)).also { added += "image $HEAD_IMAGE" }
        for (level in LEVELS) {
            if (style.getLayer(anchor(level)) == null) continue
            val see = if (level == RouteLevel.TUNNEL) TUNNEL_OPACITY else 1f
            val tail = TurnArrows.TAIL
            val body = TurnArrows.STRETCH
            val shadowW = widths(SHADOW_SHARE)
            val shadowBlur = widths(SHADOW_BLUR_SHARE)
            val layers = listOf<Layer>(
                // The tails: flat at the body's end, round (and see-through) at the arrow's.
                line(shadowTail(level), null, shadowW, ink.shadowOpacity * see, round = true)
                    .withProperties(PropertyFactory.lineGradient(fadeIn(ink.shadow)), PropertyFactory.lineBlur(shadowBlur))
                    .withFilter(filter(tail, level)),
                line(shadow(level), TurnArrowInk.hex(ink.shadow), shadowW, ink.shadowOpacity * see, round = false)
                    .withProperties(PropertyFactory.lineBlur(shadowBlur))
                    .withFilter(filter(body, level)),
                line(glow(level), TurnArrowInk.hex(ink.glow), widths(GLOW_SHARE), ink.glowOpacity * see, round = true)
                    .withProperties(PropertyFactory.lineBlur(widths(GLOW_BLUR_SHARE)))
                    .withFilter(filter(body, level)),
                line(rimTail(level), null, widths(RIM_SHARE), see, round = true)
                    .withProperties(PropertyFactory.lineGradient(fadeIn(ink.rim)))
                    .withFilter(filter(tail, level)),
                line(rim(level), TurnArrowInk.hex(ink.rim), widths(RIM_SHARE), see, round = false)
                    .withFilter(filter(body, level)),
                line(bodyTail(level), null, widths(BODY_SHARE), see, round = true)
                    .withProperties(PropertyFactory.lineGradient(fadeIn(ink.fill)))
                    .withFilter(filter(tail, level)),
                line(body(level), TurnArrowInk.hex(ink.fill), widths(BODY_SHARE), see, round = false)
                    .withFilter(filter(body, level)),
                // Flat on the map, its base on the body's end, turned to the route's bearing there.
                SymbolLayer(head(level), SOURCE).withProperties(
                    PropertyFactory.iconImage(HEAD_IMAGE),
                    PropertyFactory.iconSize(widths(BODY_SHARE, SPRITE_BODY)),
                    PropertyFactory.iconRotate(Expression.get(TurnArrows.BEARING)),
                    PropertyFactory.iconAnchor(Property.ICON_ANCHOR_CENTER),
                    PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                    PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP),
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.iconIgnorePlacement(true),
                    PropertyFactory.iconOpacity(see),
                ).withFilter(filter(TurnArrows.HEAD, level)),
            )
            var under = anchor(level)
            for (layer in layers) {
                layer.minZoom = MIN_ZOOM
                if (style.getLayer(layer.id) == null) {
                    style.addLayerAbove(layer, under)
                    added += "layer ${layer.id}"
                }
                under = layer.id
            }
        }
        MapTrace.record("turn-arrow") { added.joinToString(", ").ifEmpty { "already there" } }
    }

    /** The arrow in [ink]'s colours (the route's colour changed: a trip started or ended, another style). Main thread. */
    fun paint(style: Style, ink: TurnArrowInk, context: Context) {
        style.addImage(HEAD_IMAGE, headSprite(context, ink))
        for (level in LEVELS) {
            val see = if (level == RouteLevel.TUNNEL) TUNNEL_OPACITY else 1f
            (style.getLayer(shadowTail(level)) as? LineLayer)?.setProperties(PropertyFactory.lineGradient(fadeIn(ink.shadow)))
            (style.getLayer(shadow(level)) as? LineLayer)?.setProperties(PropertyFactory.lineColor(TurnArrowInk.hex(ink.shadow)))
            (style.getLayer(glow(level)) as? LineLayer)?.setProperties(
                PropertyFactory.lineColor(TurnArrowInk.hex(ink.glow)),
                PropertyFactory.lineOpacity(ink.glowOpacity * see),
            )
            (style.getLayer(rimTail(level)) as? LineLayer)?.setProperties(PropertyFactory.lineGradient(fadeIn(ink.rim)))
            (style.getLayer(rim(level)) as? LineLayer)?.setProperties(PropertyFactory.lineColor(TurnArrowInk.hex(ink.rim)))
            (style.getLayer(bodyTail(level)) as? LineLayer)?.setProperties(PropertyFactory.lineGradient(fadeIn(ink.fill)))
            (style.getLayer(body(level)) as? LineLayer)?.setProperties(PropertyFactory.lineColor(TurnArrowInk.hex(ink.fill)))
        }
    }

    /** The glow drawn or not (battery saver drops it: a blurred line). Main thread. */
    fun setGlow(style: Style, on: Boolean) {
        val v = if (on) Property.VISIBLE else Property.NONE
        for (id in GLOW_IDS) style.getLayer(id)?.let { if (it.visibility.value != v) it.setProperties(PropertyFactory.visibility(v)) }
    }

    /**
     * The head, pointing up (north before it is turned), drawn for a body [SPRITE_BODY] wide:
     * a triangle [HEAD_WIDTH] of it across and [HEAD_LENGTH] long with corners rounded by
     * [HEAD_ROUND] of it (round joins, as the glyph's strokes), in the fill colour, inside the
     * rim as wide as the body's, over the soft shadow. The centre of its base is the sprite's
     * centre (the anchor: the body's end, and what it turns about); below the base the body's
     * fill runs on through the rim, so the body and head are one outline, and no shadow is
     * drawn there (the body's own is under it).
     */
    fun headSprite(context: Context, ink: TurnArrowInk): Bitmap {
        val d = context.resources.displayMetrics.density
        val b = SPRITE_BODY.toFloat()
        val route = b / BODY_SHARE.toFloat()
        val rimSide = ((RIM_SHARE - BODY_SHARE) / 2).toFloat() * route
        val shadowSide = ((SHADOW_SHARE - RIM_SHARE) / 2).toFloat() * route
        val blur = (SHADOW_BLUR_SHARE.toFloat() * route).coerceAtLeast(1f)
        val halfW = (HEAD_WIDTH * b / 2).toFloat()
        val len = (HEAD_LENGTH * b).toFloat()
        val round = (HEAD_ROUND * b).toFloat()
        val margin = rimSide + shadowSide + 2 * blur
        val w = 2 * (halfW + margin)
        val h = 2 * (len + margin)
        val bmp = Bitmap.createBitmap((w * d).toInt().coerceAtLeast(16), (h * d).toInt().coerceAtLeast(16), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(bmp.width / w, bmp.height / h)
        c.translate(w / 2, h / 2)
        // The triangle through the centres of the rounded corners: drawn filled and stroked with
        // round joins, it is the head grown by half the stroke all round, corners rounded.
        val core = Path().apply {
            moveTo(0f, -(len - round))
            lineTo(halfW - round, -round)
            lineTo(-(halfW - round), -round)
            close()
        }
        fun grown(rgb: Int, alpha: Int, by: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = (alpha shl 24) or (rgb and 0xFFFFFF)
            style = Paint.Style.FILL_AND_STROKE
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 2 * by
        }
        c.save()
        c.clipOutRect(-(halfW + margin), 0f, halfW + margin, h / 2)
        c.drawPath(core, grown(ink.shadow, (ink.shadowOpacity * 255).toInt(), round + rimSide + shadowSide).apply { maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL) })
        c.restore()
        c.drawPath(core, grown(ink.rim, 0xFF, round + rimSide))
        val fill = grown(ink.fill, 0xFF, round)
        c.drawPath(core, fill)
        c.drawRect(-b / 2, -round, b / 2, rimSide + 0.75f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (0xFF shl 24) or (ink.fill and 0xFFFFFF) })
        return bmp
    }
}

/**
 * Draws the turn arrow for the next maneuver (map/TurnArrows) on [map]: new data only when the
 * arrow changes (a new turn ahead, a new route) or the car's cut on it moves a step
 * ([TurnArrows.cut]: a few times per turn, while the car is on the arrow). A new arrow grows
 * along the route from its tail to its head in [GROW_MS], once ([show] with animate); then it
 * stays as it is: nothing runs until the next change. The same arrow for the next turn (the car
 * passed the first of two turns drawn as one) is not grown again. One per map controller, main
 * thread.
 */
class TurnArrowDrawer(private val map: MapController) {
    private var plan: TurnArrowPlan? = null
    private var head = -1

    /**
     * [plan]'s arrow for maneuver [target] (-1, or no plan: none), cut at [from] metres along the
     * line (the car, [TurnArrows.cut]; below its start: uncut). Grown in frames at most [fps] a
     * second when [animate] (motion allowed, not battery saver) and it is a new arrow; else drawn
     * at once. Suspends while it grows; cancelling it is safe (the next call draws its own).
     */
    suspend fun show(plan: TurnArrowPlan?, target: Int, from: Double, animate: Boolean, fps: Int = FPS) {
        val arrow = if (plan != null && target >= 0) TurnArrows.arrow(plan, target) else null
        val same = arrow != null && plan === this.plan && arrow.head == head
        this.plan = plan
        head = arrow?.head ?: -1
        if (plan == null || arrow == null) {
            map.setRuntimeSource(TurnArrowLayers.SOURCE, TurnArrows.EMPTY)
            return
        }
        val whole = TurnArrows.geoJson(plan, arrow, from = from)
        if (animate && !same && from <= arrow.start) {
            // Worked out now, so a frame only hands the map a ready text.
            val frames = TurnArrows.frames(plan, arrow, TurnArrows.frameCount(GROW_MS, fps))
            val gap = 1000L / fps.coerceAtLeast(1)
            for (i in 0 until frames.size - 1) {
                map.sendRuntimeFrame(TurnArrowLayers.SOURCE, frames[i])
                delay(gap)
            }
        }
        map.setRuntimeSource(TurnArrowLayers.SOURCE, whole)
    }

    /** As [show], drawn at once (the car screen). */
    fun place(plan: TurnArrowPlan?, target: Int, from: Double) {
        val arrow = if (plan != null && target >= 0) TurnArrows.arrow(plan, target) else null
        this.plan = plan
        head = arrow?.head ?: -1
        map.setRuntimeSource(TurnArrowLayers.SOURCE, if (plan != null && arrow != null) TurnArrows.geoJson(plan, arrow, from = from) else TurnArrows.EMPTY)
    }

    companion object {
        /** How long a new arrow takes to grow. */
        const val GROW_MS = 600L

        /** Its frames a second: the drive map's own cap (map/FrameCap). */
        const val FPS = 30
    }
}
