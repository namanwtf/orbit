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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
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
import org.orbitmaps.app.ui.theme.DayColors
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import org.orbitmaps.app.ui.theme.OrbitColors
import org.orbitmaps.app.ui.theme.LocalReduceMotion
import org.orbitmaps.app.ui.theme.OrbitMotion
import org.orbitmaps.app.ui.theme.ReduceMotion
import org.orbitmaps.guidance.phrasing.EnglishPhrasebook
import org.orbitmaps.guidance.phrasing.roadKindTail

/**
 * The inks of the drive screen's turn card and satellite panel, as in apps/web/src/styles.css
 * (`--ink`, `--ink-2`, `--muted`, `.sat-btn`, `.turn-then`, `.gnss-*`), one set per map theme. The
 * glass under them is the theme's own frosted fill ([TurnCardInk.glass]): dark glass over the night
 * map, light frosted glass over the day map, like the trip bar, the speed pill and the side buttons.
 */
@Immutable
data class GlassInks(
    /** The arrow, the distance, the road to take: the strongest text. */
    val ink: Color,
    /** The verb, the "Then" line, the destination. */
    val ink2: Color,
    /** The distance's unit, the landmark, the quietest text. */
    val muted: Color,
    /** `.sat-btn.on`, as in the prototype screenshot: the brown/orange satellite chip. */
    val chip: Color,
    /** The chip while the satellite panel is open: a little stronger. */
    val chipOn: Color,
    val chipOnInk: Color,
    /** `.turn-then`, `.gnss-close`: quiet pills on the glass. */
    val pill: Color,
    /** `.gnss-sim`: the "Simulated" tag. */
    val simulated: Color,
    val simulatedInk: Color,
    /** `.gnss`: the blue glow in the satellite panel's top right corner. */
    val glow: Color,
    /** `--line`: hairlines on the glass. */
    val line: Color,
    /** The sky plot's horizon ring, and its fainter 30° and 60° rings, cross and the signal bars' track. */
    val skyRing: Color,
    val skyFaint: Color,
    /** The route's colour on the card (the map's route ink): the junction picture's way to take and the reroute glyph. */
    val route: Color,
    /** The GPS line: amber, a caution, never the speeding red. */
    val gps: Color,
    /** The well the junction picture sits in: a faint veil over the glass, a shade off the card. */
    val well: Color,
    /** The junction picture's roads and their casing: the other roads, grey. */
    val road: Color,
    val roadCasing: Color,
    /** The lane to take: its chip and its arrow. */
    val laneChip: Color,
    val laneArrow: Color,
    /** The countdown bar's track and fill. */
    val barTrack: Color,
    val barFill: Color,
) {
    companion object {
        /** Over the night map: the dark card, exactly as before the day card. */
        val Night = GlassInks(
            ink = Color.White,
            ink2 = Color(0xFFCBD5E1),
            muted = Color(0xFF94A3B8),
            chip = Color(0x29F97316),
            chipOn = Color(0x47F97316),
            chipOnInk = Color(0xFFFDBA74),
            pill = Color(0x2494A3B8),
            simulated = Color(0x2EEAB308),
            simulatedInk = Color(0xFFFDE68A),
            glow = Color(0x402563EB),
            line = Color(0x2994A3B8),
            skyRing = Color(0x7394A3B8),
            skyFaint = Color(0x3394A3B8),
            route = Color(0xFF000000.toInt() or org.orbitmaps.app.map.RouteInk.NIGHT),
            gps = Color(0xFFFBBF24),
            well = Color.White.copy(alpha = 0.05f),
            road = Color(0xFF3C495C),
            roadCasing = Color(0xFF0B1220),
            // A white chip with the notification tile's opaque dark arrow (NotificationTile.FILL).
            laneChip = Color.White,
            laneArrow = Color(NotificationTile.FILL),
            barTrack = Color(0x30FFFFFF),
            barFill = Color.White,
        )

        /**
         * Over the day map: light frosted glass in the day tokens ([DayColors]), the same family as the
         * trip bar. Dark slate text; the satellite chip, the "Simulated" tag and the GPS line in deeper
         * oranges and ambers that read on white; the route in the day map's indigo.
         *
         * The lane to take is a chip in the route's indigo with a white arrow: the same colour that marks
         * the way on the map and in the junction picture right under it, so "take this lane" reads as
         * "this is the route". A white chip would vanish on the light card and a black one would read as
         * a button. The chip is a step deeper than the route line so the white arrow still has 3:1 on an
         * estimated lane's softer chip (OrbitContrastTest).
         */
        val Day = GlassInks(
            ink = DayColors.text,
            ink2 = Color(0xFF334155),
            muted = DayColors.muted,
            chip = Color(0x29F97316),
            chipOn = Color(0x47F97316),
            chipOnInk = Color(0xFF9A3412),
            pill = Color(0x140F172A),
            simulated = Color(0x33EAB308),
            simulatedInk = Color(0xFF854D0E),
            glow = Color(0x1F2563EB),
            line = DayColors.line,
            skyRing = Color(0x8064748B),
            skyFaint = Color(0x3364748B),
            route = Color(0xFF000000.toInt() or org.orbitmaps.app.map.RouteInk.DAY),
            gps = Color(0xFFA14806),
            well = Color(0x0A0F172A),
            road = Color(0xFFCBD5E1),
            roadCasing = Color(0xFF94A3B8),
            laneChip = Color(0xFF3A2AE6),
            laneArrow = Color.White,
            barTrack = Color(0x1F0F172A),
            barFill = DayColors.text,
        )

        fun of(night: Boolean): GlassInks = if (night) Night else Day
    }
}

