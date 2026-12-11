package org.orbitmaps.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.location.SatCount
import org.orbitmaps.app.nav.HudState
import org.orbitmaps.app.nav.Maneuver
import org.orbitmaps.app.ui.theme.LocalFrost
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import org.orbitmaps.app.ui.theme.LocalReduceMotion
import org.orbitmaps.app.ui.theme.NightColors
import org.orbitmaps.app.ui.theme.OrbitMotion
import org.orbitmaps.app.ui.theme.ReduceMotion
import org.orbitmaps.app.ui.theme.saver

/**
 * The dark glass inks of the drive screen's turn card and satellite panel, as in
 * apps/web/src/styles.css (`--ink`, `--ink-2`, `--muted`, `.sat-btn`, `.turn-then`,
 * `.gnss-*`). The glass itself is the night frosted fill ([NightColors]), in day and
 * night alike: these cards always read as dark glass over the map.
 */
object GlassInk {
    val ink = Color.White
    val ink2 = Color(0xFFCBD5E1)
    val muted = Color(0xFF94A3B8)
    /** `.sat-btn.on`, as in the prototype screenshot: the brown/orange satellite chip. */
    val chip = Color(0x29F97316)
    /** The chip while the satellite panel is open: a little stronger. */
    val chipOn = Color(0x47F97316)
    val chipOnInk = Color(0xFFFDBA74)
    /** `.turn-then`, `.gnss-close`: quiet pills on the glass. */
    val pill = Color(0x2494A3B8)
    /** `.gnss-sim`: the "Simulated" tag. */
    val simulated = Color(0x2EEAB308)
    val simulatedInk = Color(0xFFFDE68A)
    /** `.gnss`: the blue glow in the satellite panel's top right corner. */
    val glow = Color(0x402563EB)
    /** `--line`: hairlines on the glass. */
    val line = Color(0x2994A3B8)
}

/**
 * Dark glass in day and night: the content reads the night tokens (glass fill, rim,
 * inks), battery saver's more opaque fill included. The map under it keeps its theme.
 */
@Composable
fun DarkGlass(content: @Composable () -> Unit) {
    val night = if (LocalFrost.current.saver) NightColors.saver() else NightColors
    CompositionLocalProvider(LocalOrbitColors provides night, content = content)
}

/** Pure text of the satellite chip on the turn card, kept apart from Compose so it is unit-tested. */
object SatChipText {
    /** The count on the chip: satellites in the fix; a dash while simulating or before the first status. */
    fun count(satellites: SatCount?, simulating: Boolean): String =
        if (simulating || satellites == null) "–" else satellites.used.toString()

    /**
     * What TalkBack says for the chip: the same words as the former GPS pill (fix and accuracy,
     * satellites in use), then what a tap does.
     */
    fun description(simulating: Boolean, accuracyM: Double?, satellites: SatCount?, open: Boolean): String = buildString {
        val used = satellites?.used ?: 0
        when {
            simulating -> append("Simulated drive, GPS is off")
            accuracyM != null -> {
                append("GPS fix, accuracy plus or minus ${accuracyM.toInt().coerceAtLeast(1)} metres")
                if (used > 0) append(", $used satellites in use")
            }
            else -> append(if (satellites?.anyInView == true) "No GPS fix yet" else "Finding GPS")
        }
        append(if (open) ". Hide satellite positioning" else ". Show satellite positioning")
    }
}

/**
 * The turn card of the drive screen: a floating dark glass card, as in the web
 * prototype (apps/web/src/ui/TurnCard.tsx, docs/screenshots/nav-satellites.jpg). One
 * large white maneuver glyph on the left; beside it, stacked, the distance huge and
 * bold with a small unit, the instruction bold below it, the road on its own line and
 * the landmark ("After the HDFC Bank") or walk note under it; the satellite chip at the
 * top right.
 * Below: the countdown bar to the maneuver, the lane strip, and a "Then" pill, and a
 * service-area notice when there is one.
 *
 * While rerouting ([TurnCardMode]) the card shows only "Rerouting…" (or that no route was found)
 * beside a still route glyph, and where to: the old maneuver is for a turn already left behind.
 * Nothing moves meanwhile (battery); the card is the turn card again on the new route's first fix.
 *
 * TalkBack reads the maneuver as one item ("In 300 m, Turn left Main Street"), the
 * lanes, the "Then" pill, and the chip as its own button. [announcement] (see
 * [HudAnnouncer]) sits on the arrow as a polite live region: it changes once per
 * maneuver, so the countdown of the distance is never spoken by itself. The huge
 * distance stops growing at [GlassTurnLayout.DISTANCE_CAP] so the road name keeps its room.
 *
 * The chip is the one way into the satellite panel. [satellites] (the count in the fix,
 * which changes only when the count does) is read only by the chip, so a new count
 * recomposes the chip alone.
 */
