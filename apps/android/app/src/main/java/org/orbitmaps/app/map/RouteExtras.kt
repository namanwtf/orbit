package org.orbitmaps.app.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.ui.graphics.toArgb
import org.maplibre.android.maps.ImageContent
import org.maplibre.android.maps.ImageStretches
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.TransitionOptions
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.ui.theme.DayColors
import org.orbitmaps.app.ui.theme.NightColors
import java.util.Locale

/**
 * Route layers for navigation and the overview, added to the style at
 * runtime next to the route ([OrbitStyle.ROUTE]) without touching the
 * exported style or its layer plan:
 *
 *  - direction chevrons along the route (a symbol layer with line placement
 *    on the route's own source, Orbit's chevron sprite, spaced along it):
 *    [CHEVRONS] on the route's ground level, [CHEVRONS_RAISED] on its raised
 *    level (map/RouteLevels: along the whole line or a stretch, never a
 *    coloured piece), so a flyover the route passes under covers its
 *    chevrons too and a flyover it rides shows them on the deck;
 *  - the part already driven, in a faded grey ([TravelledTrail]), over the
 *    route and its chevrons so the driven tail reads as a quiet trace and the
 *    eye tracks the bright line ahead,
 *    ending right under the car ([TRAVELLED]: every cell of the route,
 *    sent once per route, map/RouteTrail; per level [TRAVELLED] on the
 *    ground, [TRAVELLED_RAISED] over the bridges, [TRAVELLED_TUNNEL] dimmed
 *    in the tunnels, each with the slots of map/TrailLayers that draw
 *    the car's cell and the cells beside it, and the see-through line's over its own);
 *  - while navigating, the expected-speed colours as a thin band down the
 *    middle of the route's one colour ([SPEED_BAND], [SPEED_BAND_PIECES] on the
 *    ground, [SPEED_BAND_RAISED], [SPEED_BAND_BRIDGE] over the bridges,
 *    [SPEED_BAND_TUNNEL] dimmed like the tunnel line; hidden
 *    on the route preview, where the whole line is in those colours; switched
 *    by MapController with the navigation map mode, never per frame); the
 *    driven part greys it with the route;
 *  - the thin straight line from the car to the destination ([CROW_FLY],
 *    updated once per fix; dashed and faint, a guide that never reads as a
 *    second route): a guide over the map, never hidden by it, so
 *    it is drawn over the 3D buildings and the flyover decks, just over
 *    the see-through route ([CROW_FLY_OVER]) and under the rest of the
 *    route's raised level, the labels, the destination pin and the puck;
 *  - the dotted link from a car apart from the route to where the route
 *    ahead starts ([ROUTE_LINK], nav/RouteLink: after a reroute from a car
 *    park, say), in the route's blue under the route, updated once per fix
 *    while it shows and faded out ([RouteLinkDrawer]) once the car is on it;
 *  - a destination pin while navigating ([PIN], over the destination dot and the
 *    stop discs); on a stop (the next one, while a trip has stops) it carries
 *    that stop's number in its head ([pinNumbered], map/StopMarkers.place);
 *  - in the route preview, a time badge on each other route option
 *    ([RouteBadges]: "+3 min" against the selected one), set with the routes.
 *
 * Each has its own GeoJSON source, set through [MapController.setRuntimeSource]
 * like the controller's own: recorded, sent through the map gate, and applied
 * again after a style reload ([install] runs on every load, before the data
 * goes back in). Nothing animates: a source changes only when its data does;
 * the split under the car moves a filter per cell and a paint property per
 * frame (MapController.trailFrame).
 */
object RouteExtras {
    const val CHEVRONS = "orbit-route-chevrons"
    const val CHEVRONS_RAISED = "orbit-route-raised-chevrons"
    const val TRAVELLED = "orbit-route-travelled"
    const val TRAVELLED_RAISED = "orbit-route-raised-travelled"
    const val TRAVELLED_TUNNEL = "orbit-route-tunnel-travelled"
    const val CROW_FLY = "orbit-crow-fly"
    const val PIN = "orbit-destination-pin"
    const val ROUTE_LINK = "orbit-route-link"
    const val SPEED_BAND = "orbit-route-speed"
    const val SPEED_BAND_PIECES = "orbit-route-pieces-speed"
    const val SPEED_BAND_RAISED = "orbit-route-raised-speed"
    const val SPEED_BAND_BRIDGE = "orbit-route-bridge-speed"
    const val SPEED_BAND_TUNNEL = "orbit-route-tunnel-speed"

