package org.orbitmaps.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.Place
import org.orbitmaps.app.RoutingUi
import org.orbitmaps.app.Screen
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.lanes.LaneDrawing
import org.orbitmaps.app.lanes.LaneView
import org.orbitmaps.app.map.Basemap
import org.orbitmaps.app.map.Flyovers
import org.orbitmaps.app.map.FollowHandover
import org.orbitmaps.app.map.FrameCap
import org.orbitmaps.app.map.MapController
import org.orbitmaps.app.map.MapGate
import org.orbitmaps.app.map.MapGesture
import org.orbitmaps.app.map.MapPuck
import org.orbitmaps.app.map.MapStack
import org.orbitmaps.app.map.OrbitStyle
import org.orbitmaps.app.map.StackSource
import org.orbitmaps.app.map.setCrowFly
import org.orbitmaps.app.map.setStopsAndPin
import org.orbitmaps.app.map.setParkedCar
import org.orbitmaps.app.map.setSavedPlaces
import org.orbitmaps.app.map.setTrackSegments
import org.orbitmaps.app.tracks.RecordState
import org.orbitmaps.app.location.LocationAccess
import org.orbitmaps.app.location.LocationAccessText
import org.orbitmaps.app.nav.CameraModel
import org.orbitmaps.app.nav.CarScale
import org.orbitmaps.app.nav.CrowFly
import org.orbitmaps.app.nav.FollowCamera
import org.orbitmaps.app.nav.Overview
import org.orbitmaps.app.nav.Puck
import org.orbitmaps.app.nav.PuckLook
import org.orbitmaps.app.places.PlaceCard
import org.orbitmaps.app.places.PlacesData
import org.orbitmaps.app.places.toPlace
import org.orbitmaps.app.search.PlaceHit
import org.orbitmaps.app.search.categories.CategoryPanel
import org.orbitmaps.app.search.categories.CategoryPinsText
import org.orbitmaps.app.search.categories.ViewBox
import org.orbitmaps.app.ui.regions.DriveCoverageHost
import org.orbitmaps.app.ui.regions.RegionBannerHost
import org.orbitmaps.app.ui.update.UpdateBannerHost
import org.orbitmaps.app.ui.theme.LocalFrost
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import org.orbitmaps.app.ui.theme.LocalReduceMotion
import org.orbitmaps.app.ui.theme.OrbitSprings
import org.orbitmaps.app.ui.theme.ReduceMotion
import org.orbitmaps.app.ui.transit.TransitMapLayer
import org.orbitmaps.app.ui.transit.TransitScreen
import kotlin.coroutines.resume
import kotlin.math.abs

/** Where the car sits on screen while following (fraction of the map height). */
private const val FOCAL_Y = 0.68f

/** Room the "No GPS yet" bar leaves at its right: the 48 dp map buttons and a 12 dp gap. */
private val NO_GPS_BAR_END = 60.dp

/** The longest the route fit waits for the bottom sheet to settle. */
private const val SHEET_SETTLE_MS = 900L

