package org.orbitmaps.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import kotlin.math.cos
import kotlin.math.sin

/**
 * The picture at the top of the first-run screen: the world with Orbit's ring
 * around it (the launcher mark's tilted orbit, with the globe in place of the
 * dot). Drawn, not a bitmap, so it is sharp at any size and costs nothing to
 * ship; the same shaded sphere as the satellite panel's sky view. Decoration
 * only, so it is hidden from accessibility services.
 */
@Composable
fun WelcomeGlobe(modifier: Modifier = Modifier) {
    val colors = LocalOrbitColors.current
    val ring = colors.accent
    Canvas(modifier.clearAndSetSemantics { }) {
        val center = Offset(size.width / 2, size.height / 2)
        val rx = size.minDimension / 2 - 4.dp.toPx()
        val ry = rx * 0.36f
        val r = rx * 0.56f
        val tilt = -24f
        val ringStroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
        val oval = Rect(Offset(center.x - rx, center.y - ry), Size(rx * 2, ry * 2))

        // A soft glow behind everything, so the globe sits in light on the page.
        drawCircle(
            Brush.radialGradient(0f to ring.copy(alpha = 0.22f), 1f to Color.Transparent, center = center, radius = rx * 1.05f),
            rx * 1.05f, center,
        )
        // The back half of the ring, behind the globe.
        rotate(tilt, center) {
            drawArc(ring.copy(alpha = 0.45f), 180f, 180f, false, oval.topLeft, oval.size, style = ringStroke)
        }

        // The globe: radial shading, darker toward the limb, a lighter upper left.
        drawCircle(
            Brush.radialGradient(
                0f to Color(0xFF3F78C4), 0.55f to Color(0xFF1B3F7A), 1f to Color(0xFF07122B),
                center = Offset(center.x - r * 0.35f, center.y - r * 0.4f), radius = r * 1.55f,
            ),
            r, center,
        )
        clipPath(Path().apply { addOval(Rect(center, r)) }) {
            val grid = Color.White.copy(alpha = 0.13f)
            val line = Stroke(0.8.dp.toPx())
            for (lat in listOf(-45.0, 0.0, 45.0)) {
                val rad = Math.toRadians(lat)
                val px = (r * cos(rad)).toFloat()
                val py = px * 0.32f
                val cy = center.y - (r * sin(rad) * 0.9).toFloat()
                drawOval(grid, Offset(center.x - px, cy - py), Size(px * 2, py * 2), style = line)
            }
            for (w in listOf(0.38f, 0.8f)) {
                drawOval(grid, Offset(center.x - r * w, center.y - r), Size(r * w * 2, r * 2), style = line)
            }
            drawLine(grid, Offset(center.x, center.y - r), Offset(center.x, center.y + r), 0.8.dp.toPx())
            // Two abstract landmasses.
            val land = Color(0xFF5FD0A0).copy(alpha = 0.2f)
            drawOval(land, Offset(center.x - r * 0.6f, center.y - r * 0.45f), Size(r * 0.7f, r * 0.5f))
            drawOval(land, Offset(center.x + r * 0.05f, center.y + r * 0.05f), Size(r * 0.55f, r * 0.62f))
            drawCircle(
                Brush.radialGradient(0.7f to Color.Transparent, 1f to Color(0xAA02060F), center = center, radius = r),
                r, center,
            )
        }
        drawCircle(Color(0xFF8FB8FF).copy(alpha = 0.35f), r, center, style = Stroke(1.dp.toPx()))

        // The front half of the ring, over the globe, with a small bright dot travelling on it.
        rotate(tilt, center) {
            drawArc(ring, 0f, 180f, false, oval.topLeft, oval.size, style = ringStroke)
            val t = Math.toRadians(35.0)
            val dot = Offset(center.x + (rx * cos(t)).toFloat(), center.y + (ry * sin(t)).toFloat())
            drawCircle(ring.copy(alpha = 0.3f), 9.dp.toPx(), dot)
            drawCircle(Color(0xFFE5EDFF), 5.dp.toPx(), dot)
        }
    }
}