    /** The speed band's whole-line layers, given the route's speed gradient (MapController). */
    val SPEED_BAND_WHOLE: List<String> = listOf(SPEED_BAND, SPEED_BAND_RAISED)

    /** Every speed band layer: shown only while the route is drawn in its one colour (navigating). */
    val SPEED_BAND_IDS: List<String> = listOf(SPEED_BAND, SPEED_BAND_PIECES, SPEED_BAND_RAISED, SPEED_BAND_BRIDGE, SPEED_BAND_TUNNEL)

    /** The straight line's look: thin, dashed and faint (a guide, not a second route). */
    const val CROW_FLY_WIDTH = 1.5f
    const val CROW_FLY_OPACITY = 0.5f
    val CROW_FLY_DASH: Array<Float> = arrayOf(2f, 2f)

    /**
     * [CROW_FLY] goes just over this layer: the see-through route, the first
     * layer of the route's raised level, over the 3D buildings and the
     * flyover decks. Over it rather than under it: an in-place source change
     * (map/StylePlan) adds a re-pointed map layer just under the next layer
     * of the composed order, which for the last layer under the raised level
     * is this one, so a line just under it would end up under the buildings
     * again; nothing from the map is ever added over it. The see-through
     * route is faint and thin, so the line over it hides next to nothing.
     */
    const val CROW_FLY_OVER = OrbitStyle.ROUTE_XRAY

    /** [CROW_FLY] goes under this layer (the route's ground casing) in a style without [CROW_FLY_OVER]. */
    const val CROW_FLY_UNDER = "${OrbitStyle.ROUTE}-casing"

    /** The speed band's opacity: the colours read, the route's own colour still frames them. */
    const val SPEED_BAND_OPACITY = 0.95f

    /** The chevrons' opacity. */
    const val CHEVRON_OPACITY = 0.9f

    /** The link's opacity while it shows; it fades to none over [LINK_FADE_MS]. */
    const val LINK_OPACITY = 0.9f
    const val LINK_FADE_MS = 450L
    private const val CHEVRON_IMAGE = "orbit-route-chevron"
    private const val PIN_IMAGE = "orbit-destination-pin-image"
    private const val PIN_NUMBERED = "orbit-destination-pin-image-"
    /** The time badge's pill image ([badge]), added on each style load by [install]. */
    const val BADGE_IMAGE = "orbit-route-badge-image"

    /** What each source holds in a fresh style (the controller sends nothing more for it after a load). */
    const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

    /** Grey of the driven part, as the trip rail's driven part (night) and a lighter one by day. */
    fun travelledColor(theme: MapTheme): String = if (theme == MapTheme.NIGHT) "#4b5563" else "#9ca3af"

    /** The theme's route blue (OrbitColors.accent, the route's own colour) as #rrggbb: the link to the route. */
    fun linkColor(theme: MapTheme): String =
        hex((if (theme == MapTheme.NIGHT) NightColors else DayColors).accent.toArgb())

    /** The theme's destination colour (OrbitColors.destination) as #rrggbb. */
    fun destinationColor(theme: MapTheme): String =
        hex((if (theme == MapTheme.NIGHT) NightColors else DayColors).destination.toArgb())

