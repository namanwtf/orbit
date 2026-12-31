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
import org.maplibre.android.style.layers.PropertyValue
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource

/**
 * The turn arrow's map layers (map/TurnArrows, its colours and glow [TurnArrowInk], its light
 * sweep map/TurnArrowSweep): two GeoJSON sources (the arrow, the sweep), and on each of the
 * route's levels (map/RouteLevels), bottom to top, a soft shadow, the glow, the sweep's halo,
 * the edge, the core, the sweep's shine, the head and the lit head, just over the route's
 * chevrons on that level and under the part already driven:
 *
 *  - on the ground, over the ground chevrons (RouteExtras.CHEVRONS), so over the route line, its
 *    gloss and chevrons there: a flyover the route passes under covers the arrow as it covers
 *    the route;
 *  - raised, over the raised chevrons (RouteExtras.CHEVRONS_RAISED), so over the route's bridge
 *    layers: an arrow on a flyover is drawn over the deck, with the route there (and the whole
 *    arrow, when the route's levels are not known, where the whole route is drawn then);
 *  - in a tunnel, over the tunnel line, see-through like it.
 *
 * A luminous piece of the route: a near-white core [BODY_SHARE] of the route's width, so it
 * covers the route under it, in a thin edge of the route's colour ([EDGE_SHARE] across, wider
 * than the route's own casing so none of the route shows past it), in a soft glow of the route's
 * colour (its width and feather from the ink: wide at night, subtle by day), over a faint dark
 * shadow for lift. Round caps and joins. The tail fades in from fully see-through over the first
 * part (a line gradient on [TurnArrows.TAIL], every layer the same). The head is the turn card's
 * maneuver glyph's (ui/ManeuverGlyph: about 36° each side of its point): [HEAD_WIDTH] of the
 * body's width across and [HEAD_LENGTH] long, its corners rounded ([HEAD_ROUND]), its base where
 * the body ends, in the same core, edge, glow and shadow, the body's core running on into it
 * with no edge between (one outline). All widths follow the route line's own over the zoom
 * ([ROUTE_W]).
 *
 * A see-through copy of the ground and tunnel arrow ([XRAY_EDGE], [XRAY], their tails, [XRAY_HEAD])
 * goes over the 3D buildings and decks with the route's own see-through line, so a block in front
 * of the turn never hides it.
 *
 * The part driven over is cut from the arrow ([TurnArrows.cut]) and the driven grey of the route
 * (map/TrailLayers, over these layers) shows there. Added on every style load ([install]), its
 * data sent again after it like every runtime source (MapController); the colours follow the
 * route's ink ([paint], at the start and end of a trip and after a load); the glow is dropped in
 * battery saver ([setGlow], with the bridge shadows), the head then one without it.
 */
object TurnArrowLayers {
    const val SOURCE = "orbit-turn-arrow"

    /** The light sweep's source (map/TurnArrowSweep): empty but for the few frames of a sweep. */
    const val SWEEP_SOURCE = "orbit-turn-arrow-sweep"

    private const val HEAD_IMAGE = "orbit-turn-arrow-head"

    /** The head without its glow (battery saver). */
    private const val HEAD_PLAIN_IMAGE = "orbit-turn-arrow-head-plain"

    /** The head as the sweep lights it: a white core in the sweep's halo, faded in over the head. */
    private const val HEAD_LIT_IMAGE = "orbit-turn-arrow-head-lit"

    /** The head for the see-through copy: no glow, no shadow (the head's own are under it). */
    private const val XRAY_HEAD_IMAGE = "orbit-turn-arrow-xray-head"

    /** The levels, each with its own layers. */
    private val LEVELS = listOf(RouteLevel.GROUND, RouteLevel.RAISED, RouteLevel.TUNNEL)

    private fun id(level: RouteLevel, part: String) = when (level) {
        RouteLevel.GROUND -> "$SOURCE-$part"
        RouteLevel.RAISED -> "$SOURCE-raised-$part"
        RouteLevel.TUNNEL -> "$SOURCE-tunnel-$part"
    }

