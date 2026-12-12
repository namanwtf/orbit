package org.orbitmaps.app.map

import android.content.Context
import android.graphics.Bitmap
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
import org.maplibre.android.style.sources.GeoJsonSource

/**
 * The turn arrow's map layers (map/TurnArrows, its colours [TurnArrowInk]): one GeoJSON source,
 * and on each of the route's levels (map/RouteLevels) a glow, a casing, the body and the head,
 * just over the route's chevrons on that level and under the part already driven:
 *
 *  - on the ground, over the ground chevrons (RouteExtras.CHEVRONS): a flyover the route passes
 *    under covers the arrow as it covers the route;
 *  - raised, over the raised chevrons (RouteExtras.CHEVRONS_RAISED): an arrow on a flyover is
 *    drawn over the deck, with the route there (and the whole arrow, when the route's levels are
 *    not known, where the whole route is drawn then);
 *  - in a tunnel, over the tunnel line, see-through like it.
 *
 * Under the driven grey (map/TrailLayers), so the part of the arrow the car has driven over goes
 * grey with the route, with no change to the arrow's data per fix: its casing and body are
 * narrower than the route line the grey covers. The head (a sprite drawn here, flat on the map,
 * turned to the bearing of the route at the arrow's end) is past the maneuver, and the arrow goes
 * once the car passes the maneuver.
 *
 * Added on every style load ([install]), its data sent again after it like every runtime source
 * (MapController); the colours follow the route's ink ([paint], at the start and end of a trip and
 * after a load); the glow is dropped in battery saver ([setGlow], with the bridge shadows).
 */
object TurnArrowLayers {
    const val SOURCE = "orbit-turn-arrow"
    private const val HEAD_IMAGE = "orbit-turn-arrow-head"

    /** The levels, each with its own four layers. */
    private val LEVELS = listOf(RouteLevel.GROUND, RouteLevel.RAISED, RouteLevel.TUNNEL)

    private fun id(level: RouteLevel, part: String) = when (level) {
        RouteLevel.GROUND -> "$SOURCE-$part"
        RouteLevel.RAISED -> "$SOURCE-raised-$part"
        RouteLevel.TUNNEL -> "$SOURCE-tunnel-$part"
    }

    fun glow(level: RouteLevel) = id(level, "glow")
    fun casing(level: RouteLevel) = id(level, "casing")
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

    /** The body and the casing as shares of the route line's width (their widths at zoom 10, 15 and 18 follow it). */
    const val BODY_SHARE = 0.54
    const val CASING_SHARE = 0.82
    const val GLOW_SHARE = 1.9

    /** The route line's width at zoom 10, 15 and 18 (OrbitStyle's routeWidth). */
    private val ROUTE_W = doubleArrayOf(4.0, 11.0, 29.0)

    /** The head sprite is drawn for a route line this wide (logical pixels): it is scaled with the line. */
    private const val SPRITE_W = 40.0

    private fun widths(share: Double, of: Double = 1.0): Expression = Expression.interpolate(
        Expression.exponential(1.5f), Expression.zoom(),
        Expression.stop(10, (ROUTE_W[0] * share / of).toFloat()),
        Expression.stop(15, (ROUTE_W[1] * share / of).toFloat()),
        Expression.stop(18, (ROUTE_W[2] * share / of).toFloat()),
    )

    private fun filter(kind: String, level: RouteLevel) = Expression.Converter.convert(
        """["all",["==",["get","${TurnArrows.KIND}"],"$kind"],["==",["get","${TurnArrows.LEVEL}"],"${level.code}"]]""",
    )

    /** The body's colour: the route's colour at the tail to the pale head colour, by the piece's place along the arrow. */
    private fun bodyColor(ink: TurnArrowInk): Expression = Expression.interpolate(
        Expression.linear(), Expression.get(TurnArrows.SHADE),
        Expression.stop(0, Expression.color(TrailGradient.opaque(ink.tail))),
        Expression.stop(1, Expression.color(TrailGradient.opaque(ink.head))),
    )

