package org.orbitmaps.app.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The compass ring's side (dp): sized to hug the car rather than sweep out past
 * it (the car sprite is [org.orbitmaps.app.nav.CarScale.MIN_DP]–[org.orbitmaps.app.nav.CarScale.MAX_DP] dp),
 * so its left and right edges no longer read as a band sticking out beside the
 * car. The e2e label check keeps a square of [CompassRingMetrics.keepOutHalfDp]
 * each way around the car clear for it (DriveLabels), and the map's own names
 * keep off the same square (map/LabelKeepOut); both follow this constant, so the
 * ring always fits inside the cleared square.
 */
internal const val COMPASS_RING_DP = 116

/**
 * The compass ring's geometry, kept apart (pure) for unit tests ([CompassRingMetricsTest])
 * and shared with the label keep-out so the ring and the cleared square never drift apart.
 */
object CompassRingMetrics {
    /** Space (dp) between the ring circle and the box edge, where the N/E/S/W letters sit. */
    const val LABEL_INSET_DP = 12f

    /** Clear space (dp) round the ring box, so the cleared square holds the whole ring with room to spare. */
    const val KEEPOUT_MARGIN_DP = 10f

    /** The ring circle's radius (dp) inside a [boxDp]-square: the box half, less the letters' inset. */
    fun ringRadiusDp(boxDp: Int): Float = boxDp / 2f - LABEL_INSET_DP

    /** Half the side (dp) of the square kept clear around the car: the ring box half plus [KEEPOUT_MARGIN_DP]. */
    fun keepOutHalfDp(boxDp: Int): Float = boxDp / 2f + KEEPOUT_MARGIN_DP
}

/**
 * How quiet the compass ring is drawn, kept apart for unit tests: lighter
 * than the route so it never fights it (a hairline ring, faint ticks, the
 * letters a little dimmer than text), with N the one full-strength letter,
 * in red ([NORTH_RED]) as it always was, so north is found at a glance.
 */
object CompassRingStyle {
    const val RING_STROKE_DP = 1f
    const val RING_ALPHA = 0.28f
    const val TICK_ALPHA = 0.32f
    const val LETTER_ALPHA = 0.62f
    /** The N's colour (ARGB), the same red as before the drive screen's redesign. */
    const val NORTH_RED = 0xFFEF4444.toInt()
    const val SIDE_ARC_STROKE_DP = 2f
    const val SIDE_ARC_ALPHA = 0.62f
    const val SIDE_LETTER_ALPHA = 0.85f
}

/**
 * Compass ring around the car: N/E/S/W stay north-locked while the map turns
 * heading-up, and the ring lies flat on the tilted map (rotationX = pitch).
 * With [carRotation] (the car's on-screen turn, as the car sprite uses) an L
 * and an R mark sit inside the ring at the car's left and right sides, so the
 * compass reads against the driver's own left and right. Bearing, pitch and
 * the car's turn are read only in the graphics layer or the draw step, so
 * camera motion redraws this without recomposition. Drawn quietly
 * ([CompassRingStyle]); nothing here animates on its own. Silent for TalkBack
 * (the compass button says the map's orientation).
 */
@Composable
fun CompassRing(
    bearing: State<Float>,
    pitch: State<Float>,
    modifier: Modifier = Modifier,
    carRotation: State<Float>? = null,
) {
    val c = LocalOrbitColors.current
    val ink = if (c.night) Color(0xFFE5EDFF) else Color(0xFF0F172A)
    val ring = ink.copy(alpha = CompassRingStyle.RING_ALPHA)
    val tick = ink.copy(alpha = CompassRingStyle.TICK_ALPHA)
    // Made once per theme, not on every recomposition (the HUD recomposes on each fix).
    val letter = remember(ink) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink.copy(alpha = CompassRingStyle.LETTER_ALPHA).toArgb()
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
    }
    val north = remember(letter) { Paint(letter).apply { color = CompassRingStyle.NORTH_RED } }
    Canvas(
        modifier
            .size(COMPASS_RING_DP.dp)
            .clearAndSetSemantics {}
            .graphicsLayer {
                rotationX = pitch.value
                rotationZ = -bearing.value
                cameraDistance = 12f * density
            },
    ) {
        val r = size.minDimension / 2 - CompassRingMetrics.LABEL_INSET_DP.dp.toPx()
        val center = Offset(size.width / 2, size.height / 2)
        drawCircle(ring, r, center, style = Stroke(width = CompassRingStyle.RING_STROKE_DP.dp.toPx()))
        for (i in 0 until 36) {
            if (i % 9 == 0) continue
            val a = Math.toRadians(i * 10.0)
            val inner = r - (if (i % 3 == 0) 5.dp.toPx() else 2.5.dp.toPx())
            drawLine(
                tick,
                Offset(center.x + (kotlin.math.sin(a) * inner).toFloat(), center.y - (kotlin.math.cos(a) * inner).toFloat()),
                Offset(center.x + (kotlin.math.sin(a) * r).toFloat(), center.y - (kotlin.math.cos(a) * r).toFloat()),
                strokeWidth = 1.dp.toPx(),
            )
        }
        letter.textSize = 11.dp.toPx()
        north.textSize = 13.dp.toPx()
        val nc = drawContext.canvas.nativeCanvas
        for ((text, deg) in COMPASS_LABELS) {
            val a = Math.toRadians(deg)
            val lr = r + 1.dp.toPx()
            val x = center.x + (kotlin.math.sin(a) * lr).toFloat()
            val y = center.y - (kotlin.math.cos(a) * lr).toFloat()
            nc.save()
            nc.rotate(deg.toFloat(), x, y)
            nc.drawText(text, x, y + 5.dp.toPx(), if (text == "N") north else letter)
            nc.restore()
        }
    }
    if (carRotation != null) CompassSides(carRotation, pitch, modifier)
}

