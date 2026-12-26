package org.orbitmaps.app.ui.transit

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.R
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.transit.FailAction
import org.orbitmaps.app.transit.JourneyLegs
import org.orbitmaps.app.transit.LegItem
import org.orbitmaps.app.transit.LiveJourney
import org.orbitmaps.app.transit.LiveResult
import org.orbitmaps.app.transit.WalkTarget
import org.orbitmaps.app.transit.PackState
import org.orbitmaps.app.transit.TransitController
import org.orbitmaps.app.transit.TransitLegUi
import org.orbitmaps.app.transit.TransitOption
import org.orbitmaps.app.transit.TransitPlanner
import org.orbitmaps.app.transit.TransitText
import org.orbitmaps.app.transit.TransitUi
import org.orbitmaps.app.ui.Glyph
import org.orbitmaps.app.ui.GlyphIcon
import org.orbitmaps.app.ui.Panel
import org.orbitmaps.app.ui.PrimaryButton
import org.orbitmaps.app.ui.SecondaryButton
import org.orbitmaps.app.ui.MinTouch
import org.orbitmaps.app.ui.minTouchHeight
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import java.time.ZoneId

/**
 * Offline public transport: journeys from the current position (or the map
 * centre) to the chosen destination, planned on the phone from the region's
 * timetable pack. The map stays visible above the sheet and shows the selected
 * journey. Without a timetable pack the screen says so plainly.
 */
@Composable
fun TransitScreen(transit: TransitController, units: Units, onWalk: (WalkTarget) -> Unit = {}) {
    val ui by transit.ui.collectAsStateWithLifecycle()
    val colors = LocalOrbitColors.current
    BackHandler(enabled = ui.open) { transit.close() }
    Box(Modifier.fillMaxSize().systemBarsPadding(), contentAlignment = Alignment.BottomCenter) {
        Panel(Modifier.padding(12.dp)) {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TransitGlyph(colors.accentInk, 26.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Public transport", color = colors.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
                        Text("Offline timetables" + (ui.regionName?.let { " · $it" } ?: ""), color = colors.muted, fontSize = 13.sp)
                    }
                    // Drawn 40 dp, touched as 48 dp.
                    Box(
                        Modifier.size(MinTouch).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button) { transit.close() }
                            .semantics { contentDescription = "Close public transport" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).background(colors.line), contentAlignment = Alignment.Center) { GlyphIcon(Glyph.CLOSE, colors.text, 20.dp) }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("From  ${ui.fromLabel}", color = colors.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("To  ${ui.toLabel ?: "—"}", color = colors.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(10.dp))
                PackContent(ui, transit, units, onWalk)
            }
        }
    }
}

@Composable
private fun PackContent(ui: TransitUi, transit: TransitController, units: Units, onWalk: (WalkTarget) -> Unit) {
    val colors = LocalOrbitColors.current
    when (val p = ui.pack) {
        PackState.NoRegion -> Note("Download a region first: timetables come with the region's offline data.")
        PackState.NotInstalled -> {
            Text("No offline timetables for this region on this phone yet.", color = colors.text, fontSize = 15.sp)
            Spacer(Modifier.height(8.dp))
            PrimaryButton("Check for timetables") { transit.check() }
            Spacer(Modifier.height(6.dp))
            Note("Asks your pack server for its region list. Nothing else is sent; planning runs on your phone.")
        }
        PackState.Checking, PackState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = colors.accent)
            Spacer(Modifier.width(10.dp))
            Text(if (p == PackState.Checking) "Checking the pack server…" else "Opening timetables…", color = colors.muted)
        }
        PackState.NoneForRegion -> {
            Text("No offline timetables for this region yet", color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Note("Timetables are built from open GTFS feeds. When this region gets a timetable pack, it will be offered here.")
        }
        is PackState.Available -> {
            Text("Timetables for this region are available offline.", color = colors.text, fontSize = 15.sp)
            Spacer(Modifier.height(8.dp))
            PrimaryButton("Download timetables · ${megabytes(p.file.bytes)}") { transit.download() }
        }
        is PackState.Downloading -> Column {
            Text("Downloading timetables…", color = colors.muted, fontSize = 14.sp)
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(progress = { p.fraction }, modifier = Modifier.fillMaxWidth(), color = colors.accent, trackColor = colors.line)
        }
        is PackState.Failed -> {
            Text(p.reason, color = colors.dangerInk, fontSize = 14.sp)
            // Only offered when asking the pack server again can help (never a loop over the same file).
            when (p.action) {
                FailAction.TRY_AGAIN -> {
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton("Try again") { transit.check() }
                }
                FailAction.CHECK_FOR_UPDATE -> {
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton("Check for an update") { transit.check() }
                }
                FailAction.NONE -> Unit
            }
        }
        is PackState.Ready -> Ready(ui, p, transit, units, onWalk)
    }
}