    /** The head sprite, given to the style before it loads (as the route's other sprites). */
    fun addImages(builder: Style.Builder, context: Context, ink: TurnArrowInk) {
        builder.withImage(HEAD_IMAGE, headSprite(context, ink))
    }

    /** Adds the source and layers to a freshly loaded [style] (a no-op for those already there). */
    fun install(style: Style, ink: TurnArrowInk, context: Context) {
        val added = ArrayList<String>()
        if (style.getSource(SOURCE) == null) style.addSource(GeoJsonSource(SOURCE, TurnArrows.EMPTY)).also { added += "source $SOURCE" }
        if (style.getImage(HEAD_IMAGE) == null) style.addImage(HEAD_IMAGE, headSprite(context, ink)).also { added += "image $HEAD_IMAGE" }
        for (level in LEVELS) {
            if (style.getLayer(anchor(level)) == null) continue
            val tunnel = level == RouteLevel.TUNNEL
            val layers = listOf<Layer>(
                LineLayer(glow(level), SOURCE).withProperties(
                    PropertyFactory.lineColor(TurnArrowInk.hex(ink.glow)),
                    PropertyFactory.lineOpacity(ink.glowOpacity * if (tunnel) TUNNEL_OPACITY else 1f),
                    PropertyFactory.lineWidth(widths(GLOW_SHARE)),
                    PropertyFactory.lineBlur(widths(GLOW_SHARE * 0.45)),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                ).withFilter(filter(TurnArrows.STRETCH, level)),
                LineLayer(casing(level), SOURCE).withProperties(
                    PropertyFactory.lineColor(TurnArrowInk.hex(ink.casing)),
                    PropertyFactory.lineOpacity(if (tunnel) TUNNEL_OPACITY else 1f),
                    PropertyFactory.lineWidth(widths(CASING_SHARE)),
                    PropertyFactory.lineCap(Property.LINE_CAP_BUTT),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                ).withFilter(filter(TurnArrows.STRETCH, level)),
                // Pieces of one width over neighbouring shades: their round ends never show.
                LineLayer(body(level), SOURCE).withProperties(
                    PropertyFactory.lineColor(bodyColor(ink)),
                    PropertyFactory.lineOpacity(if (tunnel) TUNNEL_OPACITY else 1f),
                    PropertyFactory.lineWidth(widths(BODY_SHARE)),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                ).withFilter(filter(TurnArrows.PIECE, level)),
                // Flat on the map, its base on the arrow's end, turned to the route's bearing there.
                SymbolLayer(head(level), SOURCE).withProperties(
                    PropertyFactory.iconImage(HEAD_IMAGE),
                    PropertyFactory.iconSize(widths(1.0, SPRITE_W)),
                    PropertyFactory.iconRotate(Expression.get(TurnArrows.BEARING)),
                    PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                    PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                    PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP),
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.iconIgnorePlacement(true),
                    PropertyFactory.iconOpacity(if (tunnel) TUNNEL_OPACITY else 1f),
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
            val tunnel = level == RouteLevel.TUNNEL
            (style.getLayer(glow(level)) as? LineLayer)?.setProperties(
                PropertyFactory.lineColor(TurnArrowInk.hex(ink.glow)),
                PropertyFactory.lineOpacity(ink.glowOpacity * if (tunnel) TUNNEL_OPACITY else 1f),
            )
            (style.getLayer(casing(level)) as? LineLayer)?.setProperties(PropertyFactory.lineColor(TurnArrowInk.hex(ink.casing)))
            (style.getLayer(body(level)) as? LineLayer)?.setProperties(PropertyFactory.lineColor(bodyColor(ink)))
        }
    }

    /** The glow drawn or not (battery saver drops it: a blurred line). Main thread. */
    fun setGlow(style: Style, on: Boolean) {
        val v = if (on) Property.VISIBLE else Property.NONE
        for (id in GLOW_IDS) style.getLayer(id)?.let { if (it.visibility.value != v) it.setProperties(PropertyFactory.visibility(v)) }
    }

    /**
     * The head: a triangle pointing up (north before it is turned), its base on the bottom edge
     * (the anchor), in the head colour inside a rim of the casing colour as wide as the body's.
     * Drawn for a route line [SPRITE_W] wide: 1.7 of it across, 1.3 long.
     */
    fun headSprite(context: Context, ink: TurnArrowInk): Bitmap {
        val d = context.resources.displayMetrics.density
        val w = 68f
        val h = 52f
        val bmp = Bitmap.createBitmap((w * d).toInt().coerceAtLeast(17), (h * d).toInt().coerceAtLeast(13), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(bmp.width / w, bmp.height / h)
        fun paint(rgb: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (0xFF shl 24) or (rgb and 0xFFFFFF) }
        val mid = w / 2
        // The rim: as thick as the casing shows on each side of the body.
        val rim = ((CASING_SHARE - BODY_SHARE) / 2 * SPRITE_W).toFloat()
        c.drawPath(Path().apply { moveTo(mid, 0f); lineTo(w, h); lineTo(0f, h); close() }, paint(ink.casing))
        val half = kotlin.math.atan2(mid.toDouble(), h.toDouble())
        val tipY = (rim / kotlin.math.sin(half)).toFloat()
        val baseY = h - rim
        val halfW = mid * (baseY - tipY) / h
        val fill = paint(ink.head)
        c.drawPath(Path().apply { moveTo(mid, tipY); lineTo(mid + halfW, baseY); lineTo(mid - halfW, baseY); close() }, fill)
        // The body runs on into the head, so no rim crosses it at the base.
        val body = (BODY_SHARE / 2 * SPRITE_W).toFloat()
        c.drawRect(mid - body, baseY - 2 * rim, mid + body, h, fill)
        return bmp
    }
}

/**
 * Draws the turn arrow for the next maneuver (map/TurnArrows) on [map]: new data only when the
 * arrow changes (a new turn ahead, a new route), never per fix. A new arrow grows along the
 * route from its tail to its head in [GROW_MS], once ([show] with animate); then it stays as it
 * is: nothing runs, nothing is sent, until the next one. The same arrow for the next turn (the
 * car passed the first of two turns drawn as one) is not grown again. One per map controller,
 * main thread.
 */
class TurnArrowDrawer(private val map: MapController) {
    private var plan: TurnArrowPlan? = null
    private var head = -1

    /**
     * [plan]'s arrow for maneuver [target] (-1, or no plan: none). Grown in frames at most [fps]
     * a second when [animate] (motion allowed, not battery saver) and it is a new arrow; else
     * drawn at once. Suspends while it grows; cancelling it is safe (the next call draws its own).
     */
    suspend fun show(plan: TurnArrowPlan?, target: Int, animate: Boolean, fps: Int = FPS) {
        val arrow = if (plan != null && target >= 0) TurnArrows.arrow(plan, target) else null
        val same = arrow != null && plan === this.plan && arrow.head == head
        this.plan = plan
        head = arrow?.head ?: -1
        if (plan == null || arrow == null) {
            map.setRuntimeSource(TurnArrowLayers.SOURCE, TurnArrows.EMPTY)
            return
        }
        val whole = TurnArrows.geoJson(plan, arrow)
        if (animate && !same) {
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
    fun place(plan: TurnArrowPlan?, target: Int) {
        val arrow = if (plan != null && target >= 0) TurnArrows.arrow(plan, target) else null
        this.plan = plan
        head = arrow?.head ?: -1
        map.setRuntimeSource(TurnArrowLayers.SOURCE, if (plan != null && arrow != null) TurnArrows.geoJson(plan, arrow) else TurnArrows.EMPTY)
    }

    companion object {
        /** How long a new arrow takes to grow. */
        const val GROW_MS = 600L

        /** Its frames a second: the drive map's own cap (map/FrameCap). */
        const val FPS = 30
    }
}
