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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.Flow
import org.orbitmaps.app.location.Constellation
import org.orbitmaps.app.location.GnssSnapshot
import org.orbitmaps.app.location.Satellite
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import kotlin.math.cos
import kotlin.math.sin

/** How the compact GPS pill reads its fix: a measured position, none, or a simulated drive. */
private enum class FixState { FIX, NONE, SIMULATED }

/**
 * Compact GNSS status pill — the resting GPS indicator in the drive HUD. A
 * small four-bar signal glyph (its level from the C/N0 of the satellites in
 * the fix, [GnssSnapshot.signalLevel]) and the fix state: "± N m" with a fix,
 * "No fix" / "Finding GPS…" without, or "Simulated" on a simulated drive.
 * Tapping it opens the full [GpsDetails] sky plot.
 *
 * [updates] is collected only while the pill is on screen, so the GnssStatus
 * callback is registered only then and adds no positioning work (the GNSS chip
 * is already running for navigation; this only reads its status). [accuracyM]
 * is the fused fix accuracy, as the old GPS chip used — no extra GNSS work for
 * the headline number.
 *
 * At the very start of a real ride [introduce] is true: the pill shows how
 * many satellites are in use as a one-shot reassurance, then settles to the
 * plain status when the host clears it (the retained start-of-ride
 * auto-dismiss). No animation loop — the change is a single recomposition.
 */
@Composable
fun SignalPill(
    updates: () -> Flow<GnssSnapshot>,
    simulating: Boolean,
    accuracyM: Double?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    introduce: Boolean = false,
) {
    val c = LocalOrbitColors.current
    val flow = remember(simulating) { if (simulating) null else updates() }
    val snapshot by (flow ?: kotlinx.coroutines.flow.emptyFlow()).collectAsStateWithLifecycle(initialValue = null)
    val s = snapshot

    val fix = when {
        simulating -> FixState.SIMULATED
        accuracyM != null -> FixState.FIX
        else -> FixState.NONE
    }
    // Bars from the fix's satellites; before the first status arrives, a fix
    // still shows a modest two bars rather than an empty "no signal" glyph.
    val level = when (fix) {
        FixState.SIMULATED -> 0
        else -> s?.signalLevel() ?: if (fix == FixState.FIX) 2 else 0
    }
    val label = when (fix) {
        FixState.SIMULATED -> "Simulated"
        FixState.FIX -> "±${accuracyM!!.toInt().coerceAtLeast(1)} m"
        FixState.NONE -> if ((s?.inView ?: 0) > 0) "No fix" else "Finding GPS…"
    }
    val fillColor = when {
        fix == FixState.SIMULATED -> c.muted
        level >= 3 -> c.goodInk
        level == 2 -> c.warningInk
        else -> c.dangerInk
    }
    // One-shot reassurance at ride start: "· N sats", dropped when the host ends the intro.
    val usedNow = s?.used ?: 0
    val showSats = introduce && fix == FixState.FIX && usedNow > 0

    val desc = buildString {
        when (fix) {
            FixState.SIMULATED -> append("Simulated drive, GPS is off")
            FixState.FIX -> {
                append("GPS fix, accuracy plus or minus ${accuracyM!!.toInt().coerceAtLeast(1)} metres")
                if (usedNow > 0) append(", $usedNow satellites in use")
            }
            FixState.NONE -> append(if ((s?.inView ?: 0) > 0) "No GPS fix yet" else "Finding GPS")
        }
        append(". Show GPS details")
    }

    Frosted(modifier, RoundedCornerShape(14.dp)) {
        Row(
            Modifier
                .clickable(onClick = onClick, role = Role.Button)
                .minTouchHeight()
                .padding(horizontal = 10.dp, vertical = 7.dp)
                .semantics { contentDescription = desc },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SignalBars(level, fillColor, c.muted.copy(alpha = 0.3f), simulated = fix == FixState.SIMULATED)
            Spacer(Modifier.width(7.dp))
            Text(label, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            if (showSats) {
                Spacer(Modifier.width(6.dp))
                Text("· $usedNow sats", color = c.muted, fontSize = 13.sp)
            }
        }
    }
}

/** Four rising bars: [level] of them in [fill], the rest in [empty]. Decorative — the pill speaks the state. */
@Composable
private fun SignalBars(level: Int, fill: Color, empty: Color, simulated: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier.size(width = 18.dp, height = 14.dp).clearAndSetSemantics {}) {
        val n = 4
        val gap = 2.dp.toPx()
        val barW = (size.width - gap * (n - 1)) / n
        for (i in 0 until n) {
            val h = size.height * (0.4f + 0.2f * i)
            val x = i * (barW + gap)
            val y = size.height - h
            val lit = simulated || i < level
            drawRoundRect(
                color = if (lit) fill else empty,
                topLeft = Offset(x, y),
                size = Size(barW, h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.dp.toPx()),
            )
        }
    }
}