/** The card's inks for the theme it is drawn in. */
@Composable
@ReadOnlyComposable
fun glassInk(): GlassInks = GlassInks.of(LocalOrbitColors.current.night)

/** The anchored turn card's glass: dark over the night map, light frosted over the day map. */
object TurnCardInk {
    /**
     * How dense the card's glass is over the night map. The light glass ([OrbitColors.glass], 55 %)
     * let the bright route and roads run right behind the arrow and the road name; at 78 % they
     * still show as faint shapes (where the road goes), but no longer compete with the text.
     */
    const val NIGHT_ALPHA = 0.78f

    /**
     * The card itself, also behind the status bar: frosted glass, so the roads under the card show
     * through it faintly. Over the night map the night glass at [NIGHT_ALPHA]. Over the bright day map
     * the day's denser glass ([OrbitColors.glassSolid], 90 % white), the same fill as the trip bar under
     * it. Battery saver's near-opaque glass (97 %) is never thinned: at night the denser of the two wins,
     * by day the saver's own denser glass is used. No blur: blurring a moving map means reading it back
     * every frame, which costs battery; the tint alone does not.
     */
    fun glass(c: OrbitColors): Color =
        if (c.night) c.glass.copy(alpha = maxOf(c.glass.alpha, NIGHT_ALPHA)) else c.glassSolid

    /**
     * How much more of the glass's tint the junction picture gets under its well. Map roads and the
     * route seen through the card read as part of the drawing there, so the picture sits on nearly
     * solid glass: over the night card (78 %) about 91 %.
     */
    const val WELL_BASE_ALPHA = 0.6f

    /**
     * The same over the day card, a little more: the light map's building outlines and grey roads
     * look just like the picture's own grey roads, so by day the picture sits on about 98.5 % white.
     */
    const val DAY_WELL_BASE_ALPHA = 0.85f

    /** The junction picture's backing under the well: more of the card's own glass tint ([WELL_BASE_ALPHA], by day [DAY_WELL_BASE_ALPHA]). */
    fun wellBase(c: OrbitColors): Color = c.glass.copy(alpha = if (c.night) WELL_BASE_ALPHA else DAY_WELL_BASE_ALPHA)

    /**
     * The day card's edge on the light map, as the trip bar's: a 1 dp rim ([OrbitColors.glassEdge])
     * along its rounded bottom and a soft shadow under it, [SHADOW_STEPS] faint bands of
     * [SHADOW_STEP_ALPHA] over [SHADOW_DP]. Drawn once with the card, no blur. The night card keeps no
     * rim or shadow: dark glass on the dark map needs neither.
     */
    val shadow = Color(0xFF0F172A)
    const val SHADOW_DP = 8
    const val SHADOW_STEPS = 4
    const val SHADOW_STEP_ALPHA = 0.035f
}

/** The lane row's inks on the card ([LaneStrip] with onGlass). */
object LaneOnCard {
    /** The lane to take's chip: white on the night card, the route's indigo on the day card. */
    fun chip(c: OrbitColors): Color = GlassInks.of(c.night).laneChip

