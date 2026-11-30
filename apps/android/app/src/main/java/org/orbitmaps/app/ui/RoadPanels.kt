package org.orbitmaps.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import kotlin.math.atan2
import kotlin.math.hypot

/** Speed camera ahead; red when speeding toward it. */
@Composable
fun CameraChip(alert: CameraAlert, units: Units, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    val d = units.distance(alert.distance)
    val limit = alert.limitKmh?.let { if (units.speedUnit == "mph") "${(it / 1.609344).toInt()} mph" else "$it km/h" }
    val text = "Speed camera in $d" + (limit?.let { " · $it" } ?: "")
    Frosted(modifier.widthIn(max = 280.dp), RoundedCornerShape(16.dp), tint = if (alert.speeding) c.dangerFill else null) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 9.dp).semantics(mergeDescendants = true) { contentDescription = text },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlyphIcon(Glyph.CAMERA, if (alert.speeding) Color.White else c.dangerInk, 20.dp)
            Spacer(Modifier.width(8.dp))
            Text(text, color = if (alert.speeding) Color.White else c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/**
 * The camera edge pulse as a stepped animation: a triangle wave between
 * [MIN] and [MAX] alpha over [PERIOD_MS], sampled at most every [FRAME_MS]
 * (10 frames a second), instead of a frame-rate animation that would redraw
 * the screen 60-120 times a second for as long as the alert lasts.
 */
object EdgePulse {
    const val FRAME_MS = 100L
    const val PERIOD_MS = 1_400L
    const val MIN = 0.45f
    const val MAX = 1f

    /** The steady tint in battery saver. */
    const val STEADY = 0.8f

    /** Alpha [elapsedMs] after the pulse started, held for the whole [FRAME_MS] step. */
    fun alphaAt(elapsedMs: Long): Float {
        val stepped = (elapsedMs.coerceAtLeast(0L) / FRAME_MS) * FRAME_MS
        val phase = (stepped % PERIOD_MS).toFloat() / PERIOD_MS
        val wave = if (phase < 0.5f) phase * 2f else (1f - phase) * 2f
        return MIN + (MAX - MIN) * wave
    }
}

/**
 * Red pulse around the screen edge near a speed camera. The pulse changes
 * only the layer alpha (no recomposition, no redraw of the gradients), in
 * [EdgePulse] steps of at most 10 a second, and runs only while the alert is
 * on and the screen is drawing (it waits for a frame before each step); in
 * battery saver it is a steady tint.
 */
@Composable
fun CameraEdgePulse(strong: Boolean, animate: Boolean, modifier: Modifier = Modifier) {
    val alpha = remember { mutableFloatStateOf(if (animate) EdgePulse.MIN else EdgePulse.STEADY) }
    LaunchedEffect(animate) {
        if (!animate) {
            alpha.floatValue = EdgePulse.STEADY
            return@LaunchedEffect
        }
        val start = withFrameMillis { it }
        while (true) {
            val now = withFrameMillis { it }
            alpha.floatValue = EdgePulse.alphaAt(now - start)
            delay(EdgePulse.FRAME_MS)
        }
    }
    val edge = Color(0xFFEF4444)
    Box(
        modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha.floatValue }
            .drawBehind {
                val w = (if (strong) 28.dp else 18.dp).toPx()
                val solid = edge.copy(alpha = 0.85f)
                val clear = edge.copy(alpha = 0f)
                drawRect(Brush.verticalGradient(listOf(solid, clear), 0f, w), size = size.copy(height = w))
                drawRect(Brush.verticalGradient(listOf(clear, solid), size.height - w, size.height), topLeft = Offset(0f, size.height - w), size = size.copy(height = w))
                drawRect(Brush.horizontalGradient(listOf(solid, clear), 0f, w), size = size.copy(width = w))
                drawRect(Brush.horizontalGradient(listOf(clear, solid), size.width - w, size.width), topLeft = Offset(size.width - w, 0f), size = size.copy(width = w))
            }
            .semantics { contentDescription = "Speed camera alert" },
    )
}

