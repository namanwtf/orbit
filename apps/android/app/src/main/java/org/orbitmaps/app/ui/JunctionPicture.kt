package org.orbitmaps.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** When the junction picture hangs under the turn card, kept apart from Compose so it is unit-tested. */
object TurnCardJunction {
    /**
     * Attached when there is a picture ([schematic]: [JunctionSchematic.source] chose one and it could
     * be drawn), the car is in its window ([JunctionSchematic.Enlargement], [distanceM] from the
     * maneuver), and the card is not rerouting (that junction is on the route the car has left).
     */
    fun attached(
        schematic: Schematic?,
        distanceM: Double?,
        rerouting: Boolean,
        leadM: Double = JunctionSchematic.Enlargement.ENLARGE_WITHIN_M,
    ): Boolean =
        !rerouting && schematic != null && distanceM != null && JunctionSchematic.Enlargement.visible(distanceM, leadM)

    /** Height of the picture under the card. */
    const val HEIGHT_DP = 104

    /** The quiet label in the picture's top left corner, as on the junction card it replaces. */
    const val LABEL = "Junction"
}

/**
 * The junction picture at the bottom of the turn card, in the card's colours ([GlassInks]: dark at
 * night, light by day, the route in the map's route ink): the junction's other roads thin and grey (fainter still when guessed rather than mapped), the road through it wider,
 * and the way to take in the route colour with direction chevrons and a bold head. The car's dot
 * sits at the foot of the approach. Heading-up, like the arrow above it. One static canvas, drawn
 * once per fix; it comes and goes with its distance window ([TurnCardJunction]) with no motion of
 * its own. TalkBack reads [description] ([JunctionText]).
 */
@Composable
fun JunctionPicture(schematic: Schematic, description: String, modifier: Modifier = Modifier) {
    val g = glassInk()
    val road = g.road
    val casing = g.roadCasing
    val route = g.route
    Box(modifier.semantics { contentDescription = description }) {
    // Just a quiet label: the card above already carries the maneuver and its distance.
    Text(
        TurnCardJunction.LABEL, color = g.muted, fontSize = cappedSp(13f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold,
        maxLines = 1, modifier = Modifier.padding(start = 14.dp, top = 6.dp).clearAndSetSemantics {},
    )
    Canvas(Modifier.matchParentSize()) {
        val pad = 10.dp.toPx()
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
        // Other roads first, muted, so the route's road sits on top of them.
        val branchAlpha = if (schematic.branchesInferred) 0.4f else 0.62f
        val branchWide = wide * 0.78f
        val branchStroke = Stroke(branchWide, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val branchCasing = Stroke(branchWide + 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        for (b in schematic.branches) if (b.size >= 2) drawPath(path(b), casing.copy(alpha = branchAlpha), style = branchCasing)
        drawPath(path(all), casing, style = casingStroke)
        for (b in schematic.branches) if (b.size >= 2) drawPath(path(b), road.copy(alpha = branchAlpha), style = branchStroke)
        drawPath(path(all), road, style = roadStroke)

        // The way to take: a soft wide halo, then a ribbon in the route colour.
        val exitPath = path(schematic.exit)
        drawPath(exitPath, route.copy(alpha = 0.22f), style = Stroke(wide + 10.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        val ribbon = 6.dp.toPx()
        drawPath(path(schematic.approach), route.copy(alpha = 0.55f), style = Stroke(ribbon, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(exitPath, route, style = Stroke(ribbon, cap = StrokeCap.Round, join = StrokeJoin.Round))

        // Direction chevrons up the way out, so the picture reads as travel, not just a line.
        val e = schematic.exit
        if (e.size >= 2) {
            val pts = e.map { Offset(cx + it.x * k, cy + it.y * k) }
            val chevron = 5.dp.toPx()
            var acc = 0f
            var next = 22.dp.toPx()
            for (i in 1 until pts.size) {
                val seg = pts[i] - pts[i - 1]
                val len = hypot(seg.x.toDouble(), seg.y.toDouble()).toFloat()
                if (len < 0.01f) continue
                val a = atan2(seg.y.toDouble(), seg.x.toDouble())
                var t = 0f
                while (acc + (len - t) >= next) {
                    t += next - acc
                    acc = 0f
                    next = 26.dp.toPx()
                    val px = pts[i - 1].x + seg.x * (t / len)
                    val py = pts[i - 1].y + seg.y * (t / len)
                    val chev = Path().apply {
                        moveTo(px + (cos(a + 2.5) * chevron).toFloat(), py + (sin(a + 2.5) * chevron).toFloat())
                        lineTo(px, py)
                        lineTo(px + (cos(a - 2.5) * chevron).toFloat(), py + (sin(a - 2.5) * chevron).toFloat())
                    }
                    drawPath(chev, Color.White.copy(alpha = 0.85f), style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                acc += len - t
            }
            // A bold head at the way out's tip.
            val tip = e.last()
            val prev = e.asReversed().firstOrNull { hypot((it.x - tip.x).toDouble(), (it.y - tip.y).toDouble()) * k > 8.dp.toPx() } ?: e[e.size - 2]
            val a = atan2((tip.y - prev.y).toDouble(), (tip.x - prev.x).toDouble())
            val tx = cx + tip.x * k
            val ty = cy + tip.y * k
            val hl = 13.dp.toPx()
            val head = Path().apply {
                moveTo(tx + (cos(a) * 5.dp.toPx()).toFloat(), ty + (sin(a) * 5.dp.toPx()).toFloat())
                lineTo(tx + (cos(a + 2.5) * hl).toFloat(), ty + (sin(a + 2.5) * hl).toFloat())
                lineTo(tx + (cos(a - 2.5) * hl).toFloat(), ty + (sin(a - 2.5) * hl).toFloat())
                close()
            }
            drawPath(head, Color.White, style = Stroke(5.dp.toPx(), join = StrokeJoin.Round))
            drawPath(head, route)
        }
        // The car at the foot of the approach.
        schematic.approach.firstOrNull()?.let { s ->
            val p = Offset(cx + s.x * k, cy + s.y * k)
            drawCircle(Color.White, 6.dp.toPx(), p)
            drawCircle(route, 4.dp.toPx(), p)
        }
    }
    }
}
