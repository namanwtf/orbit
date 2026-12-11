package org.orbitmaps.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/** The words of the railway crossing chip. Pure. */
object RailCrossingText {
    /** Closer than this the chip says "ahead" rather than a distance. */
    const val NEAR_M = 50.0

    /** "Railway crossing in 350 m", or "Railway crossing ahead" close to it; [distance] is formatted. */
    fun line(distanceM: Double, distance: String): String =
        if (distanceM <= NEAR_M) "Railway crossing ahead" else "Railway crossing in $distance"
}

/**
 * A mapped railway level crossing ahead on the route ([org.orbitmaps.app.nav.RailCrossingWatch]):
 * a frosted chip like the speed camera's, with a small warning sign. A polite live region, so
 * TalkBack reads it once as it comes up.
 */
@Composable
fun RailCrossingChip(distanceM: Double, units: Units, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    val text = RailCrossingText.line(distanceM, units.distance(distanceM).toString())
    Frosted(modifier.widthIn(max = 280.dp), RoundedCornerShape(16.dp)) {
        Row(
            Modifier
                .padding(horizontal = 12.dp, vertical = 9.dp)
                .semantics(mergeDescendants = true) {
                    contentDescription = text
                    liveRegion = LiveRegionMode.Polite
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RailCrossingGlyph(22.dp)
            Spacer(Modifier.width(8.dp))
            Text(text, color = c.text, style = tabularFigures(), fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * The warning sign for a level crossing with a gate: a white triangle with a red border and a
 * barrier inside. Drawn in sign colours in both themes, as the speed-limit sign is.
 */
@Composable
fun RailCrossingGlyph(size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val border = w * 0.11f
        val top = h * 0.06f
        val bottom = h * 0.92f
        val triangle = Path().apply {
            moveTo(w / 2f, top)
            lineTo(w * 0.97f, bottom)
            lineTo(w * 0.03f, bottom)
            close()
        }
        drawPath(triangle, SIGN_WHITE)
        drawPath(triangle, SIGN_RED, style = Stroke(width = border, join = StrokeJoin.Round))
        // The barrier: two rails over three posts, in the lower middle of the triangle.
        val ink = SIGN_INK
        val line = w * 0.07f
        val left = w * 0.32f
        val right = w * 0.68f
        val railTop = h * 0.56f
        val railLow = h * 0.67f
        val foot = h * 0.80f
        drawLine(ink, Offset(left, railTop), Offset(right, railTop), line, StrokeCap.Round)
        drawLine(ink, Offset(left, railLow), Offset(right, railLow), line, StrokeCap.Round)
        for (x in floatArrayOf(left + line, w / 2f, right - line)) {
            drawLine(ink, Offset(x, railTop - h * 0.05f), Offset(x, foot), line, StrokeCap.Round)
        }
    }
}

private val SIGN_WHITE = Color(0xFFFFFFFF)
private val SIGN_RED = Color(0xFFDC2626)
private val SIGN_INK = Color(0xFF111827)
