package org.orbitmaps.app.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.map.MapController
import org.orbitmaps.app.map.setCategoryPins
import org.orbitmaps.app.search.categories.CategoryPinsText
import org.orbitmaps.app.search.categories.PinsUi
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import org.orbitmaps.app.ui.theme.ReduceMotion

/**
 * The small frosted line under the category chips while a chip's pins are on
 * the map ("24 ATMs in view", "No ATMs in view — zoom out"): it never covers
 * the map the pins are on. Read out politely when it changes, so a TalkBack
 * user hears what the tap found; each pin is announced by its place card.
 */
@Composable
fun CategoryPinsNote(ui: PinsUi, modifier: Modifier = Modifier) {
    val cat = ui.category ?: return
    val text = CategoryPinsText.note(ui) ?: return
    val c = LocalOrbitColors.current
    Frosted(modifier, RoundedCornerShape(16.dp), backdrop = true) {
        Row(
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }.padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CategoryIcon(cat, c.accentInk, 16.dp)
            Spacer(Modifier.width(6.dp))
            Text(text, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The category pins on the map (map/CategoryPinMarkers): drawn only while
 * browsing, cleared for good when a route, a trip or a free drive starts, and
 * the one camera fit a chip may ask for when none are in view
 * (search/categories/CategoryPins). With no chip on, the source is empty.
 */
@Composable
fun CategoryPinsEffect(c: MapController?, vm: AppViewModel, routeShown: Boolean, navigating: Boolean, driving: Boolean, still: Boolean) {
    val pins by vm.categoryPins.ui.collectAsStateWithLifecycle()
    val off = routeShown || navigating || driving
    LaunchedEffect(off) { if (off) vm.categoryPins.clear() }
    val shown = if (off) emptyList() else pins.places
    LaunchedEffect(c, shown) { c?.setCategoryPins(shown) }
    val density = LocalDensity.current
    LaunchedEffect(c) {
        val m = c ?: return@LaunchedEffect
        vm.categoryPins.fits.collect { points ->
            // Left, top, right, bottom: clear of the search box and chips above and the buttons below.
            val pad = with(density) { intArrayOf(48.dp.roundToPx(), 200.dp.roundToPx(), 72.dp.roundToPx(), 140.dp.roundToPx()) }
            m.fit(points, pad, ReduceMotion.cameraMs(700, still))
        }
    }
}
