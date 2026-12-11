package org.orbitmaps.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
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
        "Speed $speed ${units.speedUnit}. " + zoneLine(z, units)

    /** The zone part alone, for the speed pill's small text: "Average speed check: average 26 km/h, 1.2 km left". */
    fun zoneLine(z: ZoneTracker.Shown, units: Units): String =
        "Average speed check: average ${average(z.averageKmh, units)}" +
            (if (z.averageKmh != null) " ${units.speedUnit}" else "") + (if (z.over) ", over the limit" else "") +
            ", ${units.distance(z.leftM)} left"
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
