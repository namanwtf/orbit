package org.orbitmaps.app.ui.regions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import org.orbitmaps.app.packs.RegionLocator
import org.orbitmaps.app.ui.Glyph
import org.orbitmaps.app.ui.GlyphIcon
import org.orbitmaps.app.ui.Panel
import org.orbitmaps.app.ui.PrimaryButton
import org.orbitmaps.app.ui.ReportContentChange
import org.orbitmaps.app.ui.RoundButton
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The "Download this region?" banner at the bottom of the browse map
 * ([RegionBanner] decides when): "Overijssel · 123 MB  [Download]  [x]".
 * Download runs the usual storage and Wi-Fi checks; x hides the banner for
 * that region for good (remembered on the phone). [panelOpen]: something
 * else holds the bottom of the screen (search, place card, route sheet,
 * first-start card), so the banner waits.
 */
@Composable
fun RegionBannerHost(vm: AppViewModel, panelOpen: Boolean) {
    val colors = LocalOrbitColors.current
    val rest by vm.mapRest.collectAsStateWithLifecycle()
    val packs by vm.packs.collectAsStateWithLifecycle()
    val nav by vm.nav.collectAsStateWithLifecycle()
    val jobs by vm.downloads.engine.jobs.collectAsStateWithLifecycle()
    val checking by vm.downloads.checking.collectAsStateWithLifecycle()
    val dismissals = RegionBannerDismissals.get(androidx.compose.ui.platform.LocalContext.current)
    val dismissed by dismissals.ids.collectAsStateWithLifecycle()
    val installed = remember(packs.installed) { packs.installed.map { it.pack } }
    val regions = packs.manifest?.regions
    val locator = remember(regions) { regions?.let { RegionLocator(it, vm.regionBorders) } ?: RegionLocator.EMPTY }

    // No region list yet (it is loaded when Offline regions opens): outside Private mode, load it once.
    LaunchedEffect(rest, regions == null, nav.active) {
        if (RegionBanner.wantsRegionList(rest, nav.active, regions != null, installed)) vm.loadRegionListForHelpers()
    }
    val busy = remember(jobs.keys, checking, packs.incomplete) { jobs.keys + checking + packs.incomplete.map { it.pack.id } }
    val offer by produceState<BannerOffer?>(null, rest, nav.active, panelOpen, locator, installed, busy, dismissed) {
        value = withContext(Dispatchers.Default) {
            RegionBanner.offer(rest, nav.active, panelOpen, locator, installed, busy, dismissed)
        }
    }
    val starter = rememberRegionDownloadStarter(vm)
    // The banner comes and goes without a tap; UiAutomation clients get no Compose event for that.
    ReportContentChange(offer?.region?.id)
    val o = offer ?: return
    Panel(Modifier.padding(bottom = 8.dp)) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(Glyph.PACKS, colors.accentInk, 20.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Text(o.text, color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("Map, search and directions offline", color = colors.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            PrimaryButton("Download") { starter.one(o.region) }
            RoundButton(onClick = { dismissals.dismiss(o.region.id) }, background = colors.inset, description = "Not now: hide ${o.region.name}", size = 36.dp) {
                GlyphIcon(Glyph.CLOSE, colors.text, 18.dp)
            }
        }
    }
}
