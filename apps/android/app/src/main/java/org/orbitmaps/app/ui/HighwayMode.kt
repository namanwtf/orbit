package org.orbitmaps.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.features.Amenity
import org.orbitmaps.app.features.HighwayAhead
import org.orbitmaps.app.features.HighwayStop
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.ServiceReminders
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.search.categories.SearchCategory
import org.orbitmaps.app.stops.AheadStop
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import org.orbitmaps.app.ui.theme.LocalReduceMotion
import org.orbitmaps.app.ui.theme.ReduceMotion

/**
 * Words of the highway card and sheet, kept apart from the drawing so
 * TalkBack's texts are unit-tested.
 */
object HighwayText {
    const val TITLE = "Details of the highway ahead"

    /** "Helong Service Area", else "Service area" / "Rest area". */
    fun serviceName(f: RoadFeature): String = f.label.trim().ifEmpty { if (f.kind == "rest_area") "Rest area" else "Service area" }

    /** The toll gate's name, else "Toll gate". */
    fun tollName(f: RoadFeature): String = f.label.trim().ifEmpty { "Toll gate" }

    /** A petrol station's name, else its brand, else "Fuel station". */
    fun fuelName(f: RoadFeature): String = f.label.trim().ifEmpty { f.extra.trim().takeIf { '=' !in it } ?: "" }.ifEmpty { "Fuel station" }

    /** A charging station's name, else "Charging station". */
    fun chargingName(f: RoadFeature): String = f.label.trim().ifEmpty { "Charging station" }

    fun stationName(stop: HighwayStop): String = if (stop.isFuel) fuelName(stop.feature) else chargingName(stop.feature)

    /** The brand under a petrol station's name, when the name does not already say it. */
    fun stationBrand(stop: HighwayStop): String? {
        val brand = stop.info.fuelBrand ?: return null
        return brand.takeIf { !stationName(stop).contains(it, ignoreCase = true) }
    }

    /** "Sinopec, 4.2 kilometres, fuel station" / "Charging station, 12 kilometres". */
    fun stationCard(stop: HighwayStop, distanceM: Double, units: Units): String = buildString {
        val name = stationName(stop)
        append(name).append(", ").append(units.roadDistance(distanceM).spoken())
        val generic = if (stop.isFuel) "Fuel station" else "Charging station"
        if (name != generic) append(", ").append(generic.lowercase())
    }

    /** "Fuel: Sinopec · Charging: State Grid", or null when OSM names neither. */
    fun brands(stop: HighwayStop): String? = listOfNotNull(
        stop.info.fuelBrand?.let { "Fuel: $it" },
        stop.info.chargingOperator?.let { "Charging: $it" },
    ).joinToString(" · ").ifEmpty { null }

    /** "Helong Service Area, 8.8 kilometres, parking, fuel, charging, toilets, food. Remind me, off". */
    fun serviceCard(stop: HighwayStop, distanceM: Double, units: Units, reminded: Boolean?): String = buildString {
        append(serviceName(stop.feature)).append(", ").append(units.roadDistance(distanceM).spoken())
        for (a in stop.info.amenities) append(", ").append(a.spoken)
        brands(stop)?.let { append(". ").append(it.replace(" · ", ". ")) }
        if (reminded != null) append(". Remind me, ").append(if (reminded) "on" else "off")
    }

    /** "Shatian Toll Station, 40.3 kilometres". */
    fun tollCard(stop: HighwayStop, distanceM: Double, units: Units): String =
        "${tollName(stop.feature)}, ${units.roadDistance(distanceM).spoken()}"

