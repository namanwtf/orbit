package org.orbitmaps.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.Place
import org.orbitmaps.app.RoutingUi
import org.orbitmaps.app.Screen
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.map.MapController
import org.orbitmaps.app.nav.CameraModel
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.search.PlaceHit
import org.orbitmaps.app.search.PlaceIndex
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import kotlin.math.abs

/** Where the car sits on screen while following (fraction of the map height). */
private const val FOCAL_Y = 0.68f

@Composable
fun MainScreen(vm: AppViewModel, onRequestLocation: () -> Unit, onStartNavigation: (simulate: Boolean) -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val theme by vm.mapTheme.collectAsStateWithLifecycle()
    val region by vm.activeRegion.collectAsStateWithLifecycle()
    val location by vm.location.collectAsStateWithLifecycle()
    val routing by vm.routing.collectAsStateWithLifecycle()
    val nav by vm.nav.collectAsStateWithLifecycle()
    val units by vm.units.collectAsStateWithLifecycle()
    val saver by vm.batterySaver.collectAsStateWithLifecycle()
    val hasPermission by vm.hasPermission.collectAsStateWithLifecycle()
    val features by vm.routeFeatures.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()

    var controller by remember { mutableStateOf<MapController?>(null) }
    var following by remember { mutableStateOf(true) }
    val camBearing = remember { mutableFloatStateOf(0f) }
    val camPitch = remember { mutableFloatStateOf(0f) }
    val targetBearing = remember { mutableFloatStateOf(0f) }
    var simSpeed by remember { mutableIntStateOf(1) }
    val navActive by rememberUpdatedState(nav.active)

    Box(Modifier.fillMaxSize()) {
        MapHost(Modifier.fillMaxSize()) { c ->
            c.onCameraChanged = { b, p, _ ->
                camBearing.floatValue = b.toFloat()
                camPitch.floatValue = p.toFloat()
            }
            c.onUserGesture = { following = false }
            c.onCameraIdle = { center, _ -> vm.onMapCenter(center) }
            c.onLongPress = { p -> if (!navActive) vm.choose(Place("Dropped pin", null, p)) }
            controller = c
        }

        // ---- Map side effects ------------------------------------------------
        val c = controller
        LaunchedEffect(c, theme, region?.pack?.id, region?.pack?.version, settings.glyphsUrl) {
            c?.setStyle(theme, region?.file(PackKind.MAP), settings.glyphsUrl)
        }
        LaunchedEffect(c, region?.pack?.id) {
            val r = region ?: return@LaunchedEffect
            if (c != null && vm.location.value == null && !nav.active) c.fitBbox(r.pack.bbox)
        }
        LaunchedEffect(c, nav.active, saver) {
            // Frames only render when something moves; this caps the rate when it does.
            c?.setMaxFps(if (nav.active) (if (saver) 20 else 30) else (if (saver) 30 else 60))
        }
        LaunchedEffect(c, routing.routes, routing.selected, nav.active, nav.route) {
            if (c == null) return@LaunchedEffect
            val navRoute = nav.route
            if (nav.active && navRoute != null) c.setRoutes(listOf(navRoute), 0) else c.setRoutes(routing.routes, routing.selected)
        }
        LaunchedEffect(c, routing.destination) { c?.setDestination(routing.destination?.position) }
        LaunchedEffect(c, features, nav.active) { c?.setFeatures(if (nav.active) features else emptyList()) }
        LaunchedEffect(c, location, nav.active, following) {
            val loc = location
            if (c == null) return@LaunchedEffect
            if (nav.active && following) {
                c.setPuck(null, null)
            } else if (loc != null) {
                val moving = loc.hasBearing() && (!loc.hasSpeed() || loc.speed > 1.5f || nav.active)
                c.setPuck(LngLat(loc.longitude, loc.latitude), if (moving) loc.bearing.toDouble() else null)
            }
        }
        // First GPS fix: show where the user is (once; afterwards the map stays where they put it).
        var centeredOnFix by remember { mutableStateOf(false) }
        LaunchedEffect(c, location != null) {
            val loc = location
            if (c != null && loc != null && !centeredOnFix && !nav.active) {
                centeredOnFix = true
                c.flyTo(LngLat(loc.longitude, loc.latitude), 15.0, 900)
            }
        }
        LaunchedEffect(nav.active) {
            following = true
            if (!nav.active) {
                camPitch.floatValue = 0f
                val loc = vm.location.value
                if (loc != null) c?.flyTo(LngLat(loc.longitude, loc.latitude), 16.0)
            }
        }
        LaunchedEffect(c, nav.hud, following) {
            val hud = nav.hud ?: return@LaunchedEffect
            val route = nav.route ?: return@LaunchedEffect
            if (c == null || !nav.active || !following) return@LaunchedEffect
            val pose = CameraModel.target(route, hud.travelled, nav.speed, hud.distanceToNext)
            targetBearing.floatValue = pose.bearing.toFloat()
            c.follow(pose, nav.fixIntervalMs + 50, FOCAL_Y)
        }
        val density = LocalDensity.current
        LaunchedEffect(c, routing.routes) {
            if (c == null || routing.routes.isEmpty() || nav.active) return@LaunchedEffect
            val pts = routing.routes.flatMap { it.line }
            with(density) {
                c.fit(pts, intArrayOf(48.dp.roundToPx(), 150.dp.roundToPx(), 48.dp.roundToPx(), 330.dp.roundToPx()))
            }
        }

        if (nav.active) {
            // Car + compass ring at the follow camera's focal point.
            if (following && !nav.arrived) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val w = constraints.maxWidth
                    val h = constraints.maxHeight
                    val ringPx = with(density) { 150.dp.roundToPx() }
                    val carPx = with(density) { 44.dp.roundToPx() }
                    val carRotation = remember { derivedStateOf { angleDelta(camBearing.floatValue.toDouble(), targetBearing.floatValue.toDouble()).toFloat() } }
                    CompassRing(camBearing, camPitch, Modifier.offset { IntOffset(w / 2 - ringPx / 2, (h * FOCAL_Y).toInt() - ringPx / 2) })
                    val spritePx = with(density) { 64.dp.roundToPx() }
                    val drewSprite = settings.car3d &&
                        CarSprite(carRotation, camPitch, Modifier.offset { IntOffset(w / 2 - spritePx / 2, (h * FOCAL_Y).toInt() - spritePx / 2) })
                    if (!drewSprite) {
                        CarArrow(carRotation, camPitch, Modifier.offset { IntOffset(w / 2 - carPx / 2, (h * FOCAL_Y).toInt() - carPx / 2) })
                    }
                }
            }
            NavigationOverlay(
                vm = vm,
                units = units,
                following = following,
                simSpeed = simSpeed,
                onRecenter = { following = true },
                onSimSpeed = {
                    simSpeed = it
                    vm.setSimulationSpeed(it)
                },
            )
        } else {
            BrowseOverlay(
                vm = vm,
                routing = routing,
                units = units,
                hasRegion = region != null,
                hasPermission = hasPermission,
                bearing = camBearing,
                onRequestLocation = onRequestLocation,
                onLocate = {
                    val loc = vm.location.value
                    if (loc == null) {
                        if (!hasPermission) onRequestLocation()
                    } else {
                        c?.flyTo(LngLat(loc.longitude, loc.latitude), 16.0)
                    }
                },
                onNorth = { c?.northUp() },
                onStartNavigation = { sim ->
                    simSpeed = 1
                    vm.setSimulationSpeed(1)
                    onStartNavigation(sim)
                },
                simulateDefault = settings.simulate,
            )
        }

        val msg = message
        if (msg != null) {
            LaunchedEffect(msg) {
                kotlinx.coroutines.delay(3500)
                vm.dismissMessage()
            }
            Box(Modifier.fillMaxSize().systemBarsPadding().padding(bottom = 96.dp), contentAlignment = Alignment.BottomCenter) {
                AlertChip(msg, Color(0xF0111827))
            }
        }
    }
}

