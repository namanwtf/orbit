package org.orbitmaps.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import org.orbitmaps.app.nav.SpeedBreakerWatch

/** The words of the speed breaker note (ui/DriveNotes). Pure. */
object SpeedBreakerText {
    /** Closer than this (or among the bumps) the note says "ahead" rather than a distance. */
    const val NEAR_M = 50.0

    /** "Speed breaker in 150 m", "Speed breakers in 150 m", or "... ahead" close by; [distance] is formatted. */
    fun line(sign: SpeedBreakerWatch.Sign, distance: String): String {
        val what = if (sign.several) "Speed breakers" else "Speed breaker"
        return if (sign.distanceM <= NEAR_M) "$what ahead" else "$what in $distance"
    }
}

/**
 * The speed breaker warning sign: a white triangle with a red border and a hump on the road
 * inside. Drawn in sign colours in both themes, as the railway crossing sign is.
 */
@Composable
fun SpeedBreakerGlyph(size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val top = h * 0.06f
        val bottom = h * 0.92f
        val triangle = Path().apply {
            moveTo(w / 2f, top)
            lineTo(w * 0.97f, bottom)
            lineTo(w * 0.03f, bottom)
            close()
        }
        drawPath(triangle, BUMP_SIGN_WHITE)
        drawPath(triangle, BUMP_SIGN_RED, style = Stroke(width = w * 0.11f, join = StrokeJoin.Round))
        // The road and a hump on it, in the lower middle of the triangle.
        val line = w * 0.07f
        val road = h * 0.76f
        val left = w * 0.26f
        val right = w * 0.74f
        val humpW = w * 0.24f
        val humpH = h * 0.20f
        drawLine(BUMP_SIGN_INK, Offset(left, road), Offset(w / 2f - humpW / 2f, road), line, StrokeCap.Round)
        drawLine(BUMP_SIGN_INK, Offset(w / 2f + humpW / 2f, road), Offset(right, road), line, StrokeCap.Round)
        drawArc(
            BUMP_SIGN_INK, startAngle = 180f, sweepAngle = 180f, useCenter = false,
            topLeft = Offset(w / 2f - humpW / 2f, road - humpH), size = Size(humpW, humpH * 2f),
            style = Stroke(width = line, cap = StrokeCap.Round),
        )
    }
}

private val BUMP_SIGN_WHITE = Color(0xFFFFFFFF)
private val BUMP_SIGN_RED = Color(0xFFDC2626)
private val BUMP_SIGN_INK = Color(0xFF111827)