/** Fix quality at a glance; tap for the satellite panel. Uses the fix's accuracy only: no extra GNSS callbacks. */
@Composable
fun GpsChip(accuracyM: Double?, simulating: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    val (dot, label) = when {
        simulating -> c.muted to "Simulated"
        accuracyM == null -> c.warningInk to "GPS"
        accuracyM <= 10 -> c.goodInk to "GPS ±${accuracyM.toInt().coerceAtLeast(1)} m"
        accuracyM <= 30 -> c.warningInk to "GPS ±${accuracyM.toInt()} m"
        else -> c.dangerInk to "GPS weak"
    }
    Frosted(modifier, RoundedCornerShape(14.dp)) {
        Row(
            Modifier
                .clickable(onClick = onClick, role = Role.Button)
                .minTouchHeight()
                .padding(horizontal = 10.dp, vertical = 7.dp)
                .semantics { contentDescription = "$label. Show satellites" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlyphIcon(Glyph.SATELLITE, c.text, 16.dp)
            Spacer(Modifier.width(6.dp))
            Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(6.dp))
            Text(label, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Car parks near the destination (OSM amenity=parking): name, tags, distance to the destination. */
@Composable
fun ParkingList(items: List<Ahead>, units: Units, modifier: Modifier = Modifier, framed: Boolean = true) {
    val c = LocalOrbitColors.current
    val body: @Composable () -> Unit = {
        Column(Modifier.padding(vertical = 6.dp)) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                // The "P" sign is decorative: the heading next to it says it.
                Box(Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)).background(c.accentFill).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                    Text("P", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(8.dp))
                Text("Parking near destination", color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            }
            for (a in items) {
                Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(RoadAhead.label(a.feature), color = c.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val tags = RoadAhead.parkingTags(a.feature)
                        if (tags.isNotEmpty()) Text(tags.joinToString(" · "), color = c.muted, fontSize = 12.sp)
                    }
                    Text(units.distance(a.distance).toString(), color = c.muted, fontSize = 13.sp)
                }
            }
        }
    }
    if (framed) Frosted(modifier.fillMaxWidth().widthIn(max = 320.dp), RoundedCornerShape(16.dp)) { body() } else Box(modifier) { body() }
}

/**
 * Junction view: the route through the next complex junction as a small
 * heading-up schematic (approach from the bottom, the way out highlighted),
 * drawn from the route geometry. It is a schematic of the route only, not
 * of every road at the junction.
 */
@Composable
fun JunctionView(schematic: Schematic, distanceText: String, verb: String, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    val road = if (c.night) Color(0xFF475569) else Color(0xFF94A3B8)
    val casing = if (c.night) Color(0xFF0B1220) else Color(0xFFFFFFFF)
    Frosted(modifier.size(width = 168.dp, height = 150.dp), RoundedCornerShape(18.dp)) {
        // One TalkBack item: the drawing and the distance over it.
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Junction view: $verb in $distanceText" }) {
            val pad = 18.dp.toPx()
            val half = (minOf(size.width, size.height) / 2 - pad).coerceAtLeast(1f)
            val k = half / schematic.extent
            val cx = size.width / 2
            val cy = size.height / 2 + 8.dp.toPx()
            fun path(points: List<SPoint>) = Path().apply {
                points.forEachIndexed { i, p -> if (i == 0) moveTo(cx + p.x * k, cy + p.y * k) else lineTo(cx + p.x * k, cy + p.y * k) }
            }
            val all = schematic.approach + schematic.exit.drop(1)
            val wide = 16.dp.toPx()
            val casingStroke = Stroke(wide + 4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val roadStroke = Stroke(wide, cap = StrokeCap.Round, join = StrokeJoin.Round)
            // Other roads first, muted (fainter still when guessed rather than mapped), then the route's road on top.
            val branchAlpha = if (schematic.branchesInferred) 0.45f else 0.7f
            val branchStroke = Stroke(wide * 0.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val branchCasing = Stroke(wide * 0.8f + 4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            for (b in schematic.branches) if (b.size >= 2) drawPath(path(b), casing.copy(alpha = branchAlpha), style = branchCasing)
            drawPath(path(all), casing, style = casingStroke)
            for (b in schematic.branches) if (b.size >= 2) drawPath(path(b), road.copy(alpha = branchAlpha), style = branchStroke)
            drawPath(path(all), road, style = roadStroke)
            // The route: approach in the accent colour, continuing through the way out with an arrow head.
            val line = 6.dp.toPx()
            drawPath(path(schematic.approach), c.accent.copy(alpha = 0.6f), style = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path(schematic.exit), c.accent, style = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round))
            val e = schematic.exit
            if (e.size >= 2) {
                val tip = e.last()
                val prev = e.asReversed().firstOrNull { hypot((it.x - tip.x).toDouble(), (it.y - tip.y).toDouble()) * k > 6.dp.toPx() } ?: e[e.size - 2]
                val a = atan2((tip.y - prev.y).toDouble(), (tip.x - prev.x).toDouble())
                val tx = cx + tip.x * k
                val ty = cy + tip.y * k
                val len = 14.dp.toPx()
                val head = Path().apply {
                    moveTo(tx + (kotlin.math.cos(a) * 4.dp.toPx()).toFloat(), ty + (kotlin.math.sin(a) * 4.dp.toPx()).toFloat())
                    lineTo(tx + (kotlin.math.cos(a + 2.5) * len).toFloat(), ty + (kotlin.math.sin(a + 2.5) * len).toFloat())
                    lineTo(tx + (kotlin.math.cos(a - 2.5) * len).toFloat(), ty + (kotlin.math.sin(a - 2.5) * len).toFloat())
                    close()
                }
                drawPath(head, c.accent)
            }
            // The car at the bottom of the approach.
            schematic.approach.firstOrNull()?.let { s -> drawCircle(Color.White, 4.dp.toPx(), Offset(cx + s.x * k, cy + s.y * k)) }
        }
        Text(
            distanceText,
            color = c.text,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopStart).padding(horizontal = 10.dp, vertical = 6.dp).clearAndSetSemantics {},
        )
    }
}

/** Small round map button used on the HUD (overview, re-center). */
@Composable
fun HudButton(glyph: Glyph, description: String, active: Boolean = false, onClick: () -> Unit) {
    val c = LocalOrbitColors.current
    Frosted(Modifier.size(48.dp), CircleShape, tint = if (active) c.accentDeep else null) {
        Box(
            Modifier.fillMaxSize().clickable(onClick = onClick, role = Role.Button).semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) { GlyphIcon(glyph, if (active) Color.White else c.text, 24.dp) }
    }
}

/**
 * On-screen zoom control: a connected ＋ / − pair, as Amap and most nav apps
 * have (Orbit relied on pinch alone). A vertical frosted pill matching the
 * other map buttons; each half is a full [MinTouch] target. The presses go to
 * [onZoomIn]/[onZoomOut], which step the map zoom one level and, while
 * following, feed the follow camera's user-zoom bias so they behave like a
 * pinch and never fight the follow. One camera move per press — nothing loops.
 */
@Composable
fun ZoomControls(onZoomIn: () -> Unit, onZoomOut: () -> Unit, modifier: Modifier = Modifier, backdrop: Boolean = false) {
    val c = LocalOrbitColors.current
    Frosted(modifier.width(48.dp), RoundedCornerShape(16.dp), backdrop = backdrop) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            ZoomHalf(Glyph.PLUS, "Zoom in", onZoomIn)
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.glassEdge))
            ZoomHalf(Glyph.MINUS, "Zoom out", onZoomOut)
        }
    }
}

