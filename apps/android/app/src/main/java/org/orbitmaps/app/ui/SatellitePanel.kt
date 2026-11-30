package org.orbitmaps.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import org.orbitmaps.app.location.Constellation
import org.orbitmaps.app.location.GnssSnapshot
import org.orbitmaps.app.location.Satellite
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** How the compact GPS pill reads its fix: a measured position, none, or a simulated drive. */
private enum class FixState { FIX, NONE, SIMULATED }

/**
 * Pure text for the satellite positioning panel, kept apart from Compose so it
 * is unit-tested: the carrier-frequency column, the systems line and the
 * "Using X of Y satellites · N NavIC" summary.
 */
object Satellites {
    /** Carrier frequency in MHz to one decimal (1575.42 → "1575.4"); "—" when the chip did not report it. */
    fun mhz(carrierMHz: Float?): String = carrierMHz?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "—"

    /** "NavIC · GPS · Galileo · BeiDou · GLONASS" from the systems present (snapshot order). */
    fun systemsLine(labels: List<String>): String = labels.joinToString(" · ")

    /**
     * "Using X of Y satellites", with "· N NavIC" appended only when NavIC is
     * actually contributing — a trust cue that never implies coverage absent
     * from the sky (the honest-cue rule the BeiDou line used to follow).
     */
    fun usingSummary(used: Int, inView: Int, navicUsed: Int): String =
        "Using $used of $inView satellites" + if (navicUsed > 0) " · $navicUsed NavIC" else ""
}

/**
 * Compact GNSS status pill — the resting GPS indicator in the drive HUD. A
 * small four-bar signal glyph (its level from the C/N0 of the satellites in
 * the fix, [GnssSnapshot.signalLevel]) and the fix state: "± N m" with a fix,
 * "No fix" / "Finding GPS…" without, or "Simulated" on a simulated drive.
 * Tapping it opens the full [SatellitePanel].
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
        append(". Show satellite positioning")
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
                cornerRadius = CornerRadius(1.dp.toPx()),
            )
        }
    }
}

/**
 * Satellite positioning: a premium card over the map, modelled on Amap's GNSS
 * detail. It leads with a clean, plain-language status — a quality word, the
 * accuracy and the "Using X of Y satellites" count — over the polar sky plot
 * and a row of per-constellation dots, so the first thing read is how well
 * positioning is doing, not a wall of numbers. The full per-satellite table
 * (System · ID · Az · Elev · MHz · Fix · Signal, from the platform's
 * GnssStatus) is tucked behind a collapsed "Satellite details" disclosure, one
 * tap away when the numbers are wanted.
 *
 * It opens two ways: at the very start of a real ride it drops in on its own
 * and auto-closes after a few seconds ([autoCloseSeconds] drives the "Close
 * (N s)" countdown), and it can be opened any time by a tap on the signal pill
 * or the estimating chip (then [autoCloseSeconds] is null and it stays until
 * the user closes it). Closable by the close control or Back.
 *
 * [accuracyM] is the fused fix accuracy — the same number the pill and HUD
 * already show — threaded in so the headline can name the quality with no
 * extra GNSS work. [updates] is collected only while this view is on screen,
 * so the status callback is registered only then. The countdown is a single
 * bounded 1 Hz delay (N ticks, then close), not an animation loop — nothing
 * runs per frame.
 */
