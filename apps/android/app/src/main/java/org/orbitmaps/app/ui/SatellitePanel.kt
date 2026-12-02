package org.orbitmaps.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import org.orbitmaps.app.location.Constellation
import org.orbitmaps.app.location.ConstellationCount
import org.orbitmaps.app.location.GnssSnapshot
import org.orbitmaps.app.location.Satellite
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import kotlin.math.cos
import kotlin.math.sin

/** How the compact GPS pill reads its fix: a measured position, none, or a simulated drive. */
private enum class FixState { FIX, NONE, SIMULATED }

/**
 * Pure text for the satellite positioning panel, kept apart from Compose so it
 * is unit-tested: the signal-quality title, the systems line, the foot count and
 * the "Using X of Y satellites · N NavIC" summary.
 */
object Satellites {
    /** "NavIC · GPS · Galileo · BeiDou · GLONASS" from the systems present (snapshot order). */
    fun systemsLine(labels: List<String>): String = labels.joinToString(" · ")

    /**
     * "Using X of Y satellites", with "· N NavIC" appended only when NavIC is
     * actually contributing — a trust cue that never implies coverage absent
     * from the sky (the honest-cue rule the BeiDou line used to follow).
     */
    fun usingSummary(used: Int, inView: Int, navicUsed: Int): String =
        "Using $used of $inView satellites" + if (navicUsed > 0) " · $navicUsed NavIC" else ""

    /**
     * The system contributing the most satellites to the fix: most used-in-fix,
     * ties broken by most in view, then by snapshot order. Null with nothing in view.
     */
    fun dominant(counts: List<ConstellationCount>): ConstellationCount? {
        var best: ConstellationCount? = null
        for (c in counts) {
            if (c.inView <= 0) continue
            val b = best
            if (b == null || c.used > b.used || (c.used == b.used && c.inView > b.inView)) best = c
        }
        return best
    }

    fun dominant(snapshot: GnssSnapshot): ConstellationCount? = dominant(snapshot.constellations)

    /** Signal strength 0…1 from C/N0 (dB-Hz): ~20 is weak, ~45 is strong. */
    fun strength(sat: Satellite): Float = ((sat.cn0DbHz - 18f) / 27f).coerceIn(0f, 1f)

    /**
     * The bar of one system's row: how strong the satellites that are actually in the fix are
     * (the average of up to its four strongest, the way the headline reads the fix), so a system
     * carrying many satellites is not dragged down by weak ones that are in view but unused.
     * A system with none in the fix shows its two strongest in-view satellites instead, [dim].
     */
    fun systemSignal(sats: List<Satellite>): SystemSignal {
        val used = sats.filter { it.usedInFix }
        val basis = if (used.isNotEmpty()) used.sortedByDescending { it.cn0DbHz }.take(4) else sats.sortedByDescending { it.cn0DbHz }.take(2)
        val strength = if (basis.isEmpty()) 0f else basis.map { strength(it) }.average().toFloat()
        return SystemSignal(strength, dim = used.isEmpty())
    }

    /** A system's signal bar: its 0…1 [strength], and whether it is drawn [dim] (nothing of it is in the fix). */
    data class SystemSignal(val strength: Float, val dim: Boolean)

    /**
     * The hero title: a plain word for how good the signal is (from [GnssSnapshot.signalLevel]),
     * or the honest waiting / simulated line. Never a system name.
     */
    fun title(simulating: Boolean, snapshot: GnssSnapshot?): String = when {
        simulating -> "Simulated drive — GPS is off"
        snapshot == null || snapshot.inView == 0 -> "Finding satellites…"
        else -> when (snapshot.signalLevel()) {
            0 -> "Getting a fix…"
            1 -> "Weak signal"
            2 -> "Fair signal"
            3 -> "Good signal"
            else -> "Strong signal"
        }
    }