    /** The arrow on the lane to take's chip: dark on the white night chip, white on the indigo day chip. */
    fun arrow(c: OrbitColors): Color = GlassInks.of(c.night).laneArrow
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
 * The turn card of the drive screen, anchored to the top edge: one card, full width in portrait,
 * square at the top and rounded at the bottom, its colour carried up behind the status bar. Dark
 * glass over the night map; light frosted glass with a rim and a soft shadow over the day map
 * ([TurnCardInk], [GlassInks]).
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
    val c = LocalOrbitColors.current
    val glass = TurnCardInk.glass(c)
    // By day the light card gets the trip bar's rim and a soft shadow, so it parts from the light map.
    val edge = if (c.night) null else c.glassEdge
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .drawBehind {
                val corner = GlassTurnLayout.CORNER_DP.dp.toPx()
                if (edge != null) {
                    // Faint bands, each a little lower and rounder: a soft shadow under the rounded bottom.
                    val step = TurnCardInk.SHADOW_DP.dp.toPx() / TurnCardInk.SHADOW_STEPS
                    val top = -barTop - 2 * corner
                    for (i in 1..TurnCardInk.SHADOW_STEPS) {
                        drawRoundRect(
                            TurnCardInk.shadow.copy(alpha = TurnCardInk.SHADOW_STEP_ALPHA), Offset(0f, top),
                            Size(size.width, size.height - top + i * step), CornerRadius(corner + i * step),
                        )
                    }
                }
                // The card's glass goes on up behind the status bar: the card hangs from the top edge.
                if (barTop > 0) drawRect(glass, Offset(0f, -barTop.toFloat()), Size(size.width, barTop.toFloat()))
            }
            .drawWithContent {
                drawContent()
                if (edge != null) {
                    // The rim along the rounded bottom only: the top runs on behind the status bar.
                    val corner = GlassTurnLayout.CORNER_DP.dp.toPx()
                    val w = 1.dp.toPx()
                    clipRect(top = size.height - corner * 1.5f) {
                        drawRoundRect(
                            edge, Offset(w / 2, -corner), Size(size.width - w, size.height + corner - w / 2),
                            CornerRadius(corner - w / 2), style = Stroke(w),
                        )
                    }
                }
            }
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
                        .background(TurnCardInk.wellBase(c)).background(glassInk().well),
                )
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
    val g = glassInk()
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
            hud.maneuver, g.ink, GlassTurnLayout.ARROW_DP.dp, numbered = true,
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
                    d.value, color = g.ink, fontSize = big, fontWeight = FontWeight.ExtraBold, lineHeight = big, maxLines = 1,
                    style = TightNumbers, modifier = Modifier.alignByBaseline(),
                )
                Text(
                    d.unit, color = g.muted, fontSize = cappedSp(GlassTurnLayout.ROAD_SP, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold,
                    maxLines = 1, modifier = Modifier.padding(start = 4.dp).alignByBaseline(),
                )
            }
            lines.small?.let {
                Spacer(Modifier.height(2.dp))
                Text(it, color = g.ink2, fontSize = cappedSp(GlassTurnLayout.SMALL_SP, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold, maxLines = 2)
            }
            lines.big?.let {
                Text(
                    it, color = g.ink, fontSize = cappedSp(GlassTurnLayout.ROAD_SP, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.Bold,
                    lineHeight = cappedSp(GlassTurnLayout.ROAD_SP + 4f, FontScaleCap.HUD_WORDS), maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
            }
            // The landmark or walk note, as a small sub-line.
            if (showSub && !sub.isNullOrBlank()) {
                Text(sub, color = g.muted, fontSize = cappedSp(GlassTurnLayout.SMALL_SP, FontScaleCap.HUD_WORDS), maxLines = 2)
            }
        }
    }
    chip()
    }
}

