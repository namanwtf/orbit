package org.orbitmaps.app.ui

import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.orbitmaps.app.location.Constellation
import org.orbitmaps.app.location.GnssSnapshot
import org.orbitmaps.app.location.Satellite
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure logic of the satellite positioning panel, kept apart from Compose so it is
 * unit-tested: which systems are named and in what order, which satellites fill the
 * table and what its cells say, where a satellite sits on the sky plot, and the
 * "Using X of Y satellites · N NavIC" foot. Everything comes from the platform's
 * GnssStatus ([GnssSnapshot]); nothing is made up.
 */
object Satellites {
    /** Display order of the systems: India's own NavIC first, as in the web prototype. "Other" is never named. */
    val ORDER = listOf(
        Constellation.NAVIC, Constellation.GPS, Constellation.GALILEO, Constellation.BEIDOU,
        Constellation.GLONASS, Constellation.QZSS, Constellation.SBAS,
    )

    /** Table rows on a normal screen, and on a short one (under [SHORT_SCREEN_DP] tall). */
    const val TABLE_ROWS = 6
    const val TABLE_ROWS_SHORT = 3
    const val SHORT_SCREEN_DP = 720

    /** "NavIC · GPS · Galileo · BeiDou · GLONASS" from the systems present. */
    fun systemsLine(labels: List<String>): String = labels.joinToString(" · ")

    /** The systems with at least one satellite in view, in [ORDER]. */
    fun present(snapshot: GnssSnapshot): List<Constellation> {
        val seen = snapshot.satellites.mapTo(HashSet()) { it.constellation }
        return ORDER.filter { it in seen }
    }

    /**
     * "Using X of Y satellites", with "· N NavIC" appended only when NavIC is
     * actually contributing — a trust cue that never implies coverage absent
     * from the sky.
     */
    fun usingSummary(used: Int, inView: Int, navicUsed: Int): String =
        "Using $used of $inView satellites" + if (navicUsed > 0) " · $navicUsed NavIC" else ""

    /** Satellites of [c] in the fix. */
    fun usedOf(snapshot: GnssSnapshot, c: Constellation): Int = snapshot.satellites.count { it.constellation == c && it.usedInFix }

    /** The legend for TalkBack: "In the fix: NavIC 6, GPS 8, Galileo 6". */
    fun legendDescription(snapshot: GnssSnapshot): String =
        "In the fix: " + present(snapshot).joinToString(", ") { "${it.label} ${usedOf(snapshot, it)}" }

    /** How many table rows the screen has room for. */
    fun rowLimit(screenHeightDp: Int): Int = if (screenHeightDp < SHORT_SCREEN_DP) TABLE_ROWS_SHORT else TABLE_ROWS

    /** The table's satellites: those in the fix first, NavIC ahead of the rest, then by signal; at most [n]. */
    fun tableRows(sats: List<Satellite>, n: Int): List<Satellite> =
        sats.sortedWith(
            compareByDescending<Satellite> { it.usedInFix }
                .thenByDescending { it.constellation == Constellation.NAVIC }
                .thenByDescending { it.cn0DbHz },
        ).take(n.coerceAtLeast(0))

    /** A table row's cells after the system: ID, Az, Elev, MHz, Fix. MHz is a dash when the chip does not report it. */
    fun cells(s: Satellite): List<String> = listOf(
        s.svid.toString(),
        "${s.azimuthDeg.roundToInt()}°",
        "${s.elevationDeg.roundToInt()}°",
        // Rounded to hundredths first, so a float carrier of 1176.45 MHz (NavIC L5) reads 1176.5.
        s.carrierMHz?.let { String.format(Locale.ROOT, "%.1f", Math.round(it * 100.0) / 100.0) } ?: "—",
        if (s.usedInFix) "Yes" else "—",
    )