@Composable
private fun NavigationOverlay(
    vm: AppViewModel,
    units: Units,
    following: Boolean,
    simSpeed: Int,
    onRecenter: () -> Unit,
    onSimSpeed: (Int) -> Unit,
) {
    val nav by vm.nav.collectAsStateWithLifecycle()
    val routing by vm.routing.collectAsStateWithLifecycle()
    val colors = LocalOrbitColors.current
    val hud = nav.hud
    Column(
        Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        TurnCard(hud, units, nav.arrived, nav.recalculating || hud?.offRoute == true, routing.destination?.name)
        Spacer(Modifier.height(8.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val route = nav.route
            if (route != null) {
                ProgressRail(route.runs, route.length, hud?.fraction ?: 0f, Modifier.align(Alignment.CenterEnd))
            }
            val cam = nav.nextCamera
            if (cam != null && hud != null) {
                val d = units.distance(cam.at - hud.travelled)
                val limit = cam.feature.cameraLimit
                AlertChip("Speed camera in $d" + (limit?.let { " · $it" } ?: ""), colors.danger, Modifier.align(Alignment.TopStart))
            }
            val country by vm.country.collectAsStateWithLifecycle()
            SpeedBubble(nav.speed, units, hud?.speedLimit, RoadSigns.speedSign(country), Modifier.align(Alignment.BottomStart))
            if (!following) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 40.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(colors.accent)
                        .clickable(onClick = onRecenter)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .semantics { contentDescription = "Re-center on your position" },
                ) { Text("Re-center", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
            }
            Attribution(Modifier.align(Alignment.BottomCenter))
        }
        Spacer(Modifier.height(8.dp))
        TripPill(
            hud = hud,
            units = units,
            arrived = nav.arrived,
            muted = nav.muted,
            simulating = nav.simulating,
            simSpeed = simSpeed,
            onEnd = { if (nav.arrived) vm.finishArrival() else vm.stopNavigation() },
            onMute = vm::setMuted,
            onSimSpeed = onSimSpeed,
        )
    }
    val confirmEnd by vm.confirmEnd.collectAsStateWithLifecycle()
    if (confirmEnd && !nav.arrived) EndConfirm(onEnd = vm::stopNavigation, onKeepGoing = vm::keepNavigating)
}

/** "End navigation?" after Back during a trip: guidance never ends on one stray gesture. */
@Composable
private fun EndConfirm(onEnd: () -> Unit, onKeepGoing: () -> Unit) {
    val colors = LocalOrbitColors.current
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x66000000))
            .clickable(onClick = onKeepGoing),
        contentAlignment = Alignment.Center,
    ) {
        // Taps on the card itself must not reach the scrim behind it.
        val swallow = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        Panel(Modifier.padding(24.dp).widthIn(max = 360.dp).clickable(swallow, indication = null) {}) {
            Column(Modifier.padding(18.dp)) {
                Text("End navigation?", color = colors.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text("Guidance stops and the route is cleared. The destination stays on the map.", color = colors.muted, fontSize = 14.sp)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Keep going", Modifier.weight(1f), onClick = onKeepGoing)
                    DangerButton("End", Modifier.weight(1f), onClick = onEnd)
                }
            }
        }
    }
}