    /**
     * The chevron and the theme's pin, given to the style before it loads
     * ([Style.Builder.withImage]), like the puck's: added to the loaded style
     * they would be one more change to it right after the load. The time
     * badge's stretchable pill goes in with [install] instead: MapLibre (13.8)
     * keeps the stretch zones and content box given to the builder but adds
     * its images to the loaded style without them, so the pill would be scaled
     * whole round the text (a squashed, blurred oval; map/LaneLayers' panels too).
     */
    fun addImages(builder: Style.Builder, context: Context, theme: MapTheme) {
        builder.withImage(CHEVRON_IMAGE, chevron(context))
        builder.withImage(PIN_IMAGE, pin(context, destinationColor(theme)))
        for (n in 1..StopMarkers.MAX_NUMBER) builder.withImage(PIN_NUMBERED + n, pinNumbered(context, destinationColor(theme), n))
    }

    /**
     * Adds the sources and layers to a freshly loaded [style] (a no-op for
     * those already there; the images too, normally given by [addImages]),
     * and the time badge's pill with its stretch zones and content box
     * ([Style.addImage] keeps them; each load, so a theme's style gets its own
     * pill). The badge source is still empty then, so no badge is drawn before
     * its pill is there. Each source starts as [EMPTY], as the controller expects.
     */
    fun install(style: Style, theme: MapTheme, context: Context) {
        val added = ArrayList<String>()
        // The driven part's cells carry line metrics: the car's cell is drawn with a line gradient.
        if (style.getSource(TRAVELLED) == null) style.addSource(GeoJsonSource(TRAVELLED, EMPTY, GeoJsonOptions().withLineMetrics(true))).also { added += "source $TRAVELLED" }
        for (id in listOf(CROW_FLY, PIN, ROUTE_LINK, RouteBadges.SOURCE)) if (style.getSource(id) == null) style.addSource(GeoJsonSource(id, EMPTY)).also { added += "source $id" }
        if (style.getImage(CHEVRON_IMAGE) == null) style.addImage(CHEVRON_IMAGE, chevron(context)).also { added += "image $CHEVRON_IMAGE" }
        if (style.getImage(PIN_IMAGE) == null) style.addImage(PIN_IMAGE, pin(context, destinationColor(theme))).also { added += "image $PIN_IMAGE" }
        for (n in 1..StopMarkers.MAX_NUMBER) {
            if (style.getImage(PIN_NUMBERED + n) == null) style.addImage(PIN_NUMBERED + n, pinNumbered(context, destinationColor(theme), n)).also { added += "image $PIN_NUMBERED$n" }
        }
        if (style.getImage(BADGE_IMAGE) == null) {
            val b = badge(context, theme)
            style.addImage(BADGE_IMAGE, b.bitmap, b.stretchX, b.stretchY, b.content)
            added += "image $BADGE_IMAGE"
        }
        val routeWidth = Expression.interpolate(
            Expression.exponential(1.5f), Expression.zoom(),
            Expression.stop(10, 4f), Expression.stop(15, 12f), Expression.stop(18, 31f),
        )
        // Over the 3D buildings and decks (a block in front of it never hides it), under the raised
        // route, which is drawn over it where they meet ([CROW_FLY_OVER]; else under the casing).
        add(style, LineLayer(CROW_FLY, CROW_FLY).withProperties(
            PropertyFactory.lineColor(destinationColor(theme)),
            PropertyFactory.lineWidth(CROW_FLY_WIDTH),
            PropertyFactory.lineOpacity(CROW_FLY_OPACITY),
            PropertyFactory.lineDasharray(CROW_FLY_DASH),
            PropertyFactory.lineCap(Property.LINE_CAP_BUTT),
        ), above = CROW_FLY_OVER, below = CROW_FLY_UNDER, added = added)
        // Round dots in the route's blue, under its casing so the link ends beneath the route. Its
        // opacity eases (a paint transition), so taking it away fades it rather than cutting it.
        add(style, LineLayer(ROUTE_LINK, ROUTE_LINK).withProperties(
            PropertyFactory.lineColor(linkColor(theme)),
            PropertyFactory.lineWidth(
                Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(12, 2.5f), Expression.stop(16, 4f), Expression.stop(18, 6f)),
            ),
            PropertyFactory.lineDasharray(arrayOf(0f, 2f)),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            PropertyFactory.lineOpacity(LINK_OPACITY),
        ).apply { lineOpacityTransition = TransitionOptions(LINK_FADE_MS, 0) }, below = "${OrbitStyle.ROUTE}-casing", added = added)
        // Above the gloss sheen (so chevrons stay crisp) and below the driven part (so the
        // driven grey hides them). Fewer, smaller, thinner, further-spaced than before:
        // a calmer, less busy ribbon. One layer per level the route has chevrons on.
        fun chevrons(id: String, level: RouteLevel) = SymbolLayer(id, OrbitStyle.ROUTE).withProperties(
            PropertyFactory.symbolPlacement(Property.SYMBOL_PLACEMENT_LINE),
            PropertyFactory.symbolSpacing(92f),
            PropertyFactory.iconImage(CHEVRON_IMAGE),
            PropertyFactory.iconSize(
                Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(11, 0.32f), Expression.stop(15, 0.58f), Expression.stop(18, 1.05f)),
            ),
            PropertyFactory.iconOpacity(CHEVRON_OPACITY),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
            PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP),
        ).withFilter(Expression.Converter.convert(OrbitStyle.lineOn(level).toString())).apply { minZoom = 11f }
        // Over the chevrons, covering the route's one colour whole, but faded ([TravelledTrail]) so the
        // driven tail reads as a quiet trace, not a solid band: the live colour shows through faintly.
        // Nothing until the trip (map/TrailLayers sets the filters).
        fun travelled(id: String, level: RouteLevel) = LineLayer(id, TRAVELLED).withProperties(
            PropertyFactory.lineColor(travelledColor(theme)),
            PropertyFactory.lineWidth(routeWidth),
            PropertyFactory.lineOpacity(TravelledTrail.opacity(level)),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ).apply {
            // In a tunnel: flat ends, and as dimmed as the tunnel line it greys out ([TravelledTrail.opacity]).
            if (level == RouteLevel.TUNNEL) setProperties(PropertyFactory.lineCap(Property.LINE_CAP_BUTT))
        }
        val none = TrailLayers.gradient(TrailGradient.grey(null, 0.0, 0))
        // The driven cells, then the slots over them (the car's cell grey up to the car, a line gradient; cells beside it).
        fun driven(level: RouteLevel, above: String) {
            add(style, travelled(TrailLayers.done(level), level).withFilter(Expression.Converter.convert(TrailLayers.doneFilter(level, 0).toString())), above = above, added = added)
            var under = TrailLayers.done(level)
            for (s in 0 until TrailPlan.SLOTS) {
                val id = TrailLayers.slot(level, s)
                add(
                    style,
                    travelled(id, level).withProperties(PropertyFactory.lineGradient(none))
                        .withFilter(Expression.Converter.convert(TrailLayers.slotFilter(level, -1).toString())),
                    above = under, added = added,
                )
                under = id
            }
        }
        // The speed band: about a third of the route's width down its middle, over the route's one colour,
        // under its gloss, chevrons and driven part. Hidden until a trip draws the route in one colour.
        val bandWidth = Expression.interpolate(
            Expression.exponential(1.5f), Expression.zoom(),
            Expression.stop(10, 1.4f), Expression.stop(15, 3.8f), Expression.stop(18, 10f),
        )
        fun band(id: String, filter: org.json.JSONArray, pieces: Boolean) = LineLayer(id, OrbitStyle.ROUTE).withProperties(
            PropertyFactory.lineWidth(bandWidth),
            PropertyFactory.lineOpacity(SPEED_BAND_OPACITY),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            PropertyFactory.visibility(Property.NONE),
        ).withFilter(Expression.Converter.convert(filter.toString())).apply {
            if (pieces) setProperties(PropertyFactory.lineColor(Expression.Converter.convert(OrbitStyle.PIECE_COLOR)))
        }
        add(style, band(SPEED_BAND, OrbitStyle.on(RouteLevel.GROUND, RouteLevels.WHOLE), pieces = false), above = OrbitStyle.ROUTE_PIECES, added = added)
        add(style, band(SPEED_BAND_PIECES, OrbitStyle.on(RouteLevel.GROUND, RouteLevels.PIECE), pieces = true), above = SPEED_BAND, added = added)
        add(style, band(SPEED_BAND_RAISED, OrbitStyle.on(RouteLevel.RAISED, RouteLevels.WHOLE), pieces = false), above = OrbitStyle.ROUTE_BRIDGE, added = added)
        add(style, band(SPEED_BAND_BRIDGE, OrbitStyle.on(RouteLevel.RAISED, RouteLevels.PIECE), pieces = true), above = SPEED_BAND_RAISED, added = added)
        add(style, chevrons(CHEVRONS, RouteLevel.GROUND), above = OrbitStyle.ROUTE_SHEEN, added = added)
        driven(RouteLevel.GROUND, above = CHEVRONS)
        add(style, chevrons(CHEVRONS_RAISED, RouteLevel.RAISED), above = OrbitStyle.ROUTE_BRIDGE_SHEEN, added = added)
        driven(RouteLevel.RAISED, above = CHEVRONS_RAISED)
        driven(RouteLevel.TUNNEL, above = OrbitStyle.ROUTE_TUNNEL)
        // In a tunnel: dimmed like the tunnel line it sits on, flat ends; added after the tunnel's
        // driven part, so it goes just over the tunnel line and under that grey.
        add(
            style,
            band(SPEED_BAND_TUNNEL, OrbitStyle.on(RouteLevel.TUNNEL, RouteLevels.STRETCH), pieces = true).withProperties(
                PropertyFactory.lineCap(Property.LINE_CAP_BUTT),
                PropertyFactory.lineOpacity(OrbitStyle.TUNNEL_OPACITY.toFloat()),
            ),
            above = OrbitStyle.ROUTE_TUNNEL, added = added,
        )
        // The see-through line in the car's cell, from the car on, as faint as its own stretches.
        for (s in 0 until TrailPlan.SLOTS) {
            add(
                style,
                LineLayer(TrailLayers.xraySlot(s), TRAVELLED).withProperties(
                    PropertyFactory.lineGradient(none),
                    PropertyFactory.lineWidth(
                        Expression.interpolate(Expression.exponential(1.5f), Expression.zoom(), Expression.stop(10, 1.6f), Expression.stop(15, 4.4f), Expression.stop(18, 11.6f)),
                    ),
                    PropertyFactory.lineOpacity(0.4f),
                    PropertyFactory.lineCap(Property.LINE_CAP_BUTT),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                ).withFilter(Expression.Converter.convert(TrailLayers.xraySlotFilter(-1).toString())),
                above = OrbitStyle.ROUTE_XRAY, added = added,
            )
        }
        // The plain pin, or with the number of the stop it stands on (feature property "n", set with the data).
        add(style, SymbolLayer(PIN, PIN).withProperties(
            PropertyFactory.iconImage(
                Expression.switchCase(
                    Expression.has(StopMarkers.NUMBER),
                    Expression.concat(Expression.literal(PIN_NUMBERED), Expression.toString(Expression.get(StopMarkers.NUMBER))),
                    Expression.literal(PIN_IMAGE),
                ),
            ),
            PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        ), below = OrbitStyle.PUCK, added = added)
        // The other route options' time badges (route preview): a pill round the text, over the
        // routes and the labels, under the pin and the puck. A tap on one is a tap on its line.
        add(style, SymbolLayer(RouteBadges.SOURCE, RouteBadges.SOURCE).withProperties(
            PropertyFactory.textField(Expression.get(RouteBadges.TEXT)),
            PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
            PropertyFactory.textSize(BadgePill.TEXT_SIZE),
            PropertyFactory.textColor(if (theme == MapTheme.NIGHT) "#e5e7eb" else "#111827"),
            PropertyFactory.iconImage(BADGE_IMAGE),
            // The width only: the pill keeps its height, so its ends stay round (map/BadgePill).
            PropertyFactory.iconTextFit(BadgePill.TEXT_FIT),
            PropertyFactory.iconTextFitPadding(BadgePill.TEXT_PADDING_DP.toTypedArray()),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.textAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
            PropertyFactory.textIgnorePlacement(true),
        ), below = PIN, added = added)
        // The route on a flyover's deck, at the deck's height (map/RouteRibbon), with the 3D buildings.
        RouteRibbon.install(style, added)
        MapTrace.record("route-extras") { added.joinToString(", ").ifEmpty { "already there" } }
    }

    private fun add(style: Style, layer: Layer, above: String? = null, below: String? = null, added: MutableList<String>? = null) {
        if (style.getLayer(layer.id) != null) return
        added?.add("layer ${layer.id}")
        when {
            above != null && style.getLayer(above) != null -> style.addLayerAbove(layer, above)
            below != null && style.getLayer(below) != null -> style.addLayerBelow(layer, below)
            else -> style.addLayer(layer)
        }
    }

    // ---- GeoJSON ---------------------------------------------------------------

    private fun coord(p: LngLat) = String.format(Locale.ROOT, "[%.6f,%.6f]", p.lon, p.lat)

    /** A line feature, or an empty collection for fewer than two points. */
    fun line(points: List<LngLat>?): String {
        if (points == null || points.size < 2) return EMPTY
        val sb = StringBuilder(points.size * 22 + 80)
        sb.append("""{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[""")
        points.forEachIndexed { i, p -> if (i > 0) sb.append(','); sb.append(coord(p)) }
        sb.append("]}}")
        return sb.toString()
    }

    fun point(p: LngLat?): String =
        if (p == null) EMPTY else """{"type":"Feature","properties":{},"geometry":{"type":"Point","coordinates":${coord(p)}}}"""

    /** The pin's feature: a point, with the number of the stop it stands on ([stop], 1..9) when merged; empty for none. */
    fun pinFeature(p: LngLat?, stop: Int?): String = when {
        p == null -> EMPTY
        stop == null || stop !in 1..StopMarkers.MAX_NUMBER -> point(p)
        else -> """{"type":"Feature","properties":{"${StopMarkers.NUMBER}":$stop},"geometry":{"type":"Point","coordinates":${coord(p)}}}"""
    }

    private fun hex(argb: Int) = String.format(Locale.ROOT, "#%06x", argb and 0xFFFFFF)

    // ---- Sprites (drawn here: no image files) -----------------------------------

    private fun density(context: Context) = context.resources.displayMetrics.density

    /** Orbit's chevron, pointing along the line (to the right before rotation): white with a soft dark edge. */
    fun chevron(context: Context): Bitmap {
        val size = (16 * density(context)).toInt().coerceAtLeast(8)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(size / 16f, size / 16f)
        val path = Path().apply { moveTo(5.5f, 3.5f); lineTo(10.5f, 8f); lineTo(5.5f, 12.5f) }
        fun stroke(color: Int, w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color; style = Paint.Style.STROKE; strokeWidth = w; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        c.drawPath(path, stroke(0x4d000000, 3.4f))
        c.drawPath(path, stroke(0xF2FFFFFF.toInt(), 1.9f))
        return bmp
    }

    /** A stretchable image: its bitmap, the parts that stretch and where the text goes. */
    class Stretchy(val bitmap: Bitmap, val stretchX: List<ImageStretches>, val stretchY: List<ImageStretches>, val content: ImageContent)

    /**
     * The time badge's pill (white by day, dark at night, a thin rim inside its edge), drawn from
     * [BadgePill]: its flat middle stretches round the text, its round ends never do.
     */
    fun badge(context: Context, theme: MapTheme): Stretchy {
        val g = BadgePill.of(density(context))
        val bmp = Bitmap.createBitmap(g.size, g.size, Bitmap.Config.ARGB_8888)
        // MapLibre reads the pixel ratio from the bitmap's density: one sprite pixel per screen pixel.
        bmp.density = g.densityDpi
        val c = Canvas(bmp)
        val night = theme == MapTheme.NIGHT
        fun rect(b: BadgePill.Box) = android.graphics.RectF(b.left, b.top, b.right, b.bottom)
        c.drawRoundRect(rect(g.body), g.radius, g.radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (if (night) BadgePill.NIGHT_FILL else BadgePill.DAY_FILL).toInt() })
        c.drawRoundRect(
            rect(g.rimLine), g.rimRadius, g.rimRadius,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (if (night) BadgePill.NIGHT_RIM else BadgePill.DAY_RIM).toInt(); style = Paint.Style.STROKE; strokeWidth = g.rim },
        )
        val (a, b) = g.stretch
        val mid = listOf(ImageStretches(a, b))
        val k = g.content
        return Stretchy(bmp, mid, mid, ImageContent(k.left, k.top, k.right, k.bottom))
    }

    /** Orbit's destination pin: a drop in [color] with a white rim and centre, its tip on the destination. */
    fun pin(context: Context, color: String): Bitmap {
        val d = density(context)
        val w = (28 * d).toInt().coerceAtLeast(14)
        val h = (36 * d).toInt().coerceAtLeast(18)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(w / 28f, h / 36f)
        val drop = Path().apply {
            addCircle(14f, 13f, 11f, Path.Direction.CW)
            val tip = Path().apply { moveTo(5f, 18f); lineTo(14f, 34.5f); lineTo(23f, 18f); close() }
            op(tip, Path.Op.UNION)
        }
        c.drawPath(drop, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = android.graphics.Color.parseColor(color) })
        c.drawPath(drop, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 2f })
        c.drawCircle(14f, 13f, 4.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = 0xFFFFFFFF.toInt() })
        return bmp
    }

    /**
     * The pin on a stop: the same drop, its white centre grown into a disc that holds the stop's
     * number [n] in the stop markers' colour (map/StopMarkers), so one marker reads as both.
     */
    fun pinNumbered(context: Context, color: String, n: Int): Bitmap {
        val bmp = pin(context, color)
        val c = Canvas(bmp)
        c.scale(bmp.width / 28f, bmp.height / 36f)
        c.drawCircle(14f, 13f, 8.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = 0xFFFFFFFF.toInt() })
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = android.graphics.Color.parseColor(StopMarkers.DISC)
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            textSize = 12f
        }
        c.drawText(n.toString(), 14f, 13f - (text.descent() + text.ascent()) / 2f, text)
        return bmp
    }
}