@Composable
fun MainScreen(vm: AppViewModel, onRequestLocation: () -> Unit, onStartNavigation: (simulate: Boolean) -> Unit, themeHold: ThemeHold = remember { ThemeHold() }) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val theme by vm.mapTheme.collectAsStateWithLifecycle()
    val region by vm.activeRegion.collectAsStateWithLifecycle()
    val basemap by vm.basemap.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    val location by vm.location.collectAsStateWithLifecycle()
    // No fix for a minute or more (indoors): the browse dot is drawn grey (location/PositionAge).
    val positionStale by vm.positionStale.collectAsStateWithLifecycle()
    val routing by vm.routing.collectAsStateWithLifecycle()
    val nav by vm.nav.collectAsStateWithLifecycle()
    // Free drive (drive/): driving with no destination; its own HUD over the same map.
    val drive by vm.freeDrive.ui.collectAsStateWithLifecycle()
    val driveActive by rememberUpdatedState(drive.active)
    // Shrunk into the floating mini-map window (Picture-in-Picture): draw only the map and a small
    // next-turn chip, never the full HUD/search/sheets (ui/PipPolicy). Only true while guiding.
    val inPip by vm.inPip.collectAsStateWithLifecycle()
    val compact = PipPolicy.compact(inPip, navigating = nav.active && !nav.arrived)
    val units by vm.units.collectAsStateWithLifecycle()
    val saver by vm.batterySaver.collectAsStateWithLifecycle()
    val buildings3d by vm.buildings3d.collectAsStateWithLifecycle()
    // The raised 3D car, off in battery saver (map/Car3d): the follow-point sprite and the free-look car.
    val car3d by vm.car3dEffective.collectAsStateWithLifecycle()
    val hasPermission by vm.hasPermission.collectAsStateWithLifecycle()
    val features by vm.routeFeatures.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val messageNote by vm.messageNote.collectAsStateWithLifecycle()
    val networkFocus by vm.networkFocus.collectAsStateWithLifecycle()
    val transit by vm.transit.ui.collectAsStateWithLifecycle()
    val card by vm.savedPlaces.card.collectAsStateWithLifecycle()
    val placesPage by vm.savedPlaces.page.collectAsStateWithLifecycle()
    val tracksPage by vm.tracks.page.collectAsStateWithLifecycle()
    val recordState by vm.tracks.recording.collectAsStateWithLifecycle()
    val cats by vm.categories.ui.collectAsStateWithLifecycle()
    // "Remove animations": camera moves land in one step (ReduceMotion).
    val still = LocalReduceMotion.current

    var controller by remember { mutableStateOf<MapController?>(null) }
    // The day/night switch (ui/ThemeHold): the theme last sent to the map, the one it has loaded,
    // and a count of holds started (each one gets its own release with its own cap).
    var styledTheme by remember { mutableStateOf<org.orbitmaps.app.map.MapTheme?>(null) }
    var loadedTheme by remember { mutableStateOf<org.orbitmaps.app.map.MapTheme?>(null) }
    var holdCount by remember { mutableIntStateOf(0) }
    // A hold never outlives the screen that releases it.
    androidx.compose.runtime.DisposableEffect(themeHold) { onDispose { themeHold.held = null } }
    /** Online map tiles still loading (MapController.onLoadingChanged); never true offline. */
    val tilesLoading = remember { mutableStateOf(false) }
    /** The sources the map really draws for its view (MapController.onStackChanged); null before its first style. */
    val mapStack = remember { mutableStateOf<MapStack?>(null) }
    var following by remember { mutableStateOf(true) }
    /** The user dragged the map at least once: a late first GPS fix no longer moves it (ui/FirstFix). */
    var userMovedMap by remember { mutableStateOf(false) }
    var overview by remember { mutableStateOf(false) }
    // The map held north-up while following (the compass was tapped); normally heading-up. A plain
    // UI flag read in the follow move below — it never touches the follow camera's own state.
    var northUp by remember { mutableStateOf(false) }
    /** The overview's count back to following (nav/Overview): when it opened, pinned or not. */
    var overviewTimer by remember { mutableStateOf(Overview.open(0L)) }
    var overviewLeft by remember { mutableStateOf<Int?>(Overview.SECONDS) }
    val camBearing = remember { mutableFloatStateOf(0f) }
    val camPitch = remember { mutableFloatStateOf(0f) }
    // The live map zoom (MapController.onCameraChanged): the car sprite is sized from it
    // so it sits on the road at its real footprint (nav/CarScale), never a fixed dp.
    val camZoom = remember { mutableFloatStateOf(16f) }
    val targetBearing = remember { mutableFloatStateOf(0f) }
    // How far down the screen the puck sits (fraction of map height): the same value feeds the
    // map's camera padding and the on-screen car, so the two stay locked. Derived from the HUD's
    // free map band (nav/CameraModel.focalY) and quantised, so it shifts only when a HUD panel
    // appears or resizes — never per frame. Seeds at the bottom-third default until a frame is measured.
    val focalY = remember { mutableFloatStateOf(FOCAL_Y) }
    var simSpeed by remember { mutableIntStateOf(1) }
    val navActive by rememberUpdatedState(nav.active)
    val hudGeometry = remember { HudGeometry() }
    // Free drive's panels as laid out, for the map's names to keep off them (ui/DriveKeepOut).
    val drivePanels = remember { DrivePanels() }
    /** The follow camera's last move: none while the car is held at a stop. */
    val followCamera = remember { FollowCamera() }
    /** The follow camera and car between fixes, frame by frame along the route (nav/FollowGlide). */
    val glide = remember { FollowGlideDriver() }
    /** The bearing the glide last put the camera at, NaN when it does not drive the camera: the car turns against it. */
    val glideCamBearing = remember { mutableFloatStateOf(Float.NaN) }
    /** Top of the route sheet in root px, for fitting the route options above it. */
    val sheetTop = remember { floatArrayOf(Float.NaN) }
    /** The browse map's bottom sheet (place card, route preview): the route fit waits for it to settle. */
    val sheet = remember { SheetState() }
    /** When the route options are fitted (again) above that sheet. */
    val routeFit = remember { RoutePreviewFit() }

    // Frosted browse panels blur a still copy of the map (see MapBackdrop).
    val backdrop = remember { MapBackdrop() }
    val captureRequests = remember { MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST) }

    // A tap on the compass (ui/NavHud CompassButton, by the car): swing the map north-up, or back
    // to heading-up, in one eased move. While following it toggles the north-up hold and keeps
    // following; the immediate ease means it does not wait for the next fix. The decision is pure
    // (ui/CompassReset); the move keeps the centre, zoom and tilt (MapController.bearingTo).
    val onCompass: () -> Unit = {
        val m = controller
        if (m != null) {
            val action = CompassReset.onTap(
                currentBearingDeg = camBearing.floatValue.toDouble(),
                courseDeg = targetBearing.floatValue.toDouble(),
                following = following,
                northUpMode = northUp,
                driving = (nav.active && !nav.arrived) || drive.active,
            )
            northUp = action.northUpMode
            // Gliding, the glide turns the camera (an ease of its own would be cut off by its next frame,
            // and the car would be turned against a stale bearing); otherwise one eased move.
            val glided = following && nav.active && !nav.arrived && !still && glide.northUp(action.northUpMode, nav.mode)
            if (!glided) action.easeToBearingDeg?.let { m.bearingTo(it, animated = !still) }
        }
    }

    // Where a drag let go of follow while driving: the free-look car stays on that spot until the next fix (map/MapPuck.held).
    var freeLookHold by remember { mutableStateOf<MapPuck.Hold?>(null) }
    // The follow camera has come back to the car since it last let go (map/FollowHandover): only then is the
    // following car drawn at the focal point; until then the map car marks the position.
    val followSettled = remember { mutableStateOf(true) }
    // The map puck for the current state (map/MapPuck.decide), the drive's free-look car held where a drag left it.
    fun mapPuck(): MapPuck? {
        val loc = location
        val moving = loc != null && loc.hasBearing() && (!loc.hasSpeed() || loc.speed > 1.5f || nav.active)
        val puck = MapPuck.decide(
            navActive = nav.active,
            following = FollowHandover.focalCar(following, followSettled.value),
            arrived = nav.arrived,
            route = nav.route,
            hud = nav.hud,
            speedMps = nav.speed,
            browsePosition = loc?.let { LngLat(it.longitude, it.latitude) },
            browseCourse = if (moving && loc != null) loc.bearing.toDouble() else null,
            // A rough position (the network's, a weak fix) is drawn with its accuracy circle (map/MapPuck.ring).
            browseAccuracyM = loc?.takeIf { it.hasAccuracy() }?.accuracy?.toDouble(),
            // Looking around while driving keeps a car (not the blue arrow) at the shown position.
            car = MapPuck.wantsCar(car3d, if (drive.active) Puck.CAR else nav.mode.puck),
            freeDriveActive = drive.active,
            freeDrivePosition = drive.shown?.position,
            freeDriveHeading = drive.puckHeading,
            freeDriveLost = drive.gpsLost,
            // Panned away while the GPS signal is lost: keep the car dimmed (map/MapPuck.navigating), as
            // the follow overlay does, rather than letting it read full-strength.
            navLost = !nav.simulating && (nav.gpsLost || nav.locationOff),
            browseStale = positionStale,
        )
        return MapPuck.held(puck, freeLookHold, if (nav.active) nav.hud else drive.shown)
    }
    // While the focal-point car is drawn, the map's names keep off it, its compass ring and the drive
    // screen's panels (map/LabelKeepOut, ui/DriveKeepOut): written with the puck, once per fix at most.
    fun keepOut(m: MapController): org.orbitmaps.app.map.LabelKeepOut.At? {
        val car = MapPuck.focalCar(
            navActive = nav.active,
            following = FollowHandover.focalCar(following, followSettled.value),
            arrived = nav.arrived,
            route = nav.route,
            hud = nav.hud,
            speedMps = nav.speed,
            freeDriveActive = drive.active,
            freeDrivePosition = drive.shown?.position,
        ) ?: return null
        val w = m.view.width.toFloat()
        val h = m.view.height.toFloat()
        val panels = if (compact) emptyList() else if (nav.active) DriveKeepOut.hudPanels(hudGeometry) else drivePanels.all()
        // Where the car is drawn by the next fix: the ring's box covers its way there.
        val travel = org.orbitmaps.app.map.LabelKeepOut.travel(
            speedMps = if (nav.active) nav.speed else drive.speedMps,
            aheadS = DriveKeepOut.aheadS(nav.active, still, nav.fixIntervalMs, drive.fixIntervalMs),
            courseDeg = if (nav.active) targetBearing.floatValue.toDouble() else drive.puckHeading,
            cameraBearingDeg = camBearing.floatValue.toDouble(),
            pitchDeg = camPitch.floatValue.toDouble(),
            zoom = camZoom.floatValue.toDouble(),
            latDeg = car.lat,
        )
        return DriveKeepOut.of(
            car, camPitch.floatValue.toDouble(), w / 2, org.orbitmaps.app.map.FollowFocus.px(focalY.floatValue, h.toInt()).toFloat(),
            w, h, panels, m.view.resources.displayMetrics.density, travelDp = travel,
        )
    }

    Box(Modifier.fillMaxSize()) {
        MapHost(Modifier.fillMaxSize()) { c ->
            c.onCameraChanged = { b, p, z ->
                camBearing.floatValue = b.toFloat()
                camPitch.floatValue = p.toFloat()
                camZoom.floatValue = z.toFloat()
                // The copy under the panels no longer matches: fade to the plain fill until the map rests.
                backdrop.live = false
            }
            c.onUserGesture = { kind, zoom ->
                if (kind == MapGesture.PAN) {
                    userMovedMap = true
                    // A network position Orbit gets by itself no longer moves the map (location/NetworkAuto.focuses).
                    vm.networkAuto.panned()
                    // A drag began (the map has not moved yet): leave follow (and the overview) for
                    // free look. While driving, the car goes down on the map at once, exactly where the
                    // following car was drawn, so it stays on its spot on the road under the finger. With the
                    // camera still on its way back (map/FollowHandover) the map car already marks the position.
                    if (FollowHandover.focalCar(following, followSettled.value) && ((nav.active && !nav.arrived) || drive.active)) {
                        freeLookHold = c.freeLookStart?.let { MapPuck.Hold(it, targetBearing.floatValue.toDouble(), if (nav.active) nav.hud else drive.shown) }
                        following = false
                        c.setPuck(mapPuck())
                    }
                    following = false
                    overview = false
                    // A fresh follow starts heading-up again.
                    northUp = false
                } else if (following) {
                    // A pinch-zoom or two-finger tilt that kept the centre in place: stay following
                    // (the car overlay stays, no blue-arrow puck), and keep the zoom the user set
                    // instead of letting the speed-based follow snap it back.
                    followCamera.onUserZoom(zoom)
                }
            }
            c.onCameraIdle = { center, zoom ->
                vm.onMapCamera(center, zoom)
                captureRequests.tryEmit(Unit)
                // The category pins follow the view at rest (search/categories/CategoryPins; browsing only).
                if (!navActive && !driveActive) c.visibleBounds()?.let { b -> vm.categoryPins.onView(ViewBox(b.west, b.south, b.east, b.north, center)) }
            }
            c.onLoadingChanged = {
                tilesLoading.value = it
                vm.setMapOnlineDrawing(mapStack.value?.online == true, it)
            }
            c.onStackChanged = {
                mapStack.value = it
                vm.setMapOnlineDrawing(it.online, tilesLoading.value)
            }
            c.onLongPress = { p -> if (!navActive && !driveActive) vm.dropPin(p) }
            // Tap a POI, labelled place or named building on the browse map to open its card (like a
            // search result); scoped to browsing so it never fights the drive UI. An empty-map tap hits
            // nothing and the handler leaves it alone. The map controller resolves the hit (map/MapFeatureTap).
            c.onPlaceTap = { place -> if (!navActive && !driveActive) vm.showTappedPlace(place) }
            // Route preview: a tap on an alternative route's line picks it, as its card below does (the cards
            // follow the same selection). Checked before the place tap, so a line over a POI picks the route.
            c.onRouteTap = { i -> if (!navActive && !driveActive) vm.selectRoute(i) }
            // A category pin opens its place card, as a row of the nearby list did; the zoom stays, so Back finds the pins as they were.
            c.onCategoryPinTap = { i, at ->
                if (!navActive && !driveActive) vm.categoryPins.placeAt(i, at)?.let { vm.showPlace(it.toPlace(), fly = true, zoom = c.zoom) }
            }
            c.onStyleLoaded = { t -> loadedTheme = t }
            controller = c
        }

        // ---- Map side effects ------------------------------------------------
        val c = controller
        // The downloaded region under the camera (offline), else the online world map (map/Basemap).
        // The user's glyph server, or none in Private mode (OnlineAccess.userGlyphs): turning Private mode on restyles.
        val glyphsUrl = org.orbitmaps.app.settings.OnlineAccess.userGlyphs(settings)
        // The chosen map style (Settings › Map › Map style): a recoloured look restyles the map.
        val look = org.orbitmaps.app.map.MapLooks.byId(settings.mapLook)
        LaunchedEffect(c, theme, basemap.key, glyphsUrl, look) {
            if (c == null) return@LaunchedEffect
            val from = styledTheme
            // A day/night switch over the visible map: the panels keep their old look until the new
            // style has loaded, so panels and map switch together (ui/ThemeHold). The map is never covered.
            if (from != null && ThemeSwitch.holds(from, theme, c.styleReady, mapOnScreen = vm.screen.value == Screen.MAP && !compact)) {
                themeHold.held = ThemeSwitch.heldFor(from, themeHold.held)
                holdCount++
            }
            // Cleared before the request (MapLibre can load a style before setStyle returns), and
            // kept when the request keeps the style: a region or tiles change reloads nothing, so
            // no load reports back, and a null here would stop the backdrop copy for good.
            val shown = loadedTheme
            loadedTheme = null
            styledTheme = theme
            val reloads = c.setStyle(theme, basemap, glyphsUrl, look)
            loadedTheme = ThemeSwitch.loadedAfterRequest(shown, reloads, reported = loadedTheme)
        }
        // The release: as soon as the map has loaded the wanted style, or after the cap. Keyed only on
        // the hold count, so nothing but a newer hold (which brings its own cap) restarts the wait.
        LaunchedEffect(holdCount) {
            if (themeHold.held == null) return@LaunchedEffect
            ThemeSwitch.awaitRelease(snapshotFlow { styledTheme to loadedTheme })
            themeHold.held = null
        }
        LaunchedEffect(c, region?.pack?.id) {
            val r = region ?: return@LaunchedEffect
            // Not over a place opened from a link (its region may just have been switched to).
            if (c != null && vm.location.value == null && !nav.active && card?.fly != true) c.fitBbox(r.pack.bbox)
        }
        LaunchedEffect(c, nav.active, nav.mode, drive.active, saver, compact) {
            // Frames only render when something moves; this caps the rate when it does (lower on foot and by bike).
            // In the tiny mini-map window a 30 fps cap is plenty and keeps the battery sane. A free drive
            // follows the car like a car trip and gets its cap, not browsing's 60 (map/FrameCap).
            c?.setMaxFps(FrameCap.maxFps(nav.active, nav.mode, drive.active, compact, saver))
        }
        LaunchedEffect(c, routing.routes, routing.selected, nav.active, nav.route) {
            if (c == null) return@LaunchedEffect
            val navRoute = nav.route
            if (nav.active && navRoute != null) c.setRoutes(listOf(navRoute), 0) else c.setRoutes(routing.routes, routing.selected)
        }
        // The pin: the route's destination, else the place whose card is open.
        LaunchedEffect(c, routing.destination, card) { c?.setDestination(routing.destination?.position ?: card?.place?.position) }
        FlyToCard(card, ready = c != null) { place, zoom ->
            c?.let { m -> m.flyTo(place.position, zoom?.coerceIn(3.0, 18.0) ?: maxOf(m.zoom, 15.0), ReduceMotion.cameraMs(600, still)) }
        }
        LaunchedEffect(c, features, nav.active) { c?.setFeatures(if (nav.active) features else emptyList()) }
        val parkedCar by vm.tripSafety.parked.collectAsStateWithLifecycle()
        LaunchedEffect(c, parkedCar, nav.active) { c?.setParkedCar(if (nav.active) null else parkedCar) }
        // Saved places (Home, Work, starred) as pins on the map (map/SavedPins): hidden while
        // navigating so they never clutter the route, and drawn only when some are saved.
        val savedPlaces by vm.savedPlaces.data.collectAsStateWithLifecycle()
        LaunchedEffect(c, savedPlaces.saved, savedPlaces.lists, nav.active) {
            c?.setSavedPlaces(if (nav.active) PlacesData() else savedPlaces)
        }
        // The picked category chip's places as pins (ui/CategoryPinsUi): browsing only.
        CategoryPinsEffect(c, vm, routeShown = routing.destination != null, navigating = nav.active, driving = drive.active, still = still)
        // A recorded or imported track as a calm line on the map (map/TrackLine): the live
        // recording while recording, else the track the user chose to show; hidden while
        // navigating, and cleared (empty, no layer work) when nothing is shown.
        val tracksData by vm.tracks.data.collectAsStateWithLifecycle()
        val shownTrackId by vm.tracks.shownId.collectAsStateWithLifecycle()
        val trackRecording by vm.tracks.recording.collectAsStateWithLifecycle()
        // A diary trip shown from Trips (in memory only, trip/TripKeeper.shownTrip), when no track is.
        val shownTrip by vm.trips.shownTrip.collectAsStateWithLifecycle()
        val trackLine = remember(tracksData, shownTrackId, trackRecording, nav.active, shownTrip) {
            when {
                nav.active -> null
                trackRecording != null -> trackRecording?.points?.let { org.orbitmaps.app.tracks.TrackSegments.lines(it) }
                else -> (tracksData.tracks.firstOrNull { it.id == shownTrackId } ?: shownTrip)?.segments
            }
        }
        LaunchedEffect(shownTrackId) { if (shownTrackId != null) vm.trips.hideFromMap() }
        LaunchedEffect(c, shownTrip) {
            if (c == null || nav.active || trackRecording != null) return@LaunchedEffect
            shownTrip?.bounds?.let { c.fitBbox(it) }
        }
        LaunchedEffect(c, trackLine) { c?.setTrackSegments(trackLine) }
        // Frame the track once when it is first chosen to show (not while recording or navigating).
        LaunchedEffect(c, shownTrackId) {
            if (c == null || nav.active || trackRecording != null) return@LaunchedEffect
            tracksData.tracks.firstOrNull { it.id == shownTrackId }?.bounds?.let { c.fitBbox(it) }
        }
        // Lane view (lanes/LaneView): the next maneuver's lanes, arrows and signboard on the map from
        // zoom 16, set when the route or the shown maneuver changes (never per frame); only the sign
        // in battery saver. Decorative: the turn card's lane strip and the voice stay the source.
        // Lanes a car may not use (the pack's lane_closed rows) get a red ✕ and are never in the route colour.
        val laneClosures by vm.laneClosures.collectAsStateWithLifecycle()
        val laneView = remember(nav.route, laneClosures) { nav.route?.takeIf { it.mode.motorised }?.let { LaneView.of(it, closures = laneClosures) } }
        val laneStep = if (nav.active && !nav.arrived && laneView != null) nav.hud?.let { laneView.select(it.travelled) } ?: -1 else -1
        val laneGlyphs = org.orbitmaps.app.settings.OnlineAccess.userGlyphs(settings).isNotBlank() || mapStack.value?.online == true
        LaunchedEffect(c, laneView, laneStep, saver, laneGlyphs) {
            c?.setLaneView(if (laneStep >= 0) laneView?.geoJson(laneStep, LaneDrawing(ribbon = !saver, onlineGlyphs = laneGlyphs)) else null)
        }
        // Navigation map mode: minor points of interest hidden while navigating (a layer change, no style reload).
        LaunchedEffect(c, nav.active) { c?.setNavigationPois(nav.active) }
        // 3D map (ui/Map3dEffect): browse buildings and the lean with the zoom by the 3D map switch, the drive's
        // buildings by the 3D buildings setting; off in battery saver (a visibility flip, no style reload).
        Map3dEffect(
            c, settings.map3d, saver, buildings3d,
            browsing = !nav.active && !drive.active,
            routePreview = routing.routes.isNotEmpty() || (transit.open && transit.selectedOption != null),
            still = still,
        )
        // Terrain (hillshade, contour lines) of regions that have it, and peak/contour height units (map/Terrain).
        ReliefEffect(c, vm)
        BordersEffect(c)
        // Bridge shadows under flyovers: off in battery saver (a visibility flip on one layer).
        LaunchedEffect(c, saver) { c?.setFlyoverShadows(Flyovers.shown(saver)) }
        // The network's position the user asked for is shown: the map goes there, its circle on screen (location/NetworkFix.Focus).
        LaunchedEffect(c, networkFocus?.serial) {
            val f = networkFocus ?: return@LaunchedEffect
            if (!nav.active && !drive.active) c?.flyTo(f.at, f.zoom, ReduceMotion.cameraMs(600, still))
        }
        LaunchedEffect(c, location, positionStale, nav.active, following, followSettled.value, nav.arrived, nav.hud, car3d, nav.mode, drive.active, drive.shown, drive.gpsLost, freeLookHold) {
            if (c == null) return@LaunchedEffect
            // One rule for which of the two markers shows the position (map/MapPuck.decide):
            // while the follow camera tracks, the focal-point car marks it and the map puck is
            // hidden; the instant the user pans or rotates away (follow drops) or opens the
            // overview, the map puck takes over at the shown position with no gap; browsing (and
            // after arrival) it shows the GPS fix. The map puck never vanishes on a hand-rotation.
            // A free drive works the same way, with the car (never the arrow) when looking around.
            if (FollowHandover.focalCar(following, followSettled.value)) freeLookHold = null
            c.setPuck(mapPuck(), keepOut(c))
            // The follow car is a Compose overlay over the 3D map (below), not the map-puck layer, so a
            // deck can never occlude it: feed the car's road position so it dims under an overhead deck
            // (map/CarUnderDeck). Null when the map puck shows the car instead, so the map-puck fade owns
            // the decision. Covers a free drive's focal car too.
            c.setFollowCar(
                if (FollowHandover.focalCar(following, followSettled.value) && ((nav.active && !nav.arrived) || drive.active))
                    (if (nav.active) nav.hud?.position else drive.shown?.position)
                else null,
            )
        }
        // Following again (Re-center, the overview over, a drive starting): the map car marks the position
        // until a frame the map drew has the camera's focal point on it, or a few seconds at most
        // (map/FollowHandover); then the following car takes over there. One car at a time, where the car is.
        val driving = (nav.active && !nav.arrived) || drive.active
        LaunchedEffect(c, following, driving, followSettled.value) {
            followSettled.value = FollowHandover.settled(followSettled.value, following, driving)
            if (c == null || followSettled.value || !following || !driving) return@LaunchedEffect
            c.onFrameDrawn = {
                val speed = if (nav.active) nav.speed else drive.speedMps
                if (FollowHandover.reached(c.groundAtFocus(focalY.floatValue), mapPuck()?.position, speed)) followSettled.value = true
            }
            try {
                delay(FollowHandover.MAX_MS)
                followSettled.value = true
            } finally {
                c.onFrameDrawn = null
            }
        }
        // While the drive camera follows, a pinch, twist or double-tap zoom turns about the car
        // (and a drag lets go of follow at its first move): map/MapController.setFollowFocus.
        LaunchedEffect(c, following, nav.active, nav.arrived, drive.active, focalY.floatValue) {
            c?.setFollowFocus(if (following && ((nav.active && !nav.arrived) || drive.active)) focalY.floatValue else null)
        }
        // First GPS fix: show where the user is (once; afterwards the map stays where they put it).
        var centeredOnFix by remember { mutableStateOf(false) }
        LaunchedEffect(c, location != null) {
            val loc = location
            if (c != null && loc != null && !centeredOnFix && !nav.active) {
                centeredOnFix = true
                // A place opened from a link or a search result keeps the map on it; so do a map the
                // user already moved, a route on screen and a free drive (its own camera follows the car).
                if (FirstFix.flies(cardFlies = card?.fly == true, userMovedMap = userMovedMap, routeShown = routing.destination != null, freeDrive = drive.active)) {
                    c.flyTo(LngLat(loc.longitude, loc.latitude), 15.0, ReduceMotion.cameraMs(900, still))
                }
            }
        }
        LaunchedEffect(nav.active) {
            following = true
            overview = false
            northUp = false
            if (!nav.active) {
                camPitch.floatValue = 0f
                val loc = vm.location.value
                if (loc != null) c?.flyTo(LngLat(loc.longitude, loc.latitude), 16.0, ReduceMotion.cameraMs(600, still))
            }
        }
        LaunchedEffect(c, nav.hud, following, nav.active, saver) {
            if (c == null || !nav.active || !following) {
                // Panned, overview or no trip: the next follow moves the camera back, held or not.
                followCamera.reset()
                glide.reset()
                return@LaunchedEffect
            }
            val hud = nav.hud ?: return@LaunchedEffect
            val route = nav.route ?: return@LaunchedEffect
            // The shown position: snapped on the route line, raw off it, dead-reckoned in a tunnel.
            // Held at a stop: no move at all, so the map draws no frame.
            val move = followCamera.next(route, hud, nav.speed, nav.mode) ?: run {
                if (!still) glide.hold()
                return@LaunchedEffect
            }
            // The puck lies along the road on the line, follows the heading off it; the map turns with
            // it except on foot (north-up). Gliding, the frames set it (FollowGlideLoop).
            if (still) targetBearing.floatValue = move.puckBearing.toFloat()
            // Bottom-weight the puck in the HUD's free map band (under the turn card, above the trip
            // sheet) so there is more road ahead. Quantised, so this writes the same value most fixes
            // and the puck/camera pair only shifts when the HUD layout really changes.
            val free = hudGeometry.frame?.free
            val mapH = c.view.height.toDouble()
            // Heading-up (the drive's normal view) the car sits low, just above the trip bar, with most of
            // the map ahead of it (CameraModel.headingUpFocalY); north-up and on foot as before. The
            // mini-map window has no trip bar: a fixed place a little below the middle.
            focalY.floatValue = if (compact) {
                CameraModel.PIP_FOCAL_Y.toFloat()
            } else if (free != null && mapH > 0.0) {
                val top = (hudGeometry.origin.y + free.y).toDouble()
                val bottom = (hudGeometry.origin.y + free.bottom).toDouble()
                if (!northUp && nav.mode.headingUp) {
                    CameraModel.headingUpFocalY(top, bottom, mapH, CameraModel.CAR_CLEAR_DP * c.view.resources.displayMetrics.density).toFloat()
                } else {
                    CameraModel.focalY(top, bottom, mapH).toFloat()
                }
            } else {
                FOCAL_Y
            }
            // Heading-up by default; north-up while the compass toggle holds it there (the puck still
            // points along the course, since targetBearing stays the course and the car rotates by the
            // difference to the camera). Same eased follow move either way — the follow keeps running.
            // Battery saver drops the drive camera to 2D (no tilt): a flatter frustum draws fewer
            // tiles towards the horizon (nav/CameraModel.flat); the glide eases the tilt down/up.
            val flat = CameraModel.flat(move.pose, saver)
            val pose = if (northUp) flat.copy(bearing = 0.0) else flat
            // Frame by frame along the route between fixes (nav/FollowGlide); with animations off, one move per fix.
            if (still) c.follow(pose, ReduceMotion.cameraMs(nav.fixIntervalMs + 50, still), focalY.floatValue)
            else glide.onFix(route, hud, pose, move.puckBearing, nav.speed, nav.fixIntervalMs, northUp, nav.mode)
        }
        // Not under Settings or Offline regions (opaque pages over the map): no frames for a hidden map.
        val mapPage by vm.screen.collectAsStateWithLifecycle()
        FollowGlideLoop(
            glide, c,
            enabled = GlideGate.runs(nav.active, nav.arrived, following, animationsOff = still, mapInFront = mapPage == Screen.MAP),
            focalY = focalY,
            maxFps = FrameCap.maxFps(nav.active, nav.mode, drive.active, compact, saver),
            puckBearing = targetBearing,
            cameraBearing = glideCamBearing,
            carAtFocus = followSettled,
        )
        // Overview: the rest of the route, north-up, inside the map area no panel covers; back to following after 10 s.
        val density = LocalDensity.current
        // Public transport: the selected journey on the map (re-added after a style change).
        val journey = transit.selectedOption?.takeIf { transit.open && !nav.active }
        LaunchedEffect(c, theme, basemap.key, journey) {
            if (c == null) return@LaunchedEffect
            val night = theme == org.orbitmaps.app.map.MapTheme.NIGHT
            c.update(MapGate.TRANSIT) { map -> TransitMapLayer.show(map, journey, night) }
            if (journey != null) {
                with(density) { c.fit(TransitMapLayer.points(journey), intArrayOf(48.dp.roundToPx(), 96.dp.roundToPx(), 48.dp.roundToPx(), 420.dp.roundToPx()), ReduceMotion.fitMs(700, still)) }
            }
        }
        // While pinned, the shrinking rest of the route is fitted again every 500 m (and after a reroute).
        val refit = if (overview && overviewTimer.pinned) ((nav.hud?.travelled ?: 0.0) / Overview.REFIT_M).toInt() else 0
        LaunchedEffect(c, overview, nav.route, refit) {
            if (c == null || !overview) return@LaunchedEffect
            following = false
            val route = nav.route ?: return@LaunchedEffect
            val hud = nav.hud
            // The rest of the route and the car, inside the map area the turn card, sheet and rail leave free.
            val rest = Overview.points(route.line, route.cum, hud?.travelled ?: 0.0, hud?.position)
            // One frame, so the HUD has laid the overview sheet out and its frame is current.
            withFrameNanos { }
            val inset = with(density) { 24.dp.toPx() }
            // Fitted now, and again once a panel that grew or shrank (the sheet's stops, the turn card)
            // settles, unless the user has moved the map since.
            var fitted: Slot? = null
            var first = true
            var moves = 0
            snapshotFlow { hudGeometry.free }.collectLatest { free ->
                if (!first) {
                    if (c.userCameraMoves != moves || !OverviewPadding.moved(fitted, free, density.density)) return@collectLatest
                    delay(OverviewPadding.SETTLE_MS)
                }
                val pad = overviewPadding(hudGeometry, c.view.width.toFloat(), c.view.height.toFloat(), inset, density.density)
                c.fit(rest, pad, ReduceMotion.fitMs(700, still))
                fitted = free
                moves = c.userCameraMoves
                first = false
            }
        }
        // Back to following after 15 s, unless "Stay in overview" pinned it; the count ticks once a second.
        LaunchedEffect(overview, overviewTimer) {
            if (!overview) return@LaunchedEffect
            val t = overviewTimer
            while (true) {
                val now = android.os.SystemClock.uptimeMillis()
                if (t.returnsNow(now)) {
                    overview = false
                    following = true
                    break
                }
                overviewLeft = t.secondsLeft(now)
                if (t.pinned) break
                delay(t.msToNextTick(now))
            }
        }
        // The thin line to the destination (when the setting is on) while navigating (per fix) and in the
        // route preview (nav/CrowFly.shows); and, while navigating, the destination pin. Small GeoJSON
        // updates, no per-frame work.
        val navDestination = nav.trip.next?.position ?: routing.destination?.position ?: nav.route?.line?.lastOrNull()
        val crowFrom = if (nav.active) nav.hud?.position else routing.routes.getOrNull(routing.selected)?.line?.firstOrNull()
        val crowShows = CrowFly.shows(settings.lineToDestination, nav.active, nav.arrived, previewing = routing.routes.isNotEmpty())
        LaunchedEffect(c, crowShows, crowFrom, navDestination) { c?.setCrowFly(if (crowShows) CrowFly.line(crowFrom, navDestination) else null) }
        // A car apart from a route it has not reached (a reroute from a car park): a dotted link to where
        // the route starts, per fix while it shows, faded out once the car is on the line (nav/RouteLink).
        val routeLink = remember { org.orbitmaps.app.nav.RouteLink() }
        val link = remember(nav.active, nav.arrived, nav.route, nav.hud) {
            routeLink.update(nav.route.takeIf { nav.active && !nav.arrived }, nav.hud)
        }
        val linkDrawer = remember(c) { c?.let { org.orbitmaps.app.map.RouteLinkDrawer(it) } }
        LaunchedEffect(linkDrawer, link) { linkDrawer?.show(link) }
        // The driven part grey up to right under the car, the see-through route from there: the route's
        // cells once, then per glide frame (FollowGlideLoop), else per fix (map/RouteTrail).
        LaunchedEffect(c, nav.active, nav.route) { c?.setTrail(if (nav.active) nav.route else null) }
        LaunchedEffect(c, nav.active, nav.hud) { nav.hud?.let { h -> if (nav.active) c?.trailFix(nav.route?.line, h.travelled) } }
        // Numbered markers on the stops before the destination, with the pin (map/StopMarkers.place): while
        // navigating only the stops still to reach, numbered as in the whole trip; the pin on a stop shows its number.
        // This also drives the destination pin (RouteExtras.PIN), so there is no separate setDestinationPin here.
        LaunchedEffect(c, routing.stops, nav.trip.done, nav.active, navDestination, routing.destination) {
            val first = if (nav.active) nav.trip.done + 1 else 1
            c?.setStopsAndPin(routing.stops.mapIndexed { i, s -> (first + i) to s.position }, if (nav.active) navDestination else null, routing.destination?.position)
        }
        // The turn arrow on the route at the next turn (map/TurnArrows): looked up per fix, new map data
        // only when the next turn changes or the car's cut on it moves a step; a new arrow grows once
        // (at once with reduced motion or saver).
        val arrowPlan = remember(nav.route) { nav.route?.let(org.orbitmaps.app.map.TurnArrowRoute::of) }
        val arrowHud = nav.hud?.takeIf { nav.active && !nav.arrived }
        val arrowAt = arrowHud?.let { h -> arrowPlan?.target(h.travelled) } ?: -1
        val arrowFrom = if (arrowPlan != null && arrowHud != null) org.orbitmaps.app.map.TurnArrows.cut(arrowPlan, arrowAt, arrowHud.travelled) else -1.0
        val arrowDrawer = remember(c) { c?.let { org.orbitmaps.app.map.TurnArrowDrawer(it) } }
        LaunchedEffect(arrowDrawer, arrowPlan, arrowAt, arrowFrom) { arrowDrawer?.show(arrowPlan, arrowAt, arrowFrom, animate = !still && !saver) }
        // Its light sweep (map/TurnArrowSweep): as it shows and once more when the turn is near, never a loop.
        val arrowToTurn = if (arrowPlan != null && arrowHud != null && arrowAt >= 0) arrowPlan.maneuvers[arrowAt].along - arrowHud.travelled else Double.NaN
        val arrowNear = arrowToTurn <= org.orbitmaps.app.map.TurnArrowSweep.NEAR_M
        LaunchedEffect(arrowDrawer, arrowPlan, arrowAt, arrowNear) { arrowDrawer?.sweep(arrowPlan, arrowAt, arrowToTurn, arrowFrom, animate = !still && !saver) }
        LaunchedEffect(c, routing.routes) {
            if (c == null || routing.routes.isEmpty() || nav.active) return@LaunchedEffect
            // Wait one frame, then for the sheet to come to rest at its height, so the route is fitted
            // into the map above the sheet as it will stay (not above a sheet still springing open).
            withFrameNanos { }
            withTimeoutOrNull(SHEET_SETTLE_MS) { snapshotFlow { sheet.settled }.first { it } }
            routeFit.reset()
            val pts = routing.routes.flatMap { it.line }
            // And again each time the sheet comes to rest at another height (the options' stats
            // arriving, a drag), until the user moves the map themselves (ui/RoutePreviewFit).
            snapshotFlow { if (sheet.settled && !nav.active) sheet.visible() else Float.NaN }.collectLatest { h ->
                if (h.isNaN()) return@collectLatest
                val top = awaitSheetTop(sheetTop)
                val mapH = c.view.height
                with(density) {
                    if (!routeFit.wants(top, mapH, c.userCameraMoves, 8.dp.toPx(), 200.dp.toPx())) return@collectLatest
                    val pad = RoutePreviewFit.padding(c.view.width, mapH, top, 48.dp.roundToPx(), 150.dp.roundToPx(), 72.dp.roundToPx(), 24.dp.roundToPx(), 330.dp.roundToPx(), 64.dp.roundToPx(), 112.dp.roundToPx())
                    c.fit(pts, pad, ReduceMotion.fitMs(700, still))
                }
                routeFit.fitted(top, mapH, c.userCameraMoves)
            }
        }
        // Backdrop copy for the frosted browse panels: only while browsing, with blur allowed.
        val blur = LocalFrost.current.blur && !nav.active
        LaunchedEffect(c, blur) {
            if (c == null || !blur) {
                backdrop.clear()
                return@LaunchedEffect
            }
            captureRequests.tryEmit(Unit)
            captureRequests.collectLatest {
                delay(250) // let the last frame of the move land
                // Only a copy of the style the panels are drawn for: a copy taken while the old style
                // still shows would put a light map behind dark glass (grey panels) or the reverse.
                if (loadedTheme != theme) return@collectLatest
                val want = theme
                val full = withTimeoutOrNull(1_500) { snapshot(c) } ?: return@collectLatest
                val small = withContext(Dispatchers.Default) { MapBackdrop.shrink(full) }
                if (loadedTheme != want || !MapBackdrop.fits(small, night = want == org.orbitmaps.app.map.MapTheme.NIGHT)) {
                    small.recycle()
                    return@collectLatest
                }
                backdrop.set(small)
            }
        }
        // Day/night switch or another map style: drop the old copy at once (panels show their plain fill of
        // the new theme), then take a new one when the new style has loaded and its tiles have drawn.
        LaunchedEffect(theme, look.styleKey) { backdrop.clear() }
        // Back in front: snapshots are refused while the screen is not resumed, so take a fresh copy.
        LifecycleResumeEffect(Unit) {
            captureRequests.tryEmit(Unit)
            onPauseOrDispose { }
        }
        // What the map shows changed without the camera moving: take a new copy once it has rendered.
        LaunchedEffect(theme, loadedTheme, routing.routes, routing.selected, routing.destination, basemap.key) {
            if (loadedTheme != theme) return@LaunchedEffect
            delay(600)
            withTimeoutOrNull(3_000) { snapshotFlow { tilesLoading.value }.first { !it } }
            captureRequests.tryEmit(Unit)
        }

        if (nav.active) {
            // Car with a soft contact shadow and compass ring at the follow camera's focal point.
            if (FollowHandover.focalCar(following, followSettled.value) && !nav.arrived) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val w = constraints.maxWidth
                    val h = constraints.maxHeight
                    val carPx = with(density) { 44.dp.roundToPx() }
                    val carRotation = remember { derivedStateOf { angleDelta(glideCamBearing.floatValue.takeUnless { it.isNaN() }?.toDouble() ?: camBearing.floatValue.toDouble(), targetBearing.floatValue.toDouble()).toFloat() } }
                    // The car sprite's size tracks the map zoom so it stays proportional to the
                    // buildings (nav/CarScale). Quantised inside spriteDp and gated by derivedStateOf,
                    // so the size changes only on a step crossing, never per camera frame.
                    val carLat = nav.hud?.position?.lat ?: location?.latitude ?: 0.0
                    val latBucket = carLat.toInt()
                    val carSizeDp by remember(latBucket) {
                        derivedStateOf { CarScale.spriteDp(camZoom.floatValue.toDouble(), latBucket.toDouble()) }
                    }
                    val spritePx = with(density) { carSizeDp.dp.roundToPx() }
                    // Honest states: dimmed while estimated or the signal is lost. This overlay is drawn
                    // only while navigating, where the car is snapped to the route and the camera points
                    // along it, so carRotation (the route bearing) is a real direction even when the GPS
                    // heading blinks out in an outage — the car keeps pointing along the road (dimmed),
                    // never collapsing to a dot. A dot shows only before any bearing exists at all.
                    // Off the route line the camera, and so the puck at its focal point, is on the raw position.
                    val look = PuckLook.of(nav.hud, lost = !nav.simulating && (nav.gpsLost || nav.locationOff))
                    val haveDirection = !carRotation.value.isNaN()
                    // Under an overhead deck the car does not drive on (map/CarUnderDeck): the overlay draws
                    // over the 3D map, so it is faded to read as beneath the bridge instead of on top of it.
                    // Combined with the lost/estimated dim so neither state is lost — the car stays dimmed
                    // under a bridge even if a fix drops.
                    val underDeck by remember(c) { c?.carUnderDeck ?: kotlinx.coroutines.flow.MutableStateFlow(false) }.collectAsStateWithLifecycle()
                    val alpha = minOf(
                        if (look.dimmed) PuckLook.DIMMED_ALPHA else 1f,
                        if (underDeck) org.orbitmaps.app.map.CarUnderDeck.UNDER_OPACITY else 1f,
                    )
                    val said = if (look.dimmed) "Your estimated position" else "Your position"
                    // A soft contact shadow under the puck, drawn first so it lies behind the
                    // car/arrow/dot and grounds it on the tilted road. Sized from the car footprint.
                    val shadowWpx = with(density) { ContactShadowSize.widthDp(carSizeDp).dp.roundToPx() }
                    val shadowHpx = with(density) { ContactShadowSize.heightDp(carSizeDp).dp.roundToPx() }
                    val focalPx = org.orbitmaps.app.map.FollowFocus.px(focalY.floatValue, h)
                    ContactShadow(camPitch, carSizeDp, Modifier.offset { IntOffset(w / 2 - shadowWpx / 2, focalPx - shadowHpx / 2) }, alpha)
                    // Compass ring around the car (N/E/S/W north-locked while the map turns heading-up; ui/CompassRing).
                    // Under an overhead deck it fades with the car (the same graphicsLayer alpha also carries to
                    // the ring's side marks), so the whole position marker reads as one thing gone beneath the
                    // bridge rather than a ghosted car under a full-strength ring.
                    val ringPx = with(density) { COMPASS_RING_DP.dp.roundToPx() }
                    val ringAlpha = if (underDeck) org.orbitmaps.app.map.CarUnderDeck.UNDER_OPACITY else 1f
                    CompassRing(
                        camBearing,
                        camPitch,
                        Modifier
                            .offset { IntOffset(w / 2 - ringPx / 2, focalPx - ringPx / 2) }
                            .graphicsLayer { this.alpha = ringAlpha },
                        carRotation.takeIf { haveDirection },
                    )
                    if (!haveDirection) {
                        PositionDot(camPitch, Modifier.offset { IntOffset(w / 2 - carPx / 2, focalPx - carPx / 2) }, alpha)
                    } else {
                        // The car sprite only for a car; walking, cycling and two-wheelers get the arrow.
                        val drewSprite = car3d && nav.mode.puck == Puck.CAR &&
                            CarSprite(carRotation, camPitch, carSizeDp, Modifier.offset { IntOffset(w / 2 - spritePx / 2, focalPx - spritePx / 2) }, alpha, said)
                        if (!drewSprite) {
                            CarArrow(carRotation, camPitch, Modifier.offset { IntOffset(w / 2 - carPx / 2, focalPx - carPx / 2) }, alpha, said)
                        }
                    }
                }
            }
            if (compact) {
                // Shrunk into the mini-map window: the map above (follow camera, car, route) already
                // fills it; draw only a small next-turn arrow + distance over it, and nothing else —
                // no full HUD, search, buttons, sheets or satellite panel (ui/PipTurnOverlay, ui/PipPolicy).
                // While rerouting, "Rerouting…" in place of the old route's turn (nav/RerouteShown).
                val pipRerouteFailed by vm.rerouteFailed.collectAsStateWithLifecycle()
                val pipRerouting = org.orbitmaps.app.nav.RerouteShown.card(nav.recalculating, nav.rerouteAsked, nav.hud?.offRoute == true)
                PipTurnOverlay(nav.hud, units, reroute = org.orbitmaps.app.nav.RerouteShown.line(pipRerouting, pipRerouteFailed))
            } else {
            NavigationOverlay(
                vm = vm,
                units = units,
                following = following,
                overview = overview,
                simSpeed = simSpeed,
                geometry = hudGeometry,
                onRecenter = {
                    overview = false
                    following = true
                },
                onOverview = { on ->
                    if (on) overviewTimer = Overview.open(android.os.SystemClock.uptimeMillis())
                    overview = on
                    if (!on) following = true
                },
                onSimSpeed = {
                    simSpeed = it
                    vm.setSimulationSpeed(it)
                },
                overviewSecondsLeft = overviewLeft,
                onStayInOverview = { on -> overviewTimer = overviewTimer.pin(on, android.os.SystemClock.uptimeMillis()) },
                cameraBearing = camBearing,
                northUp = northUp,
                onCompass = onCompass,
                // A place on the road ahead: the car and the place in view, in free look (Recenter follows again).
                onShowPlace = { p ->
                    overview = false
                    following = false
                    c?.let { m ->
                        val car = nav.hud?.position
                        if (car == null) {
                            m.flyTo(p, 15.0, ReduceMotion.cameraMs(600, still))
                        } else {
                            val pad = overviewPadding(hudGeometry, m.view.width.toFloat(), m.view.height.toFloat(), with(density) { 48.dp.toPx() }, density.density)
                            m.fit(listOf(car, p), pad, ReduceMotion.fitMs(700, still))
                        }
                    }
                },
            )
            // "Download this area": over a spot the fix is in that no downloaded region covers, so the
            // owner driving in Noida gets the prompt (and an honest line on an otherwise blank map)
            // instead of a silent black void. A card, not a modal: it sits over the map centre and
            // leaves the turn card, pill, speed and buttons untouched (ui/regions/CoverageCard).
            DriveCoverageHost(vm, camZoom)
            // "Search along route" from the HUD's search button: over the bottom of the HUD until closed.
            if (cats.panel == CategoryPanel.ALONG_ROUTE && !nav.arrived) {
                Box(Modifier.fillMaxSize().systemBarsPadding().padding(12.dp), contentAlignment = Alignment.BottomCenter) {
                    AlongRoutePanel(
                        ui = cats,
                        units = units,
                        backdrop = false,
                        onCategory = vm.categories::alongRoute,
                        onGo = { hit -> vm.goThereInstead(hit.place.toPlace()) },
                        onAddStop = { hit -> vm.addAlongRouteStop(hit.place.toPlace(), hit.aheadM) },
                        onClose = vm.categories::close,
                        modifier = Modifier.widthIn(max = 480.dp),
                    )
                }
            }
            }
        } else if (drive.active) {
            FreeDriveHost(
                vm = vm,
                map = c,
                units = units,
                car3d = car3d,
                saver = saver,
                following = following,
                onFollowing = { following = it },
                cameraBearing = camBearing,
                cameraPitch = camPitch,
                cameraZoom = camZoom,
                targetBearing = targetBearing,
                focalY = focalY,
                northUp = northUp,
                onCompass = onCompass,
                carAtFocus = followSettled.value,
                panels = drivePanels,
            )
        } else if (transit.open) {
            TransitScreen(vm.transit, units, onWalk = vm::walkToTransitStop)
        } else {
            CompositionLocalProvider(LocalMapBackdrop provides backdrop) {
                BrowseOverlay(
                    vm = vm,
                    routing = routing,
                    card = card,
                    units = units,
                    hasRegion = region != null,
                    searchOnline = online.search != null,
                    mapCredit = remember(basemap) { MapCredit(basemap, mapStack, tilesLoading) },
                    hasPermission = hasPermission,
                    bearing = camBearing,
                    sheetTop = sheetTop,
                    sheet = sheet,
                    onRequestLocation = onRequestLocation,
                    onLocate = {
                        // An old position: a newer one the phone has, else it says how old it is (location/LocateFeedback).
                        vm.locateTapped()
                        val loc = vm.location.value
                        if (loc == null) {
                            if (!hasPermission) onRequestLocation() else vm.noPositionToShow()
                        } else {
                            c?.flyTo(LngLat(loc.longitude, loc.latitude), 16.0, ReduceMotion.cameraMs(600, still))
                        }
                    },
                    onNorth = {
                        c?.northUp(animated = !still)
                    },
                        onStartNavigation = { sim ->
                        simSpeed = 1
                        vm.setSimulationSpeed(1)
                        onStartNavigation(sim)
                    },
                    simulateDefault = settings.simulate,
                )
            }
        }

        if (placesPage && !nav.active) SavedPlacesScreen(vm, units)
        val emergencyOpen by vm.tripSafety.emergencyOpen.collectAsStateWithLifecycle()
        // Over the browse map, a free drive or a trip (the drive screen's red button): the trip goes on underneath. Never in the mini-map window.
        if (emergencyOpen && !compact) EmergencyScreen(vm, units)
        if (tracksPage && !nav.active) TracksScreen(vm, units)
        // A quiet recording pill over the map while recording with the page closed, so it is
        // clear a track is being recorded; a tap opens the Tracks page to stop and save it.
        if (recordState?.state == RecordState.RECORDING && !nav.active && !tracksPage && !placesPage) {
            RecordingPill(units.distance(recordState?.lengthM ?: 0.0).toString()) { vm.tracks.openPage() }
        }

        val msg = message
        // The transient message chip and the download question never draw in the tiny mini-map window.
        if (msg != null && !compact) {
            // What came of a tap on the "No GPS yet" bar stays a little longer (location/NetworkFix.Note).
            val note = messageNote?.takeIf { it.message == msg }
            LaunchedEffect(msg, note?.holdMs) {
                delay(note?.holdMs ?: org.orbitmaps.app.location.NetworkFix.MESSAGE_MS)
                vm.dismissMessage()
            }
            Box(Modifier.fillMaxSize().systemBarsPadding().padding(bottom = 96.dp), contentAlignment = Alignment.BottomCenter) {
                AlertChip(msg)
            }
        }

        // The download question or refusal (mobile data, storage) after Retry on the first-start
        // card; while Offline regions is open, that screen shows it instead (ui/FirstRun.kt).
        if (!compact) DownloadPromptHost(vm)
        // A short map link waits for the user's yes before Orbit asks where it points (places/ShortLinks).
        if (!compact) ShortLinkDialog(vm)
    }
}