@Composable
private fun Ready(ui: TransitUi, pack: PackState.Ready, transit: TransitController, units: Units, onWalk: (WalkTarget) -> Unit) {
    val colors = LocalOrbitColors.current
    val zone = runCatching { ZoneId.of(pack.zoneId) }.getOrDefault(ZoneId.systemDefault())
    // Times are the region's; when the phone keeps another time, they say whose ("08:05 EAT").
    val zoneLabel = TransitText.zoneLabel(zone, ZoneId.systemDefault(), ui.departEpochSec)
    // "+1" on times after midnight of today (in the region).
    fun clock(sec: Long) = TransitText.time(sec, ui.nowEpochSec.takeIf { it > 0 } ?: ui.departEpochSec, zone) { units.clock(it * 1000, zone) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Leave ${clock(ui.departEpochSec)}" + zoneLabel?.let { " $it" }.orEmpty(), color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        SmallChip("−15 min") { transit.shiftDeparture(-15) }
        SmallChip("+15 min") { transit.shiftDeparture(15) }
    }
    Spacer(Modifier.height(8.dp))
    if (ui.planning) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = colors.accent)
            Spacer(Modifier.width(10.dp))
            Text("Planning…", color = colors.muted)
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ui.message != null) {
                Note(ui.message)
            } else {
                // No stop in reach: the timetables were not searched (a walk-only option may still follow).
                TransitText.noStopNear(ui.stopNearStart, ui.stopNearDestination, TransitText.reach(units, ui.walkReachMeters))?.let { Note(it) }
            }
            ui.options.forEachIndexed { i, o ->
                val liveJourney = if (i == ui.selected) (ui.liveForSelected as? LiveResult.Ready)?.journey else null
                OptionCard(o, i == ui.selected, units, ::clock, zoneLabel, legs = { JourneyLegs.build(o, units, ::clock, ui.toLabel, ui.destination, liveJourney) }, onWalk = onWalk) { transit.select(i) }
            }
            LiveSection(ui, transit, ::clock)
        }
    }
    Spacer(Modifier.height(10.dp))
    Note(liveFooter(ui, pack))
    if (pack.attribution.isNotBlank()) Note(pack.attribution)
    if (pack.adapted) Note(stringResource(R.string.transit_feed_adapted))
}

