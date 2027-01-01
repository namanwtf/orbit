package org.orbitmaps.app.ui

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Stable
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.delay
import org.orbitmaps.app.ui.theme.OrbitSprings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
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
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.MainActivity
import org.orbitmaps.app.Place
import org.orbitmaps.app.Screen
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.places.OpenNowTrust
import org.orbitmaps.app.places.OpeningHours
import org.orbitmaps.app.places.PlaceActions
import org.orbitmaps.app.places.PlaceCard
import org.orbitmaps.app.places.PlaceRole
import org.orbitmaps.app.places.PlaceShare
import org.orbitmaps.app.places.SavedPlace
import org.orbitmaps.app.search.PlaceIndex
import org.orbitmaps.app.search.categories.PlaceKindIcon
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.cos
import kotlin.math.sin

/** What the place card's body and its action row share: whether the Save choices are open. */
@Stable
class PlaceCardUi {
    var choosing by mutableStateOf(false)
}

/**
 * The place card in the bottom sheet ([DetentSheet]), for a search result, a
 * long-press or a link from another app: name, kind, distance and coordinates
 * at the peek height, then the contact actions, hours and address at half
 * height, then the rest (descriptive tags, station gates, the Save choices).
 * Directions (one tap to the route options), Save (Saved, Home or Work) and
 * Share (a plain geo: URI and the coordinates through the share sheet; no web
 * link) are [PlaceCardActions], always on screen. Back closes the Save
 * choices, then (the sheet's predictive back) the card.
 */