@Composable
fun GlassTurnCard(
    hud: HudState?,
    units: Units,
    arrived: Boolean,
    rerouting: Boolean,
    destination: String?,
    satellites: () -> SatCount?,
    simulating: Boolean,
    accuracyM: Double?,
    satellitesOpen: Boolean,
    onSatellites: () -> Unit,
    modifier: Modifier = Modifier,
    announcement: String? = null,
    notice: String? = null,
    noticeAnnounced: Boolean = false,
    /** The junction card is up with its own lane strip: the lanes show there only, not here too. */
    lanesInJunction: Boolean = false,
    /** A short note about the way ahead on a walk ("Steps ahead"); shown in place of a landmark line. */
    walkNote: String? = null,
    /** While [rerouting]: the last reroute found no route (nav/RerouteStatus). */
    rerouteFailed: Boolean = false,
) {
    val mode = TurnCardMode.of(hasHud = hud != null, arrived = arrived, rerouting = rerouting, rerouteFailed = rerouteFailed)
    DarkGlass {
        BoxWithConstraints(modifier.fillMaxWidth()) {
            // Short of room with large text: leave out the "Then" pill first, then the lanes (TurnCardFit).
            val guiding = mode == TurnCardMode.GUIDING
            val lanesWanted = guiding && hud != null && TurnCardLanes.shown(hud.lanes, lanesInJunction)
            val fit = TurnCardFit.shown(
                maxHeightDp = if (constraints.hasBoundedHeight) maxHeight.value else Float.POSITIVE_INFINITY,
                fontScale = LocalDensity.current.fontScale,
                road = guiding && hud?.target?.isNotBlank() == true,
                sub = guiding && !(walkNote ?: hud?.instruction?.landmark).isNullOrBlank(),
                lanes = lanesWanted,
                then = guiding && hud?.then != null,
                notice = notice != null,
            )
            Frosted(Modifier.fillMaxWidth(), RoundedCornerShape(26.dp)) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        // What is shown may not fit: scroll rather than cut it.
                        .then(if (fit.scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                        .padding(start = 10.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
                ) {
                    val chip: @Composable () -> Unit = {
                        SatelliteChip(satellites, simulating, accuracyM, satellitesOpen, onSatellites)
                    }
                    if (mode.rerouting) {
                        RerouteRow(mode, destination, announcement, chip)
                        if (notice != null && fit.notice) NoticeRow(notice, noticeAnnounced)
                        return@Column
                    }
                    if (arrived || hud == null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                                ManeuverIcon(Maneuver("arrive"), GlassInk.ink, 52.dp)
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(
                                        if (arrived) "You have arrived" else "Starting…", color = GlassInk.ink, fontSize = cappedSp(24f, FontScaleCap.HUD_WORDS),
                                        fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                    )
                                    if (!destination.isNullOrBlank()) {
                                        Text(destination, color = GlassInk.ink2, fontSize = cappedSp(17f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                            chip()
                        }
                        return@Column
                    }
                    TurnRow(hud, units, announcement, walkNote, fit.sub, chip)
                    Countdown(hud)
                    if (fit.lanes) {
                        Spacer(Modifier.height(8.dp))
                        LaneStrip(hud.lanes, hud.maneuver.leftHandTraffic, cellHeight = GlassTurnLayout.LANE_CELL_HEIGHT_DP.dp, onGlass = true, estimated = hud.lanesEstimated)
                    }
                    val then = hud.then
                    if (fit.then && then != null) {
                        Spacer(Modifier.height(8.dp))
                        ThenPill(then)
                    }
                    if (notice != null && fit.notice) NoticeRow(notice, noticeAnnounced)
                }
            }
        }
    }
}

/**
 * Arrow, then the stack of the prototype's card: the distance on its own line, huge,
 * with a small unit; the instruction below it; the road below that; the landmark or
 * walk note last. The arrow is one clean glyph, centred against the stack; the chip
 * sits at the top right.
 */
@Composable
private fun TurnRow(hud: HudState, units: Units, announcement: String?, walkNote: String?, showSub: Boolean, chip: @Composable () -> Unit) {
    val d = units.distance(hud.distanceToNext)
    // "After the HDFC Bank" (a landmark near the turn) or the walk note ("Steps in 80 m").
    val sub = walkNote ?: hud.instruction?.landmark
    Row(verticalAlignment = Alignment.Top) {
        Row(
            Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = TurnCardText.description(d.toString(), hud.verb, hud.target, sub) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // No ghost junction branches here: the junction card shows the whole junction.
            ManeuverIcon(
                hud.maneuver, GlassInk.ink, GlassTurnLayout.ARROW_DP.dp, junction = false,
                modifier = Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                    if (announcement != null) contentDescription = announcement
                },
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                val big = cappedSp(GlassTurnLayout.DISTANCE_SP, GlassTurnLayout.DISTANCE_CAP)
                Row {
                    Text(
                        d.value, color = GlassInk.ink, fontSize = big, fontWeight = FontWeight.ExtraBold, lineHeight = big, maxLines = 1,
                        style = TightNumbers, modifier = Modifier.alignByBaseline(),
                    )
                    Text(
                        d.unit, color = GlassInk.muted, fontSize = cappedSp(GlassTurnLayout.UNIT_SP, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold,
                        maxLines = 1, modifier = Modifier.padding(start = 4.dp).alignByBaseline(),
                    )
                }
                Text(
                    hud.verb, color = GlassInk.ink, fontSize = cappedSp(GlassTurnLayout.INSTRUCTION_SP, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.Bold,
                    lineHeight = cappedSp(GlassTurnLayout.INSTRUCTION_SP + 4f, FontScaleCap.HUD_WORDS), maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (hud.target.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        hud.target, color = GlassInk.ink2, fontSize = cappedSp(17f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold,
                        lineHeight = cappedSp(21f, FontScaleCap.HUD_WORDS), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                // The landmark or walk note, as a small sub-line.
                if (showSub && !sub.isNullOrBlank()) {
                    Text(sub, color = GlassInk.muted, fontSize = cappedSp(14f, FontScaleCap.HUD_WORDS), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        chip()
    }
}

/**
 * The card while rerouting: a still route glyph in the arrow's place, quieter than an arrow, and
 * beside it "Rerouting…" (or "Can't find a new route here") with where to under it. No distance,
 * no instruction: those were for the route the car has left. [announcement] (HudAnnouncer: it says
 * "Rerouting" once) stays a polite live region on the glyph, as on the arrow.
 */
@Composable
private fun RerouteRow(mode: TurnCardMode, destination: String?, announcement: String?, chip: @Composable () -> Unit) {
    val sub = RerouteCardText.sub(destination)
    Row(verticalAlignment = Alignment.Top) {
        Row(
            Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = RerouteCardText.description(mode, destination) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlyphIcon(
                Glyph.UPDATE, GlassInk.ink2, GlassTurnLayout.REROUTE_GLYPH_DP.dp,
                modifier = Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                    if (announcement != null) contentDescription = announcement
                },
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    RerouteCardText.line(mode), color = GlassInk.ink, fontSize = cappedSp(GlassTurnLayout.INSTRUCTION_SP + 2f, FontScaleCap.HUD_WORDS),
                    fontWeight = FontWeight.ExtraBold, lineHeight = cappedSp(GlassTurnLayout.INSTRUCTION_SP + 6f, FontScaleCap.HUD_WORDS),
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (sub != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        sub, color = GlassInk.muted, fontSize = cappedSp(17f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold,
                        lineHeight = cappedSp(21f, FontScaleCap.HUD_WORDS), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        chip()
    }
}

/** What TalkBack says for the turn card's maneuver, kept apart from Compose so it is unit-tested. */
object TurnCardText {
    /**
     * "In 300 m, Turn left Main Street. After the HDFC Bank": the distance, the instruction,
     * the road, then the card's sub-line [sub] (a landmark, or a walk note such as "Steps in 80 m"),
     * which is otherwise not read, since this description replaces the card's own text.
     */
    fun description(distance: String, verb: String, target: String, sub: String?): String = buildString {
        append("In ").append(distance).append(", ").append(verb)
        if (target.isNotBlank()) append(' ').append(target)
        if (!sub.isNullOrBlank()) append(". ").append(sub)
    }
}

/**
 * Sizes of the glass turn card, from the prototype screenshot (docs/screenshots/nav-satellites.jpg):
 * the distance about twice the instruction's height, the arrow about as tall as the
 * distance and instruction together.
 */
object GlassTurnLayout {
    const val DISTANCE_SP = 54f
    const val UNIT_SP = 20f
    const val INSTRUCTION_SP = 22f
    const val ARROW_DP = 76

    /** The route glyph in the arrow's place while rerouting: smaller and quieter than an arrow. */
    const val REROUTE_GLYPH_DP = 52

    /** The distance is already huge: it stops growing at 1.2 times its size so the road keeps its room. */
    const val DISTANCE_CAP = 1.2f

    /** Lane cells on the card: a little shorter than the default strip, so the card stays clear of the map. */
    const val LANE_CELL_HEIGHT_DP = 40
}

private val TabularNumbers = TextStyle(fontFeatureSettings = "tnum")

/** The huge distance: tabular figures, the line trimmed to the glyphs so the stack stays compact. */
private val TightNumbers = TextStyle(
    fontFeatureSettings = "tnum",
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
)

/**
 * The countdown to the maneuver: a bar that depletes as the car nears the turn
 * ([TurnCountdown]). One eased glide per fix, settling between fixes; flat with reduced motion.
 * The glide steps at most about 30 times a second and only redraws the bar ([CountdownEase]).
 */
@Composable
private fun Countdown(hud: HudState) {
    var startM by remember(hud.verb, hud.target) { mutableStateOf(hud.distanceToNext) }
    if (hud.distanceToNext > startM) startM = hud.distanceToNext
    val target = TurnCountdown.fraction(hud.distanceToNext, startM)
    val reduced = LocalReduceMotion.current
    val shown = remember { mutableFloatStateOf(target) }
    LaunchedEffect(target, reduced) {
        CountdownEase.run(
            from = shown.floatValue,
            to = target,
            durationMs = ReduceMotion.tweenMs(OrbitMotion.DURATION_MS, reduced),
            ease = OrbitMotion.Easing::transform,
            frameMs = { withFrameMillis { it } },
            wait = { delay(it) },
        ) { shown.floatValue = it }
    }
    if (startM > 0.0) {
        Spacer(Modifier.height(10.dp))
        CountdownBar(fraction = { shown.floatValue })
    }
}

/** `.turn-then`: "Then ↱ Turn right" in a quiet pill. */
@Composable
private fun ThenPill(then: Maneuver) {
    Row(
        Modifier
            .padding(start = 4.dp)
            .clip(RoundedCornerShape(50))
            .background(GlassInk.pill)
            .padding(start = 10.dp, end = 12.dp, top = 4.dp, bottom = 4.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val size = cappedSp(14f, FontScaleCap.HUD_WORDS)
        Text("Then", color = GlassInk.ink2, fontSize = size, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(6.dp))
        ManeuverIcon(then, GlassInk.ink2, 20.dp)
        Spacer(Modifier.width(6.dp))
        Text(then.verb(), color = GlassInk.ink2, fontSize = size, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A service-area reminder, for a few seconds. The voice says it; TalkBack only when the voice is off. */
@Composable
private fun NoticeRow(notice: String, announced: Boolean) {
    Spacer(Modifier.height(8.dp))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(GlassInk.pill)
            .padding(horizontal = 8.dp, vertical = 5.dp)
            .semantics(mergeDescendants = true) { if (announced) liveRegion = LiveRegionMode.Polite },
    ) {
        GlyphIcon(Glyph.SERVICES, GlassInk.ink, 18.dp)
        Spacer(Modifier.width(6.dp))
        Text(notice, color = GlassInk.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * `.sat-btn`: the satellite icon and the count of satellites in the fix on a rounded
 * brown/orange pill, a little stronger while the panel is open; a tap opens or closes
 * the satellite panel. Reads
 * [satellites] here only, so a new count recomposes the chip and nothing else.
 */
@Composable
private fun SatelliteChip(satellites: () -> SatCount?, simulating: Boolean, accuracyM: Double?, open: Boolean, onClick: () -> Unit) {
    val s = if (simulating) null else satellites()
    val ink = GlassInk.chipOnInk
    val desc = SatChipText.description(simulating, accuracyM, s, open)
    Row(
        Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(50))
            .background(if (open) GlassInk.chipOn else GlassInk.chip)
            .clickable(onClick = onClick, role = Role.Button)
            .padding(start = 10.dp, end = 12.dp, top = 6.dp, bottom = 6.dp)
            .semantics(mergeDescendants = true) { contentDescription = desc },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(Glyph.SATELLITE, ink, 20.dp)
        Spacer(Modifier.width(5.dp))
        Text(
            SatChipText.count(s, simulating), color = ink, fontSize = cappedSp(15f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.Bold,
            maxLines = 1, style = TabularNumbers,
        )
    }
}
