package org.orbitmaps.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.tween
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.ui.theme.OrbitMotion
import org.orbitmaps.app.nav.HudState
import org.orbitmaps.app.nav.Lane
import org.orbitmaps.app.nav.SpeedLimit
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The maneuver countdown bar's fill, kept apart from Compose so it is unit-tested.
 *
 * Amap shows a bar that empties as the car nears the maneuver. Orbit computes it
 * from the distance still to run ([HudState.distanceToNext]) against [startM] —
 * the distance at which this maneuver's countdown began, which the turn card
 * captures when the maneuver changes and which is, in practice, the step's own
 * length that Orbit already provides. The result is one value, recomputed per
 * fix; the caller eases it with a single tween, so nothing loops.
 */
object TurnCountdown {
    /**
     * The fraction of the approach still to run, 1 → 0 as the car nears the
     * maneuver. 0 when there is nothing to count down ([startM] not yet known).
     */
    fun fraction(distanceToNextM: Double, startM: Double): Float {
        if (startM <= 0.0) return 0f
        return (distanceToNextM / startM).toFloat().coerceIn(0f, 1f)
    }
}

/**
 * The maneuver countdown bar: a recessed track with a bright fill that shrinks
 * toward the turn as the approach runs down ([TurnCountdown]). The caller passes
 * the already-eased fraction, so this only draws — one static canvas, no motion
 * of its own. [fraction] is read while drawing, so a new value redraws the bar
 * without recomposing anything. Decorative: the distance it mirrors is spoken
 * on the maneuver row.
 */
@Composable
fun CountdownBar(fraction: () -> Float, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    Canvas(modifier.fillMaxWidth().height(6.dp)) {
        val r = size.height / 2f
        val f = fraction().coerceIn(0f, 1f)
        drawRoundRect(Color(0x30FFFFFF), size = size, cornerRadius = CornerRadius(r))
        val w = size.width * f
        if (w > 0f) {
            drawRoundRect(c.turnText, size = Size(w.coerceAtLeast(size.height), size.height), cornerRadius = CornerRadius(r))
        }
    }
}

/** Whether the turn card draws its lane row, and how wide the row's cells are. */
object TurnCardLanes {
    /**
     * Lanes need at least two to be worth a row, and they come up on the approach only, as the
     * lane view on the map does ([org.orbitmaps.app.lanes.LaneView]): within
     * [org.orbitmaps.app.lanes.LaneView.SHOW_FAST_M] of a motorway-like maneuver ([fast]), within
     * [org.orbitmaps.app.lanes.LaneView.SHOW_URBAN_M] of another one.
     */
    fun shown(lanes: List<Lane>, distanceM: Double, fast: Boolean): Boolean =
        lanes.size >= 2 && distanceM <= if (fast) org.orbitmaps.app.lanes.LaneView.SHOW_FAST_M else org.orbitmaps.app.lanes.LaneView.SHOW_URBAN_M

    /**
     * A motorway-like approach: a slip road, a fork or a merge, or a road whose limit is
     * [org.orbitmaps.app.lanes.RouteLanes.FAST_KMH] or more (the lane view's own rule, from what the card knows).
     */
    fun fast(m: org.orbitmaps.app.nav.Maneuver, limit: SpeedLimit?): Boolean {
        if (m.type == "off ramp" || m.type == "on ramp" || m.type == "fork" || m.type == "merge") return true
        val kmh = limit?.let { if (it.unit == "mph") it.value * 1.609 else it.value.toDouble() } ?: return false
        return kmh >= org.orbitmaps.app.lanes.RouteLanes.FAST_KMH
    }

    /** Widest and narrowest lane cell of the card's row. */
    const val CELL_MAX_DP = 56f
    const val CELL_MIN_DP = 24f