@Composable
fun ColumnScope.PlaceCardBody(vm: AppViewModel, card: PlaceCard, units: Units, ui: PlaceCardUi, sheet: SheetState, active: Boolean) {
    val colors = LocalOrbitColors.current
    val data by vm.savedPlaces.data.collectAsStateWithLifecycle()
    val place = card.place
    val saved = data.savedAt(place.position, place.name)
    val shown = saved?.let { place.copy(name = it.name, kind = it.kind ?: place.kind) } ?: place
    val context = LocalContext.current
    // Back closes the save choices first; a page opened over the map (Settings, Offline regions) still closes before.
    val screen by vm.screen.collectAsStateWithLifecycle()
    BackHandler(enabled = active && ui.choosing && screen == Screen.MAP) { ui.choosing = false }
    val choicesView = remember { BringIntoViewRequester() }
    LaunchedEffect(ui.choosing) {
        if (ui.choosing) {
            sheet.show(Detent.FULL)
            delay(220)
            choicesView.bringIntoView()
        }
    }

    val actions = PlaceActions.of(shown.details)
    val details = shown.details?.normalized()
    val pad = Modifier.padding(horizontal = 14.dp)
    Row(pad.detentEnd(sheet, Detent.PEEK, active), verticalAlignment = Alignment.Top) {
        PlaceAvatar(shown.kind)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                saved?.let {
                    PlaceGlyphIcon(it.role.glyph, colors.accentInk, 18.dp)
                    Spacer(Modifier.width(6.dp))
                }
                Text(shown.name, color = colors.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            }
            val kind = kindLabel(shown.kind)
            val distQ = vm.distanceTo(place.position)?.let { units.distance(it) }
            val line = listOfNotNull(kind, distQ?.toString()).joinToString(" · ")
            if (line.isNotEmpty()) {
                // The distance is straight-line (no route is planned yet); said honestly to a screen reader.
                val spoken = listOfNotNull(kind, distQ?.let { "${it.spoken()} away in a straight line" }).joinToString(", ")
                Text(line, color = colors.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { contentDescription = spoken })
            }
            val coords = PlaceShare.coordinates(place.position.lat, place.position.lon)
            Text(coords, color = colors.muted, fontSize = 13.sp, modifier = Modifier.semantics { contentDescription = "Coordinates $coords" })
            PlusCodeLine(place.position.lat, place.position.lon)
        }
        RoundButton(onClick = vm.savedPlaces::close, background = colors.inset, description = "Close place card", size = 40.dp) {
            GlyphIcon(Glyph.CLOSE, colors.text, 20.dp)
        }
    }
    Column(pad.fillMaxWidth().detentEnd(sheet, Detent.HALF, active)) {
        // Contact actions, only for the OSM tags the place actually has: a dial intent (no
        // CALL_PHONE permission — it opens the dialer) and the website in the browser.
        if (actions.call || actions.website) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (actions.call) details?.phone?.let { phone ->
                    IconTextButton(PlaceGlyph.CALL, "Call", "Call $phone", modifier = Modifier.weight(1f)) { dial(context, phone) }
                }
                if (actions.website) details?.website?.let { url ->
                    IconTextButton(PlaceGlyph.GLOBE, "Website", "Open website", modifier = Modifier.weight(1f)) { openWebsite(context, url) }
                }
            }
        }
        // Opening hours: a computed "Open now" / "Closed" line when the hours can be
        // read with certainty, then the OSM tag text as it is.
        if (actions.hours) details?.openingHours?.let { hours ->
            Spacer(Modifier.height(8.dp))
            OpenNowLabel(hours, rememberHoursInDeviceZone(vm, place))
            DetailRow(PlaceGlyph.RECENT, "Opening hours", hours)
        }
        details?.address?.let { address ->
            Spacer(Modifier.height(8.dp))
            AddressLine(address)
        }
        // A short offline description the pack carries (map data or a Wikipedia/Wikimedia summary),
        // with a credit when it comes from Wikidata/Wikipedia. Nothing is fetched.
        details?.let { d ->
            d.description?.let { text ->
                Spacer(Modifier.height(8.dp))
                PlaceDescription(text, credited = d.wikidata != null || d.wikipedia != null)
            }
        }
    }
    Column(pad.fillMaxWidth()) {
        // Descriptive OSM tags (cuisine, amenity…) as small chips, when present.
        val chips = details?.tags ?: emptyList()
        if (chips.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (tag in chips) InfoChip(tag)
            }
        }
        StationGatesRow(vm, shown)
        // Outside every region on the phone: its region's download, one tap (ui/regions/PlaceRegionRow).
        org.orbitmaps.app.ui.regions.PlaceRegionRow(vm, place.position)
        ParkedHereButton(vm, place, card.dropped)
        MapQuestionLine(vm, place)
        ReportProblemButton(vm, place)
        MotionVisibility(
            visible = ui.choosing,
            enter = expandVertically(OrbitSprings.spatial()) + fadeIn(OrbitSprings.effects()),
            exit = shrinkVertically(OrbitSprings.spatial()) + fadeOut(OrbitSprings.fastEffects()),
        ) {
            Column(Modifier.bringIntoViewRequester(choicesView)) {
                Spacer(Modifier.height(10.dp))
                SaveChoices(saved) { role ->
                    ui.choosing = false
                    if (role == null) saved?.let { vm.savedPlaces.remove(it.id) } else vm.savedPlaces.save(shown, role)
                }
                PlaceListChoices(vm, shown, saved)
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

/**
 * The place card's primary actions, under its scrolling body so they are
 * always on screen: Directions, then Save and Share. At a large font size
 * Save and Share keep only their icons, so Directions keeps its word whole.
 */
@Composable
fun PlaceCardActions(vm: AppViewModel, card: PlaceCard, ui: PlaceCardUi) {
    val data by vm.savedPlaces.data.collectAsStateWithLifecycle()
    val place = card.place
    val saved = data.savedAt(place.position, place.name)
    val shown = saved?.let { place.copy(name = it.name, kind = it.kind ?: place.kind) } ?: place
    val context = LocalContext.current
    val iconsOnly = LocalDensity.current.fontScale >= ICONS_ONLY_FONT_SCALE
    // Primary actions: Directions is the prominent one, then Save and Share (Amap's action row).
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PrimaryButton("Directions", Modifier.weight(1f), singleLine = true) { vm.routeTo(shown) }
        IconTextButton(
            glyph = saved?.role?.glyph ?: PlaceGlyph.STAR_OUTLINE,
            text = if (iconsOnly) null else when (saved?.role) {
                null -> "Save"
                else -> saved.role.label
            },
            description = when (saved?.role) {
                null -> "Save place"
                PlaceRole.STARRED -> "Saved. Change"
                else -> "Saved as ${saved.role.label}. Change"
            },
            active = saved != null || ui.choosing,
        ) { ui.choosing = !ui.choosing }
        IconTextButton(PlaceGlyph.SHARE, null, "Share place") { share(context, shown) }
    }
}

/** From this font scale the Save button of the place card shows only its icon. */
private const val ICONS_ONLY_FONT_SCALE = 1.5f

/**
 * Leading category mark for the card: the kind's category icon, or a plain pin
 * when the kind has none, on the shared [LeadingDisc] (the HUD's signature
 * tinted disc) — a size up from a list row's disc so it anchors the card.
 */
@Composable
private fun PlaceAvatar(kind: String?) {
    val c = LocalOrbitColors.current
    LeadingDisc(size = 46.dp) {
        val category = PlaceKindIcon.categoryOf(kind)
        if (category != null) CategoryIcon(category, c.accentInk, 24.dp) else PlaceGlyphIcon(PlaceGlyph.PIN, c.accentInk, 24.dp)
    }
}

/**
 * An at-a-glance status read from the place's OSM [hours]: "Open now" in the
 * positive colour, or "Closed" (with the next opening when it can be computed)
 * in a muted colour, shown above the raw hours line. Renders nothing at all
 * when the hours cannot be read with certainty ([OpeningHours.Status.Unknown]),
 * so a guessed — possibly wrong — status is never displayed.
 *
 * The device clock and time zone are used, so nothing is shown unless the place
 * is very likely in that zone ([deviceZone], see [OpenNowTrust]). While the card
 * stays open the status is read again at the next opening or closing time (at
 * most an hour apart; no ticking in between).
 */
@Composable
private fun OpenNowLabel(hours: String, deviceZone: Boolean) {
    if (!deviceZone) return
    val c = LocalOrbitColors.current
    val zone = ZoneId.systemDefault()
    var now by remember(hours) { mutableStateOf(System.currentTimeMillis()) }
    val status = OpeningHours.statusAt(hours, now, zone)
    if (status != OpeningHours.Status.Unknown) {
        LaunchedEffect(hours, now) {
            val next = OpeningHours.nextChange(hours, now, zone)?.toInstant()?.toEpochMilli()
            delay(OpenNowTrust.refreshDelayMs(next, now))
            now = System.currentTimeMillis()
        }
    }
    val (label, color) = when (status) {
        is OpeningHours.Status.Open -> "Open now" to c.goodInk
        is OpeningHours.Status.Closed -> {
            val opens = status.nextOpen?.format(OpenNowFormat)
            (if (opens != null) "Closed · opens $opens" else "Closed") to c.muted
        }
        OpeningHours.Status.Unknown -> return
    }
    Text(
        label,
        color = color,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.semantics { contentDescription = label },
    )
    Spacer(Modifier.height(6.dp))
}

/** Whether [place]'s hours can be read in the phone's time zone: near the user, or in the zone's own single-zone country. */
@Composable
private fun rememberHoursInDeviceZone(vm: AppViewModel, place: Place): Boolean {
    val country = remember(place.position) { org.orbitmaps.app.guidance.CountryLocator.locate(place.position) }
    val zoneCountry = remember { runCatching { android.icu.util.TimeZone.getRegion(ZoneId.systemDefault().id) }.getOrNull() }
    return OpenNowTrust.useDeviceZone(vm.distanceTo(place.position), country, zoneCountry)
}

/** Short weekday and 24-hour time for the next opening, e.g. "Mon 09:00". */
private val OpenNowFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE HH:mm")

/** A read-only detail line on the card: an icon, a label for the screen reader, and the OSM tag text. */
@Composable
private fun DetailRow(glyph: PlaceGlyph, label: String, value: String) {
    val c = LocalOrbitColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OrbitRadii.control))
            .background(c.inset)
            .semantics(mergeDescendants = true) { contentDescription = "$label: $value" }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaceGlyphIcon(glyph, c.accentInk, 18.dp)
        Spacer(Modifier.width(10.dp))
        Text(value, color = c.text, fontSize = 14.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A short offline description of the place, with a muted "from Wikipedia"
 * credit when it comes from a Wikidata/Wikipedia-linked summary. Read-only
 * text; Orbit fetches nothing, so it works with no network.
 */
@Composable
private fun PlaceDescription(text: String, credited: Boolean) {
    val c = LocalOrbitColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OrbitRadii.control))
            .background(c.inset)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text,
            color = c.text,
            fontSize = 14.sp,
            maxLines = 6,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { contentDescription = if (credited) "$text. From Wikipedia" else text },
        )
        if (credited) {
            Spacer(Modifier.height(4.dp))
            Text("from Wikipedia", color = c.muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}

/** A small, non-interactive chip for a descriptive OSM tag (cuisine, amenity…). */
@Composable
private fun InfoChip(text: String) {
    val c = LocalOrbitColors.current
    Text(
        text,
        color = c.text,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(OrbitRadii.pill))
            .background(c.inset)
            .border(1.dp, c.glassEdge, RoundedCornerShape(OrbitRadii.pill))
            .padding(horizontal = 11.dp, vertical = 7.dp),
    )
}