    /** The HUD card as one TalkBack item. [petrol] is the station shown when there is no service area. */
    fun hudCard(service: HighwayStop?, toll: HighwayStop?, travelled: Double, units: Units, petrol: HighwayStop? = null): String = buildString {
        if (service != null) append("Next service area: ").append(serviceCard(service, service.at - travelled, units, reminded = null)).append(". ")
        if (petrol != null) append(if (petrol.isFuel) "Next fuel station: " else "Next charging station: ").append(stationCard(petrol, petrol.at - travelled, units)).append(". ")
        if (toll != null) append("Next toll gate: ").append(tollCard(toll, toll.at - travelled, units)).append(". ")
        append("Show highway ahead")
    }

    /** The name a place ahead goes by as a stop: a service area's, a station's or a car park's (toll gates are passed, not stopped at). */
    fun placeName(stop: HighwayStop): String = when {
        stop.isService -> serviceName(stop.feature)
        stop.isParking -> RoadAhead.label(stop.feature)
        stop.isToll -> tollName(stop.feature)
        else -> stationName(stop)
    }

    /** Places on the list that can be tapped to add as a stop: service areas, petrol and charging stations, car parks. */
    fun canStop(stop: HighwayStop): Boolean = stop.isService || stop.isPetrol || stop.isParking

    /** A car park's tags ("Paid · Underground"), or null with none. */
    fun parkingTags(stop: HighwayStop): String? = RoadAhead.parkingTags(stop.feature).takeIf { it.isNotEmpty() }?.joinToString(" · ")

    /** "Q-Park, 300 metres from the destination, Paid · Underground". */
    fun parkingCard(stop: HighwayStop, toDestinationM: Double, units: Units): String =
        listOfNotNull(placeName(stop), "${units.distance(toDestinationM).spoken()} from the destination", parkingTags(stop)).joinToString(", ")

    /** The reminder line shown in the turn card: "Helong Service Area in 2.0 km", "Helong Service Area: exit in 500 m". */
    fun notice(p: ServiceReminders.Prompt, units: Units): String = when (p.stage) {
        ServiceReminders.Stage.APPROACH -> "${ServiceReminders.name(p.feature)} in ${units.roadDistance(p.distanceM)}"
        ServiceReminders.Stage.EXIT -> "${ServiceReminders.name(p.feature)}: exit in ${units.distance(p.distanceM)}"
    }
}

/**
 * What lies ahead on the motorway for [route] at [travelled] (features/HighwayAhead). Debug builds
 * take the stretch and places the end-to-end test lays on the route instead, when it lays some
 * (features/HighwaySeam: only those, so the pack's own stations cannot come first); release builds
 * never read it.
 */
internal fun highwayAheadOf(route: org.orbitmaps.app.nav.RouteInfo, features: List<org.orbitmaps.app.features.RouteFeature>, travelled: Double): HighwayAhead? {
    val seam = if (org.orbitmaps.app.BuildConfig.DEBUG) org.orbitmaps.app.features.HighwaySeam.lay?.invoke(route.line, route.cum) else null
    if (seam == null) return HighwayAhead.of(route.highway, features, travelled)
    return HighwayAhead.of(seam.profile, seam.features.sortedBy { it.at }, travelled)
}

/**
 * The highway sheet's surface: the theme's solid panel, as Orbit's dialogs and the "End navigation?"
 * card over the drive screen, so neither the turn card nor the map reads through it.
 */
internal fun highwaySheetFill(c: org.orbitmaps.app.ui.theme.OrbitColors): Color = c.panelSolid

/** Service-area green and toll blue, as light tints on the frosted panels (text stays [OrbitColors.text]). */
@Composable
private fun serviceTint(): Color = LocalOrbitColors.current.good.copy(alpha = 0.16f)

@Composable
private fun tollTint(): Color = LocalOrbitColors.current.accent.copy(alpha = 0.16f)

/** Petrol and charging stations: the neutral inset, so the green and blue stay for service areas and tolls. */
@Composable
private fun stationTint(): Color = LocalOrbitColors.current.inset