    /**
     * Where the table's columns go across [available] px: each [shown] column
     * at least its [natural] width (its widest cell); the width left over is
     * shared out as even gaps between the columns (at most [maxGap] each, so
     * the cells never drift apart), and what is left after that goes to the
     * last shown column, the Signal bars, which stretch to the table's right
     * edge. Returns each column's x and width (0 for a hidden column). With
     * no room to spare the columns sit side by side at their natural widths.
     */
    fun columns(natural: IntArray, shown: BooleanArray, available: Int, maxGap: Int): Pair<IntArray, IntArray> {
        val idx = natural.indices.filter { shown[it] }
        val xs = IntArray(natural.size)
        val widths = IntArray(natural.size)
        if (idx.isEmpty()) return xs to widths
        val extra = (available - idx.sumOf { natural[it] }).coerceAtLeast(0)
        val gaps = idx.size - 1
        val gap = if (gaps > 0) minOf(maxGap, extra / (2 * gaps)) else 0
        for (i in idx) widths[i] = natural[i]
        widths[idx.last()] += extra - gap * gaps
        var x = 0
        for (i in idx) {
            xs[i] = x
            x += widths[i] + gap
        }
        return xs to widths
    }

    /** Length of the signal bar, 0.05 to 1, from C/N0 (dB-Hz): 10 is nothing, 48 is full. */
    fun signalFraction(cn0DbHz: Float): Float = ((cn0DbHz - 10f) / 38f).coerceIn(0.05f, 1f)

    /** One row for TalkBack: "NavIC 5, azimuth 82°, elevation 56°, 1176.5 MHz, in the fix, signal 42 dB-Hz". */
    fun rowDescription(s: Satellite): String {
        val c = cells(s)
        return buildString {
            append("${s.constellation.label} ${c[0]}, azimuth ${c[1]}, elevation ${c[2]}")
            if (s.carrierMHz != null) append(", ${c[3]} MHz")
            append(if (s.usedInFix) ", in the fix" else ", not in the fix")
            append(", signal ${s.cn0DbHz.roundToInt()} dB-Hz")
        }
    }

    /**
     * Where a satellite sits on the sky plot, as a fraction of the outer ring's radius:
     * the centre is straight up, the ring is the horizon, north up and east right
     * (x right, y down).
     */
    fun skyPoint(azimuthDeg: Float, elevationDeg: Float): Offset {
        val r = (90f - elevationDeg.coerceIn(0f, 90f)) / 90f
        val a = Math.toRadians(azimuthDeg.toDouble())
        return Offset((r * sin(a)).toFloat(), (-r * cos(a)).toFloat())
    }
}

/**
 * The panel's auto-close: it closes itself after [SECONDS] untouched, and any touch
 * starts the count again. Pure so the label and the steps are unit-tested.
 */
object CloseCountdown {
    const val SECONDS = 10

    /** The second after [remaining]; never below zero. */
    fun next(remaining: Int): Int = (remaining - 1).coerceAtLeast(0)

    /** "Close (6s)" while counting, plain "Close" without a count (TalkBack on). */
    fun label(remaining: Int?): String = if (remaining == null || remaining <= 0) "Close" else "Close (${remaining}s)"
}

/**
 * Satellite positioning, as in the web prototype (apps/web/src/ui/GnssPanel.tsx): a
 * dark blue glass panel under the turn card. The title, the systems in view
 * ("NavIC · GPS · Galileo · BeiDou · GLONASS", only those present) and a "Simulated"
 * tag on a simulated drive; a "Close (10s)" pill. The sky plot (north up, a dot per
 * satellite coloured by system, filled when in the fix) beside a table of the
 * strongest satellites (System, ID, Az, Elev, MHz, Fix, Signal); at the foot "Using
 * 32 of 38 satellites · 6 NavIC" and the satellites in the fix per system.
 *
 * It opens from the satellite chip on the turn card, and by itself once when a real
 * trip starts ([SatelliteAutoOpen]; never on a simulated drive). It closes by the pill,
 * Back (when the user opened it), or after [CloseCountdown.SECONDS] without a touch (a
 * touch starts the count again); with TalkBack on it waits for the user instead. The
 * countdown is one coroutine that lives while the panel is open, one tick a second.
 *
 * [snapshot] is the drive screen's one satellite status reading (no listener of its
 * own); the panel recomposes with it, about once a second at most, and draws no
 * animation.
 */