@Composable
private fun OptionCard(
    o: TransitOption,
    selected: Boolean,
    units: Units,
    clock: (Long) -> String,
    zoneLabel: String?,
    legs: () -> List<LegItem>,
    onWalk: (WalkTarget) -> Unit,
    onClick: () -> Unit,
) {
    val colors = LocalOrbitColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) colors.accent.copy(alpha = 0.14f) else colors.line)
            .border(if (selected) 2.dp else 0.dp, if (selected) colors.accent else Color.Transparent, RoundedCornerShape(14.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${clock(o.startEpochSec)} – ${clock(o.endEpochSec)}" + zoneLabel?.let { " $it" }.orEmpty(), color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(units.duration(o.durationMin * 60.0), color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            o.legs.forEachIndexed { i, leg ->
                if (i > 0) Text("›", color = colors.muted, fontSize = 14.sp)
                when (leg) {
                    is TransitLegUi.Walk -> Text("Walk ${leg.minutes} min", color = colors.muted, fontSize = 13.sp)
                    is TransitLegUi.Ride -> LineBadge(leg)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        val summary = buildList {
            if (o.walkOnly) add("Walk only") else add(if (o.transfers == 0) "Direct" else if (o.transfers == 1) "1 change" else "${o.transfers} changes")
            if (o.walkMeters > 0) add("${units.distance(o.walkMeters.toDouble())} walking")
        }
        Text(summary.joinToString(" · "), color = colors.muted, fontSize = 13.sp)
        if (selected) {
            Spacer(Modifier.height(10.dp))
            TransitLegList(legs(), clock, onWalk)
        }
    }
}

@Composable
private fun LineBadge(leg: TransitLegUi.Ride) {
    Box(
        Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFF000000 or leg.color.toLong())).padding(horizontal = 7.dp, vertical = 2.dp)
            .semantics { contentDescription = "${TransitPlanner.modeLabel(leg.mode)} ${leg.lineName}" },
    ) {
        Text(leg.lineName.ifBlank { TransitPlanner.modeLabel(leg.mode) }, color = Color(0xFF000000 or leg.textColor.toLong()), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun SmallChip(text: String, onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    // Drawn as a small chip, touched and outlined by TalkBack as 48 dp.
    Box(Modifier.minTouchHeight().clickable(onClick = onClick, role = Role.Button), contentAlignment = Alignment.Center) {
        Box(Modifier.clip(RoundedCornerShape(10.dp)).background(colors.line).padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(text, color = colors.text, fontSize = 13.sp)
        }
    }
}

/**
 * "Check live times" and what it found. One request per tap, for the selected
 * journey only: no polling, no refresh on open. Shown only when a live transit
 * server is set and Private mode is off ([TransitUi.canCheckLive]); the
 * schedule above stays whatever happens here.
 */
@Composable
private fun LiveSection(ui: TransitUi, transit: TransitController, clock: (Long) -> String) {
    val colors = LocalOrbitColors.current
    val option = ui.selectedOption
    // Live times apply to a selected journey that has at least one ride.
    if (option == null || option.walkOnly) return
    when (val live = ui.liveForSelected) {
        is LiveResult.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.accent)
            Spacer(Modifier.width(10.dp))
            Text("Checking live times…", color = colors.muted, fontSize = 13.sp)
        }
        is LiveResult.Error -> Column {
            Text(live.message, color = colors.muted, fontSize = 13.sp)
            if (ui.canCheckLive) {
                Spacer(Modifier.height(6.dp))
                SecondaryButton("Try live times again") { transit.checkLiveTimes() }
            }
        }
        is LiveResult.Ready -> Column {
            Text(liveSummary(live.journey, clock), color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            SecondaryButton("Refresh live times") { transit.checkLiveTimes() }
        }
        null -> if (ui.canCheckLive) {
            SecondaryButton("Check live times (online)") { transit.checkLiveTimes() }
            Spacer(Modifier.height(4.dp))
            Note("Asks your transit server for real-time departures and delays. Only when you tap.")
        }
    }
}

/** One line summarising a live result: when it was fetched, or that the feed has no live data for this trip. */
private fun liveSummary(journey: LiveJourney, clock: (Long) -> String): String =
    if (journey.anyRealTime) "Live times as of ${clock(journey.fetchedAtSec)}" else "No live times for this journey right now — showing the schedule."

/** The footer note: the schedule's validity, and where live times fit in. */
private fun liveFooter(ui: TransitUi, pack: PackState.Ready): String {
    val valid = "Scheduled times, valid ${pack.validFrom} – ${pack.validUntil}."
    val ready = ui.liveForSelected as? LiveResult.Ready
    return when {
        ready != null && ready.journey.anyRealTime -> "$valid Live departures and delays are shown where the feed has them."
        ui.canCheckLive -> "$valid Tap Check live times for real-time departures and delays."
        else -> "$valid No live delays available offline."
    }
}

@Composable
private fun Note(text: String) {
    Text(text, color = LocalOrbitColors.current.muted, fontSize = 12.sp)
}

private fun megabytes(bytes: Long): String =
    if (bytes < 1_000_000) "${(bytes + 999) / 1000} KB" else String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1e6)

/** A small bus front: the transit button and the screen title. */
@Composable
fun TransitGlyph(tint: Color, size: Dp = 24.dp) {
    Canvas(Modifier.size(size)) {
        val u = this.size.width / 24f
        val st = Stroke(width = 2f * u, cap = StrokeCap.Round)
        drawRoundRect(tint, Offset(5f * u, 3f * u), Size(14f * u, 15f * u), CornerRadius(3f * u), style = st)
        drawLine(tint, Offset(5f * u, 11f * u), Offset(19f * u, 11f * u), strokeWidth = 2f * u)
        drawCircle(tint, 1.3f * u, Offset(8.5f * u, 14.5f * u))
        drawCircle(tint, 1.3f * u, Offset(15.5f * u, 14.5f * u))
        drawLine(tint, Offset(7.5f * u, 18f * u), Offset(7.5f * u, 21f * u), strokeWidth = 2f * u, cap = StrokeCap.Round)
        drawLine(tint, Offset(16.5f * u, 18f * u), Offset(16.5f * u, 21f * u), strokeWidth = 2f * u, cap = StrokeCap.Round)
    }
}
