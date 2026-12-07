package org.orbitmaps.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.orbitmaps.app.features.ZoneTracker
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.nav.Callout
import org.orbitmaps.app.nav.OverSpeedMonitor
import org.orbitmaps.app.nav.SpeedLimit
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The over-speed glow's timing: one sweep down the screen edges every
 * [PERIOD_MS], stepped at [FRAME_MS] (30 frames a second at most), only
 * while the driver is over the limit.
 */
object EdgeSweep {
    const val PERIOD_MS = 1_200L
    const val FRAME_MS = 33L

    /** Steady alpha of the red edge with reduced motion or in battery saver. */
    const val STEADY = 0.75f

    /** Steady alpha of the softer amber edge over an estimated limit (and after its one sweep). */
    const val ESTIMATED_STEADY = 0.5f

    /** Over an estimated limit the band runs down once as the glow comes on; over a posted one it repeats. */
    const val ESTIMATED_SWEEPS = 1

    /** How many sweeps to run: null for as long as the driver is over. */
    fun sweeps(estimated: Boolean): Int? = if (estimated) ESTIMATED_SWEEPS else null

    /** Whether the sweep still runs [elapsedMs] after the glow came on. */
    fun running(elapsedMs: Long, sweeps: Int?): Boolean = sweeps == null || elapsedMs < sweeps * PERIOD_MS

    /** 0 at the top of a sweep, 1 at the bottom. */
    fun phase(elapsedMs: Long): Float = (elapsedMs.coerceAtLeast(0L) % PERIOD_MS).toFloat() / PERIOD_MS

    /** The top edge flares as a sweep starts and fades as it runs down. */
    fun topAlpha(phase: Float): Float = (1f - phase * 2.5f).coerceIn(0f, 1f)

    /** The bottom edge lights up as the sweep arrives. */
    fun bottomAlpha(phase: Float): Float = ((phase - 0.6f) / 0.4f).coerceIn(0f, 1f)
}

/**
 * Glow around the screen while over the limit: a band of light runs down
 * both side edges from the top flare to the bottom, about once a second. The
 * gradients are drawn once; each step only moves or fades their layers
 * (graphicsLayer), so nothing recomposes or redraws, and the map below draws
 * no frame for it. With "Remove animations" or in battery saver: a steady
 * edge. Composed only while over the limit: no cost otherwise. Silent for
 * TalkBack (the speed bubble says it).
 *
 * Over a posted limit it is red and keeps sweeping. Over an estimated limit
 * ([estimated]: no limit in the map data, only well over the estimate) it is
 * a softer amber edge with a single sweep as it comes on, then still: it says
 * "probably too fast" without the alarm of a posted limit.
 */
