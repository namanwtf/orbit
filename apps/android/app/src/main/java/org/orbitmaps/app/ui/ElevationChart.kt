package org.orbitmaps.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.nav.ElevationProfile
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The route's elevation-vs-distance chart for the route preview: the climb and
 * the drop over the whole route, then a small filled profile. Distance runs
 * left to right, height bottom to top between the route's lowest and highest
 * points. Drawn only when the route carries an elevation profile
 * (nav/ElevationProfile), which needs a pack whose routing tiles have
 * elevation — none today, so on a phone this is not shown yet
 * ([ElevationProfile.TODO_DEM_SOURCE]).
 *
 * The chart is decorative; the climb, drop and span are said in words to a
 * screen reader, so nothing is lost without the picture.
 */
@Composable
fun ElevationChart(profile: ElevationProfile, units: Units, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    val ascent = units.elevation(profile.ascentM)
    val descent = units.elevation(profile.descentM)
    val low = units.elevation(profile.minM)
    val high = units.elevation(profile.maxM)
    val spoken = "Elevation: climbs ${ascent.spoken()}, descends ${descent.spoken()}, " +
        "from ${low.spoken()} to ${high.spoken()} above sea level"
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OrbitRadii.control))
            .background(c.inset)
            .semantics { contentDescription = spoken }
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Elevation", color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            // "▲ 120 m" climb and "▼ 80 m" drop: the climb in the accent, the drop muted.
            ElevationTotal(up = true, value = "${ascent.value} ${ascent.unit}", tint = c.accentInk)
            Spacer(Modifier.width(12.dp))
            ElevationTotal(up = false, value = "${descent.value} ${descent.unit}", tint = c.muted)
        }
        Spacer(Modifier.height(8.dp))
        val fill = c.accent.copy(alpha = 0.18f)
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(CHART_HEIGHT_DP.dp),
        ) {
            val samples = profile.samples
            if (samples.size < 2) return@Canvas
            val total = profile.totalM.takeIf { it > 0 } ?: return@Canvas
            val span = (profile.reliefM).takeIf { it > 0 } ?: 1.0
            // A little headroom top and bottom so the line is not flush with the edges.
            val padY = size.height * 0.12f
            val usableH = size.height - 2 * padY
            fun x(distanceM: Double) = (distanceM / total).toFloat() * size.width
            fun y(elevationM: Double) = padY + (1f - ((elevationM - profile.minM) / span).toFloat()) * usableH

            val line = Path()
            val area = Path()
            samples.forEachIndexed { i, s ->
                val px = x(s.distanceM)
                val py = y(s.elevationM)
                if (i == 0) {
                    line.moveTo(px, py)
                    area.moveTo(px, size.height)
                    area.lineTo(px, py)
                } else {
                    line.lineTo(px, py)
                    area.lineTo(px, py)
                }
            }
            area.lineTo(x(samples.last().distanceM), size.height)
            area.close()
            drawPath(area, fill, style = Fill)
            drawPath(line, c.accentInk, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** A climb (▲) or drop (▼) total, its triangle drawn as a path so no icon font is needed. */
@Composable
private fun ElevationTotal(up: Boolean, value: String, tint: androidx.compose.ui.graphics.Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.width(10.dp).height(10.dp)) {
            val p = Path()
            val w = size.width
            val h = size.height
            if (up) {
                p.moveTo(w / 2f, 0f); p.lineTo(w, h); p.lineTo(0f, h)
            } else {
                p.moveTo(0f, 0f); p.lineTo(w, 0f); p.lineTo(w / 2f, h)
            }
            p.close()
            drawPath(p, tint, style = Fill)
        }
        Spacer(Modifier.width(4.dp))
        Text(value, color = tint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** The chart area's height. */
private const val CHART_HEIGHT_DP = 56