/** One amenity as a small icon (the app's own glyphs). */
@Composable
fun AmenityIcon(a: Amenity, tint: Color, size: Dp) {
    when (a) {
        Amenity.PARKING -> CategoryIcon(SearchCategory.PARKING, tint, size)
        Amenity.FUEL -> CategoryIcon(SearchCategory.FUEL, tint, size)
        Amenity.CHARGING -> CategoryIcon(SearchCategory.EV_CHARGING, tint, size)
        Amenity.TOILETS -> CategoryIcon(SearchCategory.TOILETS, tint, size)
        Amenity.FOOD -> CategoryIcon(SearchCategory.FOOD, tint, size)
        Amenity.SHOP -> CategoryIcon(SearchCategory.SUPERMARKET, tint, size)
        Amenity.HOTEL -> GlyphIcon(Glyph.HOTEL, tint, size, Modifier.clearAndSetSemantics {})
    }
}

/**
 * The suggestions on the way ([OnTheWay]) on the HUD, bottom-left above the trip bar: one card for
 * every kind, ranked by [OnTheWay.rank]. Closed, it shows [callout]'s top suggestions drawn by kind:
 * a service area (green: what it offers, its name, the distance), a petrol or charging station (grey:
 * its icon, name, the distance), a car park near the destination (the "P" sign, its name, its
 * distance to the destination, its tags muted), the next toll gate (blue: its name and distance), then
 * [note] (an electric car's last charger in range) when it is on the card; "+N" when the list has
 * more. A tap on a place is the add-as-stop choice ([onPlace]); "+N" opens the list in place
 * ([onExpand]), as does a tap elsewhere on the card when there is no [onOpen] (the [HighwaySheet]).
 * Open, it is the full list (each place again a tap into the choice; the note and the highway
 * sheet as rows of their own) with Close, scrolling within [openMaxDp].
 */
