package org.orbitmaps.app.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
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
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import org.orbitmaps.app.features.ZoneTracker
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.ui.theme.LocalReduceMotion
import org.orbitmaps.app.ui.theme.OrbitMotion
import org.orbitmaps.app.ui.theme.ReduceMotion
import org.orbitmaps.app.nav.HudState
import org.orbitmaps.app.nav.Lane
import org.orbitmaps.app.nav.Maneuver
import org.orbitmaps.app.nav.SpeedLimit
import org.orbitmaps.app.nav.SpeedRun
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Top card: junction-style maneuver icon, big distance, verb and the road you
 * turn onto, lanes when OSM has them, and a "then" hint. Port of
 * apps/web/src/ui/TurnCard.tsx.
 *
 * TalkBack reads the card as one item ("In 300 m, Turn left Main Street",
 * the lanes, the "then" hint). [announcement] (see [HudAnnouncer]) sits on
 * the maneuver icon as a polite live region: it changes once per maneuver,
 * so the countdown of the distance is never spoken by itself. Large numbers
 * stop growing at [FontScaleCap.HUD_NUMBERS] so the road name keeps its room.
 */
@Composable
fun TurnCard(
    hud: HudState?,
    units: Units,
    arrived: Boolean,
    rerouting: Boolean,
    destination: String?,
    modifier: Modifier = Modifier,
    announcement: String? = null,
    notice: String? = null,
    noticeAnnounced: Boolean = false,
    /** The junction card is up with its own lane strip: the lanes show there only, not here too. */
    lanesInJunction: Boolean = false,
    /** A short note about the way ahead on a walk ("Steps ahead"); shown in place of a landmark line. */
    walkNote: String? = null,
) {
    val c = LocalOrbitColors.current
    Frosted(modifier.fillMaxWidth(), RoundedCornerShape(22.dp), tint = c.turn) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
            if (arrived || hud == null) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) {}) {
                    ManeuverIcon(Maneuver("arrive"), c.turnText, 52.dp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            if (arrived) "You have arrived" else "Starting…", color = c.turnText, fontSize = cappedSp(24f, FontScaleCap.HUD_WORDS),
                            fontWeight = FontWeight.Bold, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        if (!destination.isNullOrBlank()) Text(destination, color = c.turnText.copy(alpha = 0.85f), fontSize = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                return@Column
            }
            val d = units.distance(hud.distanceToNext)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "In $d, ${hud.verb} ${hud.target}" },
            ) {
                ManeuverIcon(
                    hud.maneuver, c.turnText, 64.dp, junction = true,
                    modifier = Modifier.semantics {
                        liveRegion = LiveRegionMode.Polite
                        if (announcement != null) contentDescription = announcement
                    },
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    // Distance and verb share a line while they fit; with large text the verb wraps below.
                    FlowRow(itemVerticalAlignment = Alignment.Bottom) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(d.value, color = c.turnText, fontSize = cappedSp(34f, FontScaleCap.HUD_NUMBERS), fontWeight = FontWeight.Bold, lineHeight = cappedSp(36f, FontScaleCap.HUD_NUMBERS), maxLines = 1)
                            Text(" ${d.unit}", color = c.turnText.copy(alpha = 0.9f), fontSize = cappedSp(18f, FontScaleCap.HUD_WORDS), maxLines = 1, modifier = Modifier.padding(bottom = 4.dp))
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(
                            hud.verb, color = c.turnText, fontSize = cappedSp(20f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                    if (hud.target.isNotBlank()) {
                        Text(hud.target, color = c.turnText.copy(alpha = 0.92f), fontSize = cappedSp(18f, FontScaleCap.HUD_WORDS), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    // "After the HDFC Bank" (a landmark near the turn) or the walk note, as a small sub-line.
                    (walkNote ?: hud.instruction?.landmark)?.let { sub ->
                        Text(sub, color = c.turnText.copy(alpha = 0.78f), fontSize = cappedSp(14f, FontScaleCap.HUD_WORDS), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            // Amap-style countdown to the maneuver: a bright bar that depletes as the car nears
            // the turn. The full length is the distance at which this maneuver's countdown began
            // (reset when the maneuver changes — in practice the step's own length); the bar then
            // tracks the distance still to run. A single eased tween per fix, settling between
            // fixes, so nothing animates while the car is idle; snaps flat with reduced motion.
            var startM by remember(hud.verb, hud.target) { mutableStateOf(hud.distanceToNext) }
            if (hud.distanceToNext > startM) startM = hud.distanceToNext
            val still = LocalReduceMotion.current
            val countdown by animateFloatAsState(
                TurnCountdown.fraction(hud.distanceToNext, startM),
                OrbitMotion.spec(still),
                label = "turn-countdown",
            )
            if (startM > 0.0) {
                Spacer(Modifier.height(10.dp))
                CountdownBar(countdown)
            }
            if (TurnCardLanes.shown(hud.lanes, lanesInJunction)) {
                Spacer(Modifier.height(10.dp))
                LaneStrip(hud.lanes, hud.maneuver.leftHandTraffic)
            }
            if (hud.then != null || rerouting) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) {}) {
                    if (rerouting) {
                        Text("Rerouting…", color = c.turnText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    } else if (hud.then != null) {
                        Text("Then", color = c.turnText.copy(alpha = 0.85f), fontSize = 14.sp)
                        Spacer(Modifier.width(6.dp))
                        ManeuverIcon(hud.then, c.turnText, 20.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(hud.then.verb(), color = c.turnText, fontSize = 14.sp)
                    }
                }
            }
            if (notice != null) {
                // A service-area reminder, for a few seconds. The voice says it; TalkBack only when the voice is off.
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x33000000))
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                        .semantics(mergeDescendants = true) { if (noticeAnnounced) liveRegion = LiveRegionMode.Polite },
                ) {
                    GlyphIcon(Glyph.SERVICES, c.turnText, 18.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(notice, color = c.turnText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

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
 * of its own. Decorative: the distance it mirrors is spoken on the maneuver row.
 */
@Composable
fun CountdownBar(fraction: Float, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    Canvas(modifier.fillMaxWidth().height(6.dp)) {
        val r = size.height / 2f
        val f = fraction.coerceIn(0f, 1f)
        drawRoundRect(Color(0x30FFFFFF), size = size, cornerRadius = CornerRadius(r))
        val w = size.width * f
        if (w > 0f) {
            drawRoundRect(c.turnText, size = Size(w.coerceAtLeast(size.height), size.height), cornerRadius = CornerRadius(r))
        }
    }
}

/** Whether the turn card draws its lane strip. */
object TurnCardLanes {
    /**
     * Lanes need at least two to be worth a strip. While the junction card
     * ([JunctionEnlargementView]) shows the same lanes ([junctionHasLanes]) the
     * turn card leaves them out, so they appear in one place only.
     */
    fun shown(lanes: List<Lane>, junctionHasLanes: Boolean): Boolean = lanes.size >= 2 && !junctionHasLanes

    /** The junction card carries lanes when it is up and the maneuver has at least two. */
    fun junctionHasLanes(junctionShown: Boolean, lanes: List<Lane>?): Boolean = junctionShown && (lanes?.size ?: 0) >= 2
}

/** What TalkBack says for a lane strip (the lane cells themselves are not read one by one). */
object LaneStripText {
    /**
     * "Lane guidance: 3 lanes, use lane 2 counted from the left; lane 3 closed lane, bus only".
     * Closed lanes are never among the lanes to use ([org.orbitmaps.app.lanes.LaneClosures]).
     */
    fun description(lanes: List<Lane>): String {
        val valid = lanes.mapIndexedNotNull { i, l -> if (l.valid) i + 1 else null }
        val use = if (valid.isEmpty()) "" else ", use lane ${valid.joinToString(", ")} counted from the left"
        val closed = lanes.mapIndexedNotNull { i, l -> l.restriction?.let { "lane ${i + 1} ${it.words}" } }
        return "Lane guidance: ${lanes.size} lanes$use" + if (closed.isEmpty()) "" else "; " + closed.joinToString("; ")
    }
}

/**
 * Lane guidance, Amap-prominent: a board of per-lane arrows at a comfortable
 * size, the recommended lane(s) lifted onto a bright chip with the arrow in the
 * route's own green, the rest dimmed so the eye goes straight to the lane to
 * take. A lane a car may not use keeps its red ✕ (ws24) and stays dim. Lanes and
 * their validity come from OSM `turn:lanes` via Valhalla; no new data. Works on
 * the card's day and night green alike: the chip is white, the arrow the route
 * green, the dimmed arrows the card's own ink.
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
    /** On a dark/light frosted card (the junction card) instead of the green turn card: the lane to take lights up in the route blue, the rest sit quiet in the theme's own inks. */
    onGlass: Boolean = false,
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
                if (describe) Modifier.semantics { contentDescription = LaneStripText.description(lanes) }
                else Modifier.clearAndSetSemantics {},
            ),
        horizontalArrangement = Arrangement.spacedBy(if (cellWidth < 36.dp) 3.dp else 4.dp),
    ) {
        for (lane in lanes) {
            val recommended = lane.valid && !lane.closed
            val tint = when {
                recommended -> if (onGlass) Color.White else recommendedInk
                lane.closed -> if (onGlass) c.muted.copy(alpha = 0.5f) else c.turnText.copy(alpha = 0.3f)
                else -> if (onGlass) c.muted else c.turnText.copy(alpha = 0.5f)
            }
            Box(
                Modifier
                    .size(width = cellWidth, height = cellHeight)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (recommended) (if (onGlass) c.accentFill else c.turnText) else if (onGlass) c.inset else Color(0x1FFFFFFF)),
                contentAlignment = Alignment.Center,
            ) {
                ManeuverIcon(org.orbitmaps.app.ui.ManeuverPainter.laneManeuver(lane.shown, leftHandTraffic), tint, icon)
                if (lane.closed) ClosedLaneCross(Modifier.size(icon - 2.dp))
            }
        }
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

/**
 * The green-arc fraction, the arc colour cap and the trip averages of the
 * speed circle, kept apart from Compose so they are unit-tested.
 */
object SpeedCluster {
    /** Trips shorter than this have no meaningful average yet. */
    const val MIN_AVERAGE_S = 5.0

    /**
     * The speed the green arc reads as full: the posted/estimated limit when
     * there is one (so the arc fills exactly at the limit), else a sensible
     * open-road maximum for the unit so the arc still means something.
     */
    fun speedCap(limitInUnit: Int?, imperial: Boolean): Int = limitInUnit?.takeIf { it > 0 } ?: if (imperial) 80 else 130

    /** How full the arc is, 0…1, the current speed against [cap]. */
    fun arcFraction(speed: Int, cap: Int): Float = if (cap <= 0) 0f else (speed.toFloat() / cap).coerceIn(0f, 1f)

    /** Average speed of the trip so far in m/s, or null before it has run long enough to mean anything. */
    fun averageMps(drivenM: Double, tripTimeS: Double): Double? =
        if (!drivenM.isFinite() || !tripTimeS.isFinite() || tripTimeS < MIN_AVERAGE_S || drivenM <= 0.0) null else drivenM / tripTimeS

    /** The average speed as the driver reads it in the display unit, or "—" when there is none yet. */
    fun averageText(drivenM: Double, tripTimeS: Double, units: Units): String =
        averageMps(drivenM, tripTimeS)?.let { units.speed(it).toString() } ?: "—"

    /** Distance left on the route in metres, never negative; null without a route. */
    fun remainingM(routeLength: Double?, travelled: Double?): Double? =
        if (routeLength == null || travelled == null || !routeLength.isFinite() || !travelled.isFinite()) null else (routeLength - travelled).coerceAtLeast(0.0)
}

/**
 * The current speed, top-left under the turn banner: a clean circle (the ring
 * whose arc fills with speed, capped at the limit or a sensible open-road
 * maximum). The whole meter is one frosted panel, like the satellite panel. Over a
 * posted limit only the cue turns red (the speed number and the ring, in the danger
 * ink) and the panel grows downward with two quiet rows, the trip's average speed and
 * the distance left ([remainingM]; null shows a dash). Inside an average-speed zone it
 * gives way to the zone panel.
 *
 * Battery: the ring is one static canvas drawn per fix, the grow is a single
 * one-shot ease (a snap with reduced motion) — no animation loop.
 */
@Composable
fun SpeedCircle(
    speedMps: Double,
    units: Units,
    limit: SpeedLimit?,
    modifier: Modifier = Modifier,
    /** Red cue: the over-speed warning (nav/OverSpeedMonitor), else the plain posted-limit check. */
    over: Boolean = SpeedSign.isOver(units.speed(speedMps), limit, units.speedUnit),
    /** Inside an average-speed zone: the circle gives way to the zone panel. */
    zone: ZoneTracker.Shown? = null,
    /** Distance driven this trip (m) and time since start (s), for the average speed. */
    drivenM: Double = 0.0,
    elapsedS: Double = 0.0,
    /** Distance left on the route (m), for the "Rem.Dist." row. */
    remainingM: Double? = null,
) {
    val c = LocalOrbitColors.current
    val speed = units.speed(speedMps)
    // Fixed-size signs grow a little with the font size, their text with them (FontScaleCap.SIGNS).
    val k = FontScaleCap.signScale(LocalDensity.current.fontScale)
    val still = LocalReduceMotion.current
    val shownLimit = limit?.takeIf { SpeedSign.shouldShow(it) }

    if (zone != null) {
        ZoneSpeedPanel(speed, over, zone, units, k, modifier)
        return
    }

    val cap = SpeedCluster.speedCap(shownLimit?.let { SpeedSign.inUnit(it, units.speedUnit) }, units.speedUnit == "mph")
    val fraction = SpeedCluster.arcFraction(speed, cap)
    val rem = remainingM?.let { units.distance(it) }
    // The HUD layout caps the height to the room above the limit pill; the two rows need about
    // 96 dp (more with large text) under the circle, and without that room the circle only shows the red cue.
    BoxWithConstraints(modifier) {
        val roomForRows = maxHeight >= ((SPEED_RING_DP + 8).dp + 96.dp) * k
        Frosted(
            Modifier.widthIn(min = (SPEED_RING_DP + 8).dp * k, max = (SPEED_RING_DP + 22).dp * k),
            RoundedCornerShape(40.dp),
        ) {
            Column(Modifier.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                SpeedRing(speed, units.speedUnit, fraction, over, k)
                AnimatedVisibility(
                    visible = over && roomForRows,
                    enter = expandVertically(OrbitMotion.spec(still)) + fadeIn(OrbitMotion.spec(still)),
                    exit = shrinkVertically(OrbitMotion.spec(still)) + fadeOut(OrbitMotion.spec(still)),
                ) {
                    Column(Modifier.padding(top = 4.dp, bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(width = 28.dp, height = 1.dp).background(c.line))
                        OverRow(
                            value = SpeedCluster.averageText(drivenM, elapsedS, units),
                            label = "Avg Speed",
                            spoken = SpeedCluster.averageMps(drivenM, elapsedS)?.let { "Average speed ${units.speed(it)} ${units.speedUnit}" } ?: "Average speed not available yet",
                        )
                        OverRow(
                            value = rem?.value ?: "—",
                            label = "Rem.Dist. (${rem?.unit ?: units.distance(0.0).unit})",
                            spoken = rem?.let { "Distance remaining ${it.spoken()}" } ?: "Distance remaining not available",
                        )
                    }
                }
            }
        }
    }
}

/** One value over its small label in the expanded over-limit panel, quiet like the satellite rows; its own TalkBack item. */
@Composable
private fun OverRow(value: String, label: String, spoken: String) {
    val c = LocalOrbitColors.current
    Column(
        Modifier.semantics(mergeDescendants = true) { contentDescription = spoken },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, color = c.text, style = tabularFigures(), fontSize = cappedSp(16f, FontScaleCap.SIGNS), lineHeight = cappedSp(18f, FontScaleCap.SIGNS), fontWeight = FontWeight.Bold, maxLines = 1)
        Text(
            label, color = c.muted, fontSize = cappedSp(9f, FontScaleCap.SIGNS), lineHeight = cappedSp(10f, FontScaleCap.SIGNS),
            textAlign = TextAlign.Center, maxLines = 2,
        )
    }
}

/** The speed ring's size (dp, before the font-scale growth) and its number's size (sp). */
internal const val SPEED_RING_DP = 72
internal const val SPEED_SP = 28f

/**
 * Current speed in a ring whose green arc fills with speed. One static arc per
 * fix; the big number is the dominant element, "km/h"/"mph" quiet beneath it.
 * Over the limit the arc fills in the danger ink and the digits turn the same red,
 * on the same frosted panel (red is only the cue, never a block of colour).
 */
@Composable
private fun SpeedRing(speed: Int, unit: String, fraction: Float, over: Boolean, k: Float) {
    val c = LocalOrbitColors.current
    val arc = if (over) c.dangerInk else c.good
    val track = if (over) c.dangerInk.copy(alpha = 0.25f) else c.muted.copy(alpha = 0.25f)
    Box(
        Modifier
            .size(SPEED_RING_DP.dp * k)
            .semantics { contentDescription = "Speed $speed $unit" + if (over) ", over the limit" else "" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
            val stroke = 5.dp.toPx()
            val inset = stroke / 2 + 1.dp.toPx()
            val topLeft = Offset(inset, inset)
            val arcSize = Size(size.width - 2 * inset, size.height - 2 * inset)
            drawArc(track, -90f, 360f, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            val sweep = 360f * fraction.coerceIn(0f, 1f)
            if (sweep > 0f) drawArc(arc, -90f, sweep, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // The driver's most-read number: large, with tabular figures so 99 → 100 does not jump about.
            Text(
                "$speed", color = if (over) c.dangerInk else c.text, style = tabularFigures(),
                fontSize = cappedSp(SPEED_SP, FontScaleCap.SIGNS), fontWeight = FontWeight.Bold, lineHeight = cappedSp(SPEED_SP, FontScaleCap.SIGNS), maxLines = 1,
            )
            Text(unit, color = c.muted, fontSize = cappedSp(11f, FontScaleCap.SIGNS), lineHeight = cappedSp(12f, FontScaleCap.SIGNS), fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/**
 * The bottom pill just above the trip bar: the posted/estimated limit sign
 * ([HudState.shownSpeedLimit], the sign style from the country's ISO code via
 * [RoadSigns]) and the name of the road being driven. Either part alone is
 * fine; with neither it draws nothing and the slot stays empty. A new limit
 * shows the sign a little larger for a few seconds (a ring instead with
 * reduced motion), contained in the pill.
 */
@Composable
fun RoadLimitPill(
    limit: SpeedLimit?,
    sign: SpeedSignStyle,
    road: String,
    modifier: Modifier = Modifier,
    /** The limit just changed: the sign shows it large for a few seconds (a ring instead with reduced motion). */
    limitCue: Boolean = false,
) {
    val c = LocalOrbitColors.current
    val k = FontScaleCap.signScale(LocalDensity.current.fontScale)
    val still = LocalReduceMotion.current
    val cueScale by animateFloatAsState(if (limitCue && !still) 1.08f else 1f, tween(ReduceMotion.tweenMs(260, still)), label = "limit-cue")
    val cueRing = limitCue && still
    val shownLimit = limit?.takeIf { SpeedSign.shouldShow(it) }
    val name = road.trim()
    if (shownLimit == null && name.isEmpty()) return
    // A small pill: a compact roundel (about two thirds of the full sign), a modest road name,
    // little padding and a tight corner.
    Frosted(modifier, RoundedCornerShape(18.dp)) {
        Row(
            Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (shownLimit != null) LimitSignBox(shownLimit, sign, k, cueScale, cueRing, ROAD_LIMIT_SIGN_SCALE)
            if (name.isNotEmpty()) {
                Text(
                    name, color = c.text, fontSize = cappedSp(13f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).padding(start = if (shownLimit != null) 0.dp else 6.dp, end = if (shownLimit != null) 5.dp else 6.dp),
                )
            }
        }
    }
}

/** Size of the limit sign in the bottom pill, as a share of the full sign (large enough to read at a glance). */
internal const val ROAD_LIMIT_SIGN_SCALE = 0.85f

/** The posted/estimated limit sign (its own TalkBack item: [SpeedSign.description]). */
@Composable
private fun LimitSignBox(shownLimit: SpeedLimit, sign: SpeedSignStyle, k: Float, cueScale: Float, cueRing: Boolean, s: Float = 1f) {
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

/**
 * Vertical trip bar at the right edge, Amap-style: a destination pin at the
 * top, the road ahead coloured by expected speed, the driven part clearly
 * dimmed behind a visible position marker, so the split between done and to-go
 * reads at a glance. Richer than the old quiet dot-and-track, but still a
 * single static canvas — drawn once per fix, nothing loops — so it stays
 * battery-safe and reads premium rather than garish.
 * Port of apps/web/src/ui/ProgressRail.tsx.
 */
@Composable
fun ProgressRail(runs: List<SpeedRun>, length: Double, fraction: Float, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    val pct = (fraction * 100).toInt()
    Canvas(
        modifier
            .width(28.dp)
            .fillMaxHeight()
            .semantics { contentDescription = "$pct percent of the trip driven" },
    ) {
        val trackW = 7.dp.toPx()
        val x = size.width - trackW - 4.dp.toPx()
        val cx = x + trackW / 2
        // A destination pin crowns the rail; the track starts below its point.
        val pinR = 6.dp.toPx()
        val pinCy = pinR + 1.dp.toPx()
        val pinTip = pinCy + pinR * 1.7f
        val top = pinTip + 3.dp.toPx()
        val bottom = size.height - 6.dp.toPx()
        val h = (bottom - top).coerceAtLeast(1f)
        val trackPath = Path().apply { addRoundRect(RoundRect(x, top, x + trackW, bottom, CornerRadius(trackW / 2))) }
        val doneY = bottom - fraction.coerceIn(0f, 1f) * h

        // Recessed track: a quiet dark fill and a hairline rim.
        drawPath(trackPath, Color(0x40141A26))
        val total = if (length > 0) length else 1.0
        clipPath(trackPath) {
            // The road ahead, coloured by expected speed, at near-full strength so it stands out.
            for (r in runs) {
                val y0 = bottom - (r.end / total).toFloat().coerceIn(0f, 1f) * h
                val y1 = bottom - (r.start / total).toFloat().coerceIn(0f, 1f) * h
                drawRect(Color(r.color), Offset(x, y0), Size(trackW, (y1 - y0).coerceAtLeast(0.5f)), alpha = 0.95f)
            }
            // Driven part: a flat, clearly dimmer slate grey so the done/to-go split is obvious.
            drawRect(Color(0xFF3A434E), Offset(x, doneY), Size(trackW, bottom - doneY))
            // A thin seam at the split, so the eye catches exactly how far is left.
            drawRect(Color(0x66FFFFFF), Offset(x, doneY - 0.75.dp.toPx()), Size(trackW, 1.5.dp.toPx()))
        }
        drawPath(trackPath, Color(0x1FFFFFFF), style = Stroke(1.dp.toPx()))

        // Destination pin: a rose teardrop with a white eye, a soft shadow grounding it.
        val pin = Path().apply {
            addOval(androidx.compose.ui.geometry.Rect(cx - pinR, pinCy - pinR, cx + pinR, pinCy + pinR))
            moveTo(cx - pinR * 0.62f, pinCy + pinR * 0.55f)
            lineTo(cx, pinTip)
            lineTo(cx + pinR * 0.62f, pinCy + pinR * 0.55f)
            close()
        }
        drawPath(Path().apply { addPath(pin, Offset(0.6.dp.toPx(), 0.8.dp.toPx())) }, Color(0x44000000))
        drawPath(pin, c.destination)
        drawCircle(Color.White, pinR * 0.42f, Offset(cx, pinCy))

        // Position marker at the driven point: a larger accent disc with a white rim that reads over either side.
        val mr = 5.5.dp.toPx()
        drawCircle(Color(0x66000000), mr + 0.6.dp.toPx(), Offset(cx, doneY + 0.6.dp.toPx()))
        drawCircle(Color.White, mr, Offset(cx, doneY))
        drawCircle(c.accent, mr - 1.9.dp.toPx(), Offset(cx, doneY))
    }
}

/** What TalkBack says for the trip pill's numbers. */
object TripPillText {
    fun spoken(distance: String, timeLeft: String, eta: String, simulated: Boolean): String =
        "$distance and $timeLeft to go, arriving at $eta" + if (simulated) ", simulated" else ""
}

/** Floating trip pill: end button, distance and time left, arrival clock, voice and simulator controls. */
@Composable
fun TripPill(
    hud: HudState?,
    units: Units,
    arrived: Boolean,
    muted: Boolean,
    simulating: Boolean,
    simSpeed: Int,
    onEnd: () -> Unit,
    onMute: (Boolean) -> Unit,
    onSimSpeed: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** Next stop of a trip with stops, "Next stop 2 of 3 - Cafe - 14:05" (stops/StopHud); null without stops. */
    stopLine: String? = null,
) {
    val c = LocalOrbitColors.current
    Frosted(modifier.fillMaxWidth(), RoundedCornerShape(28.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundButton(onClick = onEnd, background = c.dangerFill, description = if (arrived) "Done" else "End navigation") {
                GlyphIcon(if (arrived) Glyph.CHECK else Glyph.CLOSE, Color.White, 26.dp)
            }
            Spacer(Modifier.width(12.dp))
            if (hud != null && !arrived) {
                val d = units.distance(hud.remainingM)
                val left = units.duration(hud.remainingS)
                val eta = units.clock(System.currentTimeMillis() + (hud.remainingS * 1000).toLong())
                // One TalkBack item; with large text the time left wraps under the distance instead of being cut.
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = TripPillText.spoken(d.toString(), left, eta, simulating) + (stopLine?.let { ". $it" } ?: "") }) {
                    FlowRow(itemVerticalAlignment = Alignment.Bottom) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(d.value, color = c.text, fontSize = cappedSp(24f, FontScaleCap.HUD_NUMBERS), fontWeight = FontWeight.Bold, maxLines = 1)
                            Text(" ${d.unit}", color = c.muted, fontSize = cappedSp(15f, FontScaleCap.HUD_WORDS), maxLines = 1, modifier = Modifier.padding(bottom = 2.dp))
                            Spacer(Modifier.width(12.dp))
                        }
                        Text(left, color = c.text, fontSize = cappedSp(22f, FontScaleCap.HUD_NUMBERS), fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    Text("Arrive $eta" + if (simulating) " · Simulated" else "", color = c.muted, fontSize = 14.sp)
                    if (stopLine != null) Text(stopLine, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            } else {
                Column(Modifier.weight(1f)) {
                    Text(if (arrived) "Trip complete" else "Getting the route ready…", color = c.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            if (simulating && !arrived) {
                val next = when (simSpeed) { 1 -> 2; 2 -> 4; else -> 1 }
                Box(
                    Modifier
                        .minTouchSize()
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.inset)
                        .clickable(onClickLabel = "Change simulation speed") { onSimSpeed(next) }
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .semantics { contentDescription = "Simulation speed $simSpeed times" },
                    contentAlignment = Alignment.Center,
                ) { Text("${simSpeed}×", color = c.text, fontSize = cappedSp(15f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.Bold, maxLines = 1) }
                Spacer(Modifier.width(8.dp))
            }
            RoundButton(onClick = { onMute(!muted) }, background = c.inset, description = if (muted) "Unmute voice" else "Mute voice") {
                GlyphIcon(if (muted) Glyph.MUTED else Glyph.VOLUME, c.text, 24.dp)
            }
        }
    }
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
                rotationZ = rotation.value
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
 * Shown instead of the GPS chip while the position is dead-reckoned through a
 * GPS outage (a tunnel): subtle, like the GPS chip, and the puck is dimmed
 * with it. Tap for the satellite panel.
 */
@Composable
fun EstimatingChip(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    Frosted(modifier, RoundedCornerShape(14.dp)) {
        Row(
            Modifier
                .clickable(onClick = onClick, role = Role.Button)
                .minTouchHeight()
                .padding(horizontal = 10.dp, vertical = 7.dp)
                .semantics { contentDescription = "GPS signal lost, position estimated along the route. Show satellites" },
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
 * Compass ring around the car: N/E/S/W stay north-locked while the map turns
 * heading-up, and the ring lies flat on the tilted map (rotationX = pitch).
 * Bearing and pitch are read only in the graphics layer, so camera motion
 * redraws this without recomposition.
 */
@Composable
fun CompassRing(bearing: State<Float>, pitch: State<Float>, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    val ringColor = if (c.night) Color(0xB3E5EDFF) else Color(0xB30F172A)
    val tick = ringColor.copy(alpha = 0.5f)
    val letter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ringColor.toArgb()
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    val north = Paint(letter).apply { color = 0xFFEF4444.toInt() }
    Canvas(
        modifier
            .size(150.dp)
            .graphicsLayer {
                rotationX = pitch.value
                rotationZ = -bearing.value
                cameraDistance = 12f * density
            },
    ) {
        val r = size.minDimension / 2 - 12.dp.toPx()
        val center = Offset(size.width / 2, size.height / 2)
        drawCircle(ringColor.copy(alpha = 0.35f), r, center, style = Stroke(width = 1.5.dp.toPx()))
        for (i in 0 until 36) {
            if (i % 9 == 0) continue
            val a = Math.toRadians(i * 10.0)
            val inner = r - (if (i % 3 == 0) 6.dp.toPx() else 3.dp.toPx())
            drawLine(
                tick,
                Offset(center.x + (kotlin.math.sin(a) * inner).toFloat(), center.y - (kotlin.math.cos(a) * inner).toFloat()),
                Offset(center.x + (kotlin.math.sin(a) * r).toFloat(), center.y - (kotlin.math.cos(a) * r).toFloat()),
                strokeWidth = 1.dp.toPx(),
            )
        }
        letter.textSize = 13.dp.toPx()
        north.textSize = 14.dp.toPx()
        val labels = listOf("N" to 0.0, "E" to 90.0, "S" to 180.0, "W" to 270.0)
        val nc = drawContext.canvas.nativeCanvas
        for ((text, deg) in labels) {
            val a = Math.toRadians(deg)
            val lr = r + 1.dp.toPx()
            val x = center.x + (kotlin.math.sin(a) * lr).toFloat()
            val y = center.y - (kotlin.math.cos(a) * lr).toFloat()
            nc.save()
            nc.rotate(deg.toFloat(), x, y)
            nc.drawText(text, x, y + 5.dp.toPx(), if (text == "N") north else letter)
            nc.restore()
        }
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
     */
    fun onTap(currentBearingDeg: Double, courseDeg: Double, following: Boolean, northUpMode: Boolean): Action {
        if (following) {
            val next = !northUpMode
            val already = if (next) isNorthUp(currentBearingDeg) else abs(angleDelta(currentBearingDeg, courseDeg)) <= HEADING_EPS_DEG
            return Action(next, if (already) null else if (next) 0.0 else courseDeg)
        }
        return Action(northUpMode = false, easeToBearingDeg = if (isNorthUp(currentBearingDeg)) null else 0.0)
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
    fun description(verb: String, target: String, lanes: List<Lane>): String = buildString {
        // The turn banner already says the distance; this card says the junction's shape and lanes.
        append("Junction view: $verb")
        if (target.isNotBlank()) append(" $target")
        append(". Take the highlighted road.")
        if (lanes.size >= 2) append(" ").append(LaneStripText.description(lanes)).append(".")
    }
}

/** Sizes of the compact junction card. */
object JunctionCard {
    /** The card never grows wider than this, so it reads as a cue, not a takeover. */
    const val MAX_WIDTH_DP = 300

    /** Height of the schematic (and, with lanes, its width). */
    const val SCHEMATIC_DP = 100

    /** Widest lane cell; narrower when many lanes share the card. */
    const val LANE_CELL_DP = 32
    const val LANE_CELL_MIN_DP = 20

    /** Lane cell width for [laneCount] lanes in [availableDp] of width, strip padding and gaps included. */
    fun laneCellDp(laneCount: Int, availableDp: Float): Float {
        if (laneCount <= 0) return LANE_CELL_DP.toFloat()
        val chrome = 12f + 3f * (laneCount - 1)
        return ((availableDp - chrome) / laneCount).coerceIn(LANE_CELL_MIN_DP.toFloat(), LANE_CELL_DP.toFloat())
    }
}

/**
 * Junction enlargement: a compact cue that drops in on the final approach to a
 * complex fork, ramp or roundabout. A small dark frosted card (not the turn
 * banner's green: it is the junction's shape and lanes, not a second banner),
 * capped at [JunctionCard.MAX_WIDTH_DP] wide: a small muted "Junction" label over
 * a short heading-up schematic. The maneuver and distance are the banner's, not
 * repeated here. It reads as a focused cue, not a takeover. When the route has
 * lane guidance for the maneuver, the lane arrows sit beside the schematic: the
 * lane(s) to take on a bright chip, the rest dimmed ([LaneStrip]). The route's
 * road is a thick accent ribbon with a bold arrow head, the junction's other
 * roads thin and grey (fainter still when guessed rather than mapped).
 * Geometry is reused from [Schematic] (the route's own path, or guidance-core's
 * richer schematic for forks and exits) — no new routing data, no network. One
 * static canvas, drawn once per fix; it appears and dismisses with the distance
 * window ([JunctionSchematic.Enlargement]) with no motion of its own. Reads as
 * one TalkBack item ([JunctionText]).
 */
@Composable
fun JunctionEnlargementView(
    schematic: Schematic,
    verb: String,
    target: String,
    modifier: Modifier = Modifier,
    lanes: List<Lane> = emptyList(),
    leftHandTraffic: Boolean = false,
) {
    val c = LocalOrbitColors.current
    val road = if (c.night) Color(0xFF3C495C) else Color(0xFF9AA7B8)
    val casing = if (c.night) Color(0xFF0B1220) else Color(0xFFFFFFFF)
    val said = JunctionText.description(verb, target, lanes)
    val showLanes = lanes.size >= 2
    Frosted(modifier.widthIn(max = JunctionCard.MAX_WIDTH_DP.dp), RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = said }) {
            // Just a quiet label: the banner above already carries the maneuver and its distance.
            Text(
                "Junction", color = c.muted, fontSize = cappedSp(11f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold, maxLines = 1,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 0.dp),
            )
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Canvas(
                    (if (showLanes) Modifier.size(JunctionCard.SCHEMATIC_DP.dp) else Modifier.fillMaxWidth().height(JunctionCard.SCHEMATIC_DP.dp))
                        .clearAndSetSemantics {},
                ) {
                val pad = 8.dp.toPx()
                val half = (minOf(size.width, size.height) / 2 - pad).coerceAtLeast(1f)
                val k = half / schematic.extent
                val cx = size.width / 2
                val cy = size.height / 2
                fun path(points: List<SPoint>) = Path().apply {
                    points.forEachIndexed { i, p -> if (i == 0) moveTo(cx + p.x * k, cy + p.y * k) else lineTo(cx + p.x * k, cy + p.y * k) }
                }
                val all = schematic.approach + schematic.exit.drop(1)
                val wide = 14.dp.toPx()
                val casingStroke = Stroke(wide + 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val roadStroke = Stroke(wide, cap = StrokeCap.Round, join = StrokeJoin.Round)
                // Other roads first, muted (fainter still when inferred), so the route's road sits on top of them.
                val branchAlpha = if (schematic.branchesInferred) 0.4f else 0.62f
                val branchWide = wide * 0.78f
                val branchStroke = Stroke(branchWide, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val branchCasing = Stroke(branchWide + 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                for (b in schematic.branches) if (b.size >= 2) drawPath(path(b), casing.copy(alpha = branchAlpha), style = branchCasing)
                drawPath(path(all), casing, style = casingStroke)
                for (b in schematic.branches) if (b.size >= 2) drawPath(path(b), road.copy(alpha = branchAlpha), style = branchStroke)
                drawPath(path(all), road, style = roadStroke)

                // The route's road: a soft wide halo, then a thick accent ribbon, so the way out is unmistakable.
                val exitPath = path(schematic.exit)
                drawPath(exitPath, c.accent.copy(alpha = 0.22f), style = Stroke(wide + 10.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                val ribbon = 6.dp.toPx()
                drawPath(path(schematic.approach), c.accent.copy(alpha = 0.55f), style = Stroke(ribbon, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(exitPath, c.accent, style = Stroke(ribbon, cap = StrokeCap.Round, join = StrokeJoin.Round))

                // Direction chevrons up the way out, so the schematic reads as travel, not just a line.
                val e = schematic.exit
                if (e.size >= 2) {
                    val pts = e.map { Offset(cx + it.x * k, cy + it.y * k) }
                    val chevron = 5.dp.toPx()
                    var acc = 0f
                    var next = 22.dp.toPx()
                    for (i in 1 until pts.size) {
                        val seg = (pts[i] - pts[i - 1])
                        val len = hypot(seg.x.toDouble(), seg.y.toDouble()).toFloat()
                        if (len < 0.01f) continue
                        val a = atan2(seg.y.toDouble(), seg.x.toDouble())
                        var t = 0f
                        while (acc + (len - t) >= next) {
                            t += next - acc
                            acc = 0f
                            next = 26.dp.toPx()
                            val px = pts[i - 1].x + (seg.x) * (t / len)
                            val py = pts[i - 1].y + (seg.y) * (t / len)
                            val chev = Path().apply {
                                moveTo(px + (kotlin.math.cos(a + 2.5) * chevron).toFloat(), py + (kotlin.math.sin(a + 2.5) * chevron).toFloat())
                                lineTo(px, py)
                                lineTo(px + (kotlin.math.cos(a - 2.5) * chevron).toFloat(), py + (kotlin.math.sin(a - 2.5) * chevron).toFloat())
                            }
                            drawPath(chev, Color.White.copy(alpha = 0.85f), style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                        acc += len - t
                    }
                    // A bold arrow head at the way out's tip.
                    val tip = e.last()
                    val prev = e.asReversed().firstOrNull { hypot((it.x - tip.x).toDouble(), (it.y - tip.y).toDouble()) * k > 8.dp.toPx() } ?: e[e.size - 2]
                    val a = atan2((tip.y - prev.y).toDouble(), (tip.x - prev.x).toDouble())
                    val tx = cx + tip.x * k
                    val ty = cy + tip.y * k
                    val hl = 13.dp.toPx()
                    val head = Path().apply {
                        moveTo(tx + (kotlin.math.cos(a) * 5.dp.toPx()).toFloat(), ty + (kotlin.math.sin(a) * 5.dp.toPx()).toFloat())
                        lineTo(tx + (kotlin.math.cos(a + 2.5) * hl).toFloat(), ty + (kotlin.math.sin(a + 2.5) * hl).toFloat())
                        lineTo(tx + (kotlin.math.cos(a - 2.5) * hl).toFloat(), ty + (kotlin.math.sin(a - 2.5) * hl).toFloat())
                        close()
                    }
                    drawPath(head, Color.White, style = Stroke(5.dp.toPx(), join = StrokeJoin.Round))
                    drawPath(head, c.accent)
                }
                // The car at the foot of the approach.
                schematic.approach.firstOrNull()?.let { s ->
                    val p = Offset(cx + s.x * k, cy + s.y * k)
                    drawCircle(Color.White, 6.dp.toPx(), p)
                    drawCircle(c.accent, 4.dp.toPx(), p)
                }
                }
                if (showLanes) {
                    // The lane arrows beside the picture: the lane(s) to take lifted, the rest dimmed.
                    BoxWithConstraints(Modifier.weight(1f).padding(start = 8.dp), contentAlignment = Alignment.Center) {
                        val cell = JunctionCard.laneCellDp(lanes.size, maxWidth.value).dp
                        LaneStrip(lanes, leftHandTraffic, cellWidth = cell, cellHeight = 40.dp, describe = false, onGlass = true)
                    }
                }
            }
        }
    }
}