/** Opens the phone dialer with [phone] pre-filled (ACTION_DIAL needs no permission). */
private fun dial(context: android.content.Context, phone: String) {
    val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(phone)}"))
    runCatching { context.startActivity(intent) }
        .onFailure { Toast.makeText(context, "No dialer on this phone. The number: $phone", Toast.LENGTH_LONG).show() }
}

/** Opens [url] in the browser; nothing is fetched by Orbit. */
private fun openWebsite(context: android.content.Context, url: String) {
    val full = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(full))
    runCatching { context.startActivity(intent) }
        .onFailure { Toast.makeText(context, "No app on this phone opens web links. The address: $full", Toast.LENGTH_LONG).show() }
}

/** Saved / Home / Work, and Remove when the place is saved. A replaced Home or Work is said in the label. */
@Composable
private fun SaveChoices(saved: SavedPlace?, onPick: (PlaceRole?) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (role in PlaceRole.entries) {
            Chip(role.glyph, role.label, selected = saved?.role == role, Modifier.weight(1f)) { onPick(role) }
        }
        if (saved != null) Chip(PlaceGlyph.REMOVE, "Remove", selected = false, Modifier.weight(1f)) { onPick(null) }
    }
}

private fun share(context: android.content.Context, place: Place) {
    val text = PlaceShare.text(place.name, place.position.lat, place.position.lon)
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, text)
        .putExtra(Intent.EXTRA_SUBJECT, place.name)
    val chooser = Intent.createChooser(send, "Share place")
        // Orbit itself reads shared text; offering it here would only reopen the same card.
        .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, MainActivity::class.java)))
    runCatching { context.startActivity(chooser) }
}