/** One map read-back (MapLibre renders into its own GL surface); null while the screen is not resumed. */
private suspend fun snapshot(c: MapController): android.graphics.Bitmap? = suspendCancellableCoroutine { cont ->
    c.snapshot { bmp -> if (cont.isActive) cont.resume(bmp) }
}

/**
 * Whether the first GPS fix of the session moves the browse map to it. A slow fix (indoors, a cold
 * GPS) can come half a minute after the app opened: by then the user may have moved the map, opened
 * directions or started a free drive, and the map must not jump away from what they are looking at.
 */
internal object FirstFix {
    fun flies(cardFlies: Boolean, userMovedMap: Boolean, routeShown: Boolean, freeDrive: Boolean): Boolean =
        !cardFlies && !userMovedMap && !routeShown && !freeDrive
}

/** Camera padding (left, top, right, bottom px) that keeps the overview inside the HUD's free map area (ui/OverviewPadding). */
internal fun overviewPadding(g: HudGeometry, mapW: Float, mapH: Float, inset: Float, dp: Float): IntArray =
    OverviewPadding.of(g.frame?.free, g.origin.x, g.origin.y, mapW, mapH, inset, dp)

/**
 * Browsing: search on top, route preview at the bottom, map buttons between
 * them on the right. Laid out as a column (a row in landscape), so the
 * buttons can never sit on top of the search results or the route sheet.
 */