/** The compass ring's letters and their bearings. */
private val COMPASS_LABELS = listOf("N" to 0.0, "E" to 90.0, "S" to 180.0, "W" to 270.0)

/** Where the car-relative side marks sit, as screen angles clockwise from up. Kept apart for unit tests. */
object CompassSideMarks {
    /** Inside the ring: clear of the car body (52–64 dp sprite, ~30 dp wide) and of the N/E/S/W letters. */
    const val RADIUS_FRACTION = 0.6f

    /** The bright arc on the bezel at each side: half its sweep, and how far inside the ring it runs (clear of the ticks). */
    const val ARC_HALF_DEG = 16f
    const val ARC_INSET_DP = 9f

    /** The L and R marks for a car turned [carRotationDeg] on screen: at its left and right sides. */
    fun angles(carRotationDeg: Float): List<Pair<String, Float>> =
        listOf("L" to left(carRotationDeg), "R" to right(carRotationDeg))

    /** The L mark's angle ([angles] without a list: the marks are drawn on every camera frame). */
    fun left(carRotationDeg: Float): Float = norm(carRotationDeg - 90f)

    /** The R mark's angle. */
    fun right(carRotationDeg: Float): Float = norm(carRotationDeg + 90f)

    private fun norm(deg: Float): Float = ((deg % 360f) + 360f) % 360f
}

/**
 * The L/R marks of [CompassRing], drawn in the ring's own hand: no filled
 * badge, a short arc on the bezel just inside the ticks at each side of the
 * car, and an upright letter between it and the car, on the same tilted plane
 * as the ring. They follow the car's on-screen turn (heading-up: fixed beside
 * it; north-up: turning with it).
 */
@Composable
private fun CompassSides(carRotation: State<Float>, pitch: State<Float>, modifier: Modifier) {
    val c = LocalOrbitColors.current
    val ink = if (c.night) Color(0xFFE5EDFF) else Color(0xFF0F172A)
    val halo = if (c.night) 0x99000000.toInt() else 0x99FFFFFF.toInt()
    // Re-made only when the theme's ink changes (day/night), not per recomposition or frame.
    val glyph = remember(ink) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink.copy(alpha = CompassRingStyle.SIDE_LETTER_ALPHA).toArgb()
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }
    Canvas(
        modifier
            .size(COMPASS_RING_DP.dp)
            .clearAndSetSemantics {}
            .graphicsLayer {
                rotationX = pitch.value
                cameraDistance = 12f * density
            },
    ) {
        val ringR = size.minDimension / 2 - CompassRingMetrics.LABEL_INSET_DP.dp.toPx()
        val arcR = ringR - CompassSideMarks.ARC_INSET_DP.dp.toPx()
        val r = ringR * CompassSideMarks.RADIUS_FRACTION
        val center = Offset(size.width / 2, size.height / 2)
        val half = CompassSideMarks.ARC_HALF_DEG
        glyph.textSize = 11.dp.toPx()
        glyph.setShadowLayer(2.dp.toPx(), 0f, 0f, halo)
        val nc = drawContext.canvas.nativeCanvas
        val arcInk = ink.copy(alpha = CompassRingStyle.SIDE_ARC_ALPHA)
        val arcTopLeft = Offset(center.x - arcR, center.y - arcR)
        val arcSize = Size(2 * arcR, 2 * arcR)
        val arcStroke = Stroke(width = CompassRingStyle.SIDE_ARC_STROKE_DP.dp.toPx(), cap = StrokeCap.Round)
        // Redrawn on every camera frame (the car's turn is read here): no list per frame.
        val turn = carRotation.value
        for (side in 0..1) {
            val text = if (side == 0) "L" else "R"
            val deg = if (side == 0) CompassSideMarks.left(turn) else CompassSideMarks.right(turn)
            // Compose arcs start at 3 o'clock; screen angles here are clockwise from up.
            drawArc(
                arcInk,
                startAngle = deg - 90f - half,
                sweepAngle = 2 * half,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = arcStroke,
            )
            val a = Math.toRadians(deg.toDouble())
            val p = Offset(center.x + (kotlin.math.sin(a) * r).toFloat(), center.y - (kotlin.math.cos(a) * r).toFloat())
            nc.drawText(text, p.x, p.y + 4.dp.toPx(), glyph)
        }
    }
}
