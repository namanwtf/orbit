package org.orbitmaps.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.Place
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.search.categories.AlongRoutePlace
import org.orbitmaps.app.search.categories.CategoryPlace
import org.orbitmaps.app.search.categories.CategoryUi
import org.orbitmaps.app.search.categories.Compass
import org.orbitmaps.app.search.categories.NearbyPlace
import org.orbitmaps.app.search.categories.OpenNowFilter
import org.orbitmaps.app.search.categories.SearchCategory
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import java.time.ZoneId

/**
 * Category search UI (search/categories): the chips under the empty search
 * box (their places go on the map, ui/CategoryPinsUi), the nearby list the
 * search box opens for "atm" or "pharmacy near me", and the "Search along
 * route" panel of the route preview and the navigation screen. Everything is
 * offline.
 */

/**
 * One horizontally scrolling row of category chips; [selected] is highlighted.
 * [leading] (e.g. the Saved / Home / Work quick chips) sits at the start of the
 * same row so it scrolls with the categories instead of wrapping to its own line.
 */
@Composable
fun CategoryChips(
    selected: SearchCategory?,
    backdrop: Boolean,
    modifier: Modifier = Modifier,
    leading: (@Composable RowScope.() -> Unit)? = null,
    /** What a tap does, for TalkBack ("Show ATMs on the map"), given the category and whether it is selected. */
    clickLabel: ((SearchCategory, Boolean) -> String)? = null,
    onPick: (SearchCategory) -> Unit,
) {
    val c = LocalOrbitColors.current
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke(this)
        for (cat in SearchCategory.entries) {
            val on = cat == selected
            Frosted(shape = RoundedCornerShape(20.dp), backdrop = backdrop, tint = if (on) c.accentDeep else null) {
                Row(
                    Modifier
                        .clickable(role = Role.Button, onClickLabel = clickLabel?.invoke(cat, on)) { onPick(cat) }
                        .semantics { this.selected = on }
                        .minTouchHeight()
                        .padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Amap-style: the category mark sits in its own tinted disc, so the chip reads as an icon + label.
                    Box(
                        Modifier.size(28.dp).clip(CircleShape).background(if (on) Color.White.copy(alpha = 0.22f) else c.accent.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        CategoryIcon(cat, if (on) Color.White else c.accentInk, 18.dp)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(cat.label, color = if (on) Color.White else c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }
}

/** The nearest places of the category typed in the search box, nearest first, with distance and direction. A tap opens the place card. */
@Composable
fun NearbyResults(ui: CategoryUi, units: Units, onPick: (NearbyPlace) -> Unit, onClose: () -> Unit) {
    val cat = ui.category ?: return
    BackHandler(onBack = onClose)
    Panel {
        Column(Modifier.padding(vertical = 4.dp)) {
            PanelHeader(
                title = "${cat.label} nearby",
                subtitle = if (ui.nearby.isNotEmpty() && !ui.located) "From the map centre" else null,
                onClose = onClose,
            )
            when {
                ui.loading -> Note("Looking for ${cat.plural}…")
                ui.noData -> Note("Download a region to find ${cat.plural} offline.")
                ui.unavailable -> Note("This region's download has no ${cat.plural} yet. An updated region in Offline regions adds them.")
                ui.nearby.isEmpty() -> Note("No ${cat.plural} nearby in this region's map data.")
                else -> {
                    var openNow by remember(cat) { mutableStateOf(false) }
                    val hasHours = remember(ui.nearby) { OpenNowFilter.anyHours(ui.nearby) { it.place.hours } }
                    if (hasHours) OpenNowBar(openNow, Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) { openNow = !openNow }
                    val zoneCountry = rememberDeviceZoneCountry()
                    val filtered = if (openNow) {
                        // Measured from the map centre, a list may be another country's: the place card's zone rule, per place.
                        OpenNowFilter.apply(ui.nearby, { it.place.hours }, System.currentTimeMillis(), ZoneId.systemDefault()) {
                            OpenNowFilter.inDeviceZone(it.distanceM.takeIf { ui.located }, it.place.position, zoneCountry)
                        }
                    } else {
                        null
                    }
                    if (filtered != null) OpenNowSummary(filtered)
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        val rows = filtered?.shown ?: ui.nearby
                        rows.forEachIndexed { i, hit -> NearbyRow(hit, units, hoursUnknown = filtered != null && i >= filtered.open) { onPick(hit) } }
                    }
                }
            }
        }
    }
}

/** The "Open now" chip over a category list: on, it lists open places first, then those with no hours, and hides closed ones (see [OpenNowFilter]). */
@Composable
private fun OpenNowBar(on: Boolean, modifier: Modifier = Modifier, onToggle: () -> Unit) {
    val c = LocalOrbitColors.current
    Row(modifier.fillMaxWidth()) {
        Frosted(shape = RoundedCornerShape(20.dp), backdrop = false, tint = if (on) c.accentDeep else null) {
            Row(
                Modifier
                    .clickable(role = Role.Switch) { onToggle() }
                    .semantics { selected = on; contentDescription = if (on) "Open now, on" else "Open now, off" }
                    .minTouchHeight()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Open now", color = if (on) Color.White else c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

/** What the "Open now" chip did to the list: counts of open, no-hours and hidden closed places. */
/** The country of the phone's time zone (ISO 3166-1 alpha-2), as the place card reads it; null when not known. */
@Composable
private fun rememberDeviceZoneCountry(): String? =
    remember { runCatching { android.icu.util.TimeZone.getRegion(ZoneId.systemDefault().id) }.getOrNull() }

@Composable
private fun OpenNowSummary(result: OpenNowFilter.Result<*>) {
    val text = if (result.shown.isEmpty()) "Everything with listed hours is closed now (${result.closedHidden} hidden)." else OpenNowFilter.summary(result)
    if (text != null) Note(text)
}

@Composable
private fun NearbyRow(hit: NearbyPlace, units: Units, hoursUnknown: Boolean = false, onClick: () -> Unit) {
    val c = LocalOrbitColors.current
    val distance = units.distance(hit.distanceM).toString()
    val what = listOfNotNull(hit.place.detail ?: hit.place.category.placeLabel, "Hours unknown".takeIf { hoursUnknown }).joinToString(" · ")
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics { contentDescription = "${hit.place.name}, $what, $distance ${Compass.spoken(hit.bearingDeg)}" }
            .minTouchHeight()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LeadingDisc {
            CategoryIcon(hit.place.category, c.accentInk, 20.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(hit.place.name, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(what, color = c.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(distance, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically) {
                DirectionArrow(hit.bearingDeg.toFloat(), c.muted, 12.dp)
                Spacer(Modifier.width(3.dp))
                Text(Compass.point(hit.bearingDeg), color = c.muted, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}

/**
 * "Search along route": the chips and, once one is picked, the places ahead
 * within the corridor, smallest detour first. [onGo] makes one the new
 * destination; the copy says so, since stops along the way come later.
 *
 * @param backdrop frosted over the blurred map (browsing); false on the navigation screen.
 */
@Composable
fun AlongRoutePanel(
    ui: CategoryUi,
    units: Units,
    backdrop: Boolean,
    onCategory: (SearchCategory) -> Unit,
    onGo: (AlongRoutePlace) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** "Add as stop": the place becomes the next stop (navigating) or a stop in route order (preview); [onGo] stays as "Replace destination". Null: only [onGo]. */
    onAddStop: ((AlongRoutePlace) -> Unit)? = null,
) {
    val c = LocalOrbitColors.current
    BackHandler(onBack = onClose)
    Frosted(modifier.fillMaxWidth().semantics { paneTitle = "Search along route" }, RoundedCornerShape(20.dp), backdrop = backdrop) {
        Column(Modifier.padding(vertical = 4.dp)) {
            PanelHeader("Search along route", "Ahead within ${units.distance(ui.corridorM)} of the route", onClose)
            CategoryChips(ui.category, backdrop = false, modifier = Modifier.padding(horizontal = 12.dp), onPick = onCategory)
            Spacer(Modifier.height(6.dp))
            val cat = ui.category
            when {
                cat == null -> Note("Pick what you need. Places come from this region's offline map data.")
                ui.loading -> Note("Looking along the route…")
                ui.noData -> Note("No route or no downloaded region to search along.")
                ui.unavailable -> Note("This region's download has no ${cat.plural} yet. An updated region in Offline regions adds them.")
                ui.along.isEmpty() -> Note("No ${cat.plural} within ${units.distance(ui.corridorM)} of the route ahead.")
                else -> {
                    var openNow by remember(cat) { mutableStateOf(false) }
                    val hasHours = remember(ui.along) { OpenNowFilter.anyHours(ui.along) { it.place.hours } }
                    if (hasHours) OpenNowBar(openNow, Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) { openNow = !openNow }
                    val zoneCountry = rememberDeviceZoneCountry()
                    val filtered = if (openNow) {
                        // While driving, the route ahead from the car bounds how far the place is from the user.
                        OpenNowFilter.apply(ui.along, { it.place.hours }, System.currentTimeMillis(), ZoneId.systemDefault()) {
                            OpenNowFilter.inDeviceZone((it.aheadM + it.offRouteM).takeIf { ui.alongFromCar }, it.place.position, zoneCountry)
                        }
                    } else {
                        null
                    }
                    if (filtered != null) OpenNowSummary(filtered)
                    Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                        for (hit in filtered?.shown ?: ui.along) AlongRow(hit, units, onAddStop?.let { add -> { add(hit) } }) { onGo(hit) }
                    }
                }
            }
            if (cat != null && ui.along.isNotEmpty()) {
                Text(
                    if (onAddStop != null) "Add as stop keeps your destination and goes there on the way." else "Go there instead replaces your destination.",
                    color = c.muted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/** The place card / destination for a category result; its kind reads "Café", "Toilets"… on the card. */
fun CategoryPlace.toPlace(): Place = Place(name, category.placeLabel, position, extra?.toDetails())

/** "1.2 km ahead · 350 m off route". */
fun alongRouteText(hit: AlongRoutePlace, units: Units): String =
    "${units.distance(hit.aheadM)} ahead · ${units.distance(hit.offRouteM)} off route"

@Composable
private fun AlongRow(hit: AlongRoutePlace, units: Units, onAddStop: (() -> Unit)?, onGo: () -> Unit) {
    val c = LocalOrbitColors.current
    val where = alongRouteText(hit, units)
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LeadingDisc {
            CategoryIcon(hit.place.category, c.accentInk, 20.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(hit.place.name, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(where, color = c.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            hit.place.detail?.let { Text(it, color = c.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Spacer(Modifier.width(8.dp))
        if (onAddStop != null) {
            // "Add as stop" first (the trip keeps its destination); "Replace destination" is the quieter option.
            Column(horizontalAlignment = Alignment.End) {
                Box(
                    Modifier
                        .minTouchSize()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button, onClick = onAddStop)
                        .semantics { contentDescription = "Add ${hit.place.name} as a stop" }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Add as stop", color = c.accentInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clearAndSetSemantics {})
                }
                Box(
                    Modifier
                        .minTouchSize()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button, onClick = onGo)
                        .semantics { contentDescription = "Replace destination with ${hit.place.name}" }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Replace destination", color = c.muted, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clearAndSetSemantics {})
                }
            }
        } else {
            Box(
                Modifier
                    .minTouchSize()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onGo)
                    .semantics { contentDescription = "Go to ${hit.place.name} instead" }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Go there instead", color = c.accentInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clearAndSetSemantics {})
            }
        }
    }
}

/** A small entry under the route options: opens the along-route panel. */
@Composable
fun SearchAlongRouteChip(modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = LocalOrbitColors.current
    Frosted(modifier, RoundedCornerShape(18.dp), backdrop = true) {
        Row(
            Modifier
                .clickable(role = Role.Button, onClick = onClick)
                .minTouchHeight()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlyphIcon(Glyph.SEARCH, c.accentInk, 18.dp)
            Spacer(Modifier.width(8.dp))
            Text("Search along route", color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun PanelHeader(title: String, subtitle: String?, onClose: () -> Unit) {
    val c = LocalOrbitColors.current
    Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            subtitle?.let { Text(it, color = c.muted, fontSize = 12.sp) }
        }
        Box(
            Modifier
                .minTouchSize()
                .clip(RoundedCornerShape(24.dp))
                .clickable(role = Role.Button, onClick = onClose)
                .semantics { contentDescription = "Close $title" },
            contentAlignment = Alignment.Center,
        ) { GlyphIcon(Glyph.CLOSE, c.muted, 20.dp) }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, color = LocalOrbitColors.current.muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp))
}

/** A small arrow pointing [bearing] degrees clockwise from north (the map is not rotated with it: it is a compass hint). */
@Composable
private fun DirectionArrow(bearing: Float, tint: Color, size: Dp) {
    Canvas(Modifier.size(size).clearAndSetSemantics {}) {
        scale(this.size.width / 24f, this.size.height / 24f, pivot = Offset.Zero) {
            rotate(bearing, pivot = Offset(12f, 12f)) {
                drawPath(Path().apply { moveTo(12f, 2f); lineTo(19f, 21f); lineTo(12f, 16.5f); lineTo(5f, 21f); close() }, tint)
            }
        }
    }
}

/** Category icons, drawn with paths on a 24 × 24 grid like the app's other glyphs (no icon library). */
@Composable
fun CategoryIcon(category: SearchCategory, tint: Color, size: Dp = 24.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size).clearAndSetSemantics {}) {
        scale(this.size.width / 24f, this.size.height / 24f, pivot = Offset.Zero) { drawCategory(category, tint) }
    }
}

/** Draws [cat]'s glyph in [c] on a 24 × 24 grid (also the map's category pins, map/CategoryPinMarkers). */
internal fun DrawScope.drawCategory(cat: SearchCategory, c: Color) {
    val st = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun path(block: Path.() -> Unit) = drawPath(Path().apply(block), c, style = st)
    when (cat) {
        SearchCategory.FUEL -> {
            // pump with its window and hose
            path { moveTo(5f, 21f); lineTo(5f, 5f); quadraticTo(5f, 3f, 7f, 3f); lineTo(12f, 3f); quadraticTo(14f, 3f, 14f, 5f); lineTo(14f, 21f) }
            path { moveTo(3.5f, 21f); lineTo(15.5f, 21f) }
            path { moveTo(7.5f, 6f); lineTo(11.5f, 6f); lineTo(11.5f, 10f); lineTo(7.5f, 10f); close() }
            path { moveTo(14f, 9f); lineTo(17f, 9f); lineTo(18.5f, 11f); lineTo(18.5f, 17f); quadraticTo(18.5f, 18.5f, 19.5f, 18.5f); quadraticTo(20.5f, 18.5f, 20.5f, 17f); lineTo(20.5f, 8f); lineTo(18f, 5.5f) }
        }
        SearchCategory.EV_CHARGING -> {
            path { moveTo(13.5f, 2.5f); lineTo(6f, 13f); lineTo(11f, 13f); lineTo(10f, 21.5f); lineTo(18f, 10.5f); lineTo(13f, 10.5f); close() }
        }
        SearchCategory.PARKING -> {
            drawRoundRect(c, Offset(3.5f, 3.5f), Size(17f, 17f), androidx.compose.ui.geometry.CornerRadius(4f, 4f), style = st)
            path { moveTo(9.5f, 17f); lineTo(9.5f, 7f); lineTo(13f, 7f); quadraticTo(16f, 7f, 16f, 10f); quadraticTo(16f, 13f, 13f, 13f); lineTo(9.5f, 13f) }
        }
        SearchCategory.FOOD -> {
            // fork
            path { moveTo(6f, 3f); lineTo(6f, 8f); quadraticTo(6f, 10.5f, 8f, 10.5f); quadraticTo(10f, 10.5f, 10f, 8f); lineTo(10f, 3f) }
            path { moveTo(8f, 3f); lineTo(8f, 21f) }
            // knife
            path { moveTo(17f, 21f); lineTo(17f, 3f); quadraticTo(14f, 5f, 14f, 10f); lineTo(14f, 13f); lineTo(17f, 13f) }
        }
        SearchCategory.COFFEE -> {
            path { moveTo(4f, 9f); lineTo(16f, 9f); lineTo(15f, 17f); quadraticTo(14.6f, 20f, 11.5f, 20f); lineTo(8.5f, 20f); quadraticTo(5.4f, 20f, 5f, 17f); close() }
            path { moveTo(16f, 11f); quadraticTo(20f, 11f, 19.5f, 13.5f); quadraticTo(19f, 16f, 15.4f, 15.5f) }
            path { moveTo(8f, 6f); quadraticTo(7f, 4.5f, 8f, 3f); moveTo(12f, 6f); quadraticTo(11f, 4.5f, 12f, 3f) }
        }
        SearchCategory.TOILETS -> {
            // two figures
            drawCircle(c, 1.8f, Offset(7f, 4.5f), style = st)
            path { moveTo(7f, 8f); lineTo(7f, 14f); moveTo(4.5f, 9.5f); lineTo(4.5f, 14f); moveTo(9.5f, 9.5f); lineTo(9.5f, 14f); moveTo(4.5f, 9.5f); quadraticTo(4.5f, 8f, 7f, 8f); quadraticTo(9.5f, 8f, 9.5f, 9.5f) }
            path { moveTo(6f, 14f); lineTo(6f, 20f); moveTo(8f, 14f); lineTo(8f, 20f) }
            drawCircle(c, 1.8f, Offset(17f, 4.5f), style = st)
            path { moveTo(17f, 8f); lineTo(14f, 15f); lineTo(20f, 15f); close() }
            path { moveTo(16f, 15f); lineTo(16f, 20f); moveTo(18f, 15f); lineTo(18f, 20f) }
            path { moveTo(12f, 3f); lineTo(12f, 21f) }
        }
        SearchCategory.ATM -> {
            drawRoundRect(c, Offset(2.5f, 6f), Size(19f, 12f), androidx.compose.ui.geometry.CornerRadius(2f, 2f), style = st)
            drawCircle(c, 2.6f, Offset(12f, 12f), style = st)
            path { moveTo(5.5f, 9f); lineTo(6.5f, 9f); moveTo(17.5f, 15f); lineTo(18.5f, 15f) }
        }
        SearchCategory.PHARMACY -> {
            path {
                moveTo(9f, 3.5f); lineTo(15f, 3.5f); lineTo(15f, 9f); lineTo(20.5f, 9f); lineTo(20.5f, 15f); lineTo(15f, 15f)
                lineTo(15f, 20.5f); lineTo(9f, 20.5f); lineTo(9f, 15f); lineTo(3.5f, 15f); lineTo(3.5f, 9f); lineTo(9f, 9f); close()
            }
        }
        SearchCategory.HOSPITAL -> {
            drawRoundRect(c, Offset(3.5f, 3.5f), Size(17f, 17f), androidx.compose.ui.geometry.CornerRadius(4f, 4f), style = st)
            path { moveTo(8.5f, 7f); lineTo(8.5f, 17f); moveTo(15.5f, 7f); lineTo(15.5f, 17f); moveTo(8.5f, 12f); lineTo(15.5f, 12f) }
        }
        SearchCategory.POLICE -> {
            // a shield
            path { moveTo(12f, 3f); lineTo(19f, 5.8f); lineTo(19f, 11.5f); quadraticTo(19f, 17.5f, 12f, 21f); quadraticTo(5f, 17.5f, 5f, 11.5f); lineTo(5f, 5.8f); close() }
            path { moveTo(12f, 8f); lineTo(13.1f, 10.4f); lineTo(15.7f, 10.7f); lineTo(13.8f, 12.5f); lineTo(14.3f, 15.1f); lineTo(12f, 13.8f); lineTo(9.7f, 15.1f); lineTo(10.2f, 12.5f); lineTo(8.3f, 10.7f); lineTo(10.9f, 10.4f); close() }
        }
        SearchCategory.SUPERMARKET -> {
            path { moveTo(2.5f, 4f); lineTo(5f, 4f); lineTo(7.5f, 15f); lineTo(18f, 15f); lineTo(20.5f, 7.5f); lineTo(6f, 7.5f) }
            drawCircle(c, 1.5f, Offset(9f, 19f), style = st)
            drawCircle(c, 1.5f, Offset(16.5f, 19f), style = st)
        }
        SearchCategory.COWORKING -> {
            // a laptop on a shared desk
            drawRoundRect(c, Offset(6f, 4.5f), Size(12f, 8.5f), androidx.compose.ui.geometry.CornerRadius(1.5f, 1.5f), style = st)
            path { moveTo(4f, 15.5f); lineTo(20f, 15.5f) }
            path { moveTo(2.5f, 19.5f); lineTo(21.5f, 19.5f) }
            path { moveTo(6f, 19.5f); lineTo(6f, 22f); moveTo(18f, 19.5f); lineTo(18f, 22f) }
        }
    }
}