/**
 * GPS details: the sky plot and the satellites per constellation, from the
 * platform's GnssStatus — the detailed view that used to be the always-open
 * Satellites panel, now reached by a tap on the [SignalPill] (and from the
 * estimating chip while the position is dead-reckoned through an outage).
 * [updates] is collected only while this view is on screen, so the status
 * callback is registered only then. The view stays until the user closes it
 * (the close button or Back).
 */
@Composable
fun GpsDetails(
    updates: () -> Flow<GnssSnapshot>,
    simulating: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalOrbitColors.current
    val flow = remember(simulating) { if (simulating) null else updates() }
    val snapshot by (flow ?: kotlinx.coroutines.flow.emptyFlow()).collectAsStateWithLifecycle(initialValue = null)
    val s = snapshot
    Frosted(modifier.fillMaxWidth().widthIn(max = 320.dp), RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(14.dp).semantics { paneTitle = "GPS details" }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("GPS details", color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                    val sub = when {
                        simulating -> "Simulated drive: GPS is off"
                        s == null || s.inView == 0 -> "Looking for satellites…"
                        else -> "Using ${s.used} of ${s.inView} in view"
                    }
                    Text(sub, color = c.muted, fontSize = 12.sp)
                }
                CloseButton(onClose = onClose)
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
                            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(Color(row.constellation.color)).clearAndSetSemantics {})
                                Spacer(Modifier.width(6.dp))
                                Text(row.constellation.label, color = c.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                Text("${row.used}", color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(" / ${row.inView}", color = c.muted, fontSize = 13.sp)
                            }
                        }
                        if (rows.size > 5) Text("+${rows.size - 5} more systems", color = c.muted, fontSize = 11.sp)
                    }
                }
                // Honest trust cue where it matters: name BeiDou and its used count when it is overhead.
                BeiDouCue(s)
            }
        }
    }
}

/**
 * A quiet "BeiDou · N" line when BeiDou satellites are in the fix — an honest
 * trust cue in regions (China especially) where seeing the home constellation
 * contribute reassures that the position is real. Nothing is shown when BeiDou
 * is absent, so it never implies coverage that is not there.
 */
@Composable
private fun BeiDouCue(s: GnssSnapshot) {
    val c = LocalOrbitColors.current
    val beidou = s.constellations.firstOrNull { it.constellation == Constellation.BEIDOU } ?: return
    if (beidou.used == 0) return
    Spacer(Modifier.size(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) {}) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(Color(Constellation.BEIDOU.color)).clearAndSetSemantics {})
        Spacer(Modifier.width(6.dp))
        Text("BeiDou · ${beidou.used}", color = c.muted, fontSize = 12.sp)
    }
}

/** Round close button for the GPS details view. */
@Composable
private fun CloseButton(onClose: () -> Unit) {
    val c = LocalOrbitColors.current
    Box(
        Modifier
            .minTouchSize()
            .clip(CircleShape)
            .clickable(onClick = onClose, role = Role.Button)
            .semantics { contentDescription = "Close GPS details" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(c.inset),
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(Glyph.CLOSE, c.text, 18.dp)
        }
    }
}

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
        val thin = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx())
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
            if (sat.usedInFix) drawCircle(col, dot, p) else drawCircle(col, dot, p, style = androidx.compose.ui.graphics.drawscope.Stroke(1.3.dp.toPx()))
        }
    }
}

/** Signal strength 0…1 from C/N0 (dB-Hz): ~20 is weak, ~45 is strong. */
private fun signalStrength(sat: Satellite): Float = ((sat.cn0DbHz - 18f) / 27f).coerceIn(0f, 1f)