    /** Lane cell width for [count] lanes across [availableDp], the row's padding, gaps and an estimate's "≈" mark included. */
    fun cellDp(count: Int, availableDp: Float, estimated: Boolean = false): Float {
        if (count <= 0) return CELL_MAX_DP
        val chrome = 12f + 4f * (count - 1) + if (estimated) LaneEstimateStyle.MARK_DP + 4f else 0f
        return ((availableDp - chrome) / count).coerceIn(CELL_MIN_DP, CELL_MAX_DP)
    }
}

/** What TalkBack says for a lane strip (the lane cells themselves are not read one by one). */
object LaneStripText {
    /**
     * "Lane guidance: 3 lanes, use lane 2 counted from the left; lane 3 closed lane, bus only".
     * Closed lanes are never among the lanes to use ([org.orbitmaps.app.lanes.LaneClosures]).
     */
    fun description(lanes: List<Lane>, estimated: Boolean = false): String {
        val valid = lanes.mapIndexedNotNull { i, l -> if (l.valid) i + 1 else null }
        val use = if (valid.isEmpty()) "" else ", use lane ${valid.joinToString(", ")} counted from the left"
        val closed = lanes.mapIndexedNotNull { i, l -> l.restriction?.let { "lane ${i + 1} ${it.words}" } }
        // An estimate ([org.orbitmaps.app.nav.HudState.lanesEstimated]) is said to be one, as an estimated speed limit is.
        val head = if (estimated) "Estimated lanes" else "Lane guidance"
        return "$head: ${lanes.size} lanes$use" + if (closed.isEmpty()) "" else "; " + closed.joinToString("; ")
    }
}

/**
 * Lane guidance, Amap-prominent: a board of per-lane arrows at a comfortable
 * size, the recommended lane(s) lifted onto a bright chip, the rest dimmed so
 * the eye goes straight to the lane to take. A lane a car may not use keeps its
 * red ✕ (ws24) and stays dim. Lanes and their validity come from OSM
 * `turn:lanes` via Valhalla; no new data. On the dark turn card ([onGlass]) the
 * lane to take is a white chip with a dark arrow, the others dark cells with
 * grey arrows.
 */
@Composable
fun LaneStrip(
    lanes: List<Lane>,
    leftHandTraffic: Boolean,
    modifier: Modifier = Modifier,
    /** Cell size; the junction card uses a smaller cell so the strip fits its width. */
    cellWidth: Dp = 40.dp,
    cellHeight: Dp = 46.dp,
    /** False when a parent card already says the lanes, so TalkBack does not read them twice. */
    describe: Boolean = true,
    /** On the dark turn card: the lane to take is a white chip with a dark arrow, the rest sit quiet in the card's own inks. */
    onGlass: Boolean = false,
    /** Estimated from lane counts, not the router's lanes: dashed cells, a softer chip and a "≈" mark ([LaneEstimateStyle]). */
    estimated: Boolean = false,
) {
    val c = LocalOrbitColors.current
    val icon = minOf(cellWidth - 8.dp, cellHeight - 14.dp).coerceAtLeast(16.dp)
    // The route's green made opaque, for the recommended arrows on their bright chips.
    val recommendedInk = c.turn.copy(alpha = 1f)
    Row(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (onGlass) c.inset else Color(0x4D000000))
            .padding(horizontal = 6.dp, vertical = 5.dp)
            .then(
                if (describe) Modifier.semantics { contentDescription = LaneStripText.description(lanes, estimated) }
                else Modifier.clearAndSetSemantics {},
            ),
        horizontalArrangement = Arrangement.spacedBy(if (cellWidth < 36.dp) 3.dp else 4.dp),
    ) {
        for (lane in lanes) {
            val recommended = lane.valid && !lane.closed
            val tint = when {
                recommended -> if (onGlass) LaneOnCard.recommendedInk else recommendedInk
                lane.closed -> if (onGlass) c.muted.copy(alpha = 0.5f) else c.turnText.copy(alpha = 0.3f)
                else -> if (onGlass) c.muted else c.turnText.copy(alpha = 0.5f)
            }
            val chip = if (recommended) (if (onGlass) Color.White else c.turnText) else if (onGlass) c.inset else Color(0x1FFFFFFF)
            Box(
                Modifier
                    .size(width = cellWidth, height = cellHeight)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (estimated && recommended) chip.copy(alpha = chip.alpha * LaneEstimateStyle.CHIP_ALPHA) else chip)
                    .then(if (estimated) Modifier.estimateOutline(tint, if (recommended) 1.5.dp else 1.dp, 9.dp) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                ManeuverIcon(org.orbitmaps.app.ui.ManeuverPainter.laneManeuver(lane.shown, leftHandTraffic), tint, icon)
                if (lane.closed) ClosedLaneCross(Modifier.size(icon - 2.dp))
            }
        }
        if (estimated) LaneEstimateMark(if (onGlass) c.muted else c.turnText.copy(alpha = 0.7f), cellHeight)
    }
}

