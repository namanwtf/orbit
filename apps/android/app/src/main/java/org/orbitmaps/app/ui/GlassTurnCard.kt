package org.orbitmaps.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import kotlinx.coroutines.delay
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.location.SatCount
import org.orbitmaps.app.nav.GpsSignal
import org.orbitmaps.app.nav.HudState
import org.orbitmaps.app.nav.Maneuver
import org.orbitmaps.app.ui.theme.LocalFrost
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import org.orbitmaps.app.ui.theme.OrbitColors
import org.orbitmaps.app.ui.theme.LocalReduceMotion
import org.orbitmaps.app.ui.theme.NightColors
import org.orbitmaps.app.ui.theme.OrbitMotion
import org.orbitmaps.app.ui.theme.ReduceMotion
import org.orbitmaps.app.ui.theme.saver
import org.orbitmaps.guidance.phrasing.EnglishPhrasebook
import org.orbitmaps.guidance.phrasing.roadKindTail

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

/** The anchored turn card's own colours: one dark card by day and by night. */
object TurnCardInk {
    /** The notification tile's opaque dark ([NotificationTile.FILL]): the arrow ink on a lane's white chip. */
    val fill = Color(NotificationTile.FILL)

    /**
     * How dense the card's glass is over the night map. The light glass ([OrbitColors.glass], 55 %)
     * let the bright route and roads run right behind the arrow and the road name; at 78 % they
     * still show as faint shapes (where the road goes), but no longer compete with the text.
     */
    const val NIGHT_ALPHA = 0.78f

    /**
     * The card itself, also behind the status bar: frosted dark glass, so the roads under the card
     * show through it faintly. Over the night map the light glass at [NIGHT_ALPHA]. Over the bright
     * day map the denser glass ([OrbitColors.glassSolid], 85 %), the least that keeps the quietest
     * text readable there (OrbitContrastTest). Battery saver's near-opaque glass is never thinned:
     * the denser of the two wins. No blur: blurring a moving map means reading it back every frame,
     * which costs battery; the tint alone does not.
     */
    fun glass(night: OrbitColors, mapNight: Boolean): Color =
        if (mapNight) night.glass.copy(alpha = maxOf(night.glass.alpha, NIGHT_ALPHA)) else night.glassSolid

    /** The well the junction picture sits in: a faint light veil over the glass, a shade lighter than the card. */
    val well = Color.White.copy(alpha = 0.05f)

    /**
     * How much more of the glass's tint the junction picture gets under its [well]. Map roads and the
     * route seen through the card read as part of the drawing there, so the picture sits on nearly
     * solid glass: over the night card (78 %) about 91 %, over the day card (85 %) about 94 %.
     */
    const val WELL_BASE_ALPHA = 0.6f

    /** The junction picture's backing under the [well]: more of the card's own glass tint, [WELL_BASE_ALPHA]. */
    fun wellBase(night: OrbitColors): Color = night.glass.copy(alpha = WELL_BASE_ALPHA)

    /** The route's colour on the dark card (the map's night indigo): the junction picture's way to take and the reroute glyph. */
    val route = Color(0xFF000000.toInt() or org.orbitmaps.app.map.RouteInk.NIGHT)

    /** The GPS line: amber, a caution, never the speeding red. */
    val gps = Color(0xFFFBBF24)
}