    fun shadowTail(level: RouteLevel) = id(level, "shadow-tail")
    fun shadow(level: RouteLevel) = id(level, "shadow")
    fun glowTail(level: RouteLevel) = id(level, "glow-tail")
    fun glow(level: RouteLevel) = id(level, "glow")
    fun flare(level: RouteLevel) = id(level, "flare")
    fun edgeTail(level: RouteLevel) = id(level, "edge-tail")
    fun edge(level: RouteLevel) = id(level, "edge")
    fun coreTail(level: RouteLevel) = id(level, "core-tail")
    fun core(level: RouteLevel) = id(level, "core")
    fun shine(level: RouteLevel) = id(level, "shine")
    fun head(level: RouteLevel) = id(level, "head")
    fun headLit(level: RouteLevel) = id(level, "head-lit")

    /** The see-through copy over the 3D buildings and decks: the edge, the core (each with its fading tail), the head. */
    const val XRAY_EDGE_TAIL = "$SOURCE-xray-edge-tail"
    const val XRAY_EDGE = "$SOURCE-xray-edge"
    const val XRAY_TAIL = "$SOURCE-xray-tail"
    const val XRAY = "$SOURCE-xray"
    const val XRAY_HEAD = "$SOURCE-xray-head"

    /** The see-through copy's opacity: stronger than the route's own see-through line (0.4), the arrow being what to follow. */
    const val XRAY_OPACITY = 0.7f

    /** Every glow layer: shown except in battery saver. */
    val GLOW_IDS: List<String> = LEVELS.flatMap { listOf(glowTail(it), glow(it)) }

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

    /** The core, its edge (outside edge to outside edge) and the shadow as shares of the route line's width. */
    const val BODY_SHARE = 1.3
    const val EDGE_SHARE = 1.55
    const val SHADOW_SHARE = 2.0
    const val SHADOW_BLUR_SHARE = 0.5

    /** The sweep: its halo (in the ink's flare, blooming past the glow), its shine down the core, as shares of the route line's width. */
    const val FLARE_SHARE = 4.2
    const val FLARE_BLUR_SHARE = 2.4
    const val FLARE_OPACITY = 1f
    const val SHINE_SHARE = 0.9
    const val SHINE_BLUR_SHARE = 0.35

    /** The head as shares of the body's width: across, long (base to tip), the rounding of its corners. */
    const val HEAD_WIDTH = 2.4
    const val HEAD_LENGTH = 1.7
    const val HEAD_ROUND = 0.3

    /** The body's width (logical pixels) at route width stop [i] ([ZOOMS]). */
    fun bodyWidth(i: Int): Double = ROUTE_W[i] * BODY_SHARE

    /** The edge's (outside edge to outside edge) at stop [i]. */
    fun edgeWidth(i: Int): Double = ROUTE_W[i] * EDGE_SHARE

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

    private fun rgba(rgb: Int, a: Float) = Expression.rgba(rgb shr 16 and 0xFF, rgb shr 8 and 0xFF, rgb and 0xFF, a)

    /** A tail's colour: [rgb] from fully see-through at its end to solid where the body goes on. */
    private fun fadeIn(rgb: Int): Expression = Expression.interpolate(
        Expression.linear(), Expression.lineProgress(),
        Expression.stop(0, rgba(rgb, 0f)),
        Expression.stop(1, rgba(rgb, 1f)),
    )

    /** The sweep's band: [rgb] rising from nothing at its ends to solid at its middle. */
    private fun band(rgb: Int): Expression = Expression.interpolate(
        Expression.linear(), Expression.lineProgress(),
        Expression.stop(0, rgba(rgb, 0f)),
        Expression.stop(0.5, rgba(rgb, 1f)),
        Expression.stop(1, rgba(rgb, 0f)),
    )

    /** A feature's number property [key] (0 when missing) times [k]. */
    private fun scaled(key: String, k: Float): Expression =
        Expression.product(Expression.coalesce(Expression.toNumber(Expression.get(key)), Expression.literal(0f)), Expression.literal(k))

    /** The head sprites, given to the style before it loads (as the route's other sprites). */
    fun addImages(builder: Style.Builder, context: Context, ink: TurnArrowInk) {
        for ((name, bmp) in sprites(context, ink)) builder.withImage(name, bmp)
    }

    private fun sprites(context: Context, ink: TurnArrowInk): List<Pair<String, Bitmap>> = listOf(
        HEAD_IMAGE to headSprite(context, ink),
        HEAD_PLAIN_IMAGE to headSprite(context, ink, glow = false),
        HEAD_LIT_IMAGE to headSprite(context, ink, lit = true),
        XRAY_HEAD_IMAGE to headSprite(context, ink, glow = false, shadow = false),
    )