/** "Starting…" before the first maneuver (or "You have arrived"), with where to. */
@Composable
private fun StartRow(arrived: Boolean, destination: String?, chip: @Composable () -> Unit) {
    val g = glassInk()
    Row(verticalAlignment = Alignment.Top) {
    Row(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        ManeuverIcon(Maneuver("arrive"), g.ink, GlassTurnLayout.REROUTE_GLYPH_DP.dp)
        Spacer(Modifier.width(14.dp))
        Column {
            Text(
                if (arrived) "You have arrived" else "Starting…", color = g.ink, fontSize = cappedSp(GlassTurnLayout.ROAD_SP, FontScaleCap.HUD_WORDS),
                fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (!destination.isNullOrBlank()) {
                Text(destination, color = g.ink2, fontSize = cappedSp(GlassTurnLayout.SMALL_SP, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
    val g = glassInk()
    val sub = RerouteCardText.sub(destination)
    Row(verticalAlignment = Alignment.Top) {
    Row(
        Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = RerouteCardText.description(mode, destination) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(
            Glyph.UPDATE, g.route, GlassTurnLayout.REROUTE_GLYPH_DP.dp,
            modifier = Modifier.semantics {
                liveRegion = LiveRegionMode.Polite
                if (announcement != null) contentDescription = announcement
            },
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                RerouteCardText.line(mode), color = g.ink, fontSize = cappedSp(GlassTurnLayout.ROAD_SP, FontScaleCap.HUD_WORDS),
                fontWeight = FontWeight.ExtraBold, lineHeight = cappedSp(GlassTurnLayout.ROAD_SP + 4f, FontScaleCap.HUD_WORDS),
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (sub != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    sub, color = g.muted, fontSize = cappedSp(GlassTurnLayout.SMALL_SP, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold,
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
        val g = glassInk()
        CountdownBar(fraction = { shown.floatValue }, track = g.barTrack, fill = g.barFill)
    }
}

/** The lanes across the card, the lane to take on its chip ([LaneStrip] on the card, [LaneOnCard]). */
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
    val g = glassInk()
    Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        ManeuverIcon(then, g.ink2, 22.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            TurnCardText.then(then.verb()), color = g.ink2, fontSize = cappedSp(GlassTurnLayout.SMALL_SP, FontScaleCap.HUD_WORDS),
            fontWeight = FontWeight.SemiBold, maxLines = 2,
        )
    }
}

/** A service-area reminder, for a few seconds. The voice says it; TalkBack only when the voice is off. */
@Composable
private fun NoticeRow(notice: String, announced: Boolean) {
    val g = glassInk()
    Spacer(Modifier.height(8.dp))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(g.pill)
            .padding(horizontal = 8.dp, vertical = 5.dp)
            .semantics(mergeDescendants = true) { if (announced) liveRegion = LiveRegionMode.Polite },
    ) {
        GlyphIcon(Glyph.SERVICES, g.ink, 18.dp)
        Spacer(Modifier.width(6.dp))
        Text(notice, color = g.ink, fontSize = cappedSp(GlassTurnLayout.SMALL_SP, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The GPS line ([GpsNote]): shown only while the fix is lost, estimated, poor or location is off.
 * A polite live region, so TalkBack says it once when it comes; with [opensPanel] a tap opens the
 * satellite panel.
 */
@Composable
private fun GpsRow(note: GpsNote.Note, opensPanel: Boolean, onSatellites: () -> Unit) {
    val g = glassInk()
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
        GlyphIcon(Glyph.SATELLITE, g.gps, 20.dp)
        Spacer(Modifier.width(8.dp))
        Text(note.text, color = g.gps, fontSize = cappedSp(GlassTurnLayout.SMALL_SP, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold, maxLines = 2)
    }
}

/**
 * The status bar's icons, kept apart from Compose so it is unit-tested. The turn card hangs from the
 * top edge with its glass behind the status bar, and that glass follows the map: light by day, dark
 * at night. So the icons follow the theme whether the card is under them or not.
 */
object TurnCardBar {
    /** Dark status bar icons (the system's "light status bar"): over the day map and the light day card; light ones at night. */
    fun darkIcons(night: Boolean): Boolean = !night
}

/**
 * The satellite chip, smaller and quieter than before: the satellite glyph and the count of
 * satellites in the fix on a faint amber pill, a little stronger while the panel is open; a tap
 * opens or closes the satellite panel. Reads [satellites] here, so a new count recomposes the chip.
 */
@Composable
private fun SatelliteChip(satellites: () -> SatCount?, simulating: Boolean, accuracyM: Double?, open: Boolean, onClick: () -> Unit) {
    val g = glassInk()
    val s = if (simulating) null else satellites()
    val desc = SatChipText.description(simulating, accuracyM, s, open)
    Row(
        Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(50))
            .background(if (open) g.chipOn else g.chip)
            .clickable(onClick = onClick, role = Role.Button)
            .padding(start = 8.dp, end = 10.dp, top = 4.dp, bottom = 4.dp)
            .semantics(mergeDescendants = true) { contentDescription = desc },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(Glyph.SATELLITE, g.chipOnInk, GlassTurnLayout.CHIP_GLYPH_DP.dp)
        Spacer(Modifier.width(4.dp))
        Text(
            SatChipText.count(s, simulating), color = g.chipOnInk, fontSize = cappedSp(GlassTurnLayout.CHIP_SP, FontScaleCap.HUD_WORDS),
            fontWeight = FontWeight.Bold, maxLines = 1, style = ChipNumbers,
        )
    }
}
