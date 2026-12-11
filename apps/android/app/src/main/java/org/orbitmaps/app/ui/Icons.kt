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
enum class Glyph { SEARCH, CLOSE, SETTINGS, PACKS, LOCATE, VOLUME, MUTED, VOLUME_ALERTS, PLAY, BACK, ROUTE, TRASH, CHECK, CAMERA, SATELLITE, TOLL, SERVICES, PARKING, OVERVIEW, LIGHTS, FLAG, HOTEL, TRACK, SHARE, STOP, PLUS, MINUS, EMERGENCY, DRIVE, MORE, TUNE, CHEVRON_DOWN, MAP, LOCK, INFO, UPDATE }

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
        // Offline regions: a cloud with an arrow down into it (a map kept on the phone).
        Glyph.PACKS -> {
            path {
                moveTo(7f, 17.5f); quadraticTo(3f, 17.5f, 3f, 13.8f); quadraticTo(3f, 10.4f, 6.6f, 10.2f)
                quadraticTo(7.6f, 5.5f, 12f, 5.5f); quadraticTo(16.4f, 5.5f, 17.3f, 9.8f)
                quadraticTo(21f, 10.2f, 21f, 13.8f); quadraticTo(21f, 17.5f, 17f, 17.5f)
            }
            path { moveTo(12f, 10.5f); lineTo(12f, 20f); moveTo(9f, 17f); lineTo(12f, 20f); lineTo(15f, 17f) }
        }
        Glyph.LOCATE -> {
            drawCircle(c, 6f, Offset(12f, 12f), style = st)
            drawCircle(c, 2.2f, Offset(12f, 12f))
            path { moveTo(12f, 2f); lineTo(12f, 5f); moveTo(12f, 19f); lineTo(12f, 22f); moveTo(2f, 12f); lineTo(5f, 12f); moveTo(19f, 12f); lineTo(22f, 12f) }
        }
        Glyph.VOLUME, Glyph.MUTED, Glyph.VOLUME_ALERTS -> {
            drawPath(Path().apply { moveTo(4f, 9.5f); lineTo(8f, 9.5f); lineTo(13f, 5f); lineTo(13f, 19f); lineTo(8f, 14.5f); lineTo(4f, 14.5f); close() }, c, style = st)
            if (g == Glyph.VOLUME) {
                path { moveTo(16.5f, 9f); quadraticTo(18.5f, 12f, 16.5f, 15f) }
                path { moveTo(19f, 6.5f); quadraticTo(22.5f, 12f, 19f, 17.5f) }
            } else if (g == Glyph.VOLUME_ALERTS) {
                // Alerts only: the speaker with a "!" (warnings still sound, the talking does not).
                path { moveTo(18.5f, 7f); lineTo(18.5f, 13f) }
                drawCircle(c, 1.3f, Offset(18.5f, 16.8f))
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
        Glyph.CAMERA -> {
            drawRoundRect(c, Offset(3f, 7f), androidx.compose.ui.geometry.Size(12.5f, 10f), androidx.compose.ui.geometry.CornerRadius(2f))
            drawPath(Path().apply { moveTo(16f, 10.5f); lineTo(21f, 7.5f); lineTo(21f, 16.5f); lineTo(16f, 13.5f); close() }, c)
        }
        Glyph.SATELLITE -> {
            // Body with two solar panels and a signal arc.
            path { moveTo(9.5f, 9.5f); lineTo(14.5f, 14.5f) }
            path { moveTo(4f, 9f); lineTo(9f, 4f); lineTo(11.5f, 6.5f); lineTo(6.5f, 11.5f); close() }
            path { moveTo(12.5f, 17.5f); lineTo(17.5f, 12.5f); lineTo(20f, 15f); lineTo(15f, 20f); close() }
            path { moveTo(8f, 13f); lineTo(11f, 16f) }
            path { moveTo(4.5f, 15.5f); quadraticTo(5f, 19f, 8.5f, 19.5f) }
        }
        Glyph.TOLL -> {
            drawRect(c, Offset(3f, 9f), androidx.compose.ui.geometry.Size(4f, 12f), style = st)
            path { moveTo(7f, 11f); lineTo(21f, 11f); lineTo(21f, 14f); lineTo(7f, 14f) }
            path { moveTo(11f, 11f); lineTo(13f, 14f); moveTo(15f, 11f); lineTo(17f, 14f) }
        }
        Glyph.SERVICES -> {
            // Cup with steam.
            path { moveTo(5f, 10f); lineTo(16f, 10f); lineTo(15f, 18f); quadraticTo(14.8f, 20f, 13f, 20f); lineTo(8f, 20f); quadraticTo(6.2f, 20f, 6f, 18f); close() }
            path { moveTo(16f, 12f); quadraticTo(20f, 12f, 19f, 15f); quadraticTo(18.3f, 16.5f, 15.5f, 16f) }
            path { moveTo(9f, 7f); quadraticTo(8f, 5.5f, 9f, 4f); moveTo(12.5f, 7f); quadraticTo(11.5f, 5.5f, 12.5f, 4f) }
        }
        Glyph.PARKING -> {
            drawRoundRect(c, Offset(3.5f, 3.5f), androidx.compose.ui.geometry.Size(17f, 17f), androidx.compose.ui.geometry.CornerRadius(4f), style = st)
            path { moveTo(9.5f, 17f); lineTo(9.5f, 7f); lineTo(13f, 7f); quadraticTo(16f, 7f, 16f, 10f); quadraticTo(16f, 13f, 13f, 13f); lineTo(9.5f, 13f) }
        }
        Glyph.OVERVIEW -> {
            drawRoundRect(c, Offset(3f, 3f), androidx.compose.ui.geometry.Size(18f, 18f), androidx.compose.ui.geometry.CornerRadius(4f), style = st)
            drawCircle(c, 1.8f, Offset(7.5f, 16.5f))
            path { moveTo(7.5f, 16.5f); quadraticTo(9f, 10f, 12f, 12f); quadraticTo(15f, 14f, 16.5f, 7.5f) }
            drawCircle(c, 1.8f, Offset(16.5f, 7.5f), style = st)
        }
        Glyph.LIGHTS -> {
            drawRoundRect(c, Offset(8f, 2.5f), androidx.compose.ui.geometry.Size(8f, 19f), androidx.compose.ui.geometry.CornerRadius(3f), style = st)
            drawCircle(c, 1.8f, Offset(12f, 7f))
            drawCircle(c, 1.8f, Offset(12f, 12f))
            drawCircle(c, 1.8f, Offset(12f, 17f))
        }
        Glyph.HOTEL -> {
            // A bed: headboard, mattress, pillow.
            path { moveTo(3f, 6f); lineTo(3f, 19f); moveTo(21f, 19f); lineTo(21f, 13f); lineTo(3f, 13f); moveTo(3f, 16.5f); lineTo(21f, 16.5f) }
            drawCircle(c, 2f, Offset(7.5f, 10f), style = st)
            path { moveTo(11f, 13f); lineTo(11f, 9.5f); quadraticTo(11f, 8f, 12.5f, 8f); lineTo(18f, 8f); quadraticTo(21f, 8f, 21f, 11f); lineTo(21f, 13f) }
        }
        Glyph.FLAG -> {
            path { moveTo(6f, 21f); lineTo(6f, 4f) }
            drawPath(Path().apply { moveTo(6.5f, 4.5f); lineTo(18f, 4.5f); lineTo(15.5f, 8.5f); lineTo(18f, 12.5f); lineTo(6.5f, 12.5f); close() }, c)
        }
        Glyph.TRACK -> {
            // A winding trail with a start and end dot.
            path { moveTo(5f, 18f); quadraticTo(5f, 13f, 9f, 13f); quadraticTo(15f, 13f, 15f, 9f); quadraticTo(15f, 6f, 19f, 6f) }
            drawCircle(c, 2.2f, Offset(5f, 18f))
            drawCircle(c, 2.2f, Offset(19f, 6f), style = st)
        }
        Glyph.SHARE -> {
            drawCircle(c, 2.4f, Offset(6f, 12f), style = st)
            drawCircle(c, 2.4f, Offset(17f, 5.5f), style = st)
            drawCircle(c, 2.4f, Offset(17f, 18.5f), style = st)
            path { moveTo(8.1f, 10.9f); lineTo(14.9f, 6.6f); moveTo(8.1f, 13.1f); lineTo(14.9f, 17.4f) }
        }
        Glyph.STOP -> drawRoundRect(c, Offset(6f, 6f), androidx.compose.ui.geometry.Size(12f, 12f), androidx.compose.ui.geometry.CornerRadius(2f))
        Glyph.PLUS -> path { moveTo(12f, 5.5f); lineTo(12f, 18.5f); moveTo(5.5f, 12f); lineTo(18.5f, 12f) }
        Glyph.MINUS -> path { moveTo(5.5f, 12f); lineTo(18.5f, 12f) }
        // A steering wheel: the rim, the hub and three spokes (free drive).
        Glyph.DRIVE -> {
            drawCircle(c, 9f, Offset(12f, 12f), style = st)
            drawCircle(c, 2f, Offset(12f, 12f), style = st)
            path { moveTo(3.2f, 11f); lineTo(10f, 11.4f); moveTo(20.8f, 11f); lineTo(14f, 11.4f); moveTo(12f, 14f); lineTo(12f, 20.8f) }
        }
        // Emergency: a beacon light on its base with rays (not a plus, which reads as "add" or zoom).
        Glyph.EMERGENCY -> {
            path { moveTo(4.5f, 20f); lineTo(19.5f, 20f) }
            path { moveTo(7f, 20f); lineTo(7f, 14f); quadraticTo(7f, 9f, 12f, 9f); quadraticTo(17f, 9f, 17f, 14f); lineTo(17f, 20f) }
            path { moveTo(12f, 12.5f); lineTo(12f, 16.5f) }
            path { moveTo(12f, 2.5f); lineTo(12f, 5f); moveTo(4.2f, 5.7f); lineTo(5.9f, 7.4f); moveTo(19.8f, 5.7f); lineTo(18.1f, 7.4f) }
        }
        // More: three dots.
        Glyph.MORE -> {
            drawCircle(c, 1.9f, Offset(5.5f, 12f))
            drawCircle(c, 1.9f, Offset(12f, 12f))
            drawCircle(c, 1.9f, Offset(18.5f, 12f))
        }
        // Options: three sliders.
        Glyph.TUNE -> {
            path { moveTo(4f, 7f); lineTo(20f, 7f); moveTo(4f, 12f); lineTo(20f, 12f); moveTo(4f, 17f); lineTo(20f, 17f) }
            drawCircle(c, 2.2f, Offset(15f, 7f))
            drawCircle(c, 2.2f, Offset(8.5f, 12f))
            drawCircle(c, 2.2f, Offset(13.5f, 17f))
        }
        Glyph.CHEVRON_DOWN -> path { moveTo(6f, 9.5f); lineTo(12f, 15.5f); lineTo(18f, 9.5f) }
        // A folded paper map.
        Glyph.MAP -> {
            path { moveTo(3.5f, 6.5f); lineTo(9f, 4.5f); lineTo(15f, 6.5f); lineTo(20.5f, 4.5f); lineTo(20.5f, 17.5f); lineTo(15f, 19.5f); lineTo(9f, 17.5f); lineTo(3.5f, 19.5f); close() }
            path { moveTo(9f, 4.5f); lineTo(9f, 17.5f); moveTo(15f, 6.5f); lineTo(15f, 19.5f) }
        }
        Glyph.LOCK -> {
            drawRoundRect(c, Offset(5f, 10.5f), androidx.compose.ui.geometry.Size(14f, 10f), androidx.compose.ui.geometry.CornerRadius(2.5f), style = st)
            path { moveTo(8f, 10.5f); lineTo(8f, 8f); quadraticTo(8f, 4f, 12f, 4f); quadraticTo(16f, 4f, 16f, 8f); lineTo(16f, 10.5f) }
            drawCircle(c, 1.4f, Offset(12f, 15.5f))
        }
        Glyph.INFO -> {
            drawCircle(c, 9f, Offset(12f, 12f), style = st)
            path { moveTo(12f, 11f); lineTo(12f, 16.5f) }
            drawCircle(c, 1.3f, Offset(12f, 7.8f))
        }
        // A circular arrow: updates.
        Glyph.UPDATE -> {
            path { moveTo(19f, 12f); quadraticTo(19f, 19f, 12f, 19f); quadraticTo(5f, 19f, 5f, 12f); quadraticTo(5f, 5f, 12f, 5f); quadraticTo(15.5f, 5f, 17.5f, 7.5f) }
            path { moveTo(18f, 3.5f); lineTo(18f, 8f); lineTo(13.5f, 8f) }
        }
    }
}

/** Maneuver glyph via [ManeuverPainter] (shared with the notification icon). */
@Composable
fun ManeuverIcon(m: Maneuver, color: Color, size: Dp, modifier: Modifier = Modifier, junction: Boolean = false, numbered: Boolean = false) {
    val argb = color.toArgb()
    Canvas(modifier.size(size)) {
        drawContext.canvas.nativeCanvas.let { ManeuverPainter.draw(it, m, this.size.width, argb, junction, numbered) }
    }
}
