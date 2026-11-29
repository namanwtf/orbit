package org.orbitmaps.app.ui.regions

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.packs.RegionCatalog
import org.orbitmaps.app.packs.RegionLocator
import org.orbitmaps.app.packs.RegionSearch
import org.orbitmaps.app.packs.TownInRegion
import org.orbitmaps.app.packs.TownRegions
import org.orbitmaps.app.ui.Glyph
import org.orbitmaps.app.ui.GlyphIcon
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The town search of Offline regions: what the user types is also looked up
 * in the offline place search (the installed region's index, a world index
 * when the app has one), and each town or city found is listed with the
 * region that holds it, "Zwolle is in Overijssel". On the phone only.
 */
object RegionTowns {
    /** Wait this long after the last keystroke before asking the place index (it is already fast; this keeps typing smooth). */
    const val DEBOUNCE_MS = 150L

    /**
     * Towns matching [query] in the regions of [catalog]; regions in
     * [onPhone] are marked. Empty for a blank or one-letter query.
     */
    suspend fun find(vm: AppViewModel, query: String, catalog: RegionCatalog, onPhone: Set<String>): List<TownInRegion> {
        if (RegionSearch.Query(query).isBlank || catalog.size == 0 || query.trim().length < 2) return emptyList()
        delay(DEBOUNCE_MS)
        val hits = vm.findTowns(query)
        if (hits.isEmpty()) return emptyList()
        return TownRegions.of(hits, catalog, RegionLocator(catalog.entries.map { it.region }, vm.regionBorders().value), onPhone)
    }
}

/** The heading above the town rows. */
const val TOWNS_TITLE = "Towns and cities"

/** "Zwolle is in Overijssel" above the region's row (or alone, "· on this phone", when the region is installed). */
@Composable
fun TownLine(town: TownInRegion) {
    val colors = LocalOrbitColors.current
    Row(Modifier.padding(start = 4.dp, top = 2.dp).semantics { heading() }, verticalAlignment = Alignment.CenterVertically) {
        GlyphIcon(Glyph.SEARCH, colors.muted, 16.dp)
        Spacer(Modifier.width(6.dp))
        Text(
            town.text + if (town.onPhone) " · on this phone" else "",
            color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.Medium,
        )
    }
}