@Composable
private fun BrowseOverlay(
    vm: AppViewModel,
    routing: RoutingUi,
    units: Units,
    hasRegion: Boolean,
    hasPermission: Boolean,
    bearing: androidx.compose.runtime.State<Float>,
    onRequestLocation: () -> Unit,
    onLocate: () -> Unit,
    onNorth: () -> Unit,
    onStartNavigation: (Boolean) -> Unit,
    simulateDefault: Boolean,
) {
    val colors = LocalOrbitColors.current
    val query by vm.query.collectAsStateWithLifecycle()
    val results by vm.results.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            SearchBar(query, vm::setQuery, onFocus = { vm.preloadSearch() }, enabled = hasRegion)
            if (results.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                SearchResults(results, units) { hit -> vm.choose(Place(hit.name, hit.kind, LngLat(hit.lon, hit.lat))) }
            } else if (query.length >= 2 && hasRegion) {
                Spacer(Modifier.height(6.dp))
                Panel { Text("No matches in this region", color = colors.muted, modifier = Modifier.padding(14.dp)) }
            }
            if (!hasPermission) {
                Spacer(Modifier.height(8.dp))
                Panel(Modifier.clickable(onClick = onRequestLocation)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        GlyphIcon(Glyph.LOCATE, colors.accent)
                        Spacer(Modifier.width(10.dp))
                        Text("Allow location to see where you are. GPS only, never shared.", color = colors.text, fontSize = 14.sp)
                    }
                }
            }
        }
        // Read the camera bearing only where it is drawn: panning the map must not recompose the screen.
        val rotated by remember { derivedStateOf { abs(bearing.value) > 1f } }
        if (results.isEmpty()) {
            Column(
                Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MapButton(Glyph.PACKS, "Offline regions") { vm.show(Screen.PACKS) }
                MapButton(Glyph.SETTINGS, "Settings") { vm.show(Screen.SETTINGS) }
                MapButton(Glyph.LOCATE, "Show my position", onClick = onLocate)
                if (rotated) {
                    RoundButton(onClick = onNorth, background = colors.panel, description = "Point the map north") {
                        Text("N", color = colors.danger, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.graphicsLayer { rotationZ = -bearing.value })
                    }
                }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp)) {
            if (!hasRegion) {
                Panel {
                    Column(Modifier.padding(16.dp)) {
                        Text("Download a region to start", color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Orbit works offline: the map, search and road alerts of a region are stored on your phone.",
                            color = colors.muted, fontSize = 14.sp,
                        )
                        Spacer(Modifier.height(10.dp))
                        PrimaryButton("Choose a region") { vm.show(Screen.PACKS) }
                    }
                }
            } else if (routing.destination != null) {
                RouteSheet(vm, routing, units, onStartNavigation, simulateDefault)
            }
            Attribution(Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun RouteSheet(vm: AppViewModel, routing: RoutingUi, units: Units, onStart: (Boolean) -> Unit, simulateDefault: Boolean) {
    val colors = LocalOrbitColors.current
    val dest = routing.destination ?: return
    Panel {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(dest.name, color = colors.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val kind = dest.kind?.let { PlaceIndex.KIND_LABEL[it] ?: it.replaceFirstChar(Char::uppercase) }
                    val dist = vm.distanceTo(dest.position)?.let { units.distance(it).toString() }
                    Text(listOfNotNull(kind, dist).joinToString(" · "), color = colors.muted, fontSize = 14.sp)
                }
                RoundButton(onClick = vm::clearDestination, background = colors.line, description = "Close", size = 40.dp) {
                    GlyphIcon(Glyph.CLOSE, colors.text, 20.dp)
                }
            }
            Spacer(Modifier.height(10.dp))
            when {
                routing.loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = colors.accent)
                    Spacer(Modifier.width(10.dp))
                    Text("Finding routes…", color = colors.muted)
                }
                routing.routes.isNotEmpty() -> {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        routing.routes.forEachIndexed { i, r ->
                            val selected = i == routing.selected
                            Column(
                                Modifier
                                    .widthIn(min = 132.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (selected) colors.accent.copy(alpha = 0.18f) else colors.line)
                                    .border(if (selected) 2.dp else 0.dp, if (selected) colors.accent else Color.Transparent, RoundedCornerShape(14.dp))
                                    .clickable { vm.selectRoute(i) }
                                    .padding(10.dp),
                            ) {
                                Text(units.duration(r.duration), color = colors.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                Text(units.distance(r.length).toString(), color = colors.muted, fontSize = 14.sp)
                                val tags = routing.tags.getOrNull(i).orEmpty()
                                if (tags.isNotEmpty()) Text(tags.joinToString(" · "), color = colors.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                if (r.via.isNotBlank()) Text("via ${r.via}", color = colors.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PrimaryButton(if (simulateDefault) "Start (simulated)" else "Start", Modifier.weight(1f)) { onStart(simulateDefault) }
                        if (!simulateDefault) SecondaryButton("Simulate") { onStart(true) }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("Route colors show expected speed (limits and road type), not live traffic.", color = colors.muted, fontSize = 12.sp)
                }
                else -> {
                    if (vm.location.value == null) {
                        Text("No GPS fix yet: routes start from the map centre.", color = colors.muted, fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                    }
                    routing.error?.let {
                        Text(it, color = colors.danger, fontSize = 14.sp)
                        Spacer(Modifier.height(8.dp))
                    }
                    PrimaryButton("Directions") { vm.requestRoutes() }
                }
            }
        }
    }
}

@Composable
private fun SearchBar(query: String, onQuery: (String) -> Unit, onFocus: () -> Unit, enabled: Boolean) {
    val colors = LocalOrbitColors.current
    val focus = LocalFocusManager.current
    Panel {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(Glyph.SEARCH, colors.muted)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text(if (enabled) "Search places offline" else "Search needs a downloaded region", color = colors.muted, fontSize = 17.sp)
                BasicTextField(
                    value = query,
                    onValueChange = onQuery,
                    enabled = enabled,
                    singleLine = true,
                    textStyle = TextStyle(color = colors.text, fontSize = 17.sp),
                    cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { if (it.isFocused) onFocus() }
                        .semantics { contentDescription = "Search places" },
                )
            }
            if (query.isNotEmpty()) {
                Box(Modifier.clip(RoundedCornerShape(12.dp)).clickable { onQuery(""); focus.clearFocus() }.padding(4.dp)) {
                    GlyphIcon(Glyph.CLOSE, colors.muted, 20.dp)
                }
            }
        }
    }
}

@Composable
private fun SearchResults(results: List<PlaceHit>, units: Units, onPick: (PlaceHit) -> Unit) {
    val colors = LocalOrbitColors.current
    val focus = LocalFocusManager.current
    Panel {
        Column(Modifier.padding(vertical = 4.dp)) {
            for (hit in results) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            focus.clearFocus()
                            onPick(hit)
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(hit.name, color = colors.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(PlaceIndex.KIND_LABEL[hit.kind] ?: hit.kind, color = colors.muted, fontSize = 13.sp)
                    }
                    Text(units.distance(hit.distanceM).toString(), color = colors.muted, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val colors = LocalOrbitColors.current
    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.panel)
            .border(1.dp, colors.line, RoundedCornerShape(18.dp)),
    ) { content() }
}

@Composable
private fun MapButton(glyph: Glyph, description: String, onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    Box(
        Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.panel)
            .border(1.dp, colors.line, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { GlyphIcon(glyph, colors.text) }
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    Box(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(colors.accent)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun SecondaryButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    Box(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(colors.line)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun DangerButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    Box(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(colors.danger)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
}

/** OpenStreetMap credit, required by the ODbL and always visible on the map. */
@Composable
fun Attribution(modifier: Modifier = Modifier) {
    val colors = LocalOrbitColors.current
    Text(
        "© OpenStreetMap contributors · OpenMapTiles",
        color = colors.muted,
        fontSize = 10.sp,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(colors.panel.copy(alpha = 0.6f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