@Composable
fun SatellitePanel(
    snapshot: () -> GnssSnapshot?,
    simulating: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val talkBack = remember(context) { context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true }
    val close by rememberUpdatedState(onClose)
    var remaining by remember { mutableIntStateOf(CloseCountdown.SECONDS) }
    var touches by remember { mutableIntStateOf(0) }
    LaunchedEffect(touches, talkBack) {
        if (talkBack) return@LaunchedEffect
        remaining = CloseCountdown.SECONDS
        while (remaining > 0) {
            delay(1_000)
            remaining = CloseCountdown.next(remaining)
        }
        close()
    }

    DarkGlass {
        Frosted(
            modifier
                .fillMaxWidth()
                // Any touch on the panel starts the count again; the touch itself goes on to its target.
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) touches++
                        }
                    }
                },
            RoundedCornerShape(22.dp),
        ) {
            // `.gnss`: a soft blue glow from the top right over the glass.
            Spacer(
                Modifier.matchParentSize().drawBehind {
                    val rx = size.width * 1.2f
                    val ry = size.height * 0.8f
                    val at = Offset(size.width * 0.8f, 0f)
                    scale(1f, ry / rx, pivot = at) {
                        drawRect(
                            Brush.radialGradient(0f to GlassInk.glow, 0.6f to Color.Transparent, center = at, radius = rx),
                            size = Size(size.width, size.height * rx / ry),
                        )
                    }
                },
            )
            val s = if (simulating) null else snapshot()
            Column(Modifier.fillMaxWidth().semantics { paneTitle = "Satellite positioning" }) {
                Header(s, simulating, CloseCountdown.label(if (talkBack) null else remaining), onClose)
                // Given less room than it needs (a tall turn card, a short or landscape screen), the panel
                // keeps its header and scrolls the details below it rather than being left out.
                Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    if (s != null && s.inView > 0) {
                        val short = LocalConfiguration.current.screenHeightDp < Satellites.SHORT_SCREEN_DP
                        // The table takes the whole width beside the sky plot, its bars ending in line with the foot.
                        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 14.dp, top = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            SkyPlot(s, Modifier.size(if (short) 84.dp else 104.dp))
                            Spacer(Modifier.width(8.dp))
                            SatelliteTable(Satellites.tableRows(s.satellites, Satellites.rowLimit(LocalConfiguration.current.screenHeightDp)), Modifier.weight(1f))
                        }
                        Foot(s)
                    } else {
                        Text(
                            when {
                                simulating -> "GPS is off during a simulated drive, so there are no satellites to show."
                                else -> "Finding satellites…"
                            },
                            color = GlassInk.muted, fontSize = 13.sp,
                            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 14.dp),
                        )
                    }
                }
            }
        }
    }
}

/** `.gnss-head`: title, systems line with the "Simulated" tag, and the close pill. */
@Composable
private fun Header(s: GnssSnapshot?, simulating: Boolean, closeLabel: String, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f).padding(top = 4.dp)) {
            Text(
                "Satellite positioning", color = GlassInk.ink, fontSize = cappedSp(17f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() },
            )
            val systems = s?.let { Satellites.systemsLine(Satellites.present(it).map { c -> c.label }) }.orEmpty()
            if (systems.isNotEmpty() || simulating) {
                Spacer(Modifier.height(2.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    if (systems.isNotEmpty()) Text(systems, color = GlassInk.muted, fontSize = cappedSp(12f, FontScaleCap.HUD_WORDS))
                    if (simulating) SimulatedTag()
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(50))
                .background(GlassInk.pill)
                .clickable(onClick = onClose, role = Role.Button)
                .padding(horizontal = 12.dp, vertical = 5.dp)
                .semantics { contentDescription = "Close satellite positioning" },
        ) {
            Text(closeLabel, color = GlassInk.ink2, fontSize = cappedSp(13f, FontScaleCap.HUD_WORDS), maxLines = 1, style = TextStyle(fontFeatureSettings = "tnum"))
        }
    }
}