@Composable
fun OverSpeedGlow(animate: Boolean, modifier: Modifier = Modifier, estimated: Boolean = false) {
    // The theme's warning amber (the same in light and dark) for an estimate; the speeding red for a posted limit.
    val tint = if (estimated) LocalOrbitColors.current.warning else Color(0xFFEF4444)
    val peak = if (estimated) 0.7f else 0.9f
    BoxWithConstraints(modifier.fillMaxSize().clearAndSetSemantics {}) {
        val edge = 14.dp
        // A thin edge all round, always: where the sweep is not, the screen still reads "too fast".
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = when {
                        estimated -> EdgeSweep.ESTIMATED_STEADY
                        animate -> 0.45f
                        else -> EdgeSweep.STEADY
                    }
                }
                .drawBehind { edges(tint.copy(alpha = 0.8f), edge.toPx(), top = true, bottom = true) },
        )
        if (!animate) return@BoxWithConstraints
        val phase = remember { mutableFloatStateOf(0f) }
        // Keyed on the kind: an estimate turning into a posted limit while over starts the red sweep afresh.
        var sweeping by remember(estimated) { mutableStateOf(true) }
        LaunchedEffect(estimated) {
            val sweeps = EdgeSweep.sweeps(estimated)
            val start = withFrameMillis { it }
            while (true) {
                val t = withFrameMillis { it } - start
                // The estimated glow's one sweep is done: the frame loop ends, the steady edge stays.
                if (!EdgeSweep.running(t, sweeps)) break
                phase.floatValue = EdgeSweep.phase(t)
                delay(EdgeSweep.FRAME_MS)
            }
            sweeping = false
        }
        if (!sweeping) return@BoxWithConstraints
        val h = constraints.maxHeight.toFloat()
        val bandH = maxHeight * 0.4f
        val bandPx = with(LocalDensity.current) { bandH.toPx() }
        // The band down both sides.
        Box(
            Modifier
                .fillMaxWidth()
                .height(bandH)
                .graphicsLayer { translationY = -bandPx + phase.floatValue * (h + bandPx) }
                .drawBehind {
                    val w = 28.dp.toPx()
                    val glow = Brush.verticalGradient(listOf(tint.copy(alpha = 0f), tint.copy(alpha = peak), tint.copy(alpha = 0f)))
                    drawRect(glow, size = Size(w, size.height))
                    drawRect(glow, topLeft = Offset(size.width - w, 0f), size = Size(w, size.height))
                },
        )
        // The flare at the top as a sweep starts, and the bottom as it arrives.
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = EdgeSweep.topAlpha(phase.floatValue) }.drawBehind { edges(tint.copy(alpha = peak + 0.1f), 26.dp.toPx(), top = true, bottom = false, sides = false) })
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = EdgeSweep.bottomAlpha(phase.floatValue) }.drawBehind { edges(tint.copy(alpha = peak + 0.1f), 26.dp.toPx(), top = false, bottom = true, sides = false) })
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.edges(c: Color, w: Float, top: Boolean, bottom: Boolean, sides: Boolean = true) {
    val clear = c.copy(alpha = 0f)
    if (top) drawRect(Brush.verticalGradient(listOf(c, clear), 0f, w), size = size.copy(height = w))
    if (bottom) drawRect(Brush.verticalGradient(listOf(clear, c), size.height - w, size.height), topLeft = Offset(0f, size.height - w), size = size.copy(height = w))
    if (sides) {
        drawRect(Brush.horizontalGradient(listOf(c, clear), 0f, w), size = size.copy(width = w))
        drawRect(Brush.horizontalGradient(listOf(clear, c), size.width - w, size.width), topLeft = Offset(size.width - w, 0f), size = size.copy(width = w))
    }
}

/** Words for the speed alerts: TalkBack, the callout pill and the zone panel. */
object SpeedText {
    /** The limit as the driver reads it, in the speed display's unit ("80 km/h"). */
    fun limit(l: SpeedLimit, units: Units): String = "${OverSpeedMonitor.inUnit(l, units.speedUnit)} ${units.speedUnit}"

    fun overSpeed(limit: SpeedLimit?, units: Units): String =
        when {
            limit == null -> "Over the speed limit"
            limit.inferred -> "Over the estimated speed limit of ${limit(limit, units)}"
            else -> "Over the speed limit of ${limit(limit, units)}"
        }

    /** The pill's number: the limit ahead in the display unit, or "" for a camera without one. */
    fun calloutNumber(c: Callout, units: Units): String = c.limit?.let { OverSpeedMonitor.inUnit(it, units.speedUnit).toString() } ?: ""

    /**
     * "Ahead: speed limit 80 km/h in 900 m" / "Ahead: speed camera, limit 80 km/h, in 900 m".
     * Not "Speed limit …" first: that is how the sign itself reads (and what the emulator tests look for).
     */
    fun callout(c: Callout, units: Units): String {
        val d = units.distance(c.distanceM).toString()
        return when (c.kind) {
            Callout.Kind.LIMIT -> "Ahead: speed limit" + (c.limit?.let { " ${limit(it, units)}" } ?: "") + " in $d"
            Callout.Kind.CAMERA -> "Ahead: speed camera" + (c.limit?.let { ", limit ${limit(it, units)}," } ?: "") + " in $d"
        }
    }

    fun average(kmh: Double?, units: Units): String =
        if (kmh == null) "–" else units.speed(kmh / 3.6).toString()

    fun zoneEntered(z: ZoneTracker.Shown?, e: ZoneTracker.Event.Entered, units: Units): String {
        val limit = e.zone.limit?.let { ", limit ${limit(it, units)}" } ?: ""
        val left = units.distance(z?.leftM ?: e.zone.length)
        return "Average speed check$limit, for $left"
    }

    fun zoneLeft(e: ZoneTracker.Event.Left, units: Units): String {
        val avg = e.averageKmh?.let { ", average ${units.speed(it / 3.6)} ${units.speedUnit}" } ?: ""
        return "End of average speed check$avg" + if (e.over) ", over the limit" else ""
    }

    /** What the speed panel reads as one item inside a zone. */
    fun zonePanel(speed: Int, z: ZoneTracker.Shown, units: Units): String =
        "Speed $speed ${units.speedUnit}. Average speed check: average ${average(z.averageKmh, units)}" +
            (if (z.averageKmh != null) " ${units.speedUnit}" else "") + (if (z.over) ", over the limit" else "") +
            ", ${units.distance(z.leftM)} left"
}

