package org.orbitmaps.app.ui

import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.stateDescription
import kotlinx.coroutines.delay
import org.orbitmaps.app.ui.theme.OrbitSprings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ripple
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.RoutingUi
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.routing.RouteOption
import org.orbitmaps.app.routing.TravelChoice
import org.orbitmaps.app.routing.TravelCosting
import org.orbitmaps.app.Screen
import org.orbitmaps.app.search.PlaceIndex
import org.orbitmaps.app.trip.FuelCost
import org.orbitmaps.app.ui.regions.RouteRegionsRow
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/** Option tags per travel mode (see [RouteOptions.tags] for the rules). */
object ModeTags {
    /**
     * Walking time is distance at a steady pace, so "Fastest" would only repeat
     * "Shortest": on foot only Recommended and Shortest are tagged. Tolls,
     * cameras and lights never tag a walking or cycling route.
     */
    fun tags(mode: TravelMode, stats: List<RouteStats>): List<List<String>> {
        val shown = if (mode.countsRoadFeatures) stats else stats.map { it.copy(tolls = null, cameras = null, lights = null) }
        val tags = RouteOptions.tags(shown)
        return if (mode == TravelMode.WALK) tags.map { t -> t.filter { it != RouteOptions.FASTEST } } else tags
    }

    /** The line under the option cards: what the route colours and times mean for [mode]. */
    fun note(mode: TravelMode): String = when (mode) {
        TravelMode.DRIVE -> "Route colours show expected speed (limits and road type), not live traffic."
        TravelMode.EV -> "Electric routes use car roads and surface charging stops ahead. Colours show expected speed, not live traffic."
        TravelMode.TWO_WHEELER -> "Two-wheeler routes keep off motorways. Colours show expected speed, not live traffic."
        TravelMode.BIKE -> "Cycling routes prefer cycle paths. Times assume a steady pace."
        TravelMode.WALK -> "Walking routes use footpaths and crossings. Times assume a steady pace."
    }
}

/**
 * Route preview in the bottom sheet ([DetentSheet]), route first: the
 * destination and how to travel (Car, 2-wheeler, Bicycle, Walk; the last one
 * picked is remembered) at the peek height; the stops and 1–3 options as
 * cards tagged Recommended / Fastest / Shortest / Fewest lights / No tolls
 * where the data allows, with time, distance, tolls and cameras, at half
 * height (the selected one is highlighted on the map above the sheet), with
 * the note on what the routes and colours mean for the mode under them; then
 * one Options chip (the mode's route options, with how many are on), Add stop
 * and the regions on the route that are not on the phone. Start and Simulate
 * are in [RouteSheetFooter], always on screen. Picking another mode or option asks for routes again when some
 * are showing.
 */