/** The lane row's inks on the dark card. */
object LaneOnCard {
    /** The arrow on the lane to take, on its white chip. */
    val recommendedInk = TurnCardInk.fill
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

/** The satellite chip's words, kept apart from Compose so they are unit-tested. */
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
 * The turn card of the drive screen, anchored to the top edge: one dark card, full width in
 * portrait, square at the top and rounded at the bottom, its colour carried up behind the status
 * bar. Day and night alike.
 *
 * - The maneuver's own glyph ([ManeuverIcon], about as tall as the distance): forks, slip roads,
 *   U-turns and roundabouts drawn to their shape, a roundabout's exit number inside its ring.
 * - Beside it the distance, big with tabular figures, and the road to take, the second-biggest
 *   text ("Mauritskade"; an unnamed road keeps its words: "onto the service road"). The verb
 *   ("Turn right") is a small line between them: the arrow and the voice say it already. TalkBack
 *   reads the full instruction ([TurnCardText.description]).
 * - The landmark or walk note, the countdown bar, then the lanes ([TurnCardLanes]:
 *   whenever the step has two or more, the lane to take bright), the "Then" line and a service-area notice.
 * - The satellite chip at the top right, as before but smaller and quieter: the satellites in the
 *   fix, and a tap opens or closes the satellite panel. Under it all, the GPS line ([GpsNote]) only
 *   when the fix is lost, estimated, poor or location is off; a tap on it opens the panel too.
 * - The junction picture ([JunctionPicture]) at the bottom, when [junction] is given
 *   ([TurnCardJunction]).
 *
 * While rerouting ([TurnCardMode]) the card shows only "Rerouting…" (or that no route was found)
 * beside a still route glyph in the route colour, and where to: the old maneuver is for a turn
 * already left behind. Nothing moves meanwhile (battery); the card is the turn card again on the
 * new route's first fix.
 *
 * [announcement] (see [HudAnnouncer]) sits on the arrow as a polite live region: it changes once per
 * maneuver, so the countdown of the distance is never spoken by itself. The distance stops growing
 * at [GlassTurnLayout.DISTANCE_CAP] so the road name keeps its room. [satellites] (a count which
 * changes only when the count does) is read only by the chip and the GPS line's poor-fix rule.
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
    /** A short note about the way ahead on a walk ("Steps ahead"); shown in place of a landmark line. */
    walkNote: String? = null,
    /** While [rerouting]: the last reroute found no route (nav/RerouteStatus). */
    rerouteFailed: Boolean = false,
    /** The drive's GPS state ([GpsSignal.line]) for the GPS line. */
    gpsLine: GpsSignal.Line = GpsSignal.Line.NONE,
    /** The junction picture to hang under the card, when [TurnCardJunction.attached]. */
    junction: Schematic? = null,
) {
    val mode = TurnCardMode.of(hasHud = hud != null, arrived = arrived, rerouting = rerouting, rerouteFailed = rerouteFailed)
    // The poor-fix rule keeps its state, so a wavering accuracy does not make the line blink.
    var wasWeak by remember { mutableStateOf(false) }
    val weak = !simulating && GpsNote.weak(accuracyM, satellites(), wasWeak)
    SideEffect { wasWeak = weak }
    val gps = GpsNote.of(gpsLine, simulating, weak, accuracyM) { units.distance(it).toString() }
        .takeIf { GpsNote.shownWith(it, satellitesOpen) }
    val barTop = WindowInsets.statusBars.getTop(LocalDensity.current)
    val shape = RoundedCornerShape(bottomStart = GlassTurnLayout.CORNER_DP.dp, bottomEnd = GlassTurnLayout.CORNER_DP.dp)
    // The map's own theme, read before DarkGlass switches the card's inks to night.
    val mapNight = LocalOrbitColors.current.night
    DarkGlass {
        val glass = TurnCardInk.glass(LocalOrbitColors.current, mapNight)
        BoxWithConstraints(
            modifier
                .fillMaxWidth()
                // The card's glass goes on up behind the status bar: the card hangs from the top edge.
                .drawBehind { if (barTop > 0) drawRect(glass, Offset(0f, -barTop.toFloat()), Size(size.width, barTop.toFloat())) }
                .clip(shape)
                .background(glass),
        ) {
            // Short of room with large text: leave out the "Then" line first, then the lanes (TurnCardFit).
            val guiding = mode == TurnCardMode.GUIDING
            val lanesWanted = guiding && hud != null &&
                TurnCardLanes.shown(hud.lanes)
            val fit = TurnCardFit.shown(
                maxHeightDp = if (constraints.hasBoundedHeight) maxHeight.value else Float.POSITIVE_INFINITY,
                fontScale = LocalDensity.current.fontScale,
                road = guiding && hud?.target?.isNotBlank() == true,
                sub = guiding && !(walkNote ?: hud?.instruction?.landmark).isNullOrBlank(),
                lanes = lanesWanted,
                then = guiding && hud?.then != null,
                notice = notice != null,
                junction = guiding && junction != null,
                gps = gps != null,
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    // What is shown may not fit: scroll rather than cut it.
                    .then(if (fit.scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier),
            ) {
                Column(Modifier.fillMaxWidth().padding(start = 14.dp, top = 10.dp, end = 12.dp, bottom = 14.dp)) {
                    val chip: @Composable () -> Unit = {
                        SatelliteChip(satellites, simulating, accuracyM, satellitesOpen, onSatellites)
                    }
                    when {
                        mode.rerouting -> RerouteRow(mode, destination, announcement, chip)
                        arrived || hud == null -> StartRow(arrived, destination, chip)
                        else -> {
                            TurnRow(hud, units, announcement, walkNote, fit.sub, chip)
                            Countdown(hud)
                            if (fit.lanes) {
                                Spacer(Modifier.height(10.dp))
                                CardLanes(hud)
                            }
                            val then = hud.then
                            if (fit.then && then != null) {
                                Spacer(Modifier.height(8.dp))
                                ThenLine(then)
                            }
                        }
                    }
                    if (notice != null && fit.notice) NoticeRow(notice, noticeAnnounced)
                    if (gps != null) GpsRow(gps, opensPanel = !simulating && !satellitesOpen, onSatellites)
                }
                if (fit.junction && junction != null && hud != null) {
                    JunctionPicture(
                        junction, JunctionText.description(hud.verb, hud.target, hud.lanes, hud.lanesEstimated),
                        Modifier.fillMaxWidth().height(TurnCardJunction.HEIGHT_DP.dp)
                            .background(TurnCardInk.wellBase(LocalOrbitColors.current)).background(TurnCardInk.well),
                    )
                }
            }
        }
    }
}

/**
 * Arrow, then the stack: the distance big with a small unit, the verb small, the road to take
 * second-biggest, and the landmark or walk note last. The arrow is centred against the stack.
 */
@Composable
private fun TurnRow(hud: HudState, units: Units, announcement: String?, walkNote: String?, showSub: Boolean, chip: @Composable () -> Unit) {
    val d = units.distance(hud.distanceToNext)
    // "After the HDFC Bank" (a landmark near the turn) or the walk note ("Steps in 80 m").
    val sub = walkNote ?: hud.instruction?.landmark
    val lines = TurnCardText.lines(hud.verb, hud.target, hud.maneuver.roadKind?.let { EnglishPhrasebook.roadKindTail(it) })
    Row(verticalAlignment = Alignment.Top) {
    Row(
        Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = TurnCardText.description(d.toString(), hud.verb, hud.target, sub) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ManeuverIcon(
            hud.maneuver, GlassInk.ink, GlassTurnLayout.ARROW_DP.dp, numbered = true,
            modifier = Modifier.semantics {
                liveRegion = LiveRegionMode.Polite
                if (announcement != null) contentDescription = announcement
            },
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            val big = cappedSp(GlassTurnLayout.DISTANCE_SP, GlassTurnLayout.DISTANCE_CAP)
            Row {
                Text(
                    d.value, color = GlassInk.ink, fontSize = big, fontWeight = FontWeight.ExtraBold, lineHeight = big, maxLines = 1,
                    style = TightNumbers, modifier = Modifier.alignByBaseline(),
                )
                Text(
                    d.unit, color = GlassInk.muted, fontSize = cappedSp(GlassTurnLayout.ROAD_SP, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold,
                    maxLines = 1, modifier = Modifier.padding(start = 4.dp).alignByBaseline(),
                )
            }
            lines.small?.let {
                Spacer(Modifier.height(2.dp))
                Text(it, color = GlassInk.ink2, fontSize = cappedSp(GlassTurnLayout.SMALL_SP, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold, maxLines = 2)
            }
            lines.big?.let {
                Text(
                    it, color = GlassInk.ink, fontSize = cappedSp(GlassTurnLayout.ROAD_SP, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.Bold,
                    lineHeight = cappedSp(GlassTurnLayout.ROAD_SP + 4f, FontScaleCap.HUD_WORDS), maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
            }
            // The landmark or walk note, as a small sub-line.
            if (showSub && !sub.isNullOrBlank()) {
                Text(sub, color = GlassInk.muted, fontSize = cappedSp(GlassTurnLayout.SMALL_SP, FontScaleCap.HUD_WORDS), maxLines = 2)
            }
        }
    }
    chip()
    }
}

/** "Starting…" before the first maneuver (or "You have arrived"), with where to. */
@Composable
private fun StartRow(arrived: Boolean, destination: String?, chip: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.Top) {
    Row(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        ManeuverIcon(Maneuver("arrive"), GlassInk.ink, GlassTurnLayout.REROUTE_GLYPH_DP.dp)
        Spacer(Modifier.width(14.dp))
        Column {
            Text(
                if (arrived) "You have arrived" else "Starting…", color = GlassInk.ink, fontSize = cappedSp(GlassTurnLayout.ROAD_SP, FontScaleCap.HUD_WORDS),
                fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (!destination.isNullOrBlank()) {
                Text(destination, color = GlassInk.ink2, fontSize = cappedSp(GlassTurnLayout.SMALL_SP, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    chip()
    }
}

/**
 * The card while rerouting: a still route glyph in the route colour in the arrow's place, and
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
            Glyph.UPDATE, TurnCardInk.route, GlassTurnLayout.REROUTE_GLYPH_DP.dp,
            modifier = Modifier.semantics {
                liveRegion = LiveRegionMode.Polite
                if (announcement != null) contentDescription = announcement
            },
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                RerouteCardText.line(mode), color = GlassInk.ink, fontSize = cappedSp(GlassTurnLayout.ROAD_SP, FontScaleCap.HUD_WORDS),
                fontWeight = FontWeight.ExtraBold, lineHeight = cappedSp(GlassTurnLayout.ROAD_SP + 4f, FontScaleCap.HUD_WORDS),
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (sub != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    sub, color = GlassInk.muted, fontSize = cappedSp(GlassTurnLayout.SMALL_SP, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    chip()
    }
}

/** The turn card's words, kept apart from Compose so they are unit-tested. */
object TurnCardText {
    /**
     * What TalkBack says for the maneuver, "In 300 m, Turn left onto Main Street. After the HDFC Bank":
     * the distance, the full instruction, then the card's sub-line [sub] (a landmark, or a walk note
     * such as "Steps in 80 m"), which is otherwise not read, since this description replaces the card's own text.
     */
    fun description(distance: String, verb: String, target: String, sub: String?): String = buildString {
        append("In ").append(distance).append(", ").append(verb)
        if (target.isNotBlank()) append(' ').append(target)
        if (!sub.isNullOrBlank()) append(". ").append(sub)
    }

    /** The card's two word lines: [small] (the verb) and [big] (the road to take, the second-biggest text). */
    data class Lines(val small: String?, val big: String?)

    /**
     * The road to take is the big line: a named road without its "onto" ("Mauritskade"), "towards"
     * kept for a sign's destination, and an unnamed road's whole words ([unnamedTail], the voice's
     * "onto the service road", "up the flyover"). The verb goes small above it; with no road at all
     * the verb is the big line.
     */
    fun lines(verb: String, target: String, unnamedTail: String?): Lines {
        val t = target.trim()
        val v = verb.trim().ifEmpty { null }
        if (t.isEmpty()) return Lines(null, v)
        val road = if (unnamedTail != null && t == unnamedTail.trim()) t else t.removePrefix("onto ").trim().ifEmpty { t }
        return Lines(v, road)
    }

    /** The "Then" line: "Then turn left", "Then take the 2nd exit". */
    fun then(verb: String): String {
        val v = verb.trim()
        if (v.isEmpty()) return "Then"
        // "U-turn" keeps its capital; a verb's first word goes lower case after "Then".
        return "Then " + v.replaceFirstChar { it.lowercaseChar() }
    }
}

/**
 * Sizes of the anchored turn card. Three text sizes: the distance, the road (and the unit), and the
 * small lines (verb, "Then", notes), none below 13 sp. The arrow is about as tall as the distance.
 */
object GlassTurnLayout {
    const val DISTANCE_SP = 48f
    /** The road to take and the distance's unit: the second-biggest text. */
    const val ROAD_SP = 22f
    /** The verb, the "Then" line, the landmark and the notes. */
    const val SMALL_SP = 15f
    /** The satellite chip: quieter than before (20 dp glyph, 15 sp count). */
    const val CHIP_GLYPH_DP = 16
    const val CHIP_SP = 13f
    const val ARROW_DP = 64

    /** The route glyph in the arrow's place while rerouting: smaller and quieter than an arrow. */
    const val REROUTE_GLYPH_DP = 52

    /** The distance is already big: it stops growing at 1.2 times its size so the road keeps its room. */
    const val DISTANCE_CAP = 1.2f

    /** Lane cells on the card. */
    const val LANE_CELL_HEIGHT_DP = 40

    /** The card's rounded bottom corners. */
    const val CORNER_DP = 22
}

/** The big distance: tabular figures, the line trimmed to the glyphs so the stack stays compact. */
private val TightNumbers = TextStyle(
    fontFeatureSettings = "tnum",
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
)

/** The chip's count: tabular figures, so the chip keeps its width as the count changes. */
private val ChipNumbers = TextStyle(fontFeatureSettings = "tnum")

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

/** The lanes across the card, the lane to take bright ([LaneStrip] on the dark card). */
@Composable
private fun CardLanes(hud: HudState) {
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val cell = TurnCardLanes.cellDp(hud.lanes.size, maxWidth.value, hud.lanesEstimated).dp
        LaneStrip(
            hud.lanes, hud.maneuver.leftHandTraffic, cellWidth = cell, cellHeight = GlassTurnLayout.LANE_CELL_HEIGHT_DP.dp,
            onGlass = true, estimated = hud.lanesEstimated,
        )
    }
}

/** "Then ↰ turn left": the maneuver right after this one, a small line. */
@Composable
private fun ThenLine(then: Maneuver) {
    Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        ManeuverIcon(then, GlassInk.ink2, 22.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            TurnCardText.then(then.verb()), color = GlassInk.ink2, fontSize = cappedSp(GlassTurnLayout.SMALL_SP, FontScaleCap.HUD_WORDS),
            fontWeight = FontWeight.SemiBold, maxLines = 2,
        )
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
        Text(notice, color = GlassInk.ink, fontSize = cappedSp(GlassTurnLayout.SMALL_SP, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The GPS line ([GpsNote]): shown only while the fix is lost, estimated, poor or location is off.
 * A polite live region, so TalkBack says it once when it comes; with [opensPanel] a tap opens the
 * satellite panel.
 */
@Composable
private fun GpsRow(note: GpsNote.Note, opensPanel: Boolean, onSatellites: () -> Unit) {
    Spacer(Modifier.height(8.dp))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .then(if (opensPanel) Modifier.clickable(role = Role.Button, onClick = onSatellites) else Modifier)
            .minTouchHeight()
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .semantics(mergeDescendants = true) {
                liveRegion = LiveRegionMode.Polite
                contentDescription = GpsNote.description(note, opensPanel)
            },
    ) {
        GlyphIcon(Glyph.SATELLITE, TurnCardInk.gps, 20.dp)
        Spacer(Modifier.width(8.dp))
        Text(note.text, color = TurnCardInk.gps, fontSize = cappedSp(GlassTurnLayout.SMALL_SP, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold, maxLines = 2)
    }
}

/**
 * The status bar over the turn card, kept apart from Compose so it is unit-tested: while the card
 * hangs from the top edge its dark colour is behind the status bar, so the bar's icons are light,
 * by day too.
 */
object TurnCardBar {
    /** The turn card is on screen under the status bar: guiding, not arrived, on the map, not shrunk into the mini window. */
    fun underStatusBar(navigating: Boolean, arrived: Boolean, onMap: Boolean, inPip: Boolean): Boolean =
        navigating && !arrived && onMap && !inPip

    /** Dark status bar icons (the system's "light status bar"): over the day map only, never over the card. */
    fun darkIcons(night: Boolean, cardUnderBar: Boolean): Boolean = !night && !cardUnderBar
}

/**
 * The satellite chip, smaller and quieter than before: the satellite glyph and the count of
 * satellites in the fix on a faint amber pill, a little stronger while the panel is open; a tap
 * opens or closes the satellite panel. Reads [satellites] here, so a new count recomposes the chip.
 */
@Composable
private fun SatelliteChip(satellites: () -> SatCount?, simulating: Boolean, accuracyM: Double?, open: Boolean, onClick: () -> Unit) {
    val s = if (simulating) null else satellites()
    val desc = SatChipText.description(simulating, accuracyM, s, open)
    Row(
        Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(50))
            .background(if (open) GlassInk.chipOn else GlassInk.chip)
            .clickable(onClick = onClick, role = Role.Button)
            .padding(start = 8.dp, end = 10.dp, top = 4.dp, bottom = 4.dp)
            .semantics(mergeDescendants = true) { contentDescription = desc },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(Glyph.SATELLITE, GlassInk.chipOnInk, GlassTurnLayout.CHIP_GLYPH_DP.dp)
        Spacer(Modifier.width(4.dp))
        Text(
            SatChipText.count(s, simulating), color = GlassInk.chipOnInk, fontSize = cappedSp(GlassTurnLayout.CHIP_SP, FontScaleCap.HUD_WORDS),
            fontWeight = FontWeight.Bold, maxLines = 1, style = ChipNumbers,
        )
    }
}