/** `.gnss-sim`: the amber "Simulated" tag. */
@Composable
private fun SimulatedTag() {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(GlassInk.simulated)
            .padding(horizontal = 7.dp, vertical = 1.dp),
    ) {
        Text("Simulated", color = GlassInk.simulatedInk, fontSize = cappedSp(12f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/**
 * `.skyplot`: the sky seen from below, north up. The outer ring is the horizon, the
 * faint ones 30° and 60° up, the centre straight overhead; a red N at the top. A dot
 * per satellite in its system's colour, filled when it is in the fix, hollow when only
 * in view; NavIC's a little larger. Drawn once per status, no animation.
 */
@Composable
private fun SkyPlot(s: GnssSnapshot, modifier: Modifier) {
    val desc = "Sky plot of ${s.inView} satellites in view, ${s.used} in the fix"
    val measurer = rememberTextMeasurer()
    Canvas(modifier.clearAndSetSemantics { contentDescription = desc }) {
        val u = size.minDimension / 120f
        val c = Offset(size.width / 2, size.height / 2)
        val r = 52f * u
        val ring = Color(0x7394A3B8)
        val faint = Color(0x3394A3B8)
        val stroke = Stroke(0.8f * u)
        drawCircle(ring, r, c, style = stroke)
        drawCircle(faint, r * 2 / 3, c, style = stroke)
        drawCircle(faint, r / 3, c, style = stroke)
        drawLine(faint, Offset(c.x, c.y - r), Offset(c.x, c.y + r), 0.8f * u)
        drawLine(faint, Offset(c.x - r, c.y), Offset(c.x + r, c.y), 0.8f * u)
        val n = measurer.measure("N", TextStyle(color = Color(0xFFEF4444), fontSize = (8f * u).toSp(), fontWeight = FontWeight.Bold))
        drawText(n, topLeft = Offset(c.x - n.size.width / 2f, 6f * u - n.size.height / 2f))
        for (sat in s.satellites) {
            val p = Satellites.skyPoint(sat.azimuthDeg, sat.elevationDeg)
            val at = Offset(c.x + p.x * r, c.y + p.y * r)
            val color = Color(sat.constellation.color)
            val dot = (if (sat.constellation == Constellation.NAVIC) 3.6f else 3f) * u
            if (sat.usedInFix) drawCircle(color, dot, at)
            drawCircle(color, dot, at, style = Stroke(1.2f * u))
        }
    }
}

/**
 * `.gnss-table`: System, ID, Az, Elev, MHz, Fix, Signal for the satellites in
 * [rows]. Columns take at least their widest cell, like an auto table, and the
 * table fills its width: even gaps between the columns, and the Signal bars
 * stretch to the right edge ([Satellites.columns]). When the row does not fit
 * the width the MHz column is left out. Read by TalkBack one row at a time.
 */
@Composable
private fun SatelliteTable(rows: List<Satellite>, modifier: Modifier) {
    val size = cappedSp(11f, FontScaleCap.HUD_WORDS)
    val head = TextStyle(color = GlassInk.muted, fontSize = size, fontWeight = FontWeight.Medium)
    val body = TextStyle(color = GlassInk.ink, fontSize = size, fontFeatureSettings = "tnum")
    val desc = rows.joinToString(". ") { Satellites.rowDescription(it) }
    Layout(
        modifier = modifier.clipToBounds().clearAndSetSemantics { contentDescription = "Satellites: $desc" },
        content = {
            for (h in listOf("System", "ID", "Az", "Elev", "MHz", "Fix", "Signal")) Cell { Text(h, style = head, maxLines = 1) }
            for (sat in rows) {
                Cell {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(Color(sat.constellation.color)))
                        Spacer(Modifier.width(4.dp))
                        Text(sat.constellation.label, style = body, maxLines = 1)
                    }
                }
                for (v in Satellites.cells(sat)) Cell { Text(v, style = body, maxLines = 1) }
                // The bar ends flush with the table's right edge.
                Cell(end = 0.dp) { SignalBar(Satellites.signalFraction(sat.cn0DbHz)) }
            }
        },
    ) { measurables, constraints ->
        val cols = 7
        val signal = cols - 1
        // Text cells at their natural size; the bars once the Signal column's width is known (each
        // child is measured once).
        val placeables = arrayOfNulls<Placeable>(measurables.size)
        val natural = IntArray(cols)
        measurables.forEachIndexed { i, m ->
            if (i >= cols && i % cols == signal) return@forEachIndexed
            val p = m.measure(Constraints())
            placeables[i] = p
            natural[i % cols] = maxOf(natural[i % cols], p.width)
        }
        natural[signal] = maxOf(natural[signal], (SIGNAL_BAR_MIN + CELL_PAD).roundToPx())
        // Too wide for the panel: leave out MHz, as the prototype does on a narrow screen.
        val shown = BooleanArray(cols) { true }
        if (natural.sum() > constraints.maxWidth) shown[4] = false
        val available = if (constraints.hasBoundedWidth) constraints.maxWidth else (0 until cols).sumOf { if (shown[it]) natural[it] else 0 }
        val (xs, widths) = Satellites.columns(natural, shown, available, TABLE_MAX_GAP.roundToPx())
        measurables.forEachIndexed { i, m ->
            if (placeables[i] == null) placeables[i] = m.measure(Constraints(minWidth = widths[signal], maxWidth = widths[signal]))
        }
        val lines = (placeables.size + cols - 1) / cols
        val heights = IntArray(lines) { line -> (0 until cols).maxOf { placeables.getOrNull(line * cols + it)?.height ?: 0 } }
        val w = (xs[signal] + widths[signal]).coerceAtMost(constraints.maxWidth)
        val h = heights.sum().coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(w.coerceAtLeast(constraints.minWidth), h) {
            var y = 0
            for (line in 0 until lines) {
                for (col in 0 until cols) {
                    if (!shown[col]) continue
                    val p = placeables.getOrNull(line * cols + col) ?: continue
                    p.place(xs[col], y + (heights[line] - p.height) / 2)
                }
                y += heights[line]
            }
        }
    }
}

/** The table's cell padding (the prototype's 2 × 3). */
private val CELL_PAD = 3.dp

/** The narrowest a signal bar gets; it stretches with the table's spare width. */
private val SIGNAL_BAR_MIN = 44.dp

/** The widest even gap the table puts between its columns. */
private val TABLE_MAX_GAP = 10.dp

/** One table cell with the prototype's 2 × 3 padding ([end] 0 for the last column, flush with the edge). */
@Composable
private fun Cell(end: Dp = CELL_PAD, content: @Composable () -> Unit) {
    Box(Modifier.padding(start = CELL_PAD, end = end, top = 2.dp, bottom = 2.dp)) { content() }
}

/** `.gnss-bar`: a 5 dp tall track with a blue gradient fill, as wide as its column (at least 44 dp). Decorative: the row's description says the signal. */
@Composable
private fun SignalBar(fraction: Float) {
    Canvas(Modifier.fillMaxWidth().height(5.dp)) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(Color(0x3394A3B8), size = size, cornerRadius = r)
        val w = size.width * fraction.coerceIn(0f, 1f)
        drawRoundRect(
            Brush.horizontalGradient(listOf(Color(0xFF2563EB), Color(0xFF60A5FA)), startX = 0f, endX = w),
            size = Size(w, size.height), cornerRadius = r,
        )
    }
}