@Composable
fun OnTheWayCard(
    callout: OnTheWay.Callout,
    travelled: Double,
    units: Units,
    open: Boolean,
    onExpand: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    note: String? = null,
    /** A tap on the card outside its places: the highway sheet, when on a highway. */
    onOpen: (() -> Unit)? = null,
    /** A tap on a place: the add-as-stop choice (the toll gate and note still open the sheet). */
    onPlace: ((HighwayStop) -> Unit)? = null,
    openMaxDp: Float? = null,
) {
    if (open && callout.all.isNotEmpty()) {
        OnTheWayList(callout, travelled, units, onClose = { onExpand(false) }, modifier, note, onOpen, onPlace, openMaxDp)
        return
    }
    val c = LocalOrbitColors.current
    val said = OnTheWay.cardSaid(callout, travelled, units, note)
    val more = callout.more.size
    val cardTap = onOpen ?: if (more > 0) ({ onExpand(true) }) else null
    Frosted(modifier.widthIn(min = 150.dp, max = 220.dp), RoundedCornerShape(16.dp)) {
        Box {
            Column(
                Modifier
                    .then(if (cardTap != null) Modifier.clickable(role = Role.Button, onClickLabel = if (onOpen != null) "Show highway ahead" else OnTheWay.moreSaid(more), onClick = cardTap) else Modifier)
                    .semantics { contentDescription = said },
            ) {
                callout.shown.forEachIndexed { i, stop ->
                    // Room at the top right of the first row for the "+N" button over it.
                    val end = if (i == 0 && more > 0) 44.dp else 12.dp
                    when {
                        stop.isService -> Column(Modifier.fillMaxWidth().background(serviceTint()).placeTap(stop, travelled, units, onPlace).padding(start = 12.dp, end = end, top = 8.dp, bottom = 8.dp)) {
                            val amenities = stop.info.amenities
                            // Packs built before amenities were indexed have none: no empty row then.
                            if (amenities.isNotEmpty()) {
                                // Wraps when the card is narrowed beside the car's compass ring (CalloutPlacement): every icon stays.
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    for (a in amenities.take(6)) AmenityIcon(a, c.goodInk, 16.dp)
                                }
                                Spacer(Modifier.height(4.dp))
                            }
                            Text(HighwayText.serviceName(stop.feature), color = c.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            BigDistance(units, OnTheWay.distanceM(stop, travelled), 26f)
                        }
                        stop.isToll -> Row(
                            Modifier.fillMaxWidth().background(tollTint()).heightIn(min = MinTouch).padding(start = 12.dp, end = end, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GlyphIcon(Glyph.TOLL, c.accentInk, 18.dp)
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(HighwayText.tollName(stop.feature), color = c.text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                BigDistance(units, OnTheWay.distanceM(stop, travelled), 18f)
                            }
                        }
                        // A petrol or charging station, or a car park: its sign, its name, the distance (a car park's to the destination).
                        else -> Column(Modifier.fillMaxWidth().background(stationTint()).placeTap(stop, travelled, units, onPlace).padding(start = 12.dp, end = end, top = 8.dp, bottom = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SuggestionSign(stop, 16)
                                Spacer(Modifier.width(6.dp))
                                Text(HighwayText.placeName(stop), color = c.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            BigDistance(units, OnTheWay.distanceM(stop, travelled), 26f)
                            // A car park's tags, muted, one line: the card stays as small as the station's.
                            if (stop.isParking) HighwayText.parkingTags(stop)?.let { Text(it, color = c.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
                // Electric car: "Last charger in range: Ionity Hub, 34 km" (ev/ChargingPlan), one calm line
                // (up to four when the card is narrowed beside the car's compass ring).
                if (note != null && callout.noteShown) {
                    Text(
                        note,
                        color = c.text,
                        fontSize = 12.sp,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().background(stationTint()).padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            // "+N": the rest of the suggestions, opened in place. Its own 48 dp button over the first row's corner.
            OnTheWay.moreText(more)?.let { text ->
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .minTouchSize()
                        .clickable(role = Role.Button) { onExpand(true) }
                        .clearAndSetSemantics {
                            contentDescription = OnTheWay.moreSaid(more)
                            role = Role.Button
                            onClick { onExpand(true); true }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text,
                        color = c.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(c.inset).padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

/** A suggestion's sign by kind: "P" for a car park, the fuel or charging icon for a station, the service or toll glyph. Decorative. */
@Composable
private fun SuggestionSign(stop: HighwayStop, size: Int) {
    val c = LocalOrbitColors.current
    when {
        stop.isParking -> Box(Modifier.size((size + 2).dp).clip(RoundedCornerShape(4.dp)).background(c.accentFill).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            Text("P", color = Color.White, fontSize = (size * 0.7f).sp, fontWeight = FontWeight.Bold)
        }
        stop.isService -> GlyphIcon(Glyph.SERVICES, c.goodInk, size.dp, Modifier.clearAndSetSemantics {})
        stop.isToll -> GlyphIcon(Glyph.TOLL, c.accentInk, size.dp, Modifier.clearAndSetSemantics {})
        else -> AmenityIcon(if (stop.isFuel) Amenity.FUEL else Amenity.CHARGING, c.text, size.dp)
    }
}

/** The callout opened in place: every suggestion as a row by kind, the note and the highway sheet as rows, Close. */
@Composable
private fun OnTheWayList(
    callout: OnTheWay.Callout,
    travelled: Double,
    units: Units,
    onClose: () -> Unit,
    modifier: Modifier,
    note: String?,
    onSheet: (() -> Unit)?,
    onPlace: ((HighwayStop) -> Unit)?,
    openMaxDp: Float?,
) {
    val c = LocalOrbitColors.current
    val capped = if (openMaxDp != null) Modifier.heightIn(max = openMaxDp.dp) else Modifier
    Frosted(modifier.widthIn(min = OnTheWay.OPEN_MIN_DP.dp, max = OnTheWay.OPEN_MAX_DP.dp), RoundedCornerShape(16.dp)) {
        Column(capped.padding(vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                callout.all.firstOrNull()?.let { SuggestionSign(it, 18) }
                Spacer(Modifier.width(8.dp))
                Text(
                    OnTheWay.heading(callout),
                    color = c.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                Box(
                    Modifier
                        .minTouchSize()
                        .clip(RoundedCornerShape(24.dp))
                        .clickable(role = Role.Button, onClick = onClose)
                        .semantics { contentDescription = OnTheWay.CLOSE },
                    contentAlignment = Alignment.Center,
                ) { GlyphIcon(Glyph.CLOSE, c.muted, 18.dp) }
            }
            // The rows scroll when the slot is short; the heading and Close stay.
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                for (stop in callout.all) {
                    val said = OnTheWay.said(stop, travelled, units)
                    val tap = if (onPlace != null && HighwayText.canStop(stop)) {
                        Modifier
                            .clickable(role = Role.Button, onClickLabel = AheadStop.ACTION) { onPlace(stop) }
                            .clearAndSetSemantics {
                                contentDescription = said
                                role = Role.Button
                                onClick(AheadStop.ACTION) { onPlace(stop); true }
                            }
                    } else {
                        Modifier.clearAndSetSemantics { contentDescription = said }
                    }
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = MinTouch).then(tap).padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SuggestionSign(stop, 16)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(HighwayText.placeName(stop), color = c.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val sub = if (stop.isParking) HighwayText.parkingTags(stop) else if (stop.isPetrol) HighwayText.stationBrand(stop) else null
                            sub?.let { Text(it, color = c.muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(units.roadDistance(OnTheWay.distanceM(stop, travelled)).toString(), color = c.muted, fontSize = 13.sp, maxLines = 1)
                    }
                }
                if (note != null) {
                    Text(
                        note,
                        color = c.text,
                        fontSize = 12.sp,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().background(stationTint()).padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                if (onSheet != null) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = MinTouch)
                            .clickable(role = Role.Button, onClick = onSheet)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlyphIcon(Glyph.SERVICES, c.accentInk, 16.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(HighwayText.TITLE, color = c.accentInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/**
 * A place on the HUD card as its own 48 dp button: the add-as-stop choice, with its own TalkBack
 * words ("Indraprastha CNG station, 4.8 kilometres, fuel station"; a car park's distance to the
 * destination). Without [onPlace], nothing changes.
 */
private fun Modifier.placeTap(stop: HighwayStop, travelled: Double, units: Units, onPlace: ((HighwayStop) -> Unit)?): Modifier {
    if (onPlace == null || !HighwayText.canStop(stop)) return this
    val said = OnTheWay.said(stop, travelled, units)
    return this
        .heightIn(min = MinTouch)
        .clickable(role = Role.Button, onClickLabel = AheadStop.ACTION) { onPlace(stop) }
        .clearAndSetSemantics {
            contentDescription = said
            role = Role.Button
            onClick(AheadStop.ACTION) { onPlace(stop); true }
        }
}

/**
 * "10.5 km" with the number large; capped at 1.5× with large text so the card stays a card. The unit
 * goes under the number when the card is too narrow for both on one line (beside the car's ring).
 */
@Composable
private fun BigDistance(units: Units, m: Double, size: Float) {
    val c = LocalOrbitColors.current
    val q = units.roadDistance(m)
    FlowRow {
        Text(q.value, color = c.text, fontSize = cappedSp(size, FontScaleCap.HUD_NUMBERS), fontWeight = FontWeight.Bold, maxLines = 1)
        Text(" ${q.unit}", color = c.text, fontSize = cappedSp(size * 0.55f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.align(Alignment.Bottom).padding(bottom = (size / 10).dp))
    }
}

/**
 * "Details of the highway ahead": a full-height sheet over the navigation screen
 * (guidance and voice carry on under it). Stats for the road the car is on,
 * then its service areas, toll gates, petrol and charging stations in route
 * order; "Remind me" on a service area
 * speaks it 2 km before and again before its exit (ServiceReminders), for
 * this trip only. Back, the scrim and Continue close it.
 */
@Composable
fun HighwaySheet(
    state: HighwayAhead,
    travelled: Double,
    units: Units,
    reminded: Set<RoadFeature>,
    onRemind: (RoadFeature, Boolean) -> Unit,
    onClose: () -> Unit,
    /** A tap on a service area or station row: the add-as-stop choice. */
    onPlace: ((HighwayStop) -> Unit)? = null,
) {
    val c = LocalOrbitColors.current
    BackHandler(onBack = onClose)
    val reduced = LocalReduceMotion.current
    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x4D000000))
            .pointerInput(Unit) { detectTapGestures { onClose() } }
            .semantics { paneTitle = HighwayText.TITLE },
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visibleState = shown,
            enter = if (reduced) EnterTransition.None else slideInVertically(tween(ReduceMotion.tweenMs(220, reduced))) { it / 4 } + fadeIn(tween(ReduceMotion.tweenMs(220, reduced))),
        ) {
            Frosted(
                Modifier
                    .systemBarsPadding()
                    .padding(top = 24.dp, start = 8.dp, end = 8.dp, bottom = 8.dp)
                    .widthIn(max = 560.dp)
                    .fillMaxSize()
                    // Taps on the sheet itself must not reach the scrim.
                    .pointerInput(Unit) { detectTapGestures { } },
                RoundedCornerShape(22.dp),
                tint = highwaySheetFill(c),
            ) {
                Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(HighwayText.TITLE, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).semantics { heading() })
                        Box(
                            Modifier
                                .minTouchSize()
                                .clip(RoundedCornerShape(24.dp))
                                .clickable(role = Role.Button, onClick = onClose)
                                .semantics { contentDescription = "Close ${HighwayText.TITLE}" },
                            contentAlignment = Alignment.Center,
                        ) { GlyphIcon(Glyph.CLOSE, c.muted, 20.dp) }
                    }
                    Spacer(Modifier.height(8.dp))
                    val ahead = state.ahead(travelled)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SheetStat(units.roadDistance(state.leftOnRoad(travelled)).toString(), "Left on this road", Modifier.weight(1f))
                        SheetStat(ahead.count { it.isService }.toString(), "Service areas", Modifier.weight(1f))
                        SheetStat(ahead.count { it.isToll }.toString(), "Toll gates", Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(12.dp))
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (ahead.isEmpty()) {
                            Text("No service areas, toll gates, petrol or charging stations are mapped on this road ahead.", color = c.muted, fontSize = 14.sp, modifier = Modifier.padding(vertical = 12.dp))
                        }
                        for (stop in ahead) {
                            when {
                                stop.isService -> {
                                    val on = stop.feature in reminded
                                    ServiceRow(stop, stop.at - travelled, units, on, onPlace?.let { { it(stop) } }) { onRemind(stop.feature, !on) }
                                }
                                stop.isPetrol -> StationRow(stop, stop.at - travelled, units, onPlace?.let { { it(stop) } })
                                else -> TollRow(stop, stop.at - travelled, units)
                            }
                        }
                        Text(
                            "Service areas, toll gates, petrol and charging stations from OpenStreetMap. Reminders are kept on this phone for this trip only.",
                            color = c.muted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    PrimaryButton("Continue", Modifier.fillMaxWidth(), onClick = onClose)
                }
            }
        }
    }
}

/** A stats column: the value over its label; both wrap with large text instead of being cut. */
@Composable
private fun SheetStat(value: String, label: String, modifier: Modifier) {
    val c = LocalOrbitColors.current
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(c.inset).semantics(mergeDescendants = true) {}.padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, color = c.text, fontSize = cappedSp(22f, FontScaleCap.HUD_NUMBERS), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(label, color = c.muted, fontSize = 12.sp, textAlign = TextAlign.Center)
    }
}

/**
 * One service area: one TalkBack item. With [onOpen] a tap on the row opens the add-as-stop choice
 * (its "Add stop" chip says so) and the reminder is the chip's tap and a TalkBack action; without
 * it, the item's action toggles the reminder.
 */
@Composable
private fun ServiceRow(stop: HighwayStop, distanceM: Double, units: Units, reminded: Boolean, onOpen: (() -> Unit)?, onToggle: () -> Unit) {
    val c = LocalOrbitColors.current
    val said = HighwayText.serviceCard(stop, distanceM, units, reminded)
    val remindLabel = if (reminded) "Turn the reminder off" else "Remind me"
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(serviceTint())
            .then(if (onOpen != null) Modifier.clickable(role = Role.Button, onClickLabel = AheadStop.ACTION, onClick = onOpen) else Modifier)
            .clearAndSetSemantics {
                contentDescription = said
                role = Role.Button
                if (onOpen != null) {
                    onClick(AheadStop.ACTION) { onOpen(); true }
                    customActions = listOf(CustomAccessibilityAction(remindLabel) { onToggle(); true })
                } else {
                    onClick(remindLabel) { onToggle(); true }
                }
            }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(HighwayText.serviceName(stop.feature), color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val amenities = stop.info.amenities
            if (amenities.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (a in amenities) AmenityIcon(a, c.goodInk, 18.dp)
                }
            }
            HighwayText.brands(stop)?.let {
                Spacer(Modifier.height(4.dp))
                Text(it, color = c.muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (onOpen != null) {
                Spacer(Modifier.height(6.dp))
                AddStopChip()
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End) {
            BigDistance(units, distanceM, 20f)
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier
                    .minTouchSize()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (reminded) c.goodFill else c.inset)
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                if (reminded) {
                    GlyphIcon(Glyph.CHECK, Color.White, 16.dp)
                    Spacer(Modifier.width(4.dp))
                }
                Text(if (reminded) "Reminder on" else "Remind me", color = if (reminded) Color.White else c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun TollRow(stop: HighwayStop, distanceM: Double, units: Units) {
    val c = LocalOrbitColors.current
    val said = HighwayText.tollCard(stop, distanceM, units)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(tollTint())
            .clearAndSetSemantics { contentDescription = said }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(Glyph.TOLL, c.accentInk, 22.dp)
        Spacer(Modifier.width(10.dp))
        Text(HighwayText.tollName(stop.feature), color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        BigDistance(units, distanceM, 20f)
    }
}

/**
 * A petrol or charging station by the road: its icon, name (and brand) and distance. With [onOpen]
 * the row is a button for the add-as-stop choice, with an "Add stop" chip under the distance.
 */
@Composable
private fun StationRow(stop: HighwayStop, distanceM: Double, units: Units, onOpen: (() -> Unit)? = null) {
    val c = LocalOrbitColors.current
    val said = HighwayText.stationCard(stop, distanceM, units)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(stationTint())
            .then(if (onOpen != null) Modifier.clickable(role = Role.Button, onClickLabel = AheadStop.ACTION, onClick = onOpen) else Modifier)
            .clearAndSetSemantics {
                contentDescription = said
                if (onOpen != null) {
                    role = Role.Button
                    onClick(AheadStop.ACTION) { onOpen(); true }
                }
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AmenityIcon(if (stop.isFuel) Amenity.FUEL else Amenity.CHARGING, c.text, 22.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(HighwayText.stationName(stop), color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            HighwayText.stationBrand(stop)?.let {
                Text(it, color = c.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End) {
            BigDistance(units, distanceM, 20f)
            if (onOpen != null) {
                Spacer(Modifier.height(4.dp))
                AddStopChip()
            }
        }
    }
}