@Composable
private fun BrowseOverlay(
    vm: AppViewModel,
    routing: RoutingUi,
    card: PlaceCard?,
    units: Units,
    hasRegion: Boolean,
    /** Search may ask the online server (not Private mode): the box works without a region. */
    searchOnline: Boolean,
    mapCredit: MapCredit,
    hasPermission: Boolean,
    bearing: androidx.compose.runtime.State<Float>,
    sheetTop: FloatArray,
    sheet: SheetState,
    onRequestLocation: () -> Unit,
    onLocate: () -> Unit,
    onNorth: () -> Unit,
    onStartNavigation: (Boolean) -> Unit,
    simulateDefault: Boolean,
) {
    val query by vm.query.collectAsStateWithLifecycle()
    val results by vm.results.collectAsStateWithLifecycle()
    val saved by vm.savedPlaces.data.collectAsStateWithLifecycle()
    val cats by vm.categories.ui.collectAsStateWithLifecycle()
    val pins by vm.categoryPins.ui.collectAsStateWithLifecycle()
    var searchFocused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    // The "Search" launcher shortcut: the box takes the focus once (drive/LaunchRouting).
    val searchRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    val searchWanted by vm.searchFocusWanted.collectAsStateWithLifecycle()
    LaunchedEffect(searchWanted) {
        if (searchWanted) {
            vm.searchGate.searchAsked()
            delay(150)
            runCatching { searchRequester.requestFocus() }
            vm.consumeSearchFocus()
        }
    }
    // A card that opens (long-press, link) closes the keyboard and the saved-places list.
    LaunchedEffect(card?.serial) { if (card != null) focus.clearFocus() }
    // Directions (from a result, a card or a shared link) close the keyboard too, so it never
    // covers Start and Simulate at the bottom of the route sheet.
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(routing.destination) {
        if (routing.destination != null) { focus.clearFocus(); keyboard?.hide() }
    }
    // Category search (ui/SearchCategories): chips under the empty search box that show their places
    // on the map, a nearby list when the box asks for one ("atm", "pharmacy near me"), and
    // "Search along route" while a route is shown.
    val nearbyOpen = cats.panel == CategoryPanel.NEARBY
    val alongOpen = cats.panel == CategoryPanel.ALONG_ROUTE && routing.routes.isNotEmpty()
    val browsing = query.isEmpty() && card == null && routing.destination == null
    // A link from another app: out of touch mode the search box would take the window's first focus
    // (and the keyboard, and its panel over the card); it keeps out of it until asked (ui/SearchFocusGate).
    val view = LocalView.current
    val searchGateOpen by vm.searchGate.open.collectAsStateWithLifecycle()
    LaunchedEffect(searchGateOpen) { if (!searchGateOpen) { focus.clearFocus(); keyboard?.hide() } }
    LaunchedEffect(browsing) { vm.searchGate.browsing(browsing) }
    // Focused and empty: Home, Work, starred and recent places instead of results.
    val showPlaces = searchFocused && query.isEmpty() && results.isEmpty() && !nearbyOpen
    val listing = results.isNotEmpty() || showPlaces || nearbyOpen || alongOpen
    // A list from the search box gets the room: the route or card sheet steps aside until it closes,
    // so a stop can be picked by search (BottomSlots). "Search along route" keeps the sheet under it.
    val slot = BottomSlots.of(routing.destination != null, card != null, searchListing = results.isNotEmpty() || showPlaces || nearbyOpen)
    // Back while searching: the keyboard first (the system), then the typed text, then the open
    // box; only then does Back go on to the route preview or leave the app (ui/BackPolicy).
    val screen by vm.screen.collectAsStateWithLifecycle()
    val searchBack = BackPolicy.search(onMapScreen = screen == Screen.MAP, query = query, searchFocused = searchFocused)
    BackHandler(enabled = searchBack != null) {
        when (searchBack) {
            SearchBack.CLEAR_QUERY -> vm.setQuery("")
            SearchBack.CLOSE_SEARCH -> focus.clearFocus()
            null -> Unit
        }
    }
    // Then a chip's pins on the map go (search/categories/CategoryPins); a card over them closes first.
    BackHandler(enabled = pins.active && searchBack == null && card == null && routing.destination == null) { vm.categoryPins.clear() }
    BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(12.dp)) {
        val landscape = maxWidth > maxHeight && maxWidth >= 560.dp
        val columnWidth = minOf(440.dp, maxWidth * 0.55f)
        val top: @Composable ColumnScope.() -> Unit = {
            SearchBar(query, vm::setQuery, onFocus = { f -> searchFocused = f; if (f) vm.preloadSearch() }, enabled = hasRegion || searchOnline, online = searchOnline, focusRequester = searchRequester, mayFocus = { vm.searchGate.mayFocus(view.isInTouchMode, android.os.Build.VERSION.SDK_INT) }, onPress = vm.searchGate::searchAsked)
            if (alongOpen) {
                Spacer(Modifier.height(6.dp))
                Box(Modifier.weight(1f, fill = false)) {
                    AlongRoutePanel(
                        ui = cats,
                        units = units,
                        backdrop = true,
                        onCategory = vm.categories::alongRoute,
                        onGo = { hit -> vm.goThereInstead(hit.place.toPlace()) },
                        onAddStop = { hit -> vm.addAlongRouteStop(hit.place.toPlace(), hit.aheadM) },
                        onClose = vm.categories::close,
                    )
                }
            } else {
                if (hasRegion && browsing) {
                    Spacer(Modifier.height(8.dp))
                    // The Saved / Home / Work chips lead the same scrolling row as the categories
                    // (so Saved no longer drops onto its own line), except while a nearby list or
                    // the saved page is open.
                    val leadSaved: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)? =
                        if (!searchFocused && !nearbyOpen && !showPlaces) {
                            { SavedQuickChips(saved.home, saved.work, onRoute = { p -> vm.routeTo(p.toPlace()) }, onOpenSaved = { focus.clearFocus(); vm.savedPlaces.openPage() }) }
                        } else null
                    // A chip shows its places as pins on the map; the nearby list comes from typing (CategoryQuery).
                    CategoryChips(pins.category, backdrop = true, leading = leadSaved, clickLabel = CategoryPinsText::chipAction) { cat ->
                        focus.clearFocus()
                        vm.categoryPins.tap(cat)
                    }
                    if (pins.active && !searchFocused) {
                        Spacer(Modifier.height(6.dp))
                        CategoryPinsNote(pins)
                    }
                }
                if (nearbyOpen) {
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.weight(1f, fill = false)) {
                        NearbyResults(cats, units, onPick = { hit -> vm.showPlace(hit.place.toPlace(), fly = true) }, onClose = vm.categories::close)
                    }
                } else if (showPlaces) {
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.weight(1f, fill = false)) { PlacesPanel(vm, saved, units, onPicked = { focus.clearFocus() }) }
                } else if (!searchFocused && browsing && !hasRegion) {
                    // No region downloaded (no category chips to lead): show the Saved / Home / Work row on its own.
                    HomeWorkChips(saved.home, saved.work, onRoute = { p -> vm.routeTo(p.toPlace()) }, onOpenSaved = { focus.clearFocus(); vm.savedPlaces.openPage() })
                }
                SearchExtras(vm, results, saved, query, hasRegion, hasPermission, units, onRequestLocation, nearbyShown = nearbyOpen)
            }
        }
        val bottom: @Composable ColumnScope.() -> Unit = {
            val alongEntry = if (routing.routes.isNotEmpty() && !alongOpen) vm.categories::openAlongRoute else null
            // "Download this region?" only on the plain browse map: no search, list, card or route on screen.
            val bannerRoom = browsing && !searchFocused && !listing
            BottomContent(vm, routing, card, units, hasRegion, mapCredit, sheetTop, sheet, slot, sheetBack = searchBack == null, onStartNavigation, simulateDefault, alongEntry, bannerRoom)
        }
        val buttons: @Composable () -> Unit = {
            if (!listing) BrowseButtons(vm, bearing, onLocate, onNorth)
        }
        if (landscape) {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.width(columnWidth).fillMaxHeight()) {
                    top()
                    Spacer(Modifier.weight(1f))
                    bottom()
                }
                // The "No GPS yet" bar beside the buttons, at their foot (ui/NoGpsBar).
                Box(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 10.dp), contentAlignment = Alignment.BottomEnd) {
                    if (!listing) NoGpsBarHost(vm, Modifier.widthIn(max = 420.dp))
                }
                Box(Modifier.fillMaxHeight(), contentAlignment = Alignment.BottomEnd) { buttons() }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                top()
                // While results show, they get the room and the buttons step aside.
                Box(Modifier.weight(if (listing) 0.001f else 1f).fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.BottomEnd) {
                    buttons()
                    // The "No GPS yet" bar at the bottom left, level with "Show my position", clear of the buttons (ui/NoGpsBar).
                    if (!listing) NoGpsBarHost(vm, Modifier.align(Alignment.BottomStart).padding(end = NO_GPS_BAR_END))
                }
                bottom()
            }
        }
    }
}