/** The straight line from the car to the destination; null hides it. */
fun MapController.setCrowFly(points: List<LngLat>?) = setRuntimeSource(RouteExtras.CROW_FLY, RouteExtras.line(points))

/** Shows or fades out the link to the route ([RouteExtras.ROUTE_LINK]): its opacity, eased by the layer. */
fun MapController.setRouteLinkVisible(visible: Boolean) = update("layer:${RouteExtras.ROUTE_LINK}") { map ->
    map.style?.getLayerAs<LineLayer>(RouteExtras.ROUTE_LINK)?.setProperties(PropertyFactory.lineOpacity(if (visible) RouteExtras.LINK_OPACITY else 0f))
}

/**
 * Draws the link from the car to the route (nav/RouteLink, [RouteExtras.ROUTE_LINK]) on [map]:
 * the line for each fix while it shows; when it goes, faded out, then its source emptied, after
 * which nothing is sent until it shows again. One per map controller, main thread.
 */
class RouteLinkDrawer(private val map: MapController) {
    private var drawn = false
    private var fading = false

    /** [points] the link for this fix, null for none. Suspends while a link fades out; cancelling it is safe. */
    suspend fun show(points: List<LngLat>?) {
        if (points != null) {
            map.setRuntimeSource(RouteExtras.ROUTE_LINK, RouteExtras.line(points))
            if (!drawn || fading) map.setRouteLinkVisible(true)
            drawn = true
            fading = false
            return
        }
        if (!drawn) return
        fading = true
        map.setRouteLinkVisible(false)
        kotlinx.coroutines.delay(RouteExtras.LINK_FADE_MS)
        map.setRuntimeSource(RouteExtras.ROUTE_LINK, RouteExtras.EMPTY)
        drawn = false
        fading = false
    }
}

/** The destination pin (while navigating); null hides it. */
fun MapController.setDestinationPin(p: LngLat?) = setRuntimeSource(RouteExtras.PIN, RouteExtras.point(p))