@Composable
fun SatellitePanel(
    updates: () -> Flow<GnssSnapshot>,
    simulating: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    accuracyM: Double? = null,
    autoCloseSeconds: Int? = null,
) {
    val flow = remember(simulating) { if (simulating) null else updates() }
    val snapshot by (flow ?: kotlinx.coroutines.flow.emptyFlow()).collectAsStateWithLifecycle(initialValue = null)
    val s = snapshot

    // Start-of-ride auto-dismiss: a bounded once-a-second countdown that closes the
    // panel at zero. One delay per tick, at most N ticks — no animation loop, nothing
    // while idle. Null (opened by tap) leaves the panel up until the user closes it.
    val close = rememberUpdatedState(onClose)
    var remaining by remember(autoCloseSeconds) { mutableStateOf(autoCloseSeconds) }
    LaunchedEffect(autoCloseSeconds) {
        val start = autoCloseSeconds ?: return@LaunchedEffect
        var n = start
        while (n > 0) {
            delay(1_000)
            n--
            remaining = n
        }
        close.value()
    }

    // The engineer-facing per-satellite table stays closed until tapped; the
    // open/closed choice is kept for this panel session on this phone only.
    var showDetails by rememberSaveable { mutableStateOf(false) }

    Frosted(modifier.fillMaxWidth().widthIn(max = 340.dp), RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(14.dp).semantics { paneTitle = "Satellite positioning" }) {
            Row(verticalAlignment = Alignment.Top) {
                StatusHeadline(simulating = simulating, accuracyM = accuracyM, s = s, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                CloseControl(label = remaining?.takeIf { it > 0 }?.let { "Close (${it}s)" } ?: "Close", onClose = onClose)
            }
            if (!simulating && s != null && s.inView > 0) {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SkyPlot(s, Modifier.size(104.dp))
                    Spacer(Modifier.width(12.dp))
                    Summary(s, Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                DetailsExpander(expanded = showDetails, onToggle = { showDetails = !showDetails }) {
                    SatelliteTable(s, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/**
 * The friendly lead of the panel: a large, plain-language status — a quality
 * word drawn from the fused accuracy, the accuracy "± N m" when there is a fix,
 * and the "Using X of Y satellites" count ([Satellites.usingSummary]) — so the
 * first read is how well positioning is doing. With no fix it reads
 * "Finding GPS…", and on a simulated drive "Simulated drive — GPS is off" with
 * the amber chip. One heading, spoken to TalkBack as a single plain sentence.
 */
@Composable
private fun StatusHeadline(simulating: Boolean, accuracyM: Double?, s: GnssSnapshot?, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    // Quality word and tone from the fused accuracy (the pill/HUD number): the
    // same thresholds the GPS chip uses (±10 m, ±30 m).
    val quality = when {
        simulating -> "Simulated drive — GPS is off"
        accuracyM == null -> "Finding GPS…"
        accuracyM <= 10 -> "Strong GPS signal"
        accuracyM <= 30 -> "Good GPS signal"
        else -> "Weak GPS signal"
    }
    val tone = when {
        simulating -> c.muted
        accuracyM == null -> c.warningInk
        accuracyM <= 30 -> c.goodInk
        else -> c.warningInk
    }
    // Supporting line: the accuracy and the satellite count, only with a fix.
    val detail = when {
        simulating || accuracyM == null -> null
        else -> buildString {
            append("±${accuracyM.toInt().coerceAtLeast(1)} m")
            if (s != null && s.inView > 0) {
                val navicUsed = s.constellations.firstOrNull { it.constellation == Constellation.NAVIC }?.used ?: 0
                append(" · ").append(Satellites.usingSummary(s.used, s.inView, navicUsed))
            }
        }
    }
    val spoken = when {
        simulating -> "Simulated drive, GPS is off"
        accuracyM == null -> "Finding GPS"
        else -> buildString {
            append(quality).append(", accuracy plus or minus ${accuracyM.toInt().coerceAtLeast(1)} metres")
            if (s != null && s.inView > 0) append(", using ${s.used} of ${s.inView} satellites")
        }
    }
    Column(modifier.semantics(mergeDescendants = true) { heading(); contentDescription = spoken }) {
        Text("Satellite positioning", color = c.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp)
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(quality, color = tone, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (simulating) {
                Spacer(Modifier.width(8.dp))
                SimulatedChip()
            }
        }
        if (detail != null) {
            Spacer(Modifier.height(3.dp))
            Text(detail, color = c.muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The "Satellite details" disclosure: a tappable header with a chevron that
 * rotates as it opens, revealing the full per-satellite table only when tapped
 * so the panel stays short and human by default (the Settings collapsible
 * pattern). The header is a button for TalkBack and announces its
 * expanded/collapsed state.
 */
@Composable
private fun DetailsExpander(expanded: Boolean, onToggle: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalOrbitColors.current
    val rotation by animateFloatAsState(if (expanded) 90f else 0f, label = "details-chevron")
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button, onClickLabel = if (expanded) "Collapse" else "Expand", onClick = onToggle)
                .minTouchHeight()
                .padding(vertical = 6.dp)
                .semantics { contentDescription = "Satellite details, ${if (expanded) "expanded" else "collapsed"}" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Satellite details", color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("›", color = c.muted, fontSize = 20.sp, modifier = Modifier.graphicsLayer { rotationZ = rotation })
        }
        if (expanded) {
            Spacer(Modifier.height(6.dp))
            Column(content = content)
        }
    }
}

/** The amber "Simulated" chip shown while on a simulated drive. */
@Composable
private fun SimulatedChip() {
    val c = LocalOrbitColors.current
    Box(
        Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(c.warning.copy(alpha = 0.2f))
            .padding(horizontal = 7.dp, vertical = 2.dp)
            .clearAndSetSemantics {},
    ) {
        Text("Simulated", color = c.warningInk, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

// Column widths of the satellite table (dp). The row is laid out in one
// horizontally scrollable strip so the columns stay full-size and aligned on
// any screen width, rather than cramming or clipping on a narrow phone.
private val COL_SYS = 70.dp
private val COL_ID = 26.dp
private val COL_AZ = 40.dp
private val COL_EL = 36.dp
private val COL_MHZ = 50.dp
private val COL_FIX = 28.dp
private val COL_SIG = 46.dp

/**
 * The per-satellite table: one row for each of the strongest satellites in
 * view (used first), coloured by constellation with a leading dot, capped at
 * six with a "+N more" line. Columns are aligned and the header muted, so it
 * reads as a table, not a dump.
 */
@Composable
private fun SatelliteTable(s: GnssSnapshot, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    val scroll = rememberScrollState()
    Column(modifier) {
        Column(Modifier.horizontalScroll(scroll)) {
            // Muted header.
            Row(Modifier.padding(bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                HeaderCell("System", COL_SYS, TextAlign.Start, lead = true)
                HeaderCell("ID", COL_ID, TextAlign.End)
                HeaderCell("Az", COL_AZ, TextAlign.End)
                HeaderCell("Elev", COL_EL, TextAlign.End)
                HeaderCell("MHz", COL_MHZ, TextAlign.End)
                HeaderCell("Fix", COL_FIX, TextAlign.Center)
                HeaderCell("Signal", COL_SIG, TextAlign.Start)
            }
            for (sat in s.strongest(6)) SatelliteRow(sat)
        }
        if (s.inView > 6) {
            Spacer(Modifier.height(3.dp))
            Text("+${s.inView - 6} more", color = c.muted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun HeaderCell(text: String, width: Dp, align: TextAlign, lead: Boolean = false) {
    val c = LocalOrbitColors.current
    val w = if (lead) width + 14.dp else width
    Text(
        text, color = c.muted.copy(alpha = 0.85f), fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
        textAlign = align, maxLines = 1, modifier = Modifier.width(w).padding(end = 6.dp),
    )
}

@Composable
private fun SatelliteRow(sat: Satellite) {
    val c = LocalOrbitColors.current
    val desc = buildString {
        append(sat.constellation.label).append(" satellite ").append(sat.svid)
        append(", azimuth ${sat.azimuthDeg.roundToInt()} degrees, elevation ${sat.elevationDeg.roundToInt()} degrees")
        append(if (sat.usedInFix) ", used in fix" else ", not used")
    }
    Row(
        Modifier.padding(vertical = 2.dp).semantics(mergeDescendants = true) { contentDescription = desc },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // System: a leading constellation dot, then the label.
        Row(Modifier.width(COL_SYS + 14.dp).padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(Color(sat.constellation.color)))
            Spacer(Modifier.width(6.dp))
            Text(sat.constellation.label, color = c.text, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DataCell("${sat.svid}", COL_ID, TextAlign.End)
        DataCell("${sat.azimuthDeg.roundToInt()}°", COL_AZ, TextAlign.End)
        DataCell("${sat.elevationDeg.roundToInt()}°", COL_EL, TextAlign.End)
        DataCell(Satellites.mhz(sat.carrierMHz), COL_MHZ, TextAlign.End)
        DataCell(if (sat.usedInFix) "Yes" else "—", COL_FIX, TextAlign.Center, color = if (sat.usedInFix) c.goodInk else c.muted)
        Box(Modifier.width(COL_SIG), contentAlignment = Alignment.CenterStart) { SignalMeter(signalStrength(sat)) }
    }
}

@Composable
private fun DataCell(text: String, width: Dp, align: TextAlign, color: Color = LocalOrbitColors.current.text) {
    Text(text, color = color, fontSize = 11.sp, textAlign = align, maxLines = 1, modifier = Modifier.width(width).padding(end = 6.dp))
}

/** A small horizontal signal bar from C/N0 (0…1): green when strong, amber mid, red weak. Decorative. */
@Composable
private fun SignalMeter(strength: Float) {
    val c = LocalOrbitColors.current
    val fill = when {
        strength >= 0.6f -> c.goodInk
        strength >= 0.33f -> c.warningInk
        else -> c.dangerInk
    }
    Canvas(Modifier.width(34.dp).height(6.dp).clearAndSetSemantics {}) {
        val r = size.height / 2
        drawRoundRect(c.muted.copy(alpha = 0.25f), size = size, cornerRadius = CornerRadius(r))
        val w = size.width * strength.coerceIn(0f, 1f)
        if (w > 0f) drawRoundRect(fill, size = Size(w.coerceAtLeast(size.height), size.height), cornerRadius = CornerRadius(r))
    }
}

/**
 * The constellation cue beside the sky plot: a row of per-constellation
 * coloured dots, each with its used count — the friendly "which systems are
 * helping" summary. The "Using X of Y satellites · N NavIC" count itself now
 * leads the panel, in the headline ([StatusHeadline]), so it is not repeated
 * here.
 */
@Composable
private fun Summary(s: GnssSnapshot, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        for (row in s.constellations) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "${row.constellation.label} ${row.used} used of ${row.inView}" },
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(Color(row.constellation.color)))
                Spacer(Modifier.width(5.dp))
                Text("${row.used}", color = c.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Close control for the satellite panel: a frosted pill with the close glyph and, at ride start, the auto-dismiss countdown. */
@Composable
private fun CloseControl(label: String, onClose: () -> Unit) {
    val c = LocalOrbitColors.current
    Row(
        Modifier
            .minTouchHeight()
            .clip(RoundedCornerShape(12.dp))
            .background(c.inset)
            .clickable(onClick = onClose, role = Role.Button)
            .padding(horizontal = 10.dp, vertical = 7.dp)
            .semantics { contentDescription = "Close satellite positioning" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(Glyph.CLOSE, c.text, 16.dp)
        Spacer(Modifier.width(5.dp))
        Text(label, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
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
