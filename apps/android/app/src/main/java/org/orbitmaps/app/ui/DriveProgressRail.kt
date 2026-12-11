package org.orbitmaps.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.orbitmaps.app.nav.RouteInfo
import org.orbitmaps.app.nav.SpeedRun
import org.orbitmaps.app.nav.TripProgress
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import org.orbitmaps.app.ui.theme.LocalReduceMotion
import org.orbitmaps.app.ui.theme.OrbitMotion

/** How the progress strip is drawn, kept apart for unit tests: a little slimmer and softer than the route itself. */
object ProgressRailStyle {
    /** The strip's slot width (HudLayout.railWidth) and its track inside it. */
    const val WIDTH_DP = 28f
    const val TRACK_DP = 6f

    /** The road ahead's speed colours, a touch under full strength so the strip stays quieter than the route. */
    const val RUN_ALPHA = 0.85f
}

/**
 * The trip's progress strip down the right edge of the drive screen, as
 * before the calmer redesign: a destination pin at the top, the road ahead
 * coloured by expected speed, the driven part dimmed behind a position marker
 * (in the route's colour, as the trip bar's line), so the split between done
 * and to-go reads at a glance. It slides off the edge while the satellite
 * panel spans the screen ([hidden]) and back after: a one-shot ease, nothing
 * loops; the strip itself is one static canvas drawn once per fix.
 *
 * The strip is the whole trip: [before] metres driven on its earlier routes
 * (reroutes, legs after a stop) count as driven (nav/TripProgress), so a
 * reroute never sends the marker back to the bottom.
 */
@Composable
fun DriveRail(route: RouteInfo?, before: Double, remainingM: Double?, hidden: Boolean, modifier: Modifier = Modifier) {
    if (route == null) return
    val still = LocalReduceMotion.current
    AnimatedVisibility(
        visible = !hidden,
        enter = slideInHorizontally(OrbitMotion.spec(still)) { it * 2 } + fadeIn(OrbitMotion.spec(still)),
        exit = slideOutHorizontally(OrbitMotion.spec(still)) { it * 2 } + fadeOut(OrbitMotion.spec(still)),
    ) {
        ProgressRail(route.runs, route.length, TripProgress.fraction(before, route.length, remainingM), modifier, before = before)
    }
}

/**
 * The vertical strip itself: [runs] of this route over [before] metres of
 * earlier routes, [fraction] of the whole trip driven. One static canvas.
 */
@Composable
fun ProgressRail(runs: List<SpeedRun>, length: Double, fraction: Float, modifier: Modifier = Modifier, before: Double = 0.0) {
    val c = LocalOrbitColors.current
    val pct = TripProgress.percent(fraction)
    val marker = if (c.night) TripProgressInk.NIGHT else TripProgressInk.DAY
    Canvas(
        modifier
            .width(ProgressRailStyle.WIDTH_DP.dp)
            .fillMaxHeight()
            .semantics { contentDescription = "$pct percent of the trip driven" },
    ) {
        val trackW = ProgressRailStyle.TRACK_DP.dp.toPx()
        val x = size.width - trackW - 4.dp.toPx()
        val cx = x + trackW / 2
        // A destination pin crowns the strip; the track starts below its point.
        val pinR = 6.dp.toPx()
        val pinCy = pinR + 1.dp.toPx()
        val pinTip = pinCy + pinR * 1.7f
        val top = pinTip + 3.dp.toPx()
        val bottom = size.height - 6.dp.toPx()
        val h = (bottom - top).coerceAtLeast(1f)
        val trackPath = Path().apply { addRoundRect(RoundRect(x, top, x + trackW, bottom, CornerRadius(trackW / 2))) }
        val doneY = bottom - fraction.coerceIn(0f, 1f) * h

        // Recessed track: a quiet dark fill and a hairline rim.
        drawPath(trackPath, Color(0x40141A26))
        // The whole trip: [before] metres of earlier routes (driven), then this route's runs on top.
        val offset = TripProgress.total(before, 0.0)
        val total = TripProgress.total(before, length).takeIf { it > 0 } ?: 1.0
        clipPath(trackPath) {
            // The road ahead, coloured by expected speed.
            for (r in runs) {
                val y0 = bottom - ((offset + r.end) / total).toFloat().coerceIn(0f, 1f) * h
                val y1 = bottom - ((offset + r.start) / total).toFloat().coerceIn(0f, 1f) * h
                drawRect(Color(r.color), Offset(x, y0), Size(trackW, (y1 - y0).coerceAtLeast(0.5f)), alpha = ProgressRailStyle.RUN_ALPHA)
            }
            // Driven part: a flat, dimmer slate grey so the done/to-go split is obvious.
            drawRect(Color(0xFF3A434E), Offset(x, doneY), Size(trackW, bottom - doneY))
            // A thin seam at the split, so the eye catches exactly how far is left.
            drawRect(Color(0x66FFFFFF), Offset(x, doneY - 0.75.dp.toPx()), Size(trackW, 1.5.dp.toPx()))
        }
        drawPath(trackPath, Color(0x1FFFFFFF), style = Stroke(1.dp.toPx()))

        // Destination pin: a teardrop with a white eye, a soft shadow grounding it.
        val pin = Path().apply {
            addOval(androidx.compose.ui.geometry.Rect(cx - pinR, pinCy - pinR, cx + pinR, pinCy + pinR))
            moveTo(cx - pinR * 0.62f, pinCy + pinR * 0.55f)
            lineTo(cx, pinTip)
            lineTo(cx + pinR * 0.62f, pinCy + pinR * 0.55f)
            close()
        }
        drawPath(Path().apply { addPath(pin, Offset(0.6.dp.toPx(), 0.8.dp.toPx())) }, Color(0x44000000))
        drawPath(pin, c.destination)
        drawCircle(Color.White, pinR * 0.42f, Offset(cx, pinCy))

        // Position marker at the driven point: a disc with a white rim that reads over either side.
        val mr = 5.dp.toPx()
        drawCircle(Color(0x66000000), mr + 0.6.dp.toPx(), Offset(cx, doneY + 0.6.dp.toPx()))
        drawCircle(Color.White, mr, Offset(cx, doneY))
        drawCircle(marker, mr - 1.8.dp.toPx(), Offset(cx, doneY))
    }
}