/**
 * The small pill by the speed bubble: the next speed camera (from 1.5 km
 * until the camera chip takes over at 800 m) or limit change ahead, as
 * "80 | 885 m" with a camera icon or a small round sign.
 */
@Composable
fun CalloutPill(c: Callout, units: Units, modifier: Modifier = Modifier) {
    val colors = LocalOrbitColors.current
    val number = SpeedText.calloutNumber(c, units)
    Frosted(modifier.widthIn(max = 200.dp), RoundedCornerShape(14.dp)) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 5.dp).semantics(mergeDescendants = true) { contentDescription = SpeedText.callout(c, units) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (c.kind == Callout.Kind.CAMERA) {
                GlyphIcon(Glyph.CAMERA, colors.dangerInk, 18.dp)
                if (number.isNotEmpty()) Spacer(Modifier.width(5.dp))
            } else {
                // A small ring like the sign's, so the number reads as a limit.
                Box(Modifier.size(9.dp).clip(CircleShape).border(2.dp, Color(0xFFDC2626), CircleShape))
                Spacer(Modifier.width(5.dp))
            }
            if (number.isNotEmpty()) Text(number, color = colors.text, style = tabularFigures(), fontSize = cappedSp(16f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.Bold, maxLines = 1)
            Box(Modifier.padding(horizontal = 6.dp).size(width = 1.dp, height = 16.dp).background(colors.line))
            Text(units.distance(c.distanceM).toString(), color = colors.muted, style = tabularFigures(), fontSize = cappedSp(15f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/**
 * Inside an average-speed zone the speed bubble grows into this panel: the
 * current speed (red over the limit), the average in the zone so far (red
 * when it is over the zone's limit) and the distance left to its end.
 */
@Composable
fun ZoneSpeedPanel(speed: Int, over: Boolean, zone: ZoneTracker.Shown, units: Units, scale: Float, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    // At most 190 dp wide (HudLayoutTest checks that much fits next to the map buttons).
    Frosted(modifier.widthIn(max = 190.dp), RoundedCornerShape(22.dp)) {
        Row(
            Modifier.padding(6.dp).clearAndSetSemantics { contentDescription = SpeedText.zonePanel(speed, zone, units) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.size(56.dp * scale).clip(CircleShape).background(if (over) c.dangerFill else c.inset),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("$speed", color = if (over) Color.White else c.text, style = tabularFigures(), fontSize = cappedSp(21f, FontScaleCap.SIGNS), fontWeight = FontWeight.Bold, lineHeight = cappedSp(21f, FontScaleCap.SIGNS), maxLines = 1)
                Text(units.speedUnit, color = if (over) Color.White else c.muted, fontSize = cappedSp(10f, FontScaleCap.SIGNS), lineHeight = cappedSp(11f, FontScaleCap.SIGNS), maxLines = 1)
            }
            Spacer(Modifier.width(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(end = 8.dp)) {
                Text("Average", color = c.muted, fontSize = cappedSp(11f, FontScaleCap.HUD_WORDS), maxLines = 1)
                Text(
                    SpeedText.average(zone.averageKmh, units),
                    color = if (zone.over) c.dangerInk else c.text, style = tabularFigures(),
                    fontSize = cappedSp(19f, FontScaleCap.HUD_NUMBERS), fontWeight = FontWeight.Bold, maxLines = 1,
                )
                Text("Left", color = c.muted, fontSize = cappedSp(11f, FontScaleCap.HUD_WORDS), maxLines = 1)
                Text(units.distance(zone.leftM).toString(), color = c.text, style = tabularFigures(), fontSize = cappedSp(15f, FontScaleCap.HUD_NUMBERS), fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

/**
 * A polite live region for the speed alerts: [text] is said once when it
 * appears, then cleared after a few seconds, so the same words said again
 * later (the next time over the limit) are announced again.
 */
@Composable
fun SpeedAnnouncement(key: Int, text: String?) {
    var said by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(key) {
        if (key == 0 || text == null) return@LaunchedEffect
        said = text
        delay(ANNOUNCE_CLEAR_MS)
        said = null
    }
    val t = said
    Box(Modifier.size(1.dp).then(if (t != null) Modifier.semantics { liveRegion = LiveRegionMode.Polite; contentDescription = t } else Modifier))
}

private const val ANNOUNCE_CLEAR_MS = 6_000L
