package org.orbitmaps.app.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.trip.FuelCost
import org.orbitmaps.app.trip.MonthGroup
import org.orbitmaps.app.trip.TripLog
import org.orbitmaps.app.trip.TripRecord
import org.orbitmaps.app.trip.TripKeeper
import org.orbitmaps.app.trip.TripTotals
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import java.text.DateFormat
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale
import kotlin.math.cos

/**
 * Trips page: the trip diary, newest month first with the month's totals
 * (distance, time, estimated fuel cost), one tap for a trip's details and
 * route line, delete one or all, and export to CSV (for expense claims) or GPX
 * through the system file picker. Opened from the Tracks page; the diary is
 * one file on the phone and is only ever exported by the user.
 */
@Composable
fun TripsScreen(vm: AppViewModel, units: Units, onClose: () -> Unit) {
    val colors = LocalOrbitColors.current
    val trips by vm.tripDiary.trips.collectAsStateWithLifecycle()
    val prefs by vm.diaryPrefs.collectAsStateWithLifecycle()
    val groups = remember(trips) { TripLog.groupByMonth(trips) }
    var open by remember { mutableStateOf<String?>(null) }
    var confirmAll by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    BackHandler(onBack = onClose)

    fun export(uri: android.net.Uri?, text: String) {
        if (uri == null) return
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray(Charsets.UTF_8)) } }.isSuccess
            }
            status = if (ok) "Saved." else "Could not save the file."
        }
    }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { export(it, TripLog.toCsv(trips)) }
    val gpx = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { export(it, TripLog.toGpx(trips)) }

    Column(Modifier.fillMaxSize().pageRoot("Trips").background(colors.panelSolid).systemBarsPadding()) {
        TopBar("Trips", onBack = onClose)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp)) {
            Spacer(Modifier.height(6.dp))
            tripsDiaryHint(prefs.enabled, trips.isEmpty())?.let { Hint(it) }
            if (!prefs.enabled) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                    Action("Turn on the trip diary") { vm.setDiaryPrefs(prefs.copy(enabled = true)) }
                }
                Spacer(Modifier.height(6.dp))
            }
            if (trips.isNotEmpty()) {
                SectionLabel("All trips", trailing = "${trips.size}")
                FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Action("Export CSV") { csv.launch("orbit-trips.csv") }
                    if (trips.any { it.line != null }) Action("Export GPX") { gpx.launch("orbit-trips.gpx") }
                    Action("Delete all", danger = true) { confirmAll = true }
                }
                status?.let { Hint(it) }
                for (g in groups) MonthSection(vm, g, units, open, onOpen = { id -> open = if (open == id) null else id })
            }
            Spacer(Modifier.height(12.dp))
            Hint(
                "Trips are kept only on this phone, in Orbit's private files. Simulated drives and Private mode are never recorded. " +
                    if (prefs.keepRoutes) "Route lines are kept." else "Route lines are not kept (Settings, Vehicle and trips).",
            )
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmAll) {
        OrbitDialog(
            onDismissRequest = { confirmAll = false },
            title = { Text("Delete all trips?") },
            text = { Text("Every trip in the diary is removed from this phone. This cannot be undone.") },
            confirmButton = { TextButton(onClick = { deleteAllTrips(vm); confirmAll = false }) { Text("Delete all", color = colors.dangerInk) } },
            dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Cancel", color = colors.muted) } },
        )
    }
}

@Composable
private fun MonthSection(vm: AppViewModel, g: MonthGroup, units: Units, open: String?, onOpen: (String) -> Unit) {
    val colors = LocalOrbitColors.current
    val name = g.month.month.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + g.month.year
    SectionLabel(name, trailing = totalsLine(g.totals, units))
    for (t in g.trips) TripRow(vm, t, units, expanded = open == t.id, onClick = { onOpen(t.id) })
    Spacer(Modifier.height(4.dp))
    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
}

private fun totalsLine(t: TripTotals, units: Units): String = buildList {
    add(units.distance(t.distanceM).toString())
    add(units.duration(t.durationS))
    // One sum per currency: trips priced in different currencies are never added together.
    if (t.costs.isNotEmpty()) add(t.costs.joinToString(" + ") { FuelCost.money(it.amount, it.symbol) })
}.joinToString(" · ")