@Composable
private fun ColumnScope.SearchExtras(
    vm: AppViewModel,
    results: List<PlaceHit>,
    saved: PlacesData,
    query: String,
    hasRegion: Boolean,
    hasPermission: Boolean,
    units: Units,
    onRequestLocation: () -> Unit,
    /** The nearby list of a category typed in the box is open: it stands in for the results. */
    nearbyShown: Boolean = false,
) {
    val colors = LocalOrbitColors.current
    val onlineState by vm.onlineSearchState.collectAsStateWithLifecycle()
    val searching by vm.searching.collectAsStateWithLifecycle()
    val reading by vm.searchReading.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    val onlineHost = remember(online.search) { SearchOnlineText.host(online.search) }
    if (nearbyShown) {
        // Nothing here: the nearby list above answers the query.
    } else if (results.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        // Shrinks (and scrolls) instead of pushing the bottom sheet off screen.
        Box(Modifier.weight(1f, fill = false)) {
            SearchResults(results, saved, units, onlineState, query, onSearchOnline = vm::searchOnline, onlineHost = onlineHost) { hit -> vm.showPlace(Place(hit.name, hit.kind, LngLat(hit.lon, hit.lat), hit.details), fly = true) }
        }
    } else if (org.orbitmaps.app.search.SearchReading.shown(query, searching, hasResults = false, reading)) {
        Spacer(Modifier.height(6.dp))
        SearchReadingPanel(reading ?: "")
    } else if (noMatchesShown(query, searching, hasRegion, onlineState)) {
        Spacer(Modifier.height(6.dp))
        NoSearchResults(onlineState, hasRegion, query, onSearchOnline = vm::searchOnline, onlineHost = onlineHost)
    }
    if (!hasPermission) {
        Spacer(Modifier.height(8.dp))
        Panel(Modifier.clickable(onClickLabel = "Allow location", role = Role.Button, onClick = onRequestLocation)) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                LeadingDisc { GlyphIcon(Glyph.LOCATE, colors.accentInk, 20.dp) }
                Spacer(Modifier.width(12.dp))
                val approximate by vm.approximateOnly.collectAsStateWithLifecycle()
                Text(LocationAccessText.panel(if (approximate) LocationAccess.APPROXIMATE else LocationAccess.NONE), color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun BrowseButtons(vm: AppViewModel, bearing: androidx.compose.runtime.State<Float>, onLocate: () -> Unit, onNorth: () -> Unit) {
    // Read the camera bearing only where it is drawn: panning the map must not recompose the screen.
    val rotated by remember { derivedStateOf { abs(bearing.value) > 1f } }
    // Bottom-aligned; on a short screen the least needed buttons step aside instead of overlapping.
    PriorityStack(gap = 10.dp, bottom = true, endAligned = true) {
        // Drive with no destination: the driving view, speed, limit and what is ahead (drive/).
        MapButton(Glyph.DRIVE, "Drive without a destination", Modifier.priority(1)) { vm.requestFreeDrive() }
        MapButton(Glyph.PACKS, "Offline regions", Modifier.priority(2)) { vm.show(Screen.PACKS) }
        // The less used pages behind one button, so the map keeps four clear ones (ui/MoreMenu).
        val colors = LocalOrbitColors.current
        val more = listOf(
            MoreItem("Tracks", { GlyphIcon(Glyph.TRACK, colors.accentInk) }) { vm.tracks.openPage() },
            MoreItem("Public transport", { org.orbitmaps.app.ui.transit.TransitGlyph(colors.accentInk) }, vm::openTransit),
            MoreItem("Emergency", { GlyphIcon(Glyph.EMERGENCY, colors.dangerInk) }) { vm.tripSafety.openEmergency() },
            map3dMoreItem(vm),
            MoreItem("Settings", { GlyphIcon(Glyph.SETTINGS, colors.accentInk) }) { vm.show(Screen.SETTINGS) },
        )
        MoreMapButton(more, Modifier.priority(1)) { open -> MapButton(Glyph.MORE, "More: tracks, public transport, emergency, settings", onClick = open) }
        // A small compass that appears once the map is turned off north; its needle tracks the
        // bearing and a tap points the map north again (ui/NavHud CompassButton).
        if (rotated) {
            CompassButton(bearing, "Point the map north", onNorth, Modifier.priority(3), backdrop = true)
        }
        // Tap finds me; a long-press opens my current position as a place card, so it can be
        // shared ("My location") or saved — the least intrusive home for "share my location".
        MapButton(
            Glyph.LOCATE,
            "Show my position",
            Modifier.priority(0),
            accent = true,
            onLongClick = {
                vm.location.value?.let { loc -> vm.showPlace(Place("My location", null, LngLat(loc.longitude, loc.latitude))) }
            },
            onLongClickLabel = "Share my location",
            onClick = onLocate,
        )
    }
}

@Composable
private fun ColumnScope.BottomContent(
    vm: AppViewModel,
    routing: RoutingUi,
    card: PlaceCard?,
    units: Units,
    hasRegion: Boolean,
    mapCredit: MapCredit,
    sheetTop: FloatArray,
    sheet: SheetState,
    slot: BottomSlot,
    /** Back is free for the sheet (the search box does not want it first). */
    sheetBack: Boolean,
    onStartNavigation: (Boolean) -> Unit,
    simulateDefault: Boolean,
    /** Opens "Search along route" (shown above the route options while there are routes). */
    onSearchAlongRoute: (() -> Unit)? = null,
    /** Nothing else needs the bottom of the screen: the region banner may show (ui/regions/RegionBannerUi). */
    bannerRoom: Boolean = false,
) {
    val screen by vm.screen.collectAsStateWithLifecycle()
    val stopPick by vm.stopPick.collectAsStateWithLifecycle()
    // The last route or card shown, so the sheet keeps drawing it while it slides away.
    val last = remember { arrayOfNulls<SheetContent>(1) }
    val current = when (slot) {
        BottomSlot.ROUTE -> SheetContent.Route(routing)
        BottomSlot.PLACE -> card?.let { SheetContent.Place(it) }
        else -> null
    }
    if (current != null) last[0] = current
    val content = current ?: last[0]
    // A new kind of content (or a new place) starts at half height.
    val contentKey = content?.key
    LaunchedEffect(contentKey, current != null) { if (current != null) sheet.detent = Detent.HALF }
    // Shared by the place card's body and its Save button in the footer.
    val placeUi = remember(card?.serial) { PlaceCardUi() }
    val swapIn = OrbitSprings.effects<Float>()
    val swapOut = OrbitSprings.fastEffects<Float>()

    Column(Modifier.fillMaxWidth().onGloballyPositioned { sheetTop[0] = it.positionInRoot().y }) {
        // Inside the measured column, so the route fit keeps the line clear of it too.
        val onlineRoute = routing.online && routing.routes.isNotEmpty()
        MotionVisibility(
            visible = slot == BottomSlot.ROUTE && (onSearchAlongRoute != null || onlineRoute),
            enter = fadeIn(OrbitSprings.effects()) + expandVertically(OrbitSprings.spatial()),
            exit = fadeOut(OrbitSprings.fastEffects()) + shrinkVertically(OrbitSprings.spatial()),
        ) {
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onlineRoute) OnlineRouteChip()
                Spacer(Modifier.weight(1f))
                if (onSearchAlongRoute != null) SearchAlongRouteChip(onClick = onSearchAlongRoute)
            }
        }
        // One bottom slot: the sheet slides up for a place or a route and morphs between them.
        MotionVisibility(
            visible = current != null,
            enter = slideInVertically(OrbitSprings.spatial()) { it / 2 } + fadeIn(OrbitSprings.effects()),
            exit = slideOutVertically(OrbitSprings.spatial()) { it / 2 } + fadeOut(OrbitSprings.fastEffects()),
        ) {
            val isRoute = content is SheetContent.Route
            DetentSheet(
                state = sheet,
                backEnabled = current != null && screen == Screen.MAP && (if (isRoute) sheetBack && !stopPick else !placeUi.choosing),
                onBack = { if (isRoute) vm.back() else vm.savedPlaces.close() },
                contentKey = contentKey,
                footer = {
                    MotionContent(
                        targetState = content,
                        contentKey = { it?.key },
                        label = "sheet-footer",
                        transitionSpec = { sheetSwap(swapIn, swapOut) },
                    ) { shown, _ ->
                        // The live route or card for the same key, never the one the swap started from (BottomSlots.live).
                        when (val c = shown?.let { BottomSlots.live(it, current) { s -> s.key } }) {
                            is SheetContent.Route -> RouteSheetFooter(vm, c.routing, onStartNavigation, simulateDefault)
                            is SheetContent.Place -> PlaceCardActions(vm, c.card, placeUi)
                            null -> Unit
                        }
                    }
                },
            ) {
                MotionContent(
                    targetState = content,
                    contentKey = { it?.key },
                    contentAlignment = Alignment.TopCenter,
                    label = "sheet-body",
                    transitionSpec = { sheetSwap(swapIn, swapOut) },
                ) { shown, incoming ->
                    // Only the content coming in sets the sheet's marks and takes Back.
                    Column(Modifier.fillMaxWidth()) {
                        when (val c = shown?.let { BottomSlots.live(it, current) { s -> s.key } }) {
                            is SheetContent.Route -> RouteSheetBody(vm, c.routing, units, sheet, incoming)
                            is SheetContent.Place -> PlaceCardBody(vm, c.card, units, placeUi, sheet, incoming)
                            null -> Unit
                        }
                    }
                }
            }
        }
        MotionVisibility(
            visible = slot == BottomSlot.BROWSE,
            enter = fadeIn(OrbitSprings.effects()) + expandVertically(OrbitSprings.spatial(), expandFrom = Alignment.Bottom),
            exit = fadeOut(OrbitSprings.fastEffects()) + shrinkVertically(OrbitSprings.spatial(), shrinkTowards = Alignment.Bottom),
        ) {
            Column(Modifier.fillMaxWidth()) {
                // First start: welcome, then "Choose a region" (ui/FirstRun.kt); nothing once the
                // welcome is done and the online world map is on screen.
                val firstStart = !hasRegion && firstStartMode(vm) != FirstStartMode.NONE
                ParkedCarHost(vm, units)
                if (!hasRegion) FirstStartCard(vm)
                // Release builds: "Orbit update available · 39 MB" (ui/update/UpdateUi.kt).
                UpdateBannerHost(vm.settings.collectAsStateWithLifecycle().value, panelOpen = !bannerRoom || firstStart)
                // Over a region that is not on the phone, at zoom 8 or closer: "Download this region?".
                RegionBannerHost(vm, panelOpen = !bannerRoom || firstStart)
            }
        }
        // One line on most phones; the credit wraps under the online mark when the screen is narrow.
        androidx.compose.foundation.layout.FlowRow(
            Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (mapCredit.online) OnlineMapBadge(mapCredit.loading)
            Attribution(online = mapCredit.openFreeMap)
        }
    }
}

/** What the bottom sheet holds: the route preview or a place card. */
private sealed interface SheetContent {
    /** Same key: the content updates in place; another key cross-fades. */
    val key: Any

    data class Route(val routing: RoutingUi) : SheetContent {
        override val key: Any get() = "route"
    }

    data class Place(val card: PlaceCard) : SheetContent {
        override val key: Any get() = card.serial
    }
}

/** A place card and the route preview swap with a quick cross-fade while the sheet springs to the new size. */
private fun sheetSwap(fadeInSpec: FiniteAnimationSpec<Float>, fadeOutSpec: FiniteAnimationSpec<Float>): ContentTransform =
    ContentTransform(fadeIn(fadeInSpec), fadeOut(fadeOutSpec), sizeTransform = SizeTransform(clip = false))

/**
 * What the credit line under the browse panels says: from the sources the
 * map really draws for its view ([stack], MapController.onStackChanged, the
 * map's own bounds, tilt included), and only before the map has drawn
 * anything from the view model's estimate ([estimate], BasemapChoice). Read
 * where shown, so a source change recomposes only the credit line.
 */
class MapCredit(
    val estimate: Basemap,
    val stack: androidx.compose.runtime.State<MapStack?>,
    val loading: androidx.compose.runtime.State<Boolean>,
) {
    /** Tiles on screen come from a server: the "Online map" mark. */
    val online: Boolean get() = stack.value?.online ?: estimate.online

    /** OpenFreeMap's tiles are on screen: credit it. */
    val openFreeMap: Boolean
        get() = stack.value?.let { s -> s.sources.any { it.kind == StackSource.Kind.ONLINE && OrbitStyle.isOpenFreeMap(it.url) } }
            ?: ((estimate as? Basemap.Online)?.let { OrbitStyle.isOpenFreeMap(it.tileJsonUrl) } == true)
}

/**
 * The honest "this map comes from the internet" mark: shown whenever the
 * tiles on screen are online (outside downloaded regions, not in Private
 * mode), "Loading online map" until they have arrived.
 */
@Composable
private fun OnlineMapBadge(loadingState: androidx.compose.runtime.State<Boolean>) {
    // Read here only: a tile load starting or ending recomposes this mark, not the panels above it.
    val loading = loadingState.value
    val colors = LocalOrbitColors.current
    val text = if (loading) "Loading online map…" else "Online map"
    Row(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(colors.glassSolid.copy(alpha = 0.6f))
            .padding(horizontal = 6.dp, vertical = 1.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = if (loading) "Loading the online map" else "Online map: tiles come from the map server"
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(RoundedCornerShape(3.dp)).background(if (loading) colors.muted else colors.accentInk))
        Spacer(Modifier.width(4.dp))
        Text(text, color = colors.muted, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1)
    }
}

/** Above the route options when they came from the online routing server. */
@Composable
private fun OnlineRouteChip() {
    val colors = LocalOrbitColors.current
    Frosted(Modifier.semantics(mergeDescendants = true) { contentDescription = "Online route: computed by the online routing server" }, RoundedCornerShape(18.dp), backdrop = true) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(colors.accentInk))
            Spacer(Modifier.width(8.dp))
            Text("Online route", color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun SearchBar(query: String, onQuery: (String) -> Unit, onFocus: (Boolean) -> Unit, enabled: Boolean, online: Boolean, focusRequester: androidx.compose.ui.focus.FocusRequester? = null, mayFocus: () -> Boolean = { true }, onPress: () -> Unit = {}) {
    val colors = LocalOrbitColors.current
    val focus = LocalFocusManager.current
    Panel(shape = RoundedCornerShape(24.dp)) {
        // The vertical padding sits on the field, so the 48 dp clear button fits without making the bar taller.
        Row(Modifier.padding(start = 16.dp, end = if (query.isEmpty()) 16.dp else 4.dp), verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(Glyph.SEARCH, colors.muted)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f).padding(vertical = 13.dp)) {
                val hint = when {
                    online -> "Search places"
                    enabled -> "Search places offline"
                    else -> "Search needs a downloaded region"
                }
                if (query.isEmpty()) Text(hint, color = colors.muted, fontSize = 17.sp)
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
                        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                        // A press on the box asks for it before the field asks for the focus (a mouse click
                        // does not put the screen in touch mode); only watched, the field still gets the press.
                        .pointerInput(onPress) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                onPress()
                            }
                        }
                        // Read at each focus request (not cached), so a tap or a search key is never refused.
                        // Only ever narrows: a disabled box stays unfocusable.
                        .focusProperties { if (!mayFocus()) canFocus = false }
                        .onFocusChanged { onFocus(it.isFocused) }
                        .semantics { contentDescription = "Search places" },
                )
            }
            if (query.isNotEmpty()) {
                Box(
                    Modifier
                        .minTouchSize()
                        .clip(RoundedCornerShape(24.dp))
                        .clickable(role = Role.Button) { onQuery(""); focus.clearFocus() }
                        .semantics { contentDescription = "Clear search" },
                    contentAlignment = Alignment.Center,
                ) {
                    GlyphIcon(Glyph.CLOSE, colors.muted, 20.dp)
                }
            }
        }
    }
}

