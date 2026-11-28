package org.orbitmaps.app.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    Frosted(modifier.widthIn(max = 280.dp), RoundedCornerShape(16.dp), tint = if (alert.speeding) c.danger.copy(alpha = 0.92f) else null) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 9.dp).semantics { contentDescription = text },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlyphIcon(Glyph.CAMERA, if (alert.speeding) Color.White else c.danger, 20.dp)
            Spacer(Modifier.width(8.dp))
            Text(text, color = if (alert.speeding) Color.White else c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/**
 * Red pulse around the screen edge near a speed camera. The pulse animates
 * only the layer alpha (no recomposition) and runs only while the alert is
 * on; in battery saver it is a steady tint.
 */
@Composable
fun CameraEdgePulse(strong: Boolean, animate: Boolean, modifier: Modifier = Modifier) {
    val alpha = if (animate) {
        val t = rememberInfiniteTransition(label = "camera-pulse")
        t.animateFloat(0.45f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "camera-pulse-alpha")
    } else {
        remember { androidx.compose.runtime.mutableFloatStateOf(0.8f) }
    }
    val edge = Color(0xFFEF4444)
    Box(
        modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha.value }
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
        accuracyM == null -> c.warning to "GPS"
        accuracyM <= 10 -> c.good to "GPS ±${accuracyM.toInt().coerceAtLeast(1)} m"
        accuracyM <= 30 -> c.warning to "GPS ±${accuracyM.toInt()} m"
        else -> c.danger to "GPS weak"
    }
    Frosted(modifier, RoundedCornerShape(14.dp)) {
        Row(
            Modifier
                .clickable(onClick = onClick)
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

private fun glyphFor(kind: String): Glyph = when (kind) {
    "toll" -> Glyph.TOLL
    "exit" -> Glyph.EXIT
    "services", "rest_area" -> Glyph.SERVICES
    "parking" -> Glyph.PARKING
    "camera" -> Glyph.CAMERA
    else -> Glyph.FLAG
}

/** Next tolls, exits and services on a motorway, Amap's highway mode. */
@Composable
fun HighwayPanel(items: List<Ahead>, units: Units, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    Frosted(modifier.fillMaxWidth().widthIn(max = 320.dp), RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(vertical = 4.dp).semantics { contentDescription = "Ahead on this road" }) {
            for (a in items) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    val tint = when (a.feature.kind) {
                        "toll" -> c.warning
                        "exit" -> c.good
                        else -> c.accent
                    }
                    Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(tint.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                        GlyphIcon(glyphFor(a.feature.kind), tint, 18.dp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(RoadAhead.label(a.feature), color = c.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Text(units.distance(a.distance).toString(), color = c.muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** Car parks near the destination (OSM amenity=parking): name, tags, distance to the destination. */
@Composable
fun ParkingList(items: List<Ahead>, units: Units, modifier: Modifier = Modifier, framed: Boolean = true) {
    val c = LocalOrbitColors.current
    val body: @Composable () -> Unit = {
        Column(Modifier.padding(vertical = 6.dp).semantics { contentDescription = "Parking near your destination" }) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)).background(c.accent), contentAlignment = Alignment.Center) {
                    Text("P", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(8.dp))
                Text("Parking near destination", color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            for (a in items) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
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
            // Other roads first (neutral), then the route's road on top.
            for (b in schematic.branches) if (b.size >= 2) drawPath(path(b), casing, style = casingStroke)
            drawPath(path(all), casing, style = casingStroke)
            for (b in schematic.branches) if (b.size >= 2) drawPath(path(b), road, style = roadStroke)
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
            modifier = Modifier.align(Alignment.TopStart).padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

/** Small round map button used on the HUD (overview, re-center). */
@Composable
fun HudButton(glyph: Glyph, description: String, active: Boolean = false, onClick: () -> Unit) {
    val c = LocalOrbitColors.current
    Frosted(Modifier.size(48.dp), CircleShape, tint = if (active) c.accentDeep else null) {
        Box(
            Modifier.fillMaxSize().clickable(onClick = onClick).semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) { GlyphIcon(glyph, if (active) Color.White else c.text, 24.dp) }
    }
}

/** Stats row: label under a big value (arrival screen). */
@Composable
fun Stat(value: String, label: String, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(value, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(label, color = c.muted, fontSize = 12.sp)
    }
}
