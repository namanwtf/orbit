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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import org.orbitmaps.app.location.GnssSnapshot
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import kotlin.math.cos
import kotlin.math.sin

/**
 * Satellite panel: sky plot and satellites per constellation, from the
 * platform's GnssStatus. [updates] is collected only while this panel is on
 * screen (and the app is visible), so the status callback is registered only
 * then. [closesAtMs] (uptime) shows a countdown when the panel opened by
 * itself at the start of a ride.
 */
@Composable
fun SatellitePanel(updates: () -> Flow<GnssSnapshot>, simulating: Boolean, closesAtMs: Long?, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    val flow = remember(simulating) { if (simulating) null else updates() }
    val snapshot by (flow ?: kotlinx.coroutines.flow.emptyFlow()).collectAsStateWithLifecycle(initialValue = null)
    val left by produceState(closesAtMs?.let { secondsLeft(it) }, closesAtMs) {
        val end = closesAtMs ?: return@produceState
        while (true) {
            value = secondsLeft(end)
            delay(1_000)
        }
    }
    val s = snapshot
    Frosted(modifier.fillMaxWidth().widthIn(max = 320.dp), RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(12.dp).semantics { contentDescription = "Satellite status" }) {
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
                // 48 dp to touch; the countdown is not spoken (it would change every second).
                Box(
                    Modifier
                        .minTouchSize()
                        .clickable(onClick = onClose, role = Role.Button)
                        .semantics { contentDescription = "Close satellite panel" },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        left?.let { "Close ${it}s" } ?: "Close", color = c.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(c.inset).padding(horizontal = 10.dp, vertical = 6.dp).clearAndSetSemantics {},
                    )
                }
            }
            if (s != null && s.inView > 0) {
                Spacer(Modifier.size(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SkyPlot(s, Modifier.size(84.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        val rows = s.constellations
                        for (row in rows.take(5)) {
                            Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(Color(row.constellation.color)))
                                Spacer(Modifier.width(6.dp))
                                Text(row.constellation.label, color = c.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                Text("${row.used}/${row.inView}", color = c.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        if (rows.size > 5) Text("+${rows.size - 5} more systems", color = c.muted, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

private fun secondsLeft(endUptimeMs: Long): Int =
    ((endUptimeMs - android.os.SystemClock.uptimeMillis()) / 1000).toInt().coerceAtLeast(0)

/** Polar sky view: centre straight up, rings at 60° and 30° elevation, north up. Filled dots are in use. */
@Composable
private fun SkyPlot(s: GnssSnapshot, modifier: Modifier) {
    val c = LocalOrbitColors.current
    val ring = c.muted.copy(alpha = 0.45f)
    Canvas(modifier.semantics { contentDescription = "Sky plot of ${s.inView} satellites" }) {
        val r = size.minDimension / 2 - 4.dp.toPx()
        val center = Offset(size.width / 2, size.height / 2)
        val thin = Stroke(1.dp.toPx())
        drawCircle(ring, r, center, style = thin)
        drawCircle(ring.copy(alpha = 0.25f), r * 2 / 3, center, style = thin)
        drawCircle(ring.copy(alpha = 0.25f), r / 3, center, style = thin)
        drawLine(ring.copy(alpha = 0.25f), Offset(center.x, center.y - r), Offset(center.x, center.y + r), 1.dp.toPx())
        drawLine(ring.copy(alpha = 0.25f), Offset(center.x - r, center.y), Offset(center.x + r, center.y), 1.dp.toPx())
        drawCircle(Color(0xFFEF4444), 2.dp.toPx(), Offset(center.x, center.y - r))
        for (sat in s.satellites) {
            val d = ((90f - sat.elevationDeg.coerceIn(0f, 90f)) / 90f) * r
            val a = Math.toRadians(sat.azimuthDeg.toDouble())
            val p = Offset(center.x + (d * sin(a)).toFloat(), center.y - (d * cos(a)).toFloat())
            val col = Color(sat.constellation.color)
            val dot = 3.dp.toPx()
            if (sat.usedInFix) drawCircle(col, dot, p) else drawCircle(col, dot, p, style = Stroke(1.2.dp.toPx()))
        }
    }
}