    /**
     * The foot line split so the count can be emphasised: ("12", " satellites fixing your
     * position"). With none in the fix yet it counts those in view instead
     * ("... satellites in view"), never claiming a fix that is not there.
     */
    fun positioningLine(used: Int, inView: Int): Pair<String, String> {
        val fixing = used > 0
        val n = if (fixing) used else inView
        val noun = if (n == 1) "satellite" else "satellites"
        return n.toString() to " $noun " + if (fixing) "fixing your position" else "in view"
    }

    /** Screen-space position (unit globe radius, orbit shell at [ORBIT]) and side of a satellite on the globe. */
    data class GlobePoint(val x: Float, val y: Float, val front: Boolean)

    const val ORBIT = 1.3f
    private const val TILT_DEG = 62.0

    /**
     * Places a satellite from its real azimuth and elevation: a point on a shell around the globe,
     * the zenith toward the top of the view, so high satellites sit near the centre and low ones
     * toward the limb. y is screen-down; [GlobePoint.front] is false on the far side.
     */
    fun globePoint(azimuthDeg: Float, elevationDeg: Float): GlobePoint {
        val az = Math.toRadians(azimuthDeg.toDouble())
        val el = Math.toRadians(elevationDeg.coerceIn(0f, 90f).toDouble())
        val x = cos(el) * sin(az)
        val north = cos(el) * cos(az)
        val up = sin(el)
        val t = Math.toRadians(TILT_DEG)
        val screenUp = north * cos(t) + up * sin(t)
        val depth = up * cos(t) - north * sin(t)
        return GlobePoint((x * ORBIT).toFloat(), (-screenUp * ORBIT).toFloat(), depth >= 0.0)
    }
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
 * Satellite positioning: a clean card over the map. A plain signal-quality word
 * ("Strong signal"), a one-line explainer, the named systems in view and a static
 * globe across the top; below, one row per system (its colour, "N used · M in
 * view" and a signal bar, from the platform's GnssStatus); at the foot the count
 * of satellites fixing your position and the "Using X of Y satellites · N NavIC"
 * summary.
 *
 * It opens two ways: at the very start of a real ride it drops in on its own
 * and auto-closes after a few seconds ([autoCloseSeconds] drives the "Close
 * (N s)" countdown), and it can be opened any time by a tap on the signal pill
 * or the estimating chip (then [autoCloseSeconds] is null and it stays until
 * the user closes it). Closable by the close control or Back.
 *
 * [updates] is collected only while this view is on screen, so the status
 * callback is registered only then. The countdown is a single bounded 1 Hz
 * delay (N ticks, then close), not an animation loop — nothing runs per frame.
 */
@Composable
fun SatellitePanel(
    updates: () -> Flow<GnssSnapshot>,
    simulating: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    autoCloseSeconds: Int? = null,
) {
    val c = LocalOrbitColors.current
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

    Frosted(modifier.fillMaxWidth(), RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(14.dp).semantics { paneTitle = "Satellite positioning" }) {
            val showSky = !simulating && s != null && s.inView > 0
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text("Satellite positioning", color = c.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        Satellites.title(simulating, s), color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                        lineHeight = 24.sp, modifier = Modifier.semantics { heading() },
                    )
                    if (simulating) {
                        Spacer(Modifier.height(5.dp))
                        SimulatedChip()
                    } else if (showSky) {
                        Spacer(Modifier.height(3.dp))
                        Text("Your location from GPS and other global satellite networks.", color = c.muted, fontSize = 12.sp)
                        Spacer(Modifier.height(4.dp))
                        val systems = Satellites.systemsLine(s!!.constellations.filter { it.inView > 0 }.map { it.constellation.label })
                        Text("Systems: $systems", color = c.muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    CloseControl(label = remaining?.takeIf { it > 0 }?.let { "Close (${it}s)" } ?: "Close", onClose = onClose)
                    if (showSky) {
                        Spacer(Modifier.height(6.dp))
                        GlobePlot(s!!, Modifier.size(124.dp))
                    }
                }
            }
            if (showSky) {
                Spacer(Modifier.height(10.dp))
                SystemList(s!!)
                Spacer(Modifier.height(12.dp))
                Summary(s)
            }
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

/**
 * One row per satellite system in view: its colour dot, name, "N used · M in view"
 * and a signal bar (the C/N0 of the satellites of that system that are in the fix;
 * dim, from its strongest in view, while none of them is). No per-satellite numbers.
 */
@Composable
private fun SystemList(s: GnssSnapshot) {
    val c = LocalOrbitColors.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (row in s.constellations) {
            if (row.inView <= 0) continue
            val sats = s.satellites.filter { it.constellation == row.constellation }
            val signal = Satellites.systemSignal(sats)
            Row(
                Modifier
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) { contentDescription = "${row.constellation.label}, ${row.used} used of ${row.inView}" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(Color(row.constellation.color)))
                Spacer(Modifier.width(8.dp))
                Text(row.constellation.label, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Text("${row.used} used · ${row.inView} in view", color = c.muted, fontSize = 12.sp, maxLines = 1)
                Spacer(Modifier.width(10.dp))
                SignalMeter(signal.strength, Modifier.width(48.dp), dim = signal.dim)
            }
        }
    }
}

/** A small horizontal signal bar from C/N0 (0…1): green when strong, amber mid, red weak. Decorative. */
@Composable
private fun SignalMeter(strength: Float, modifier: Modifier = Modifier, dim: Boolean = false) {
    val c = LocalOrbitColors.current
    val fill = when {
        strength >= 0.6f -> c.goodInk
        strength >= 0.33f -> c.warningInk
        else -> c.dangerInk
    }.let { if (dim) it.copy(alpha = 0.4f) else it }
    Canvas(modifier.height(6.dp).clearAndSetSemantics {}) {
        val r = size.height / 2
        drawRoundRect(c.muted.copy(alpha = 0.25f), size = size, cornerRadius = CornerRadius(r))
        val w = size.width * strength.coerceIn(0f, 1f)
        if (w > 0f) drawRoundRect(fill, size = Size(w.coerceAtLeast(size.height), size.height), cornerRadius = CornerRadius(r))
    }
}

/**
 * The foot of the panel: the emphasised count of satellites fixing your position
 * and the muted "Using X of Y satellites · N NavIC" line.
 */
@Composable
private fun Summary(s: GnssSnapshot) {
    val c = LocalOrbitColors.current
    val navicUsed = s.constellations.firstOrNull { it.constellation == Constellation.NAVIC }?.used ?: 0
    val (count, rest) = Satellites.positioningLine(s.used, s.inView)
    Row(verticalAlignment = Alignment.CenterVertically) {
        GlyphIcon(Glyph.SATELLITE, c.accentInk, 18.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = c.accentInk, fontWeight = FontWeight.Bold, fontSize = 15.sp)) { append(count) }
                append(rest)
            },
            color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        )
    }
    Spacer(Modifier.height(2.dp))
    Text(Satellites.usingSummary(s.used, s.inView, navicUsed), color = c.muted, fontSize = 12.sp)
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
 * A static 3D-style globe with the satellites overhead. A shaded sphere (darker toward
 * the limb, a soft highlight) with a faint graticule and two continent hints, three
 * thin tilted orbital rings, and each satellite placed from its real azimuth and
 * elevation ([Satellites.globePoint]): high satellites sit near the centre, low ones
 * toward the limb, far-side ones dimmed behind the sphere. Dots are coloured by
 * system; those used in the fix are filled and bright, the rest hollow and dim.
 *
 * Battery: drawn once per snapshot (about 1 Hz at most) - no animation, no rotation,
 * nothing per frame.
 */
@Composable
private fun GlobePlot(s: GnssSnapshot, modifier: Modifier) {
    val desc = "Sky view of ${s.inView} satellites in view, ${s.used} used in the fix"
    Canvas(modifier.clearAndSetSemantics { contentDescription = desc }) {
        val center = Offset(size.width / 2, size.height / 2)
        val orbitPx = size.minDimension / 2 - 3.dp.toPx()
        val r = orbitPx / Satellites.ORBIT
        val thin = Stroke(0.8.dp.toPx())
        val rings = listOf(Triple(-28f, 0.30f, 1.0f), Triple(32f, 0.34f, 0.97f), Triple(88f, 0.28f, 0.93f))
        val ringColor = Color(0xFF9CC4FF)

        fun drawSat(p: Satellites.GlobePoint, sat: Satellite) {
            val at = Offset(center.x + p.x / Satellites.ORBIT * orbitPx, center.y + p.y / Satellites.ORBIT * orbitPx)
            val hidden = !p.front && (at - center).getDistance() < r
            if (hidden) return
            val str = Satellites.strength(sat)
            val base = Color(sat.constellation.color)
            val dot = (2.0f + 1.6f * str).dp.toPx()
            val dim = if (p.front) 1f else 0.55f
            if (sat.usedInFix) {
                drawCircle(base.copy(alpha = 0.25f * dim), dot * 2.1f, at)
                drawCircle(Color.White.copy(alpha = 0.95f * dim), dot * 1.05f, at)
                drawCircle(base.copy(alpha = dim), dot * 0.75f, at)
            } else {
                drawCircle(base.copy(alpha = 0.6f * dim), dot, at, style = Stroke(1.dp.toPx()))
            }
        }

        val placed = s.satellites.map { Satellites.globePoint(it.azimuthDeg, it.elevationDeg) to it }
        // Far side first, behind the sphere.
        for ((p, st) in placed) if (!p.front) drawSat(p, st)
        for ((deg, flat, sc) in rings) {
            rotate(deg, center) {
                val rx = orbitPx * sc
                drawOval(ringColor.copy(alpha = 0.28f), Offset(center.x - rx, center.y - rx * flat), Size(rx * 2, rx * 2 * flat), style = thin)
            }
        }

        // The sphere: radial shading, darker toward the limb, a lighter upper-left highlight.
        drawCircle(
            Brush.radialGradient(
                0f to Color(0xFF3F78C4), 0.55f to Color(0xFF1B3F7A), 1f to Color(0xFF07122B),
                center = Offset(center.x - r * 0.35f, center.y - r * 0.4f), radius = r * 1.55f,
            ),
            r, center,
        )
        clipPath(Path().apply { addOval(Rect(center, r)) }) {
            val g = Color.White.copy(alpha = 0.13f)
            val line = Stroke(0.7.dp.toPx())
            // Parallels (seen from above the equator) and meridians.
            for (lat in listOf(-45.0, 0.0, 45.0)) {
                val rad = Math.toRadians(lat)
                val rx = (r * cos(rad)).toFloat()
                val ry = rx * 0.32f
                val cy = center.y - (r * sin(rad) * 0.9).toFloat()
                drawOval(g, Offset(center.x - rx, cy - ry), Size(rx * 2, ry * 2), style = line)
            }
            for (w in listOf(0.38f, 0.8f)) {
                drawOval(g, Offset(center.x - r * w, center.y - r), Size(r * w * 2, r * 2), style = line)
            }
            drawLine(g, Offset(center.x, center.y - r), Offset(center.x, center.y + r), 0.7.dp.toPx())
            // Two abstract landmasses.
            val land = Color(0xFF5FD0A0).copy(alpha = 0.16f)
            drawOval(land, Offset(center.x - r * 0.6f, center.y - r * 0.45f), Size(r * 0.7f, r * 0.5f))
            drawOval(land, Offset(center.x + r * 0.05f, center.y + r * 0.05f), Size(r * 0.55f, r * 0.62f))
            // Limb shade over the top.
            drawCircle(
                Brush.radialGradient(0.7f to Color.Transparent, 1f to Color(0xAA02060F), center = center, radius = r),
                r, center,
            )
        }
        drawCircle(Color(0xFF8FB8FF).copy(alpha = 0.35f), r, center, style = Stroke(0.9.dp.toPx()))
        for ((p, st) in placed) if (p.front) drawSat(p, st)
    }
}