/** Frosted browse panel over the (still) map: search, results, route sheet. */
@Composable
fun Panel(modifier: Modifier = Modifier, shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(20.dp), content: @Composable () -> Unit) {
    Frosted(modifier.fillMaxWidth(), shape, backdrop = true) { content() }
}

/** A quiet pill at the top of the map while a track is recording; a tap opens the Tracks page. */
@Composable
private fun RecordingPill(length: String, onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    Box(Modifier.fillMaxSize().systemBarsPadding().padding(top = 10.dp), contentAlignment = Alignment.TopCenter) {
        // A 48 dp touch target around the drawn pill.
        Box(
            Modifier
                .minTouchHeight()
                .clip(RoundedCornerShape(999.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = "Recording a track, $length. Open Tracks to stop." },
            contentAlignment = Alignment.Center,
        ) {
            Frosted(Modifier, RoundedCornerShape(999.dp), backdrop = true) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(colors.danger))
                    Spacer(Modifier.width(8.dp))
                    Text("Recording · $length", color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun MapButton(
    glyph: Glyph,
    description: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    onClick: () -> Unit,
) {
    val colors = LocalOrbitColors.current
    // A plain tap, plus an optional long-press (only the find-me tile uses it, to open the
    // current position as a place card so it can be shared or saved).
    val press = if (onLongClick != null) {
        Modifier.combinedClickable(role = Role.Button, onLongClickLabel = onLongClickLabel, onLongClick = onLongClick, onClick = onClick)
    } else {
        Modifier.clickable(onClick = onClick, role = Role.Button)
    }
    if (accent) {
        // The primary map control (find me): a bold accent tile that stands out among the frosted
        // buttons, matching the drive HUD's accent-fill treatment for a primary action. The white
        // glyph on the opaque accent fill keeps WCAG AA (ui/theme/OrbitContrastTest).
        Box(
            modifier
                .size(48.dp)
                .clip(RoundedCornerShape(OrbitRadii.control))
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(colors.accentFill, colors.accentFillDeep)))
                .then(press)
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) { GlyphIcon(glyph, Color.White) }
    } else {
        Frosted(modifier.size(48.dp), RoundedCornerShape(OrbitRadii.control), backdrop = true) {
            Box(
                Modifier.fillMaxSize().then(press).semantics { contentDescription = description },
                contentAlignment = Alignment.Center,
            ) { GlyphIcon(glyph, colors.text) }
        }
    }
}

/**
 * Text buttons: at least [MinTouch] tall, the label wraps (centred) instead
 * of being cut when the font is large, and white labels sit on the `*Fill`
 * colours, which keep 4.5:1. With `singleLine` (buttons that share a row at
 * the foot of a sheet) the label stays on one line and ends in "…" rather
 * than breaking inside a word at a large font size.
 */
@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, singleLine: Boolean = false, onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    Box(
        modifier
            .minTouchHeight()
            .clip(RoundedCornerShape(14.dp))
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(colors.accentFill, colors.accentFillDeep)))
            .clickable(onClick = onClick, role = Role.Button)
            .padding(horizontal = 18.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) { ButtonLabel(text, Color.White, singleLine) }
}

