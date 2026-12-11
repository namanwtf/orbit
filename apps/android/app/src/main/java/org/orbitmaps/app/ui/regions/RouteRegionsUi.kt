package org.orbitmaps.app.ui.regions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import org.orbitmaps.app.ui.OrbitDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.RoutingUi
import org.orbitmaps.app.packs.PackDownloads
import org.orbitmaps.app.packs.RegionLocator
import org.orbitmaps.app.packs.StorageCheck
import org.orbitmaps.app.packs.StorageVerdict
import org.orbitmaps.app.ui.Glyph
import org.orbitmaps.app.ui.GlyphIcon
import org.orbitmaps.app.ui.PrimaryButton
import org.orbitmaps.app.ui.ReportContentChange
import org.orbitmaps.app.ui.minTouchHeight
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The route sheet's offline-first actions under the routes: the regions to
 * download ([RouteRegionsDownload]) and, when no offline route was possible,
 * "Get this route online" ([RouteOnlineRow]) as the second choice.
 */
@Composable
fun RouteRegionsRow(vm: AppViewModel, routing: RoutingUi) {
    Column(Modifier.fillMaxWidth()) {
        RouteRegionsDownload(vm, routing)
        RouteOnlineRow(vm, routing)
    }
}

/**
 * "Download 3 regions on this route · 412 MB" in the route sheet: the
 * regions of the region list the selected route crosses ([RouteRegions],
 * from its geometry, offline or online) that are not on the phone. Without
 * a route (no offline route was possible) the primary action is "Download
 * maps along the route": the regions on the straight line to the
 * destination, or where the trip starts and ends when that is far, said to
 * be an estimate. The region list built into the app is used until Offline
 * regions has read the live one, so nothing is fetched for it. A tap asks
 * first, with the total size and a free-storage check, then queues them all.
 */
@Composable
private fun RouteRegionsDownload(vm: AppViewModel, routing: RoutingUi) {
    val colors = LocalOrbitColors.current
    val packs by vm.packs.collectAsStateWithLifecycle()
    val jobs by vm.downloads.engine.jobs.collectAsStateWithLifecycle()
    val checking by vm.downloads.checking.collectAsStateWithLifecycle()
    val wifiOnly by vm.downloads.prefs.wifiOnly.collectAsStateWithLifecycle()
    val borders by vm.regionBorders().collectAsStateWithLifecycle()
    // The live region list when Offline regions has read it, else the one built into the app (no network).
    LaunchedEffect(Unit) { vm.loadBundledRegions() }
    val regionList by vm.regionList.collectAsStateWithLifecycle()
    val regions = regionList.regions.takeIf { it.isNotEmpty() }
    val locator = remember(regions, borders) { regions?.let { RegionLocator(it, borders) } ?: RegionLocator.EMPTY }
    val installed = remember(packs.installed) { packs.installed.map { it.pack } }
    // Queued or running downloads only: a failed one is offered again.
    val busy = remember(jobs, checking, packs.incomplete) { RegionBanner.busy(jobs.values, checking, packs.incomplete.map { it.pack.id }) }
    val route = routing.routes.getOrNull(routing.selected)?.line
    val dest = routing.destination?.position
    val onRoute = !route.isNullOrEmpty()
    val trip = remember(route, dest, routing.error, routing.loading) {
        if (routing.loading || (route.isNullOrEmpty() && routing.error == null)) {
            RouteRegions.TripLine(emptyList(), RouteRegions.Basis.ROUTE)
        } else {
            RouteRegions.tripLine(route, vm.routeStart(), dest)
        }
    }
    val summary by produceState(RouteRegionsSummary.NONE, trip, locator, installed, busy) {
        value = withContext(Dispatchers.Default) { RouteRegions.missing(trip.line, locator, installed, busy, trip.stepM) }
    }
    var confirm by remember { mutableStateOf(false) }
    val label = summary.label(onRoute)
    // Outside the dialog: the notification question's answer must find it still composed.
    val starter = rememberRegionDownloadStarter(vm)
    ReportContentChange(listOf(summary.regions.map { it.id }, summary.busy))
    if (summary.isEmpty) {
        if (summary.busy > 0) {
            Text(
                if (summary.busy == 1) "1 region on this route is downloading" else "${summary.busy} regions on this route are downloading",
                color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp),
            )
        }
        return
    }
    if (!onRoute) {
        AlongTheRoute(summary, trip.basis) { confirm = true }
    } else Row(
        Modifier
            .padding(top = 10.dp)
            .fillMaxWidth()
            .minTouchHeight()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.inset)
            .clickable(onClickLabel = "Download the regions", role = Role.Button) { confirm = true }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(Glyph.PACKS, colors.accentInk, 20.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(label, color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(
                if (onRoute) "Then this trip works with no network" else "Their map, search and directions work with no network",
                color = colors.muted, fontSize = 12.sp,
            )
        }
    }
    if (confirm) {
        val free by produceState<Long?>(null, summary) { value = vm.downloads.sizes(emptyList(), emptyList()).freeBytes }
        val verdict = summary.storage(free)
        val n = summary.regions.size
        OrbitDialog(
            onDismissRequest = { confirm = false },
            title = { Text(if (n == 1) "Download ${summary.regions[0].name}?" else "Download $n regions?") },
            text = {
                val body = buildString {
                    if (n > 1) append(RouteRegions.names(summary.regions)).append(". ")
                    append(PackDownloads.formatSize(summary.downloadBytes)).append(" to download, ")
                    append(PackDownloads.formatSize(summary.installedBytes)).append(" on your phone.")
                    if (verdict is StorageVerdict.NotEnough) {
                        append("\n\n").append(StorageCheck.message(if (n == 1) summary.regions[0].name else "these $n regions", verdict, PackDownloads::formatSize))
                    } else if (wifiOnly && n > 1) {
                        append(" On mobile data, large regions wait for Wi-Fi (Wi-Fi only is on in Offline regions).")
                    }
                }
                Text(body)
            },
            confirmButton = {
                if (verdict is StorageVerdict.Enough) {
                    TextButton(onClick = {
                        confirm = false
                        if (n == 1) starter.one(summary.regions[0]) else starter.all(summary.regions)
                    }) { Text("Download", color = colors.accentInk) }
                } else {
                    TextButton(onClick = { confirm = false }) { Text("OK", color = colors.accentInk) }
                }
            },
            dismissButton = if (verdict is StorageVerdict.Enough) {
                { TextButton(onClick = { confirm = false }) { Text("Not now", color = colors.text) } }
            } else {
                null
            },
        )
    }
}

