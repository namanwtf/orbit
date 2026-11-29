package org.orbitmaps.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import org.orbitmaps.app.location.GnssSnapshot
import org.orbitmaps.app.location.Satellite
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import kotlin.math.cos
import kotlin.math.sin

/**
 * Satellite panel: a sky plot and the satellites per constellation, from the
 * platform's GnssStatus. [updates] is collected only while this panel is on
 * screen (and the app is visible), so the status callback is registered only
 * then. When the panel opened by itself at the start of a ride ([closesAtMs]
 * set), a faint ring sweeps down around the close button as the auto-dismiss
 * ([autoCloseMs] is the full span) counts down — no noisy "Close 5s" text.
 */
@Composable
fun SatellitePanel(
    updates: () -> Flow<GnssSnapshot>,
    simulating: Boolean,
    closesAtMs: Long?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    autoCloseMs: Long = 10_000L,
) {
    val c = LocalOrbitColors.current
    val flow = remember(simulating) { if (simulating) null else updates() }
    val snapshot by (flow ?: kotlinx.coroutines.flow.emptyFlow()).collectAsStateWithLifecycle(initialValue = null)
    val remainingMs by produceState(closesAtMs?.let { msLeft(it) }, closesAtMs) {
        val end = closesAtMs ?: return@produceState
        while (true) {
            value = msLeft(end)
            delay(250)
        }
    }
    val s = snapshot
    Frosted(modifier.fillMaxWidth().widthIn(max = 320.dp), RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(14.dp).semantics { contentDescription = "Satellite status" }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Satellites", color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    val sub = when {
                        simulating -> "Simulated drive: GPS is off"
                        s == null || s.inView == 0 -> "Looking for satellites…"
                        else -> "Using ${s.used} of ${s.inView} in view"
                    }
                    Text(sub, color = c.muted, fontSize = 12.sp)
                }
                CloseButton(autoCloseFraction = remainingMs?.let { (it.toFloat() / autoCloseMs).coerceIn(0f, 1f) }, onClose = onClose)
            }
            if (s != null && s.inView > 0) {
                Spacer(Modifier.size(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SkyPlot(s, Modifier.size(96.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        // Aligned column header, then one row per constellation.
                        Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.width(14.dp))
                            Text("System", color = c.muted, fontSize = 10.sp, modifier = Modifier.weight(1f))
                            Text("Used / in view", color = c.muted, fontSize = 10.sp)
                        }
                        val rows = s.constellations
                        for (row in rows.take(5)) {
                            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(Color(row.constellation.color)))
                                Spacer(Modifier.width(6.dp))
                                Text(row.constellation.label, color = c.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                Text("${row.used}", color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(" / ${row.inView}", color = c.muted, fontSize = 13.sp)
                            }
                        }
                        if (rows.size > 5) Text("+${rows.size - 5} more systems", color = c.muted, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

/**
 * Round close button. When [autoCloseFraction] is non-null (the panel opened by
 * itself) a faint ring around it depletes as the auto-dismiss counts down; the
 * countdown is not spoken.
 */
@Composable
private fun CloseButton(autoCloseFraction: Float?, onClose: () -> Unit) {
    val c = LocalOrbitColors.current
    Box(
        Modifier
            .minTouchSize()
            .clip(CircleShape)
            .clickable(onClick = onClose, role = Role.Button)
            .semantics { contentDescription = "Close satellite panel" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(34.dp)
                .drawBehind {
                    if (autoCloseFraction != null) {
                        val inset = 1.5.dp.toPx()
                        val sw = 1.5.dp.toPx()
                        drawArc(
                            color = c.muted.copy(alpha = 0.6f),
                            startAngle = -90f,
                            sweepAngle = -360f * autoCloseFraction,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = Size(size.width - inset * 2, size.height - inset * 2),
                            style = Stroke(sw),
                        )
                    }
                }
                .clip(CircleShape)
                .background(c.inset),
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(Glyph.CLOSE, c.text, 18.dp)
        }
    }
}

private fun msLeft(endUptimeMs: Long): Long =
    (endUptimeMs - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0)

/**
 * Polar sky view: centre is straight up, rings at 60° and 30° elevation, north
 * up, with N/E/S/W ticks. Each satellite is a dot coloured by constellation;
 * its size and opacity grow with signal strength, and satellites used in the
 * fix are filled (others are hollow).
 */
@Composable
private fun SkyPlot(s: GnssSnapshot, modifier: Modifier) {
    val c = LocalOrbitColors.current
    val ring = c.muted.copy(alpha = 0.4f)
    val faint = c.muted.copy(alpha = 0.22f)
    val letter = android.graphics.Paint().apply {
        isAntiAlias = true
        color = c.muted.copy(alpha = 0.7f).toArgb()
        textAlign = android.graphics.Paint.Align.CENTER
    }
    Canvas(modifier.semantics { contentDescription = "Sky plot of ${s.inView} satellites" }) {
        val pad = 9.dp.toPx()
        val r = size.minDimension / 2 - pad
        val center = Offset(size.width / 2, size.height / 2)
        val thin = Stroke(1.dp.toPx())
        drawCircle(ring, r, center, style = thin)
        drawCircle(faint, r * 2 / 3, center, style = thin)
        drawCircle(faint, r / 3, center, style = thin)
        drawLine(faint, Offset(center.x, center.y - r), Offset(center.x, center.y + r), 1.dp.toPx())
        drawLine(faint, Offset(center.x - r, center.y), Offset(center.x + r, center.y), 1.dp.toPx())
        // N/E/S/W ticks just outside the ring.
        letter.textSize = 8.5.dp.toPx()
        val o = 6.dp.toPx()
        val baseline = letter.textSize / 3
        drawContext.canvas.nativeCanvas.apply {
            drawText("N", center.x, center.y - r - o + baseline, letter)
            drawText("S", center.x, center.y + r + o + baseline, letter)
            drawText("E", center.x + r + o, center.y + baseline, letter)
            drawText("W", center.x - r - o, center.y + baseline, letter)
        }
        for (sat in s.satellites) {
            val d = ((90f - sat.elevationDeg.coerceIn(0f, 90f)) / 90f) * r
            val a = Math.toRadians(sat.azimuthDeg.toDouble())
            val p = Offset(center.x + (d * sin(a)).toFloat(), center.y - (d * cos(a)).toFloat())
            val str = signalStrength(sat)
            val col = Color(sat.constellation.color).copy(alpha = 0.55f + 0.45f * str)
            val dot = (2.2f + 2.3f * str).dp.toPx()
            if (sat.usedInFix) drawCircle(col, dot, p) else drawCircle(col, dot, p, style = Stroke(1.3.dp.toPx()))
        }
    }
}

/** Signal strength 0…1 from C/N0 (dB-Hz): ~20 is weak, ~45 is strong. */
private fun signalStrength(sat: Satellite): Float = ((sat.cn0DbHz - 18f) / 27f).coerceIn(0f, 1f)