    /** A line of the arrow: round joins; [round] caps (else flat, where two lines of it abut). */
    private fun line(id: String, source: String, color: String?, width: Expression, opacity: Float, round: Boolean) = LineLayer(id, source).withProperties(
        PropertyFactory.lineWidth(width),
        PropertyFactory.lineOpacity(opacity),
        PropertyFactory.lineCap(if (round) Property.LINE_CAP_ROUND else Property.LINE_CAP_BUTT),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
    ).apply { if (color != null) setProperties(PropertyFactory.lineColor(color)) }

    /** A head symbol: flat on the map, its base on the body's end, turned to the route's bearing there. */
    private fun headLayer(id: String, source: String, image: String, opacity: Expression) = SymbolLayer(id, source).withProperties(
        PropertyFactory.iconImage(image),
        PropertyFactory.iconSize(widths(BODY_SHARE, SPRITE_BODY)),
        PropertyFactory.iconRotate(Expression.get(TurnArrows.BEARING)),
        PropertyFactory.iconAnchor(Property.ICON_ANCHOR_CENTER),
        PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
        PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP),
        PropertyFactory.iconAllowOverlap(true),
        PropertyFactory.iconIgnorePlacement(true),
        PropertyFactory.iconOpacity(opacity),
    )

    /** Adds the sources and layers to a freshly loaded [style] (a no-op for those already there). */
    fun install(style: Style, ink: TurnArrowInk, context: Context) {
        val added = ArrayList<String>()
        for (src in listOf(SOURCE, SWEEP_SOURCE)) {
            if (style.getSource(src) == null) {
                style.addSource(GeoJsonSource(src, TurnArrows.EMPTY, GeoJsonOptions().withLineMetrics(true)))
                added += "source $src"
            }
        }
        for ((name, bmp) in sprites(context, ink)) if (style.getImage(name) == null) style.addImage(name, bmp).also { added += "image $name" }
        val tail = TurnArrows.TAIL
        val body = TurnArrows.STRETCH
        val bandKind = TurnArrowSweep.BAND
        for (level in LEVELS) {
            if (style.getLayer(anchor(level)) == null) continue
            val see = if (level == RouteLevel.TUNNEL) TUNNEL_OPACITY else 1f
            val shadowW = widths(SHADOW_SHARE)
            val shadowBlur = widths(SHADOW_BLUR_SHARE)
            val glowW = widths(ink.glowShare)
            val glowBlur = widths(ink.glowBlurShare)
            val layers = listOf<Layer>(
                // Each part's tail: flat at the body's end, round (and see-through) at the arrow's.
                line(shadowTail(level), SOURCE, null, shadowW, ink.shadowOpacity * see, round = true)
                    .withProperties(PropertyFactory.lineGradient(fadeIn(ink.shadow)), PropertyFactory.lineBlur(shadowBlur))
                    .withFilter(filter(tail, level)),
                line(shadow(level), SOURCE, TurnArrowInk.hex(ink.shadow), shadowW, ink.shadowOpacity * see, round = false)
                    .withProperties(PropertyFactory.lineBlur(shadowBlur))
                    .withFilter(filter(body, level)),
                line(glowTail(level), SOURCE, null, glowW, ink.glowOpacity * see, round = true)
                    .withProperties(PropertyFactory.lineGradient(fadeIn(ink.glow)), PropertyFactory.lineBlur(glowBlur))
                    .withFilter(filter(tail, level)),
                line(glow(level), SOURCE, TurnArrowInk.hex(ink.glow), glowW, ink.glowOpacity * see, round = false)
                    .withProperties(PropertyFactory.lineBlur(glowBlur))
                    .withFilter(filter(body, level)),
                // The sweep's halo, flaring the glow as the light passes.
                line(flare(level), SWEEP_SOURCE, null, widths(FLARE_SHARE), 1f, round = false)
                    .withProperties(
                        PropertyFactory.lineGradient(band(ink.flare)),
                        PropertyFactory.lineBlur(widths(FLARE_BLUR_SHARE)),
                        PropertyFactory.lineOpacity(scaled(TurnArrowSweep.OPACITY, FLARE_OPACITY * see)),
                    )
                    .withFilter(filter(bandKind, level)),
                line(edgeTail(level), SOURCE, null, widths(EDGE_SHARE), see, round = true)
                    .withProperties(PropertyFactory.lineGradient(fadeIn(ink.edge)))
                    .withFilter(filter(tail, level)),
                line(edge(level), SOURCE, TurnArrowInk.hex(ink.edge), widths(EDGE_SHARE), see, round = false)
                    .withFilter(filter(body, level)),
                line(coreTail(level), SOURCE, null, widths(BODY_SHARE), see, round = true)
                    .withProperties(PropertyFactory.lineGradient(fadeIn(ink.core)))
                    .withFilter(filter(tail, level)),
                line(core(level), SOURCE, TurnArrowInk.hex(ink.core), widths(BODY_SHARE), see, round = false)
                    .withFilter(filter(body, level)),
                // The sweep's shine down the core.
                line(shine(level), SWEEP_SOURCE, null, widths(SHINE_SHARE), 1f, round = false)
                    .withProperties(
                        PropertyFactory.lineGradient(band(ink.shine)),
                        PropertyFactory.lineBlur(widths(SHINE_BLUR_SHARE)),
                        PropertyFactory.lineOpacity(scaled(TurnArrowSweep.OPACITY, see)),
                    )
                    .withFilter(filter(bandKind, level)),
                headLayer(head(level), SOURCE, HEAD_IMAGE, Expression.literal(see)).withFilter(filter(TurnArrows.HEAD, level)),
                headLayer(headLit(level), SWEEP_SOURCE, HEAD_LIT_IMAGE, scaled(TurnArrowSweep.LIT, see)).withFilter(filter(TurnArrows.HEAD, level)),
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
        // The see-through copy of the arrow on the ground and in a tunnel, just over the route's own
        // see-through line (over the 3D buildings and the decks, under the raised level): a block
        // or a deck in front of the turn shows the arrow through it, as it shows the route; where
        // nothing covers it, it lies on the arrow's own colours and does not show.
        if (style.getLayer(OrbitStyle.ROUTE_XRAY) != null) {
            val under = """["in",["get","${TurnArrows.LEVEL}"],["literal",["${RouteLevel.GROUND.code}","${RouteLevel.TUNNEL.code}"]]]"""
            fun xray(kind: String) = Expression.Converter.convert("""["all",["==",["get","${TurnArrows.KIND}"],"$kind"],$under]""")
            val copies = listOf<Layer>(
                line(XRAY_EDGE_TAIL, SOURCE, null, widths(EDGE_SHARE), XRAY_OPACITY, round = true)
                    .withProperties(PropertyFactory.lineGradient(fadeIn(ink.edge))).withFilter(xray(tail)),
                line(XRAY_EDGE, SOURCE, TurnArrowInk.hex(ink.edge), widths(EDGE_SHARE), XRAY_OPACITY, round = false).withFilter(xray(body)),
                line(XRAY_TAIL, SOURCE, null, widths(BODY_SHARE), XRAY_OPACITY, round = true)
                    .withProperties(PropertyFactory.lineGradient(fadeIn(ink.core))).withFilter(xray(tail)),
                line(XRAY, SOURCE, TurnArrowInk.hex(ink.core), widths(BODY_SHARE), XRAY_OPACITY, round = false).withFilter(xray(body)),
                headLayer(XRAY_HEAD, SOURCE, XRAY_HEAD_IMAGE, Expression.literal(XRAY_OPACITY)).withFilter(xray(TurnArrows.HEAD)),
            )
            var below = OrbitStyle.ROUTE_XRAY
            for (layer in copies) {
                layer.minZoom = MIN_ZOOM
                if (style.getLayer(layer.id) == null) {
                    style.addLayerAbove(layer, below)
                    added += "layer ${layer.id}"
                }
                below = layer.id
            }
        }
        MapTrace.record("turn-arrow") { added.joinToString(", ").ifEmpty { "already there" } }
    }

    /** The arrow in [ink]'s colours and glow (the route's colour changed: a trip started or ended, another style). Main thread. */
    fun paint(style: Style, ink: TurnArrowInk, context: Context) {
        for ((name, bmp) in sprites(context, ink)) style.addImage(name, bmp)
        for (level in LEVELS) {
            val see = if (level == RouteLevel.TUNNEL) TUNNEL_OPACITY else 1f
            val glowLook = arrayOf<PropertyValue<*>>(
                PropertyFactory.lineOpacity(ink.glowOpacity * see),
                PropertyFactory.lineWidth(widths(ink.glowShare)),
                PropertyFactory.lineBlur(widths(ink.glowBlurShare)),
            )
            (style.getLayer(shadowTail(level)) as? LineLayer)?.setProperties(PropertyFactory.lineGradient(fadeIn(ink.shadow)))
            (style.getLayer(shadow(level)) as? LineLayer)?.setProperties(PropertyFactory.lineColor(TurnArrowInk.hex(ink.shadow)))
            (style.getLayer(glowTail(level)) as? LineLayer)?.setProperties(PropertyFactory.lineGradient(fadeIn(ink.glow)), *glowLook)
            (style.getLayer(glow(level)) as? LineLayer)?.setProperties(PropertyFactory.lineColor(TurnArrowInk.hex(ink.glow)), *glowLook)
            (style.getLayer(flare(level)) as? LineLayer)?.setProperties(PropertyFactory.lineGradient(band(ink.flare)))
            (style.getLayer(edgeTail(level)) as? LineLayer)?.setProperties(PropertyFactory.lineGradient(fadeIn(ink.edge)))
            (style.getLayer(edge(level)) as? LineLayer)?.setProperties(PropertyFactory.lineColor(TurnArrowInk.hex(ink.edge)))
            (style.getLayer(coreTail(level)) as? LineLayer)?.setProperties(PropertyFactory.lineGradient(fadeIn(ink.core)))
            (style.getLayer(core(level)) as? LineLayer)?.setProperties(PropertyFactory.lineColor(TurnArrowInk.hex(ink.core)))
            (style.getLayer(shine(level)) as? LineLayer)?.setProperties(PropertyFactory.lineGradient(band(ink.shine)))
        }
        (style.getLayer(XRAY_EDGE_TAIL) as? LineLayer)?.setProperties(PropertyFactory.lineGradient(fadeIn(ink.edge)))
        (style.getLayer(XRAY_EDGE) as? LineLayer)?.setProperties(PropertyFactory.lineColor(TurnArrowInk.hex(ink.edge)))
        (style.getLayer(XRAY_TAIL) as? LineLayer)?.setProperties(PropertyFactory.lineGradient(fadeIn(ink.core)))
        (style.getLayer(XRAY) as? LineLayer)?.setProperties(PropertyFactory.lineColor(TurnArrowInk.hex(ink.core)))
    }

    /** The glow drawn or not (battery saver drops it: a blurred line; the head then the one without it). Main thread. */
    fun setGlow(style: Style, on: Boolean) {
        val v = if (on) Property.VISIBLE else Property.NONE
        for (id in GLOW_IDS) style.getLayer(id)?.let { if (it.visibility.value != v) it.setProperties(PropertyFactory.visibility(v)) }
        val image = if (on) HEAD_IMAGE else HEAD_PLAIN_IMAGE
        for (level in LEVELS) (style.getLayer(head(level)) as? SymbolLayer)?.let { if (it.iconImage.value != image) it.setProperties(PropertyFactory.iconImage(image)) }
    }

    /**
     * The head, pointing up (north before it is turned), drawn for a body [SPRITE_BODY] wide:
     * a triangle [HEAD_WIDTH] of it across and [HEAD_LENGTH] long with corners rounded by
     * [HEAD_ROUND] of it (round joins, as the glyph's strokes), in the core colour, inside the
     * edge as wide as the body's, in the soft glow ([glow]) over the faint shadow ([shadow]), as
     * the body's layers. The centre of its base is the sprite's centre (the anchor: the body's
     * end, and what it turns about); below the base the body's core runs on through the edge, so
     * the body and head are one outline, and no glow or shadow is drawn there (the body's own are
     * under it). [lit]: the head as the sweep lights it instead, a white core in the sweep's halo.
     */
    fun headSprite(context: Context, ink: TurnArrowInk, glow: Boolean = true, shadow: Boolean = true, lit: Boolean = false): Bitmap {
        val d = context.resources.displayMetrics.density
        val b = SPRITE_BODY.toFloat()
        val route = b / BODY_SHARE.toFloat()
        val edgeSide = ((EDGE_SHARE - BODY_SHARE) / 2).toFloat() * route
        val shadowSide = ((SHADOW_SHARE - EDGE_SHARE) / 2).toFloat() * route
        val shadowBlur = (SHADOW_BLUR_SHARE.toFloat() * route).coerceAtLeast(1f)
        // A blurred line's feather runs over its blur inside its width: the halo is half strength
        // about half a blur in from its outside edge, so the head's is grown to there and blurred.
        fun haloGrow(share: Double, blurShare: Double) = (((share - blurShare) / 2 - BODY_SHARE / 2).coerceAtLeast(0.0) * route).toFloat()
        fun haloBlur(blurShare: Double) = (blurShare / 2 * route).toFloat().coerceAtLeast(1f)
        val glowGrow = if (lit) haloGrow(FLARE_SHARE, FLARE_BLUR_SHARE) else haloGrow(ink.glowShare, ink.glowBlurShare)
        val glowBlur = if (lit) haloBlur(FLARE_BLUR_SHARE) else haloBlur(ink.glowBlurShare)
        val halfW = (HEAD_WIDTH * b / 2).toFloat()
        val len = (HEAD_LENGTH * b).toFloat()
        val round = (HEAD_ROUND * b).toFloat()
        val margin = maxOf(edgeSide + shadowSide + 2 * shadowBlur, glowGrow + 2 * glowBlur) + 1f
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
        fun soft(rgb: Int, opacity: Float, by: Float, blur: Float) {
            c.save()
            c.clipOutRect(-(halfW + margin), 0f, halfW + margin, h / 2)
            c.drawPath(core, grown(rgb, (opacity * 255).toInt().coerceIn(0, 255), by).apply { maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL) })
            c.restore()
        }
        if (lit) {
            soft(ink.flare, FLARE_OPACITY, round + glowGrow, glowBlur)
            c.drawPath(core, grown(ink.shine, 0xFF, round))
            c.drawRect(-b / 2, -round, b / 2, 0.75f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (0xFF shl 24) or (ink.shine and 0xFFFFFF) })
            return bmp
        }
        if (shadow) soft(ink.shadow, ink.shadowOpacity, round + edgeSide + shadowSide, shadowBlur)
        if (glow) soft(ink.glow, ink.glowOpacity, round + glowGrow, glowBlur)
        c.drawPath(core, grown(ink.edge, 0xFF, round + edgeSide))
        c.drawPath(core, grown(ink.core, 0xFF, round))
        c.drawRect(-b / 2, -round, b / 2, edgeSide + 0.75f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (0xFF shl 24) or (ink.core and 0xFFFFFF) })
        return bmp
    }
}