/**
 * The primary action when no offline route was possible: "Download maps
 * along the route · 412 MB", the regions by name and, honestly, how they
 * were worked out (a straight line, or only the two ends).
 */
@Composable
private fun AlongTheRoute(summary: RouteRegionsSummary, basis: RouteRegions.Basis, onDownload: () -> Unit) {
    val colors = LocalOrbitColors.current
    Column(
        Modifier
            .padding(top = 10.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.inset)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(Glyph.PACKS, colors.accentInk, 20.dp)
            Spacer(Modifier.width(10.dp))
            Text(RouteRegions.alongTitle(summary), color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(4.dp))
        Text(RouteRegions.names(summary.regions), color = colors.text, fontSize = 13.sp)
        RouteRegions.estimateNote(basis)?.let { Text(it, color = colors.muted, fontSize = 12.sp) }
        Text("Then the map, search and directions there work with no network.", color = colors.muted, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        PrimaryButton("Download maps along the route", Modifier.fillMaxWidth(), singleLine = true, onClick = onDownload)
    }
}

/**
 * "Get this route online": the second choice when no offline route was
 * possible, saying what is sent and where. Shown only when the online route
 * is not already automatic (Settings › Privacy) or asked for, and never in
 * Private mode (no server then). The tap allows online reroutes for that
 * trip too (AppViewModel.routeOnline).
 */
@Composable
private fun RouteOnlineRow(vm: AppViewModel, routing: RoutingUi) {
    val colors = LocalOrbitColors.current
    val online by vm.online.collectAsStateWithLifecycle()
    val asked by vm.routeOnlineAsked.collectAsStateWithLifecycle()
    if (!RouteOnlineOffer.shows(routing.loading, routing.error, routing.routes.isNotEmpty(), routing.destination != null, online, asked)) return
    val host = remember(online.routing) { org.orbitmaps.app.ui.SearchOnlineText.host(online.routing) }
    Row(
        Modifier
            .padding(top = 8.dp)
            .fillMaxWidth()
            .minTouchHeight()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClickLabel = "Get this route online", role = Role.Button) { vm.routeOnline() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(Glyph.ROUTE, colors.accentInk, 20.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Get this route online", color = colors.accentInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(RouteOnlineOffer.disclosure(host), color = colors.muted, fontSize = 12.sp)
        }
    }
}

/** When the route sheet offers "Get this route online", and what it says (pure, unit-tested). */
object RouteOnlineOffer {
    fun shows(
        loading: Boolean,
        error: String?,
        hasRoutes: Boolean,
        hasDestination: Boolean,
        access: org.orbitmaps.app.settings.OnlineAccess,
        asked: Boolean,
    ): Boolean = !loading && error != null && !hasRoutes && hasDestination && access.routing != null && !access.autoRouting && !asked

    fun disclosure(host: String?): String =
        "Sends your start and destination to " + (host ?: "the online routing server")
}
