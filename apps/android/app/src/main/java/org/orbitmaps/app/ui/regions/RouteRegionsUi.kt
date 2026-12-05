package org.orbitmaps.app.ui.regions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import org.orbitmaps.app.ui.ReportContentChange
import org.orbitmaps.app.ui.minTouchHeight
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * "Download 3 regions on this route · 412 MB" in the route sheet: the
 * regions of the region list the selected route crosses ([RouteRegions],
 * from its geometry, offline or online) that are not on the phone. Without
 * a route (none found, e.g. in Private mode with no region), the straight
 * line to a destination close by stands in ("for this trip"). A tap asks
 * first, with the total size and a free-storage check, then queues them all.
 */
@Composable
fun RouteRegionsRow(vm: AppViewModel, routing: RoutingUi) {
    val colors = LocalOrbitColors.current
    val packs by vm.packs.collectAsStateWithLifecycle()
    val jobs by vm.downloads.engine.jobs.collectAsStateWithLifecycle()
    val checking by vm.downloads.checking.collectAsStateWithLifecycle()
    val wifiOnly by vm.downloads.prefs.wifiOnly.collectAsStateWithLifecycle()
    val borders by vm.regionBorders().collectAsStateWithLifecycle()
    val regions = packs.manifest?.regions
    val locator = remember(regions, borders) { regions?.let { RegionLocator(it, borders) } ?: RegionLocator.EMPTY }
    val installed = remember(packs.installed) { packs.installed.map { it.pack } }
    // Queued or running downloads only: a failed one is offered again.
    val busy = remember(jobs, checking, packs.incomplete) { RegionBanner.busy(jobs.values, checking, packs.incomplete.map { it.pack.id }) }
    val route = routing.routes.getOrNull(routing.selected)?.line
    val dest = routing.destination?.position
    val onRoute = !route.isNullOrEmpty()
    val line = remember(route, dest, routing.error) {
        if (routing.loading || (route.isNullOrEmpty() && routing.error == null)) emptyList() else RouteRegions.lineFor(route, vm.routeStart(), dest, if (routing.error != null) RouteRegions.STRAIGHT_LINE_MAX_NO_ROUTE_M else RouteRegions.STRAIGHT_LINE_MAX_M)
    }
    // No region list yet: outside Private mode it is loaded once, as for the map banner.
    LaunchedEffect(line.isNotEmpty(), regions == null) {
        if (line.isNotEmpty() && regions == null) vm.loadRegionListForHelpers()
    }
    val summary by produceState(RouteRegionsSummary.NONE, line, locator, installed, busy) {
        value = withContext(Dispatchers.Default) { RouteRegions.missing(line, locator, installed, busy) }
    }
    var confirm by remember { mutableStateOf(false) }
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
    val label = summary.label(onRoute)
    Row(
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
        AlertDialog(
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
            containerColor = colors.panelSolid,
            titleContentColor = colors.text,
            textContentColor = colors.text,
        )
    }
}
