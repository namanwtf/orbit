package org.orbitmaps.app.ui.regions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.RegionLocator
import org.orbitmaps.app.ui.Glyph
import org.orbitmaps.app.ui.GlyphIcon
import org.orbitmaps.app.ui.LeadingDisc
import org.orbitmaps.app.ui.Panel
import org.orbitmaps.app.ui.PrimaryButton
import org.orbitmaps.app.ui.ReportContentChange
import org.orbitmaps.app.ui.RoundButton
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The in-drive side of "Download this area": the pure decisions behind the
 * coverage card the HUD shows while navigating over a region that is not on
 * the phone. Plain Kotlin, unit-tested; the region itself is resolved by
 * [RegionBanner.offerAt], shared with the browse map's banner so a point
 * resolves to the same region whether browsing or driving.
 */
object DriveCoverage {
    /**
     * Past this zoom the view is about streets, which the bundled low-zoom
     * world base (maxzoom 7) cannot draw: so with no downloaded region and no
     * online tiles the map is blank here. The same threshold the browse banner
     * uses ([RegionBanner.MIN_ZOOM]).
     */
    const val STREET_ZOOM = RegionBanner.MIN_ZOOM

    /**
     * The coverage grid cell edge in degrees (~1.1 km). Coverage is recomputed
     * only when the fix crosses a cell, so a steady drive does no per-fix work
     * (battery); the region an offer resolves to changes far more slowly than
     * this, so a cell is a safe trigger.
     */
    const val GRID = 0.01

    /**
     * A stable key for the grid cell [p] falls in, for keying the coverage
     * recompute so it runs on a meaningful move, not on every fix.
     */
    fun cell(p: LngLat): Long {
        val x = Math.round(p.lon / GRID)
        val y = Math.round(p.lat / GRID)
        return (x shl 32) or (y and 0xFFFFFFFFL)
    }

    /** The view is zoomed in far enough that only street-level data (a region pack) can draw. */
    fun zoomedToStreets(zoom: Double): Boolean = zoom >= STREET_ZOOM

    /**
     * Whether to show the honest "No offline map here" line over the empty
     * map: there is an offer ([hasOffer] — the spot is not covered by a
     * downloaded region), the view is [zoomedToStreets] (so the low-zoom world
     * base draws no streets), and the online world map is not confirmed
     * drawing ([onlineDrawing] false: Private mode, or online tiles that never
     * arrived — the owner's OpenFreeMap-in-India case). When the online map is
     * drawing the map is not blank, so the line is not shown although the area
     * is still offered for download.
     *
     * The render-state signal is the one the first-start card already uses
     * ([AppViewModel.mapOnlineDrawing]); it cannot tell online tiles that drew
     * from ones that failed (MapLibre 13.x exposes no per-source tile-failure
     * signal — see ui/FirstRun.kt), so this errs toward silence when an online
     * source has settled. The Download card itself fires regardless, so the
     * fix never depends on that signal.
     */
    fun showNoMapLine(hasOffer: Boolean, onlineDrawing: Boolean, zoomedToStreets: Boolean): Boolean =
        hasOffer && !onlineDrawing && zoomedToStreets
}

/**
 * "Download this area" during navigation: a clear, dismissible card centred
 * over the map (where the void is) whenever the GPS fix — the place you are
 * actually driving — is not covered by a downloaded region, the owner's case
 * when the map went black in Noida with no prompt. It names the region and
 * size ("Delhi NCR · 49 MB") with a one-tap Download, and, when the map is
 * genuinely blank (no online tiles either), an honest line so the empty screen
 * is explained rather than read as a broken app.
 *
 * It does not block the HUD: the turn card, trip pill, speed and buttons sit
 * around it, and it never captures navigation — it is a card, not a modal.
 * Everything is worked out on the phone from the bundled region index and the
 * fix (nothing is sent; it respects Private mode), and only when the fix
 * crosses a ~1 km cell, so a steady drive costs nothing per frame.
 */