@Composable
fun ColumnScope.RouteSheetBody(vm: AppViewModel, routing: RoutingUi, units: Units, sheet: SheetState, active: Boolean) {
    val colors = LocalOrbitColors.current
    val dest = routing.destination ?: return
    val travel by vm.travel.collectAsStateWithLifecycle()
    // Fuel cost on car routes once consumption and price are set (Settings, Vehicle); a one-time hint until then.
    // Judged on the mode the shown routes were asked with (routing.choice), not the picked one: a car cost
    // never sits on two-wheeler, cycling or walking routes, also while the new ones load.
    val vehicle by vm.vehicle.collectAsStateWithLifecycle()
    val routesMode = routing.choice.mode
    val showCost = FuelCost.appliesTo(routesMode) && vehicle.ready
    val offerHint = remember { !vm.fuelHintSeen() }
    val hintVisible = offerHint && FuelCost.appliesTo(routesMode) && !vehicle.ready && routing.routes.isNotEmpty()
    LaunchedEffect(hintVisible) { if (hintVisible) vm.markFuelHintSeen() }
    var optionsOpen by rememberSaveable { mutableStateOf(false) }
    val optionsView = remember { BringIntoViewRequester() }
    LaunchedEffect(optionsOpen) {
        if (optionsOpen) {
            sheet.show(Detent.FULL)
            delay(OPTIONS_SCROLL_DELAY_MS)
            optionsView.bringIntoView()
        }
    }
    val pad = Modifier.padding(horizontal = 14.dp)
    Row(pad.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        // The shared tinted disc anchors the destination, matching the place card and search rows.
        LeadingDisc(size = 42.dp) { PlaceGlyphIcon(PlaceGlyph.PIN, colors.accentInk, 22.dp) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(dest.name, color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            val kind = dest.kind?.let { PlaceIndex.KIND_LABEL[it] ?: it.replaceFirstChar(Char::uppercase) }
            val dist = vm.distanceTo(dest.position)?.let { units.distance(it).toString() }
            val line = listOfNotNull(kind, dist).joinToString(" · ")
            // No kind and no position yet (a dropped pin before the first fix): no empty grey line.
            if (line.isNotEmpty()) Text(line, color = colors.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        RoundButton(onClick = vm::clearDestination, background = colors.inset, description = "Close directions", size = 40.dp) {
            GlyphIcon(Glyph.CLOSE, colors.text, 20.dp)
        }
    }
    Spacer(Modifier.height(10.dp))
    ModePicker(travel.mode, onPick = vm::setTravelMode, modifier = pad.detentEnd(sheet, Detent.PEEK, active))
    StopsList(vm, routing, units, modifier = pad)
    Column(pad.fillMaxWidth().detentEnd(sheet, Detent.HALF, active)) {
        when {
            routing.routes.isNotEmpty() -> {
                Spacer(Modifier.height(10.dp))
                // With large text the cards stand one above the other, so times and distances are not cut.
                val stacked = RouteCardRow.stacked(LocalDensity.current.fontScale, LocalConfiguration.current.screenWidthDp.toFloat(), routing.routes.size)
                val card: @Composable (Int, Modifier) -> Unit = { i, cardModifier ->
                    val r = routing.routes[i]
                    val stats = routing.stats.getOrNull(i) ?: RouteStats(r.duration, r.length)
                    RouteCard(
                        stats = stats,
                        tags = routing.tags.getOrNull(i).orEmpty(),
                        via = r.via,
                        selected = i == routing.selected,
                        compact = !stacked && routing.routes.size >= 3,
                        units = units,
                        onClick = { vm.selectRoute(i) },
                        modifier = cardModifier,
                        fuelLine = if (showCost) FuelCost.summary(FuelCost.cost(stats.lengthM, vehicle, routesMode)?.let { FuelCost.money(it, vm.fuelSymbol(vehicle)) }, stats.tolls) else null,
                        index = i,
                        bestDurationS = routing.stats.firstOrNull()?.durationS ?: routing.routes.first().duration,
                    )
                }
                if (stacked) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(RouteCardRow.GAP_DP.dp)) {
                        for (i in routing.routes.indices) card(i, Modifier.fillMaxWidth())
                    }
                } else {
                    // Equal heights: every card is as tall as the tallest.
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(RouteCardRow.GAP_DP.dp)) {
                        for (i in routing.routes.indices) card(i, Modifier.weight(1f).fillMaxHeight())
                    }
                }
                // What the routes are for (on foot, by bike…), at the half height with the cards it explains.
                Text(
                    ModeTags.note(routing.choice.mode),
                    color = colors.muted,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
                // The selected route's elevation profile, when the pack's routing tiles carry elevation
                // (none today, so usually absent): climb, drop and a small distance-vs-height chart.
                routing.routes.getOrNull(routing.selected)?.elevation?.let { profile ->
                    Spacer(Modifier.height(8.dp))
                    ElevationChart(profile, units)
                }
                if (hintVisible) {
                    Text(
                        "Add fuel cost",
                        color = colors.accentInk,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.minTouchHeight().clickable(role = Role.Button) { vm.show(Screen.SETTINGS) }.padding(top = 6.dp),
                    )
                }
                BatteryHintNote(routesShown = true, otherHint = hintVisible)
                // Electric car (Settings, Vehicle and trips): charge on arrival, chargers in range (ui/EvRouteUi).
                EvRoutePanel(vm, routing, units)
                // EV travel mode without a range set up: charging stops ahead from the pack (ui/EvRouteUi).
                EvChargingAheadPanel(vm, routing, units)
            }
            !routing.loading -> {
                if (vm.location.value == null) {
                    Spacer(Modifier.height(10.dp))
                    Text("No GPS fix yet: routes start from the map centre.", color = colors.muted, fontSize = 13.sp)
                }
                routing.error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = colors.dangerInk, fontSize = 14.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    // Below the half height: the route options behind one chip, and the stop actions.
    FlowRow(pad.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (RouteOption.forMode(travel.mode).isNotEmpty()) {
            OptionsChip(open = optionsOpen, count = travel.active.size) { optionsOpen = !optionsOpen }
        }
        StopActions(vm, routing)
    }
    MotionVisibility(
        visible = optionsOpen,
        enter = expandVertically(OrbitSprings.spatial()) + fadeIn(OrbitSprings.effects()),
        exit = shrinkVertically(OrbitSprings.spatial()) + fadeOut(OrbitSprings.fastEffects()),
    ) {
        Column(pad.fillMaxWidth().bringIntoViewRequester(optionsView)) {
            OptionChips(travel, onSet = vm::setRouteOption)
        }
    }
    // Regions the route crosses that are not on the phone (ui/regions/RouteRegionsUi): one row, one tap.
    Box(pad) { RouteRegionsRow(vm, routing) }
    Spacer(Modifier.height(10.dp))
}

/** How long the sheet gets to open before the options are scrolled into view. */
private const val OPTIONS_SCROLL_DELAY_MS = 220L

/**
 * The route sheet's actions, under its scrolling body so they are always on
 * screen (any font size, any sheet height): Start and Simulate once routes
 * are showing, "Finding routes…" while they are computed, else Directions
 * and Transit.
 */
@Composable
fun RouteSheetFooter(vm: AppViewModel, routing: RoutingUi, onStart: (Boolean) -> Unit, simulateDefault: Boolean) {
    val colors = LocalOrbitColors.current
    val state = RouteFooter.of(hasRoutes = routing.routes.isNotEmpty(), loading = routing.loading)
    val swapIn = OrbitSprings.effects<Float>()
    val swapOut = OrbitSprings.fastEffects<Float>()
    MotionContent(
        targetState = state,
        label = "route-footer",
        transitionSpec = { fadeIn(swapIn) togetherWith fadeOut(swapOut) using SizeTransform(clip = false) },
    ) { s, _ ->
        Box(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 14.dp)) {
            when (s) {
                RouteFooter.START -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton(if (simulateDefault) "Start (simulated)" else "Start", Modifier.weight(1f), singleLine = true) { onStart(simulateDefault) }
                    if (!simulateDefault) SecondaryButton("Simulate", singleLine = true) { onStart(true) }
                }
                RouteFooter.LOADING -> Row(
                    Modifier.minTouchHeight().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = colors.accent)
                    Spacer(Modifier.width(10.dp))
                    Text("Finding routes…", color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                RouteFooter.DIRECTIONS -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton("Directions", Modifier.weight(1f), singleLine = true) { vm.requestRoutes() }
                    SecondaryButton("Transit", singleLine = true) { vm.openTransit() }
                }
            }
        }
    }
}

/** What the route sheet's footer offers. */
internal enum class RouteFooter {
    START, LOADING, DIRECTIONS;

    companion object {
        /** Start and Simulate as soon as there are routes (even while others are still asked for). */
        fun of(hasRoutes: Boolean, loading: Boolean): RouteFooter = when {
            hasRoutes -> START
            loading -> LOADING
            else -> DIRECTIONS
        }
    }
}

/** The one chip that opens the mode's route options, with how many are on. */
@Composable
private fun OptionsChip(open: Boolean, count: Int, onClick: () -> Unit) {
    val c = LocalOrbitColors.current
    val shape = RoundedCornerShape(OrbitRadii.control)
    val label = if (count > 0) "Options · $count" else "Options"
    val turn by animateFloatAsState(if (open) 180f else 0f, OrbitSprings.fastSpatial(), label = "options-chevron")
    Box(
        Modifier
            .minTouchHeight()
            .clip(shape)
            .clickable(role = Role.Button, onClickLabel = if (open) "Hide route options" else "Show route options", onClick = onClick)
            .semantics {
                contentDescription = if (count > 0) "Route options, $count on" else "Route options"
                stateDescription = if (open) "Shown" else "Hidden"
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .clip(shape)
                .background(if (count > 0 || open) c.accent.copy(alpha = 0.16f) else c.inset)
                .border(1.dp, if (count > 0) c.accent.copy(alpha = 0.6f) else c.glassEdge, shape)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlyphIcon(Glyph.TUNE, if (count > 0) c.accentInk else c.text, 18.dp)
            Spacer(Modifier.width(6.dp))
            Text(label, color = if (count > 0) c.accentInk else c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Spacer(Modifier.width(4.dp))
            GlyphIcon(Glyph.CHEVRON_DOWN, c.muted, 16.dp, Modifier.graphicsLayer { rotationZ = turn })
        }
    }
}

/**
 * Car / 2-wheeler / Bicycle / Walk as one segmented row of equal tabs, each
 * with its name under its icon (a scooter and a bicycle icon alone were taken
 * for each other); the chosen one is filled.
 */
@Composable
private fun ModePicker(mode: TravelMode, onPick: (TravelMode) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    val shape = RoundedCornerShape(OrbitRadii.control)
    // The names grow with the font size only so far, so "2-wheeler" keeps to its tab on a 360 dp phone (ModeTabs).
    val labelSize = cappedSp(ModeTabs.LABEL_SP, ModeTabs.LABEL_SP_CAP)
    Row(
        modifier.fillMaxWidth().clip(shape).background(c.inset).padding(ModeTabs.ROW_PADDING_DP.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ModeTabs.GAP_DP.dp),
    ) {
        for (m in TravelMode.entries) {
            val on = m == mode
            val fill by animateColorAsState(if (on) c.accentFill else Color.Transparent, OrbitSprings.effects(), label = "mode-fill")
            Column(
                Modifier
                    .weight(1f)
                    .minTouchHeight()
                    .clip(RoundedCornerShape(11.dp))
                    .background(fill)
                    .selectable(selected = on, role = Role.Tab) { onPick(m) }
                    .padding(horizontal = ModeTabs.SIDE_PADDING_DP.dp, vertical = 4.dp)
                    .semantics { contentDescription = m.spokenLabel },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                ModeIcon(m, if (on) Color.White else c.text)
                Text(
                    m.tabLabel,
                    color = if (on) Color.White else c.text,
                    fontSize = labelSize,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Whether the route cards sit side by side (as drawn at the normal font size) or one above the other. */
internal object RouteCardRow {
    const val GAP_DP = 8

    /** A card's side padding. */
    private const val CARD_PADDING_DP = 12

    /** Room the longest time ("1 h 45 min" at 19 sp) needs on one line at the normal font size. */
    const val TIME_DP = 105f

    /** Below this font scale the cards always sit side by side, as designed. */
    const val STACK_FONT_SCALE = 1.3f

    /** Room for the text of each of [count] cards side by side on a screen [screenDp] wide. */
    fun textRoomDp(screenDp: Float, count: Int): Float =
        (screenDp - 2 * ModeTabs.SHEET_PADDING_DP - (count - 1) * GAP_DP) / count - 2 * CARD_PADDING_DP

    /** One card above the other: large text on a screen too narrow for the times side by side. */
    fun stacked(fontScale: Float, screenDp: Float, count: Int): Boolean =
        count > 1 && fontScale >= STACK_FONT_SCALE && textRoomDp(screenDp, count) < TIME_DP * fontScale
}

/** The mode selector's sizes, and whether its names fit a tab (a phone 360 dp wide is the narrowest kept in view). */
internal object ModeTabs {
    const val LABEL_SP = 11f

    /**
     * How far the tab names grow with the system font size (1 = no growth). With five tabs
     * (Car, EV, 2-wheeler, Bicycle, Walk) the widest, "2-wheeler", fills its share of a 360 dp
     * row at the base size, so the names hold their size rather than grow; the icon above and the
     * full spoken label carry the larger accessibility sizes.
     */
    const val LABEL_SP_CAP = 1.0f
    const val ROW_PADDING_DP = 3
    const val GAP_DP = 3
    const val SIDE_PADDING_DP = 2

    /** The route sheet's side padding on each side (RouteSheetBody's `pad`). */
    const val SHEET_PADDING_DP = 14

    /** A generous average width of a semibold Latin letter, in em ("2-wheeler" averages about 0.5). */
    private const val EM_PER_CHAR = 0.58f

    /** Room for a name in one of the four tabs on a screen [screenDp] wide. */
    fun textRoomDp(screenDp: Float): Float {
        val n = TravelMode.entries.size
        val row = screenDp - 2 * SHEET_PADDING_DP - 2 * ROW_PADDING_DP - (n - 1) * GAP_DP
        return row / n - 2 * SIDE_PADDING_DP
    }

    /** Estimated width of [label] at the largest size it is drawn ([LABEL_SP_CAP]). */
    fun labelDp(label: String): Float = label.length * EM_PER_CHAR * LABEL_SP * LABEL_SP_CAP
}

@Composable
private fun RouteCard(
    stats: RouteStats,
    tags: List<String>,
    via: String,
    selected: Boolean,
    compact: Boolean,
    units: Units,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fuelLine: String? = null,
    index: Int = 0,
    bestDurationS: Double = stats.durationS,
) {
    val c = LocalOrbitColors.current
    val shape = RoundedCornerShape(OrbitRadii.pill)
    // A number never wraps away from its unit ("1 h" / "45 min"); a long time takes a second line instead.
    val time = RouteCardLabel.keepUnits(units.duration(stats.durationS))
    val dist = RouteCardLabel.keepUnits(units.distance(stats.lengthM).toString())
    val label = RouteCardLabel.of(index, tags, stats.durationS - bestDurationS) { units.duration(it) }
    val facts = RouteCardLabel.facts(stats, fuelLine)
    // Same structure on every card (label, time, distance, facts), top-aligned,
    // so the cards line up whatever tags they carry.
    Column(
        modifier
            .clip(shape)
            .background(if (selected) c.accent.copy(alpha = 0.14f) else c.inset)
            .border(if (selected) 2.dp else 1.dp, if (selected) c.accent else c.glassEdge, shape)
            .clickable(onClick = onClick, role = Role.RadioButton)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .semantics {
                this.selected = selected
                contentDescription = RouteCardLabel.description(index, tags, stats.durationS - bestDurationS, { units.duration(it) }, time, dist, facts)
            },
    ) {
        // Two label lines on every card, so time and distance start at the same height.
        Text(
            label.first,
            color = if (selected || index == 0) c.accentInk else c.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            label.second,
            color = c.muted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            minLines = 1,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        Text(time, color = c.text, fontSize = if (compact || time.length > 6) 19.sp else 21.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(2.dp))
        Text(dist, color = c.muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (facts.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                stats.lights?.let { Fact(Glyph.LIGHTS, "$it", c.muted) }
                if (fuelLine == null) stats.tolls?.let { n -> Fact(Glyph.TOLL, if (n == 0) "0" else "$n", if (n > 0) c.warningInk else c.goodInk) }
                stats.cameras?.takeIf { it > 0 }?.let { Fact(Glyph.CAMERA, "$it", c.muted) }
            }
        }
        if (fuelLine != null) {
            Spacer(Modifier.height(4.dp))
            Text(fuelLine, color = c.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (!compact && via.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text("via $via", color = c.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The one-line label at the top of a route card. */
internal object RouteCardLabel {
    /**
     * Two short lines for the top of a route card (a third of the screen wide):
     * the first route is "Best route" over its other tags ("Fastest"); another
     * route shows its own first tag (or "Route 2", "Route 3") over how much
     * longer it takes than the best route ("+4 min"), else its next tag.
     */
    fun of(index: Int, tags: List<String>, extraS: Double, duration: (Double) -> String): Pair<String, String> {
        val own = tags.filter { it != RouteOptions.RECOMMENDED }
        if (index == 0) return "Best route" to own.joinToString(" · ")
        val primary = own.firstOrNull() ?: "Route ${index + 1}"
        val second = when {
            extraS >= 60 -> "+" + duration(extraS)
            own.size > 1 -> own.drop(1).joinToString(" · ")
            else -> ""
        }
        return primary to second
    }

    /**
     * What a route card says to a screen reader: its label as drawn ("Best route", "Route 2",
     * "4 min longer"), its other tags, then time, distance and [facts]
     * ("Route 2, 4 min longer, 31 min, 14 km, 3 traffic lights").
     */
    fun description(index: Int, tags: List<String>, extraS: Double, duration: (Double) -> String, time: String, dist: String, facts: List<String>): String {
        val own = tags.filter { it != RouteOptions.RECOMMENDED }
        val parts = ArrayList<String>()
        parts += if (index == 0) "Best route" else own.firstOrNull() ?: "Route ${index + 1}"
        if (index > 0 && extraS >= 60) parts += duration(extraS) + " longer"
        parts += own.filter { it !in parts }
        parts += time
        parts += dist
        parts += facts
        return parts.joinToString(", ") { it.replace(NBSP, ' ') }
    }

    private const val NBSP = '\u00A0'

    /** [s] with a no-break space between each number and the unit after it ("1 h 45 min", "12 km"). */
    fun keepUnits(s: String): String = s.replace(NUMBER_UNIT, "$1$NBSP")

    private val NUMBER_UNIT = Regex("(\\d) (?=\\p{L})")

    /** What a route card says to a screen reader after its time and distance: "1 toll", "3 traffic lights". */
    fun facts(stats: RouteStats, fuelLine: String?): List<String> = buildList {
        stats.lights?.let { add(if (it == 1) "1 traffic light" else "$it traffic lights") }
        // The fuel line already says how many tolls.
        if (fuelLine == null) stats.tolls?.let { add(if (it == 0) "no tolls" else if (it == 1) "1 toll" else "$it tolls") }
        stats.cameras?.takeIf { it > 0 }?.let { add(if (it == 1) "1 speed camera" else "$it speed cameras") }
        fuelLine?.let { add(it) }
    }
}

@Composable
private fun Fact(glyph: Glyph, value: String, tint: Color) {
    val c = LocalOrbitColors.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        GlyphIcon(glyph, tint, 14.dp)
        Spacer(Modifier.width(2.dp))
        Text(value, color = c.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * The current mode's route options as toggle chips (each on or off); on foot a
 * Shortest / Quietest pair, so screen readers get radio buttons in a group
 * there. Shortest shows as chosen only while no other walking option is on
 * (the shortest metric ignores them), so neither may be chosen.
 */
@Composable
private fun OptionChips(choice: TravelChoice, onSet: (RouteOption, Boolean) -> Unit) {
    val options = RouteOption.forMode(choice.mode)
    if (options.isEmpty()) return
    Spacer(Modifier.height(8.dp))
    val walk = choice.mode == TravelMode.WALK
    FlowRow(
        modifier = if (walk) Modifier.selectableGroup() else Modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (walk) {
            val quiet = RouteOption.WALK_QUIETEST in choice.options
            // Chosen only while the route is asked with the shortest metric; picking it switches off what overrides it.
            Chip("Shortest", TravelCosting.shortestApplies(choice), exclusive = true) {
                for (o in TravelCosting.blockingShortest(choice)) onSet(o, false)
            }
            Chip(RouteOption.WALK_QUIETEST.label, quiet, exclusive = true) { onSet(RouteOption.WALK_QUIETEST, true) }
        }
        for (o in options) {
            if (walk && o == RouteOption.WALK_QUIETEST) continue
            val on = o in choice.options
            Chip(o.label, on) { onSet(o, !on) }
        }
    }
}

/** A route option chip: a checkbox, or with [exclusive] a radio button of a [selectableGroup]. */
@Composable
private fun Chip(text: String, on: Boolean, exclusive: Boolean = false, onClick: () -> Unit) {
    val c = LocalOrbitColors.current
    val shape = RoundedCornerShape(OrbitRadii.control)
    // A 48 dp touch target around the drawn chip; the ripple stays on the chip.
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier
            .minTouchHeight()
            .then(
                if (exclusive) {
                    Modifier.selectable(selected = on, interactionSource = press, indication = null, role = Role.RadioButton, onClick = onClick)
                } else {
                    Modifier.toggleable(value = on, interactionSource = press, indication = null, role = Role.Checkbox, onValueChange = { onClick() })
                },
            )
            .semantics { contentDescription = text },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .clip(shape)
                .background(if (on) c.accent.copy(alpha = 0.22f) else c.inset)
                .border(1.dp, if (on) c.accent.copy(alpha = 0.8f) else c.glassEdge, shape)
                .indication(press, ripple())
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Text(text, color = if (on) c.accentInk else c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/** Small line pictogram per mode, drawn with paths like the other glyphs (no icon library). */
@Composable
private fun ModeIcon(mode: TravelMode, tint: Color) {
    Canvas(Modifier.size(22.dp)) {
        scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) { drawMode(mode, tint) }
    }
}

private fun DrawScope.drawMode(mode: TravelMode, c: Color) {
    val st = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun path(block: Path.() -> Unit) = drawPath(Path().apply(block), c, style = st)
    when (mode) {
        TravelMode.DRIVE -> {
            // Car seen from the side: body, cabin, two wheels.
            path { moveTo(3f, 15.5f); lineTo(3f, 12.5f); lineTo(6f, 11.5f); lineTo(8.5f, 7.5f); lineTo(15.5f, 7.5f); lineTo(18.5f, 11.5f); lineTo(21f, 12.5f); lineTo(21f, 15.5f) }
            path { moveTo(9.8f, 15.5f); lineTo(14.2f, 15.5f) }
            path { moveTo(6f, 11.5f); lineTo(18.5f, 11.5f) }
            drawCircle(c, 2.2f, Offset(7.5f, 16f), style = st)
            drawCircle(c, 2.2f, Offset(16.5f, 16f), style = st)
        }
        TravelMode.EV -> {
            // The same car, with a lightning bolt on the cabin: an electric car.
            path { moveTo(3f, 15.5f); lineTo(3f, 12.5f); lineTo(6f, 11.5f); lineTo(8.5f, 7.5f); lineTo(15.5f, 7.5f); lineTo(18.5f, 11.5f); lineTo(21f, 12.5f); lineTo(21f, 15.5f) }
            path { moveTo(6f, 11.5f); lineTo(18.5f, 11.5f) }
            drawCircle(c, 2.2f, Offset(7.5f, 16f), style = st)
            drawCircle(c, 2.2f, Offset(16.5f, 16f), style = st)
            path { moveTo(12.6f, 7.8f); lineTo(10.6f, 10.4f); lineTo(12f, 10.4f); lineTo(11.2f, 12.6f); lineTo(13.4f, 9.6f); lineTo(12f, 9.6f); lineTo(12.8f, 7.8f) }
        }
        TravelMode.TWO_WHEELER -> {
            // Scooter: two small wheels, footboard, steering column and seat.
            drawCircle(c, 2.6f, Offset(5.5f, 16.5f), style = st)
            drawCircle(c, 2.6f, Offset(18.5f, 16.5f), style = st)
            path { moveTo(8.5f, 16.5f); lineTo(14.5f, 16.5f); lineTo(16.5f, 7f); lineTo(19f, 7f) }
            path { moveTo(4f, 12.5f); lineTo(10f, 12.5f); lineTo(11f, 16.5f) }
        }
        TravelMode.BIKE -> {
            // Bicycle: two wheels, diamond frame, saddle and handlebar.
            drawCircle(c, 3.6f, Offset(5.5f, 15.5f), style = st)
            drawCircle(c, 3.6f, Offset(18.5f, 15.5f), style = st)
            path { moveTo(5.5f, 15.5f); lineTo(9.5f, 9f); lineTo(16f, 9f); lineTo(18.5f, 15.5f) }
            path { moveTo(5.5f, 15.5f); lineTo(12f, 15.5f); lineTo(16f, 9f) }
            path { moveTo(9.5f, 9f); lineTo(8.5f, 6.5f); moveTo(7f, 6.5f); lineTo(10f, 6.5f) }
            path { moveTo(16f, 9f); lineTo(15f, 6f); lineTo(17f, 6f) }
        }
        TravelMode.WALK -> {
            // Walking figure mid-stride.
            drawCircle(c, 1.9f, Offset(13f, 4.2f))
            path { moveTo(12.5f, 7.5f); lineTo(11f, 13.5f); lineTo(8f, 20f) }
            path { moveTo(11f, 13.5f); lineTo(14f, 16f); lineTo(15f, 20.5f) }
            path { moveTo(7.5f, 12f); lineTo(9.5f, 9f); lineTo(12.5f, 7.5f); lineTo(14.5f, 10.5f); lineTo(17f, 11.5f) }
        }
    }
}