/** `.gnss-foot`: "Using 32 of 38 satellites · 6 NavIC" and the satellites in the fix per system. */
@Composable
private fun Foot(s: GnssSnapshot) {
    val navicUsed = Satellites.usedOf(s, Constellation.NAVIC)
    Row(
        Modifier
            .fillMaxWidth()
            .drawBehind { drawLine(GlassInk.line, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx()) }
            .padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(Glyph.SATELLITE, GlassInk.ink2, 16.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            buildAnnotatedString {
                append("Using ")
                withStyle(SpanStyle(color = GlassInk.ink, fontWeight = FontWeight.Bold)) { append(s.used.toString()) }
                append(" of ${s.inView} satellites")
                if (navicUsed > 0) {
                    append(" · ")
                    withStyle(SpanStyle(color = GlassInk.chipOnInk, fontWeight = FontWeight.Bold)) { append(navicUsed.toString()) }
                    append(" NavIC")
                }
            },
            color = GlassInk.ink2, fontSize = cappedSp(13f, FontScaleCap.HUD_WORDS),
            modifier = Modifier.weight(1f).semantics { contentDescription = Satellites.usingSummary(s.used, s.inView, navicUsed) },
        )
        Spacer(Modifier.width(8.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.clearAndSetSemantics { contentDescription = Satellites.legendDescription(s) },
        ) {
            for (c in Satellites.present(s)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Color(c.color)))
                    Spacer(Modifier.height(3.dp))
                    Text(Satellites.usedOf(s, c).toString(), color = GlassInk.muted, fontSize = cappedSp(11f, FontScaleCap.HUD_WORDS), style = TextStyle(fontFeatureSettings = "tnum"))
                }
            }
        }
    }
}