@Composable
fun DriveCoverageHost(vm: AppViewModel, cameraZoom: State<Float>) {
    val colors = LocalOrbitColors.current
    val nav by vm.nav.collectAsStateWithLifecycle()
    val packs by vm.packs.collectAsStateWithLifecycle()
    val location by vm.location.collectAsStateWithLifecycle()
    val jobs by vm.downloads.engine.jobs.collectAsStateWithLifecycle()
    val checking by vm.downloads.checking.collectAsStateWithLifecycle()
    val onlineDrawing by vm.mapOnlineDrawing.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val dismissals = remember(context) { RegionBannerDismissals.get(context) }
    // Read the dismissed set from disk off the main thread; the card waits for it (null until then),
    // so an area closed before is never offered for a moment at the start of a drive.
    LaunchedEffect(dismissals) { withContext(Dispatchers.IO) { dismissals.load() } }
    val dismissed by dismissals.ids.collectAsStateWithLifecycle()
    val borders by vm.regionBorders().collectAsStateWithLifecycle()
    // The bundled offline index resolves the region with no network (Delhi NCR is in it): the download
    // path fetches the live manifest for the real files. Read once; the live manifest supersedes it.
    LaunchedEffect(Unit) { vm.loadBundledRegions() }
    val regionList by vm.regionList.collectAsStateWithLifecycle()
    val regions = regionList.regions.takeIf { it.isNotEmpty() }
    val locator = remember(regions, borders) { regions?.let { RegionLocator(it, borders) } ?: RegionLocator.EMPTY }
    val installed = remember(packs.installed) { packs.installed.map { it.pack } }
    val busy = remember(jobs, checking, packs.incomplete) {
        RegionBanner.busy(jobs.values, checking, packs.incomplete.map { it.pack.id })
    }

    // Where the car actually is: the raw fix (the snapped HUD position only as a fallback before the
    // first fix reaches the view model). Coverage is about the physical spot, not the route line.
    val fix = location?.let { LngLat(it.longitude, it.latitude) } ?: nav.hud?.position
    // Recompute only when the fix crosses a ~1 km cell or an input changes, never per fix (battery).
    val cellKey = fix?.let { DriveCoverage.cell(it) }
    val offer by produceState<BannerOffer?>(null, cellKey, locator, installed, busy, dismissed) {
        val closed = dismissed
        val here = fix
        value = if (closed == null || here == null) {
            null
        } else {
            withContext(Dispatchers.Default) { RegionBanner.offerAt(here, locator, installed, busy, closed) }
        }
    }

    val starter = rememberRegionDownloadStarter(vm)
    // Read the live zoom only through the street threshold, so a camera move recomposes this at most
    // once (on crossing it), never per frame.
    val zoomedToStreets by remember(cameraZoom) {
        androidx.compose.runtime.derivedStateOf { DriveCoverage.zoomedToStreets(cameraZoom.value.toDouble()) }
    }
    // The card appears and goes without a tap; UiAutomation clients get no Compose event for that.
    ReportContentChange(offer?.region?.id)
    if (nav.arrived) return
    val o = offer ?: return
    val blank = DriveCoverage.showNoMapLine(hasOffer = true, onlineDrawing = onlineDrawing, zoomedToStreets = zoomedToStreets)

    Box(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp), contentAlignment = Alignment.Center) {
        Panel(Modifier.widthIn(max = 420.dp)) {
            Column(Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp)) {
                if (blank) {
                    Text(
                        "No offline map here",
                        color = colors.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LeadingDisc { GlyphIcon(Glyph.PACKS, colors.accentInk, 20.dp) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                        Text(o.text, color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("Download this area for the map and directions offline", color = colors.muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    PrimaryButton("Download") { starter.one(o.region) }
                    RoundButton(onClick = { dismissals.dismiss(o.region.id) }, background = colors.inset, description = "Not now: hide ${o.region.name}") {
                        GlyphIcon(Glyph.CLOSE, colors.text, 18.dp)
                    }
                }
            }
        }
    }
}