internal fun kindLabel(kind: String?): String? = kind?.let { PlaceIndex.KIND_LABEL[it] ?: it.replace('_', ' ').replaceFirstChar(Char::uppercase) }

val PlaceRole.label: String
    get() = when (this) {
        PlaceRole.HOME -> "Home"
        PlaceRole.WORK -> "Work"
        PlaceRole.STARRED -> "Saved"
    }

val PlaceRole.glyph: PlaceGlyph
    get() = when (this) {
        PlaceRole.HOME -> PlaceGlyph.HOME
        PlaceRole.WORK -> PlaceGlyph.WORK
        PlaceRole.STARRED -> PlaceGlyph.STAR
    }

@Composable
private fun IconTextButton(glyph: PlaceGlyph, text: String?, description: String, active: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = LocalOrbitColors.current
    val shape = RoundedCornerShape(OrbitRadii.control)
    Row(
        modifier
            .minTouchSize()
            .clip(shape)
            .background(if (active) c.accent.copy(alpha = 0.18f) else c.inset)
            .clickable(onClick = onClick, role = Role.Button)
            .semantics { contentDescription = description }
            .padding(horizontal = if (text == null) 13.dp else 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaceGlyphIcon(glyph, if (active) c.accentInk else c.text, 20.dp)
        if (text != null) {
            Spacer(Modifier.width(6.dp))
            Text(text, color = if (active) c.accentInk else c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun Chip(glyph: PlaceGlyph, text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = LocalOrbitColors.current
    val shape = RoundedCornerShape(OrbitRadii.control)
    Row(
        modifier
            .minTouchHeight()
            .clip(shape)
            .background(if (selected) c.accent.copy(alpha = 0.2f) else c.inset)
            .border(1.dp, if (selected) c.accent.copy(alpha = 0.7f) else c.glassEdge, shape)
            .selectable(selected = selected, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaceGlyphIcon(glyph, if (selected) c.accentInk else c.text, 16.dp)
        Spacer(Modifier.width(4.dp))
        Text(text, color = if (selected) c.accentInk else c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Small chips under the search bar while browsing: Home and Work when they are
 * set (one tap to the route options), and always a Saved chip that opens the
 * full saved-places page — so saved places are reachable from the home surface
 * without opening search first.
 */
@Composable
fun HomeWorkChips(home: SavedPlace?, work: SavedPlace?, onRoute: (SavedPlace) -> Unit, onOpenSaved: () -> Unit) {
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SavedQuickChips(home, work, onRoute, onOpenSaved)
    }
}

/**
 * The Saved / Home / Work quick chips, emitted directly into the calling [Row]
 * so they can lead the category-chip row instead of wrapping onto their own line.
 */
@Composable
fun RowScope.SavedQuickChips(home: SavedPlace?, work: SavedPlace?, onRoute: (SavedPlace) -> Unit, onOpenSaved: () -> Unit) {
    for (p in listOfNotNull(home, work)) {
        MapChip(p.role.glyph, p.role.label, "Directions to ${p.role.label}") { onRoute(p) }
    }
    MapChip(PlaceGlyph.STAR, "Saved", "Open saved places") { onOpenSaved() }
}

@Composable
private fun MapChip(glyph: PlaceGlyph, label: String, description: String, onClick: () -> Unit) {
    val c = LocalOrbitColors.current
    Frosted(shape = RoundedCornerShape(OrbitRadii.pill), backdrop = true) {
        Row(
            Modifier
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description }
                .minTouchHeight()
                .padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The category-chip language: the glyph in its own tinted disc, then a bold label.
            LeadingDisc(size = 28.dp) { PlaceGlyphIcon(glyph, c.accentInk, 16.dp) }
            Spacer(Modifier.width(8.dp))
            Text(label, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

// ---- Glyphs ------------------------------------------------------------------------

enum class PlaceGlyph { STAR, STAR_OUTLINE, HOME, WORK, SHARE, RECENT, PIN, REMOVE, MORE, CALL, GLOBE }

@Composable
fun PlaceGlyphIcon(glyph: PlaceGlyph, tint: Color, size: Dp = 24.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        scale(this.size.width / 24f, this.size.height / 24f, pivot = Offset.Zero) { drawPlaceGlyph(glyph, tint) }
    }
}

private fun DrawScope.drawPlaceGlyph(g: PlaceGlyph, c: Color) {
    val st = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun stroke(block: Path.() -> Unit) = drawPath(Path().apply(block), c, style = st)
    fun star(): Path = Path().apply {
        for (i in 0 until 10) {
            val r = if (i % 2 == 0) 9.5f else 4.2f
            val a = Math.toRadians(-90.0 + i * 36.0)
            val x = 12f + (r * cos(a)).toFloat()
            val y = 12.6f + (r * sin(a)).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
    when (g) {
        PlaceGlyph.STAR -> drawPath(star(), c, style = Fill)
        PlaceGlyph.STAR_OUTLINE -> drawPath(star(), c, style = st)
        PlaceGlyph.HOME -> stroke {
            moveTo(3.5f, 11f); lineTo(12f, 4f); lineTo(20.5f, 11f)
            moveTo(6f, 9.5f); lineTo(6f, 20f); lineTo(18f, 20f); lineTo(18f, 9.5f)
            moveTo(10f, 20f); lineTo(10f, 14f); lineTo(14f, 14f); lineTo(14f, 20f)
        }
        PlaceGlyph.WORK -> stroke {
            moveTo(4f, 8f); lineTo(20f, 8f); lineTo(20f, 19f); lineTo(4f, 19f); close()
            moveTo(9f, 8f); lineTo(9f, 5.5f); lineTo(15f, 5.5f); lineTo(15f, 8f)
            moveTo(4f, 13f); lineTo(20f, 13f)
        }
        PlaceGlyph.SHARE -> {
            drawCircle(c, 2.6f, Offset(17.5f, 5.5f), style = st)
            drawCircle(c, 2.6f, Offset(6.5f, 12f), style = st)
            drawCircle(c, 2.6f, Offset(17.5f, 18.5f), style = st)
            stroke { moveTo(8.8f, 10.7f); lineTo(15.2f, 6.8f); moveTo(8.8f, 13.3f); lineTo(15.2f, 17.2f) }
        }
        PlaceGlyph.RECENT -> {
            drawCircle(c, 8.5f, Offset(12f, 12f), style = st)
            stroke { moveTo(12f, 7.5f); lineTo(12f, 12f); lineTo(15f, 14f) }
        }
        PlaceGlyph.PIN -> {
            stroke {
                moveTo(12f, 21f)
                cubicTo(7f, 15.5f, 5f, 12.5f, 5f, 9.5f)
                cubicTo(5f, 5.6f, 8.1f, 2.8f, 12f, 2.8f)
                cubicTo(15.9f, 2.8f, 19f, 5.6f, 19f, 9.5f)
                cubicTo(19f, 12.5f, 17f, 15.5f, 12f, 21f)
                close()
            }
            drawCircle(c, 2.4f, Offset(12f, 9.5f), style = st)
        }
        PlaceGlyph.CALL -> stroke {
            moveTo(7f, 3.5f); lineTo(9.3f, 3.5f); lineTo(10.8f, 8f); lineTo(8.8f, 9.5f)
            quadraticTo(10.3f, 13.5f, 14.5f, 15.2f); lineTo(16f, 13.2f); lineTo(20.5f, 14.7f); lineTo(20.5f, 17f)
            quadraticTo(20.5f, 20.5f, 17f, 20.5f)
            quadraticTo(3.5f, 19f, 3.5f, 7f)
            quadraticTo(3.5f, 3.5f, 7f, 3.5f)
            close()
        }
        PlaceGlyph.GLOBE -> {
            drawCircle(c, 8.5f, Offset(12f, 12f), style = st)
            stroke { moveTo(3.5f, 12f); lineTo(20.5f, 12f) }
            stroke { moveTo(12f, 3.5f); quadraticTo(6.3f, 12f, 12f, 20.5f); quadraticTo(17.7f, 12f, 12f, 3.5f); close() }
            stroke { moveTo(5.2f, 8.5f); quadraticTo(12f, 10.6f, 18.8f, 8.5f) }
            stroke { moveTo(5.2f, 15.5f); quadraticTo(12f, 13.4f, 18.8f, 15.5f) }
        }
        PlaceGlyph.REMOVE -> stroke { moveTo(6.5f, 6.5f); lineTo(17.5f, 17.5f); moveTo(17.5f, 6.5f); lineTo(6.5f, 17.5f) }
        PlaceGlyph.MORE -> {
            drawCircle(c, 1.8f, Offset(5.5f, 12f))
            drawCircle(c, 1.8f, Offset(12f, 12f))
            drawCircle(c, 1.8f, Offset(18.5f, 12f))
        }
    }
}

/**
 * Moves the camera to a card's place (search result or link) once the map is
 * [ready] (a link can open the app before the map exists); a long-press stays
 * where the finger was.
 */
@Composable
internal fun FlyToCard(card: PlaceCard?, ready: Boolean, fly: (Place, Double?) -> Unit) {
    LaunchedEffect(card?.serial, ready) {
        if (!ready) return@LaunchedEffect
        val c = card ?: return@LaunchedEffect
        if (c.fly) fly(c.place, c.zoom)
    }
}