/**
 * The ✕ over a lane a car may not use: red strokes on a white outline, so it
 * reads on the turn card's day and night colours alike (the same mark as the
 * map's lane view sprite, map/LaneLayers). Decorative: [LaneStripText] says it.
 */
@Composable
fun ClosedLaneCross(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val inset = size.minDimension * 0.18f
        val a = Offset(inset, inset)
        val b = Offset(size.width - inset, size.height - inset)
        val c = Offset(size.width - inset, inset)
        val d = Offset(inset, size.height - inset)
        val outline = size.minDimension * 0.26f
        val stroke = size.minDimension * 0.15f
        for ((w, colour) in listOf(outline to Color.White, stroke to ClosedLaneRed)) {
            drawLine(colour, a, b, strokeWidth = w, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(colour, c, d, strokeWidth = w, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }
    }
}

/** The closed-lane red (the map's lane view uses the same, map/LaneLayers). */
val ClosedLaneRed = Color(0xFFEF4444)

/**
 * How the speed sign reads, apart from the drawing so it can be tested: the
 * spoken description, the limit in the unit the speed is shown in, and
 * whether the driver is over it.
 *
 * Posted limits (OSM `maxspeed`) are drawn as the country's sign. Inferred
 * limits (guidance-core's default for the country, road class and area) are
 * drawn lighter, with a dashed ring or border (no "~" — it read as a minus) before the
 * number, and are described as "estimated": a guess never looks like a
 * posted sign. Driving faster than an estimate does not turn the speed red.
 */
object SpeedSign {
    /** "Speed limit 50 km/h", or "Estimated speed limit 50 km/h" for an inferred one. */
    fun description(limit: SpeedLimit): String =
        (if (limit.inferred) "Estimated speed limit " else "Speed limit ") + "${limit.value} ${limit.unit}"

    /** The limit converted to the unit the speed is shown in. */
    fun inUnit(limit: SpeedLimit, speedUnit: String): Int = when {
        limit.unit == speedUnit -> limit.value
        limit.unit == "mph" -> (limit.value * 1.609344).toInt()
        else -> (limit.value / 1.609344).toInt()
    }

    /** Over a posted limit by more than 3 (or 5 %, whichever is more); never over an estimate. */
    fun isOver(speed: Int, limit: SpeedLimit?, speedUnit: String): Boolean {
        if (limit == null || limit.inferred) return false
        val l = inUnit(limit, speedUnit)
        return speed > l + maxOf(3, l / 20)
    }

    /**
     * Whether to draw a sign at all. Only a known limit with a real value gets
     * one — posted or estimated. With no posted and no estimated limit the slot
     * draws nothing (no empty roundel, no placeholder dash): an empty sign reads
     * as a defect, not information.
     */
    fun shouldShow(limit: SpeedLimit?): Boolean = limit != null && limit.value > 0
}

/** Size of the limit sign in the speed pill, as a share of the full sign (large enough to read at a glance). */
internal const val ROAD_LIMIT_SIGN_SCALE = 0.85f

/** The posted/estimated limit sign (its own TalkBack item: [SpeedSign.description]). */
@Composable
internal fun LimitSignBox(shownLimit: SpeedLimit, sign: SpeedSignStyle, k: Float, cueScale: Float, cueRing: Boolean, s: Float = 1f) {
    val c = LocalOrbitColors.current
    Box(
        Modifier
            .graphicsLayer { scaleX = cueScale; scaleY = cueScale }
            // Reduced motion: a ring around the sign, drawn outside it so the pill does not change size.
            .then(
                if (cueRing) {
                    Modifier.drawBehind {
                        val pad = 3.dp.toPx()
                        val w = 2.5f.dp.toPx()
                        if (sign == SpeedSignStyle.ROUND) {
                            drawCircle(c.accent, radius = size.minDimension / 2 + pad, style = Stroke(w))
                        } else {
                            drawRoundRect(c.accent, Offset(-pad, -pad), Size(size.width + 2 * pad, size.height + 2 * pad), CornerRadius(9.dp.toPx()), style = Stroke(w))
                        }
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        val estimated = shownLimit.inferred
        val ink = if (estimated) Color(0xFF4B5563) else Color.Black
        val fill = if (estimated) Color(0xEBFFFFFF) else Color.White
        // An estimated limit is shown by the lighter ink + dashed ring, not a "~" prefix
        // (which reads as a minus sign inside the roundel). TalkBack still says "Estimated…".
        val number = buildAnnotatedString { append("${shownLimit.value}") }
        if (sign != SpeedSignStyle.ROUND) {
            val shape = RoundedCornerShape(6.dp)
            Column(
                Modifier
                    .clip(shape)
                    .background(fill)
                    .then(
                        if (estimated) {
                            Modifier.drawBehind {
                                val w = 2.dp.toPx()
                                drawRoundRect(
                                    Color(0xFF6B7280), Offset(w / 2, w / 2), Size(size.width - w, size.height - w),
                                    CornerRadius(6.dp.toPx()), style = Stroke(w, pathEffect = estimateDash(w)),
                                )
                            }
                        } else {
                            Modifier.border(2.dp, Color.Black, shape)
                        },
                    )
                    .padding(horizontal = 8.dp * s, vertical = 4.dp * s)
                    .semantics { contentDescription = SpeedSign.description(shownLimit) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    if (sign == SpeedSignStyle.CANADA) "MAXIMUM" else "SPEED\nLIMIT",
                    // The legend never shrinks with the sign below 8 sp.
                    color = ink, fontSize = cappedSp(8f * maxOf(s, 1f), FontScaleCap.SIGNS), lineHeight = cappedSp(9f * maxOf(s, 1f), FontScaleCap.SIGNS), fontWeight = FontWeight.Bold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Text(number, color = ink, style = tabularFigures(), fontSize = cappedSp(22f * s, FontScaleCap.SIGNS), fontWeight = FontWeight.Bold, maxLines = 1)
            }
        } else {
            Box(
                Modifier
                    .size(52.dp * k * s)
                    .clip(CircleShape)
                    .background(fill)
                    .drawBehind {
                        // Posted: the full red ring. Estimated: a thinner, lighter, dashed ring.
                        val w = ((if (estimated) 3.dp else 5.dp) * maxOf(s, 0.75f)).toPx()
                        val ring = if (estimated) Color(0x99DC2626) else Color(0xFFDC2626)
                        drawCircle(ring, radius = size.minDimension / 2 - w / 2, style = Stroke(w, pathEffect = if (estimated) estimateDash(w) else null))
                    }
                    .semantics { contentDescription = SpeedSign.description(shownLimit) },
                contentAlignment = Alignment.Center,
            ) {
                Text(number, color = ink, style = tabularFigures(), fontSize = cappedSp((if (estimated && shownLimit.value >= 100) 17f else 20f) * s, FontScaleCap.SIGNS), fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

/** Dashes for the ring of an estimated limit, sized to the stroke width. */
private fun estimateDash(strokePx: Float): PathEffect = PathEffect.dashPathEffect(floatArrayOf(strokePx * 2.2f, strokePx * 1.4f))

/** What TalkBack says for the trip pill's numbers. */
object TripPillText {
    fun spoken(distance: String, timeLeft: String, eta: String, simulated: Boolean): String =
        "$distance and $timeLeft to go, arriving at $eta" + if (simulated) ", simulated" else ""
}

/**
 * Round icon button. Drawn [size] across; the touch target (and what
 * TalkBack outlines) is never smaller than [MinTouch].
 */
@Composable
fun RoundButton(onClick: () -> Unit, background: Color, description: String, size: androidx.compose.ui.unit.Dp = 48.dp, content: @Composable () -> Unit) {
    Box(
        Modifier
            .size(maxOf(size, MinTouch))
            .clip(CircleShape)
            .clickable(onClick = onClick, role = Role.Button)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(size).clip(CircleShape).background(background), contentAlignment = Alignment.Center) { content() }
    }
}

/**
 * How big the soft contact shadow under the puck is drawn, in dp, from the
 * car's on-road footprint ([carSizeDp] is the sprite side,
 * [org.orbitmaps.app.nav.CarScale]). Wider than tall: a shadow puddle reads as
 * an ellipse once it lies flat on the tilted map. Pure (no Android), so the
 * sizing is unit-tested.
 */
object ContactShadowSize {
    /** The shadow's width as a fraction of the car sprite's side. */
    const val WIDTH_OVER_CAR = 0.82f

    /** The shadow's height as a fraction of its width (wider than tall). */
    const val HEIGHT_OVER_WIDTH = 0.5f

    fun widthDp(carSizeDp: Int): Int = (carSizeDp * WIDTH_OVER_CAR).roundToInt().coerceAtLeast(1)

    fun heightDp(carSizeDp: Int): Int = (widthDp(carSizeDp) * HEIGHT_OVER_WIDTH).roundToInt().coerceAtLeast(1)
}

/**
 * A soft, static contact shadow that grounds the puck on the road instead of
 * letting it float. A low-opacity dark ellipse, wider than tall, lying flat on
 * the tilted map (rotationX = camera pitch, as the old compass ring did) and
 * sized from the car's footprint so it scales with the sprite. Drawn behind the
 * puck. Decorative — no semantics. Pitch is read only in the graphics layer, so
 * the camera tilting redraws this without recomposition (no per-frame work).
 */
@Composable
fun ContactShadow(pitch: State<Float>, carSizeDp: Int, modifier: Modifier = Modifier, alpha: Float = 1f) {
    Canvas(
        modifier
            .size(width = ContactShadowSize.widthDp(carSizeDp).dp, height = ContactShadowSize.heightDp(carSizeDp).dp)
            .graphicsLayer {
                rotationX = pitch.value
                cameraDistance = 12f * density
                this.alpha = alpha
            },
    ) {
        val center = Offset(size.width / 2, size.height / 2)
        val rx = size.width / 2
        val ry = size.height / 2
        val maxR = maxOf(rx, ry)
        // A radial falloff scaled into an ellipse gives a soft edge with no per-frame blur.
        val brush = Brush.radialGradient(
            0f to Color(0x4D000000),
            0.55f to Color(0x33000000),
            1f to Color(0x00000000),
            center = center,
            radius = maxR,
        )
        withTransform({ scale(rx / maxR, ry / maxR, pivot = center) }) {
            drawCircle(brush, radius = maxR, center = center)
        }
    }
}

/**
 * 2D car arrow; turns with the difference between the car's course and the camera.
 * [alpha] below 1 while the position is estimated (GPS lost in a tunnel).
 */
@Composable
fun CarArrow(rotation: State<Float>, pitch: State<Float>, modifier: Modifier = Modifier, alpha: Float = 1f, description: String = "Your position") {
    val c = LocalOrbitColors.current
    Canvas(
        modifier
            .size(44.dp)
            .graphicsLayer {
                rotationX = pitch.value
                rotationZ = rotation.value
                cameraDistance = 12f * density
                this.alpha = alpha
            }
            .semantics { contentDescription = description },
    ) {
        val s = size.width / 48f
        val arrow = Path().apply {
            moveTo(24 * s, 4 * s); lineTo(40 * s, 42 * s); lineTo(24 * s, 34 * s); lineTo(8 * s, 42 * s); close()
        }
        drawPath(arrow, Color(0x55000000), style = Stroke(width = 9 * s, join = StrokeJoin.Round))
        drawPath(arrow, c.accent)
        drawPath(arrow, Color.White, style = Stroke(width = 4 * s, join = StrokeJoin.Round))
    }
}

/**
 * The 3D car, pre-rendered from the web model at map pitches 0°–60° (5° steps,
 * apps/web/scripts/export-car-sprites.mjs). Picking a sprite is the only work
 * when the camera tilts, and that recomposes only when the 5° step changes.
 * Returns false when the sprites are not bundled, so the caller can draw the arrow.
 *
 * Drawn [sizeDp] across. The caller sizes it from the map zoom so the car sits
 * on the road at its real footprint ([org.orbitmaps.app.nav.CarScale]); it is
 * never the whole fixed canvas any more, so it cannot dwarf the buildings.
 */
@Composable
fun CarSprite(rotation: State<Float>, pitch: State<Float>, sizeDp: Int, modifier: Modifier = Modifier, alpha: Float = 1f, description: String = "Your position"): Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    val sprites = androidx.compose.runtime.remember {
        (0..60 step 5).mapNotNull { p ->
            runCatching {
                context.assets.open("car/car-p%02d.png".format(p)).use { android.graphics.BitmapFactory.decodeStream(it) }
            }.getOrNull()?.let { p to it.asImageBitmap() }
        }.toMap()
    }
    if (sprites.size < 13) return false
    val step by androidx.compose.runtime.remember {
        androidx.compose.runtime.derivedStateOf { ((pitch.value / 5f).roundToInt() * 5).coerceIn(0, 60) }
    }
    // A touch of desaturation takes the plastic edge off the pre-rendered sprite so it
    // sits on the map instead of reading like a toy. Static (built once), not per frame.
    val softened = androidx.compose.runtime.remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.9f) }) }
    androidx.compose.foundation.Image(
        bitmap = sprites.getValue(step),
        contentDescription = description,
        colorFilter = softened,
        modifier = modifier
            .size(sizeDp.dp)
            .graphicsLayer {
                // The picture is drawn at the map's tilt: turned by the road's on-screen angle, not its ground angle.
                rotationZ = org.orbitmaps.app.nav.GroundAngle.onScreen(rotation.value, pitch.value)
                this.alpha = alpha
            },
    )
    return true
}

/**
 * The position without a direction: no heading can be trusted (off the route,
 * slow, no compass), so no arrow suggests one. Lies flat on the tilted map.
 */
@Composable
fun PositionDot(pitch: State<Float>, modifier: Modifier = Modifier, alpha: Float = 1f, description: String = "Your position, direction unknown") {
    val c = LocalOrbitColors.current
    Canvas(
        modifier
            .size(44.dp)
            .graphicsLayer {
                rotationX = pitch.value
                cameraDistance = 12f * density
                this.alpha = alpha
            }
            .semantics { contentDescription = description },
    ) {
        val r = size.minDimension / 2
        val center = Offset(size.width / 2, size.height / 2)
        drawCircle(c.accent.copy(alpha = 0.18f), r, center)
        drawCircle(Color(0x55000000), r * 0.42f, center)
        drawCircle(Color.White, r * 0.38f, center)
        drawCircle(c.accent, r * 0.28f, center)
    }
}

/**
 * Shown while the position is dead-reckoned through a GPS outage (a tunnel):
 * subtle, and the puck is dimmed with it. With [onClick] a tap opens the
 * satellite panel; without it the chip only tells (the satellite chip on the
 * turn card is then the one way in).
 */
@Composable
fun EstimatingChip(onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    Frosted(modifier, RoundedCornerShape(14.dp)) {
        Row(
            Modifier
                .then(if (onClick != null) Modifier.clickable(onClick = onClick, role = Role.Button) else Modifier)
                .minTouchHeight()
                .padding(horizontal = 10.dp, vertical = 7.dp)
                .semantics { contentDescription = "GPS signal lost, position estimated along the route" + if (onClick != null) ". Show satellites" else "" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // A hollow dot: no measured position right now.
            Box(Modifier.size(8.dp).border(1.5.dp, c.warningInk, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text("GPS lost — estimating", color = c.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/**
 * When Orbit's signature one-shot cues fire. Pure so the timing is unit-tested
 * apart from Compose: each cue runs once on an edge and then settles, never on
 * a loop.
 */
object SignatureCue {
    /**
     * Whether the soft arrival chime should sound now: the trip has just
     * arrived, it has not already been handled this arrival, and the voice is
     * not muted. The caller marks the arrival handled even when muted, so a
     * later unmute never chimes for a trip that already ended.
     */
    fun arrivalChimes(arrived: Boolean, alreadyHandled: Boolean, muted: Boolean): Boolean =
        arrived && !alreadyHandled && !muted

    /**
     * Whether the brief "New route" chip should appear: a reroute that was in
     * progress has just finished (the HUD showed "Rerouting…"), and the trip
     * has not arrived. One edge, one showing.
     */
    fun showsNewRoute(wasRerouting: Boolean, isRerouting: Boolean, arrived: Boolean): Boolean =
        wasRerouting && !isRerouting && !arrived
}

/**
 * The brief "New route" chip shown once a reroute settles: a small accent dot
 * and the words in a frosted pill. The caller eases it in and out a single
 * time ([org.orbitmaps.app.ui.theme.OrbitMotion]) and then removes it — nothing
 * loops. A polite live region so TalkBack confirms the new route is ready (the
 * HUD announcer already says "Rerouting" when it starts).
 */
@Composable
fun NewRouteChip(modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    Frosted(modifier, RoundedCornerShape(16.dp)) {
        Row(
            Modifier
                .padding(horizontal = 14.dp, vertical = 9.dp)
                .semantics(mergeDescendants = true) {
                    liveRegion = LiveRegionMode.Polite
                    contentDescription = "New route"
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(c.accentFill))
            Spacer(Modifier.width(8.dp))
            Text("New route", color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/** A short message over the map ("Waiting for GPS…", a failed search or route), in the theme's panel colours. */
@Composable
fun AlertChip(text: String, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    // The theme's solid panel, text and rim, so the chip follows day and night like the other panels;
    // a polite live region, so TalkBack reads the message once.
    val shape = RoundedCornerShape(OrbitRadii.control)
    Box(
        modifier
            .widthIn(max = 280.dp)
            .clip(shape)
            .background(c.panel)
            .border(1.dp, c.glassEdge, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(text, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * What a tap on the compass does, kept apart from Compose so the toggle is
 * unit-tested. Amap's orientation control switches the map between heading-up
 * and north-up; Orbit navigates heading-up, so the tap toggles a north-up
 * follow and eases there in one move, and plainly points a browsed map north.
 */
object CompassReset {
    /** A bearing within this many degrees of north reads as already north-up. */
    const val NORTH_EPS_DEG = 1.5

    /** A bearing within this of the driving course reads as already heading-up. */
    const val HEADING_EPS_DEG = 2.0

    fun isNorthUp(bearingDeg: Double): Boolean = abs(angleDelta(bearingDeg, 0.0)) <= NORTH_EPS_DEG

    /**
     * The result of a compass tap: [northUpMode] is the follow's new
     * orientation (kept following either way), and [easeToBearingDeg] is the
     * bearing to ease the camera to now, or null when the map is already there.
     */
    data class Action(val northUpMode: Boolean, val easeToBearingDeg: Double?)

    /**
     * [currentBearingDeg] the map's bearing, [courseDeg] the driving course
     * (degrees from north), [following] true during heading-up nav follow,
     * [northUpMode] the current north-up follow flag. While following the tap
     * toggles north-up/heading-up and keeps following; browsing (or panned
     * away) it simply points the map north and never flips the follow flag.
     * Panned away during a drive ([driving]; the compass shows only then, or
     * while held north-up) it points the map north and holds north-up, so
     * re-centering follows north-up and the compass offers heading-up again.
     */
    fun onTap(currentBearingDeg: Double, courseDeg: Double, following: Boolean, northUpMode: Boolean, driving: Boolean = false): Action {
        if (following) {
            val next = !northUpMode
            val already = if (next) isNorthUp(currentBearingDeg) else abs(angleDelta(currentBearingDeg, courseDeg)) <= HEADING_EPS_DEG
            return Action(next, if (already) null else if (next) 0.0 else courseDeg)
        }
        return Action(northUpMode = driving, easeToBearingDeg = if (isNorthUp(currentBearingDeg)) null else 0.0)
    }
}

/**
 * Small compass affordance: a frosted 48 dp button with a north needle that
 * turns with the map (the red half points to true north, like the ring round
 * the car), so at a glance it shows how far off north the map is. A tap resets
 * the orientation ([CompassReset], wired through MapController's bearing move).
 * The bearing is read only in the needle's graphics layer, so the map turning
 * redraws the needle without recomposing the HUD. One eased camera move per
 * tap — nothing loops.
 */
@Composable
fun CompassButton(bearing: State<Float>, description: String, onTap: () -> Unit, modifier: Modifier = Modifier, backdrop: Boolean = false) {
    val c = LocalOrbitColors.current
    Frosted(modifier.size(48.dp), CircleShape, backdrop = backdrop) {
        Box(
            Modifier
                .fillMaxSize()
                .clickable(onClick = onTap, role = Role.Button)
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            val needleNorth = c.danger
            val needleSouth = if (c.night) Color(0xFF64748B) else Color(0xFFB8C0CC)
            Canvas(
                Modifier.size(30.dp).graphicsLayer { rotationZ = -bearing.value }.clearAndSetSemantics {},
            ) {
                val cx = size.width / 2
                val cy = size.height / 2
                val tip = size.minDimension * 0.42f
                val w = size.minDimension * 0.17f
                val north = Path().apply { moveTo(cx, cy - tip); lineTo(cx - w, cy); lineTo(cx + w, cy); close() }
                val south = Path().apply { moveTo(cx, cy + tip); lineTo(cx - w, cy); lineTo(cx + w, cy); close() }
                drawPath(south, needleSouth)
                drawPath(north, needleNorth)
                drawCircle(Color.White, size.minDimension * 0.08f, Offset(cx, cy))
            }
        }
    }
}

/** What TalkBack says for the junction card: the maneuver, the distance and, when known, the lane to use. */
object JunctionText {
    fun description(verb: String, target: String, lanes: List<Lane>, lanesEstimated: Boolean = false): String = buildString {
        // The turn banner already says the distance; this card says the junction's shape and lanes.
        append("Junction view: $verb")
        if (target.isNotBlank()) append(" $target")
        append(". Take the highlighted road.")
        if (lanes.size >= 2) append(" ").append(LaneStripText.description(lanes, lanesEstimated)).append(".")
    }
}
