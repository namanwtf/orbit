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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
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
import org.orbitmaps.app.ui.minTouchHeight
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * "Download Overijssel · 123 MB" on a place card, for a place (a search
 * result, a link, a pin) outside every region on the phone: the region of
 * the region list that holds it, as the map's banner offers it
 * ([RegionBanner.offerAt]). Worked out on the phone from the region list
 * built into the app (or the live one once Offline regions has read it);
 * nothing is sent until Download is tapped, which runs the usual storage and
 * Wi-Fi checks.
 */
@Composable
fun PlaceRegionRow(vm: AppViewModel, position: LngLat) {
    val colors = LocalOrbitColors.current
    val packs by vm.packs.collectAsStateWithLifecycle()
    val jobs by vm.downloads.engine.jobs.collectAsStateWithLifecycle()
    val checking by vm.downloads.checking.collectAsStateWithLifecycle()
    val borders by vm.regionBorders().collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.loadBundledRegions() }
    val regionList by vm.regionList.collectAsStateWithLifecycle()
    val regions = regionList.regions
    val locator = remember(regions, borders) { if (regions.isEmpty()) RegionLocator.EMPTY else RegionLocator(regions, borders) }
    val installed = remember(packs.installed) { packs.installed.map { it.pack } }
    val busy = remember(jobs, checking, packs.incomplete) { RegionBanner.busy(jobs.values, checking, packs.incomplete.map { it.pack.id }) }
    val offer by produceState<BannerOffer?>(null, position, locator, installed, busy) {
        value = withContext(Dispatchers.Default) { RegionBanner.offerAt(position, locator, installed, busy, emptySet()) }
    }
    val o = offer ?: return
    val starter = rememberRegionDownloadStarter(vm)
    Row(
        Modifier
            .padding(top = 10.dp)
            .fillMaxWidth()
            .minTouchHeight()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.inset)
            .clickable(onClickLabel = "Download ${o.region.name}", role = Role.Button) { starter.one(o.region) }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(Glyph.PACKS, colors.accentInk, 20.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Download ${o.text}", color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("This place is outside your regions: map, search and directions offline", color = colors.muted, fontSize = 12.sp)
        }
    }
}