@Composable
private fun TripRow(vm: AppViewModel, t: TripRecord, units: Units, expanded: Boolean, onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    val date = remember(t.startMs) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(t.startMs)) }
    val title = listOf(t.from, t.to).filter { it.isNotBlank() }.joinToString(" to ").ifEmpty { "Trip" }
    val shownTrip by vm.trips.shownTrip.collectAsStateWithLifecycle()
    val facts = buildList {
        add(units.distance(t.distanceM).toString())
        add(units.duration(t.durationS))
        t.cost?.let { add(FuelCost.money(it, t.symbol)) }
    }.joinToString(" · ")
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).minTouchHeight().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(date, color = colors.muted, fontSize = 13.sp, maxLines = 1)
            }
            Spacer(Modifier.width(8.dp))
            Text(facts, color = colors.text, fontSize = 13.sp, maxLines = 1)
        }
        if (expanded) {
            Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp)) {
                Text(modeLabel(t.mode) + " · " + units.clock(t.startMs) + " to " + units.clock(t.endMs), color = colors.muted, fontSize = 13.sp)
                t.line?.takeIf { it.size >= 2 }?.let { line ->
                    Spacer(Modifier.height(8.dp))
                    RouteSketch(line.map { it.lon to it.lat })
                }
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (t.line != null) {
                        // Drawn from memory, not saved as a track: deleting the trip leaves no copy of its route.
                        if (shownTrip != null && vm.trips.isShown(t.id)) {
                            Action("Hide from map") { vm.trips.hideFromMap(t.id) }
                        } else {
                            Action("Show on map") {
                                vm.trips.showOnMap(t, title.take(60))
                                vm.tracks.show(null)
                                vm.tracks.closePage()
                            }
                        }
                    }
                    Action("Delete", danger = true) { deleteTrip(vm, t.id) }
                }
            }
        }
    }
}

/** Deletes the trip, its line on the map, and the track copy an earlier version saved for "Show on map". */
private fun deleteTrip(vm: AppViewModel, id: String) {
    vm.trips.delete(id)
    val copy = TripKeeper.legacyTrackId(id)
    if (vm.tracks.data.value.tracks.any { it.id == copy }) vm.tracks.remove(copy)
}

/** Deletes every trip, the line on the map, and every track copy an earlier version saved for "Show on map". */
private fun deleteAllTrips(vm: AppViewModel) {
    vm.trips.clear()
    vm.tracks.data.value.tracks.filter { TripKeeper.isLegacyTrackId(it.id) }.forEach { vm.tracks.remove(it.id) }
}

private fun modeLabel(mode: String): String = TravelMode.entries.firstOrNull { it.name == mode }?.label ?: "Trip"

/** The trip's route as a small line drawing (no map tiles), scaled to fit and corrected for latitude. */
@Composable
private fun RouteSketch(points: List<Pair<Double, Double>>) {
    val colors = LocalOrbitColors.current
    val line = colors.accent
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(120.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.inset)
            .semantics { contentDescription = "Shape of the route" },
    ) {
        val lat0 = points.sumOf { it.second } / points.size
        val kx = cos(Math.toRadians(lat0))
        val xs = points.map { it.first * kx }
        val ys = points.map { -it.second }
        val minX = xs.min()
        val minY = ys.min()
        val w = (xs.max() - minX).coerceAtLeast(1e-9)
        val h = (ys.max() - minY).coerceAtLeast(1e-9)
        val pad = 12.dp.toPx()
        val scale = minOf((size.width - 2 * pad) / w, (size.height - 2 * pad) / h).toFloat()
        val ox = (size.width - (w * scale).toFloat()) / 2f
        val oy = (size.height - (h * scale).toFloat()) / 2f
        val path = Path()
        for (i in points.indices) {
            val x = ox + ((xs[i] - minX) * scale).toFloat()
            val y = oy + ((ys[i] - minY) * scale).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, line, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(line, 5.dp.toPx(), Offset(ox + ((xs.first() - minX) * scale).toFloat(), oy + ((ys.first() - minY) * scale).toFloat()))
    }
}

/**
 * The line at the top of the Trips page. The diary is off by default, and an
 * upgrade from a version where it was on keeps the old trips, so the "off"
 * line shows above a list too: otherwise new trips silently stop appearing.
 */
internal fun tripsDiaryHint(enabled: Boolean, empty: Boolean): String? = when {
    !enabled -> "The trip diary is off, so new trips are not kept. Turn it on here or in Settings › Vehicle and trips."
    empty -> "Trips you drive, ride or walk with navigation appear here, with distance, time and the fuel cost estimate."
    else -> null
}

@Composable
private fun Hint(text: String) {
    val colors = LocalOrbitColors.current
    Text(text, color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
}

@Composable
private fun Action(text: String, danger: Boolean = false, onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    Box(Modifier.minTouchHeight().clickable(onClick = onClick, role = Role.Button), contentAlignment = Alignment.Center) {
        Text(
            text,
            color = if (danger) colors.dangerInk else colors.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(colors.inset).padding(horizontal = 10.dp, vertical = 7.dp),
        )
    }
}