@Composable
fun SecondaryButton(text: String, modifier: Modifier = Modifier, singleLine: Boolean = false, onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    Box(
        modifier
            .minTouchHeight()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.inset)
            .clickable(onClick = onClick, role = Role.Button)
            .padding(horizontal = 18.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) { ButtonLabel(text, colors.text, singleLine) }
}

@Composable
private fun ButtonLabel(text: String, color: Color, singleLine: Boolean) {
    Text(
        text,
        color = color,
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        maxLines = if (singleLine) 1 else Int.MAX_VALUE,
        softWrap = !singleLine,
        overflow = if (singleLine) androidx.compose.ui.text.style.TextOverflow.Ellipsis else androidx.compose.ui.text.style.TextOverflow.Clip,
    )
}

@Composable
fun DangerButton(text: String, modifier: Modifier = Modifier, singleLine: Boolean = false, onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    Box(
        modifier
            .minTouchHeight()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.dangerFill)
            .clickable(onClick = onClick, role = Role.Button)
            .padding(horizontal = 18.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) { ButtonLabel(text, Color.White, singleLine) }
}

/**
 * OpenStreetMap credit, required by the ODbL and always visible on the map;
 * with [online] (OpenFreeMap's world map on screen) OpenFreeMap is credited too.
 * Offline packs may carry Overture Maps buildings (Google Open Buildings is
 * CC BY 4.0), so the offline line credits Overture Maps as well.
 */
@Composable
fun Attribution(modifier: Modifier = Modifier, online: Boolean = false) {
    val colors = LocalOrbitColors.current
    Text(
        if (online) "OpenFreeMap · © OpenMapTiles · © OpenStreetMap contributors" else "© OpenStreetMap contributors · OpenMapTiles · Overture Maps",
        color = colors.muted,
        fontSize = 10.sp,
        lineHeight = 12.sp,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(colors.glassSolid.copy(alpha = 0.6f))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}
