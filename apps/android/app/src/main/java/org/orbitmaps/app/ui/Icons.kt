package org.orbitmaps.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.orbitmaps.app.nav.Maneuver

/** The few UI glyphs Orbit needs, drawn with paths (no icon library in the APK). */
enum class Glyph { SEARCH, CLOSE, SETTINGS, PACKS, LOCATE, VOLUME, MUTED, PLAY, BACK, ROUTE, TRASH, CHECK }

@Composable
fun GlyphIcon(glyph: Glyph, tint: Color, size: Dp = 24.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        scale(this.size.width / 24f, this.size.height / 24f, pivot = Offset.Zero) { drawGlyph(glyph, tint) }
    }
}

private fun DrawScope.drawGlyph(g: Glyph, c: Color) {
    val st = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun path(block: Path.() -> Unit) = drawPath(Path().apply(block), c, style = st)
    when (g) {
        Glyph.SEARCH -> {
            drawCircle(c, 6.5f, Offset(10.5f, 10.5f), style = st)
            path { moveTo(15.5f, 15.5f); lineTo(20f, 20f) }
        }
        Glyph.CLOSE -> path { moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f) }
        Glyph.SETTINGS -> {
            drawCircle(c, 3f, Offset(12f, 12f), style = st)
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0)
                val x1 = 12 + 6.2 * kotlin.math.cos(a)
                val y1 = 12 + 6.2 * kotlin.math.sin(a)
                val x2 = 12 + 8.6 * kotlin.math.cos(a)
                val y2 = 12 + 8.6 * kotlin.math.sin(a)
                path { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }
            }
            drawCircle(c, 6.2f, Offset(12f, 12f), style = st)
        }
        Glyph.PACKS -> {
            path { moveTo(12f, 3f); lineTo(21f, 7.5f); lineTo(12f, 12f); lineTo(3f, 7.5f); close() }
            path { moveTo(3f, 12f); lineTo(12f, 16.5f); lineTo(21f, 12f) }
            path { moveTo(3f, 16.5f); lineTo(12f, 21f); lineTo(21f, 16.5f) }
        }
        Glyph.LOCATE -> {
            drawCircle(c, 6f, Offset(12f, 12f), style = st)
            drawCircle(c, 2.2f, Offset(12f, 12f))
            path { moveTo(12f, 2f); lineTo(12f, 5f); moveTo(12f, 19f); lineTo(12f, 22f); moveTo(2f, 12f); lineTo(5f, 12f); moveTo(19f, 12f); lineTo(22f, 12f) }
        }
        Glyph.VOLUME, Glyph.MUTED -> {
            drawPath(Path().apply { moveTo(4f, 9.5f); lineTo(8f, 9.5f); lineTo(13f, 5f); lineTo(13f, 19f); lineTo(8f, 14.5f); lineTo(4f, 14.5f); close() }, c, style = st)
            if (g == Glyph.VOLUME) {
                path { moveTo(16.5f, 9f); quadraticTo(18.5f, 12f, 16.5f, 15f) }
                path { moveTo(19f, 6.5f); quadraticTo(22.5f, 12f, 19f, 17.5f) }
            } else {
                path { moveTo(16f, 9f); lineTo(22f, 15f); moveTo(22f, 9f); lineTo(16f, 15f) }
            }
        }
        Glyph.PLAY -> drawPath(Path().apply { moveTo(7f, 4.5f); lineTo(19f, 12f); lineTo(7f, 19.5f); close() }, c)
        Glyph.BACK -> path { moveTo(15f, 5f); lineTo(8f, 12f); lineTo(15f, 19f) }
        Glyph.ROUTE -> {
            drawCircle(c, 2.5f, Offset(6f, 18f), style = st)
            drawCircle(c, 2.5f, Offset(18f, 6f), style = st)
            path { moveTo(8.5f, 18f); lineTo(14f, 18f); quadraticTo(18f, 18f, 18f, 14f); quadraticTo(18f, 11f, 14f, 11f); lineTo(10f, 11f); quadraticTo(6f, 11f, 6f, 8f); quadraticTo(6f, 6f, 9f, 6f); lineTo(15.5f, 6f) }
        }
        Glyph.TRASH -> {
            path { moveTo(4f, 7f); lineTo(20f, 7f); moveTo(9f, 7f); lineTo(9f, 4f); lineTo(15f, 4f); lineTo(15f, 7f) }
            path { moveTo(6f, 7f); lineTo(7f, 20f); lineTo(17f, 20f); lineTo(18f, 7f) }
        }
        Glyph.CHECK -> path { moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19f, 7f) }
    }
}

/** Maneuver glyph via [ManeuverPainter] (shared with the notification icon). */
@Composable
fun ManeuverIcon(m: Maneuver, color: Color, size: Dp, modifier: Modifier = Modifier, junction: Boolean = false) {
    val argb = color.toArgb()
    Canvas(modifier.size(size)) {
        drawContext.canvas.nativeCanvas.let { ManeuverPainter.draw(it, m, this.size.width, argb, junction) }
    }
}