@Composable
private fun ZoomHalf(glyph: Glyph, description: String, onClick: () -> Unit) {
    val c = LocalOrbitColors.current
    Box(
        Modifier
            .minTouchSize()
            .clickable(onClick = onClick, role = Role.Button)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { GlyphIcon(glyph, c.text, 22.dp) }
}

/**
 * Amap-style "exit ahead" sign: the next motorway exit the route reaches —
 * its exit number and destination with the distance to it — from the exits
 * Orbit already matches onto the route ([RoadAhead.nextExit]). It sits in the
 * alert column while an exit is in range and the turn card is not already
 * showing it. Decorative drawing aside, it reads as one TalkBack item.
 */
@Composable
fun ExitAheadCard(exit: Ahead, units: Units, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    val label = RoadAhead.label(exit.feature)
    val dist = units.distance(exit.distance)
    Frosted(modifier.widthIn(max = 260.dp), RoundedCornerShape(16.dp)) {
        Row(
            Modifier
                .padding(horizontal = 12.dp, vertical = 9.dp)
                .semantics(mergeDescendants = true) { contentDescription = "Exit ahead: $label, in $dist" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // A small green exit tab, the motorway-sign colour, with the exit glyph.
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(7.dp)).background(c.goodFill),
                contentAlignment = Alignment.Center,
            ) { GlyphIcon(Glyph.EXIT, Color.White, 20.dp) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Text(label, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("in ${dist}", color = c.muted, fontSize = 13.sp, maxLines = 1)
            }
        }
    }
}

/** Stats row: label under a big value (arrival screen). */
@Composable
fun Stat(value: String, label: String, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    // Read as "12 km, Distance".
    Column(modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(value, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(label, color = c.muted, fontSize = 12.sp)
    }
}