/**
 * Draws the turn arrow for the next maneuver (map/TurnArrows) on [map]: new data only when the
 * arrow changes (a new turn ahead, a new route) or the car's cut on it moves a step
 * ([TurnArrows.cut]: a few times per turn, while the car is on the arrow). A new arrow grows
 * along the route from its tail to its head in [GROW_MS], once ([show] with animate); then it
 * stays as it is: nothing runs until the next change. The same arrow for the next turn (the car
 * passed the first of two turns drawn as one) is not grown again. Its light sweep runs at most
 * twice per arrow ([sweep], map/TurnArrowSweep), each a short burst of ready frames on the
 * sweep's own source. One per map controller, main thread.
 */
class TurnArrowDrawer(private val map: MapController) {
    private var plan: TurnArrowPlan? = null
    private var head = -1
    private val sweeps = TurnArrowSweep()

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

    /**
     * The light sweep for [plan]'s arrow at maneuver [target], the turn [toTurn] metres ahead and
     * the car's cut at [from]: when the schedule asks for one ([TurnArrowSweep.next]: as the arrow
     * shows, after its grow, and once when the turn is near) and [animate] (motion allowed, not
     * battery saver), [TurnArrowSweep.SWEEP_MS] of ready frames, then the sweep's source empty
     * again. Suspends while it runs; cancelling it leaves the source empty.
     */
    suspend fun sweep(plan: TurnArrowPlan?, target: Int, toTurn: Double, from: Double, animate: Boolean, fps: Int = FPS) {
        val arrow = if (plan != null && target >= 0) TurnArrows.arrow(plan, target) else null
        val shot = sweeps.next(plan, arrow?.head ?: -1, toTurn)
        if (shot == TurnArrowSweep.Shot.NONE || !animate || plan == null || arrow == null) return
        if (shot == TurnArrowSweep.Shot.APPEAR) delay(GROW_MS)
        val frames = TurnArrowSweep.frames(plan, arrow, from, TurnArrows.frameCount(TurnArrowSweep.SWEEP_MS, fps) + 1)
        val gap = 1000L / fps.coerceAtLeast(1)
        try {
            for (i in 0 until frames.size - 1) {
                map.sendRuntimeFrame(TurnArrowLayers.SWEEP_SOURCE, frames[i])
                delay(gap)
            }
        } finally {
            map.setRuntimeSource(TurnArrowLayers.SWEEP_SOURCE, TurnArrows.EMPTY)
        }
    }

    /** As [show], drawn at once and never swept (the car screen). */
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
