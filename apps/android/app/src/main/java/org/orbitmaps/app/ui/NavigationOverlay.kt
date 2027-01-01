package org.orbitmaps.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.Screen
import org.orbitmaps.app.ev.ChargingPlan
import org.orbitmaps.app.ev.EvText
import org.orbitmaps.app.features.AheadCounts
import org.orbitmaps.app.features.HighwayAhead
import org.orbitmaps.app.features.ZoneTracker
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.nav.GpsSignal
import org.orbitmaps.app.nav.LimitChangeDetector
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.stops.StopHud
import org.orbitmaps.app.ui.theme.LocalFrost
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import org.orbitmaps.app.ui.theme.LocalReduceMotion
import org.orbitmaps.app.ui.theme.OrbitMotion

/**
 * Where the HUD put things last time it was laid out, in root (map view)
 * coordinates. Written during layout, read by the overview camera: a plain
 * holder, so writing it never causes recomposition.
 */
class HudGeometry {
    var frame: HudFrame? = null
        set(v) {
            field = v
            val free = v?.free
            if (freeState.value != free) freeState.value = free
        }
    var origin: Offset = Offset.Zero

    private val freeState = mutableStateOf<Slot?>(null)

    /**
     * [HudFrame.free] as snapshot state, written only when it changes: the overview camera watches it
     * (snapshotFlow) to fit the route again when a panel grows or shrinks. Never read in composition.
     */
    val free: Slot? get() = freeState.value
}

/** How long the "New route" cue lingers after a reroute settles, before it eases away. */
private const val NEW_ROUTE_MS = 2_600L

/**
 * The GPS details view's place in the alert column (lower is more important). The user opened it, so
 * it is never left out for being tall: it takes the room the camera chip and junction card leave.
 */
private const val SAT_PRIORITY = 2

/**
 * In-drive HUD: turn card, trip bar, the speed pill with its one hazard note,
 * map buttons and the alert column, placed by [HudLayout] so that none of them overlap in portrait,
 * landscape or on small screens. Recomposes once per GPS fix at most; camera
 * motion never recomposes it.
 */
@Composable
fun NavigationOverlay(
    vm: AppViewModel,
    units: Units,
    following: Boolean,
    overview: Boolean,
    simSpeed: Int,
    geometry: HudGeometry,
    onRecenter: () -> Unit,
    onOverview: (Boolean) -> Unit,
    onSimSpeed: (Int) -> Unit,
    /** In the overview: seconds until it goes back to following, null while pinned. */
    overviewSecondsLeft: Int? = null,
    /** "Stay in overview" on (pinned) or off (the count starts again). */
    onStayInOverview: (Boolean) -> Unit = {},
    /** The live map bearing, for the compass button's needle (read only where drawn, never in composition). */
    cameraBearing: State<Float>,
    /** The follow is held north-up (the compass was tapped): the button offers heading-up instead. */
    northUp: Boolean = false,
    /** A tap on the compass button: reset the map orientation (ui/CompassReset, wired in MainScreen). */
    onCompass: () -> Unit = {},
    /** "Show on map" for a place on the road ahead: the map leaves the follow to show it (Recenter comes back). */
    onShowPlace: ((org.orbitmaps.app.geo.LngLat) -> Unit)? = null,
) {
    val shareContext = androidx.compose.ui.platform.LocalContext.current
    val nav by vm.nav.collectAsStateWithLifecycle()
    val routing by vm.routing.collectAsStateWithLifecycle()
    val country by vm.country.collectAsStateWithLifecycle()
    val features by vm.routeFeatures.collectAsStateWithLifecycle()
    val parkingOptions by vm.parking.collectAsStateWithLifecycle()
    val confirmEnd by vm.confirmEnd.collectAsStateWithLifecycle()
    val screen by vm.screen.collectAsStateWithLifecycle()
    val frost = LocalFrost.current
    val hud = nav.hud
    val route = nav.route

    // The "Satellite positioning" panel (sky plot + per-satellite table + summary). It opens by
    // itself once when a real trip starts (ui/SatelliteAutoOpen: never on a simulated drive, a
    // reroute, back in the app or after the user closed it) and closes itself after its countdown,
    // under the turn card with the map below it still free; otherwise the satellite chip on the
    // turn card opens or closes it, as do the card's GPS line (while the fix is poor or lost) and Satellites in the route overview.
    var gpsDetails by remember { mutableStateOf(false) }
    // Open because the trip started, not by the user: it does not take the Back (ui/BackPolicy).
    var gpsDetailsAuto by remember { mutableStateOf(false) }
    LaunchedEffect(nav.active) {
        if (nav.active && vm.satelliteAutoOpen.take(android.os.SystemClock.elapsedRealtime())) {
            gpsDetails = true
            gpsDetailsAuto = true
        }
    }
    // Satellite status (GnssStatus, on a real drive only, while the screen is started; location/SatelliteFeed):
    // the chip's count (also the GPS line's poor-fix rule), which changes only when the count does, and the per-satellite details only while
    // the panel is open. Read only where shown, so a new status never recomposes the whole HUD.
    val satCountFlow = remember(nav.simulating) { vm.satellites.countsWhile(nav.simulating) }
    val satCount = (satCountFlow ?: emptyFlow()).collectAsStateWithLifecycle(initialValue = null)
    val gnssFlow = remember(nav.simulating, gpsDetails) { vm.satellites.detailsWhile(nav.simulating, gpsDetails) }
    // A fresh reading per opening, starting from the latest status, so the panel never shows an old one.
    val gnss = androidx.compose.runtime.key(gnssFlow) {
        val opening = remember { gnssFlow?.let { vm.satellites.latest() } }
        (gnssFlow ?: emptyFlow()).collectAsStateWithLifecycle(initialValue = opening)
    }
    // Whether the GPS details view made it into the alert column (it is left out when there is no room).
    var detailsOnScreen by remember { mutableStateOf(false) }

    // One Back handler for the panels, in BackPolicy's order: it is enabled only when a
    // visible panel the user opened should close; otherwise Back goes on to the
    // activity's handler (pages, arrival = Done, "End navigation?").
    val panelBack = BackPolicy.panel(
        onMapScreen = screen == Screen.MAP,
        arrived = nav.arrived,
        confirmingEnd = confirmEnd,
        satellitesByUser = gpsDetails && !gpsDetailsAuto,
        satellitesOnScreen = detailsOnScreen,
        overview = overview,
    )
    BackHandler(enabled = panelBack != null) {
        when (panelBack) {
            PanelBack.CLOSE_SATELLITES -> gpsDetails = false
            PanelBack.LEAVE_OVERVIEW -> onOverview(false)
            null -> Unit
        }
    }

    // The arrival moment's one soft chime: once, the instant the trip completes, and only with
    // the voice on (guidance, nav/SoundMode). Marked handled even when silent, so a later unmute does not
    // chime for a trip that already ended; cleared when a new trip starts. Battery: a single
    // ToneGenerator note, released right after — nothing runs while idle.
    var arrivalHandled by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(nav.arrived, nav.sound) {
        if (!nav.arrived) {
            arrivalHandled = false
            return@LaunchedEffect
        }
        if (!arrivalHandled) {
            if (SignatureCue.arrivalChimes(arrived = true, alreadyHandled = false, muted = !nav.sound.plays(org.orbitmaps.app.nav.SoundSource.ARRIVAL_CHIME))) {
                org.orbitmaps.app.nav.Chime.arrive(shareContext)
            }
            arrivalHandled = true
        }
    }

    if (nav.arrived) {
        val parking = RoadAhead.parking(parkingOptions, null, arrived = true)
        Box(Modifier.fillMaxSize().systemBarsPadding().padding(12.dp), contentAlignment = Alignment.BottomCenter) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                ArrivalSheet(
                    destination = routing.destination?.name,
                    summary = TripSummary(nav.drivenM.takeIf { it > 0 } ?: (route?.length ?: 0.0), nav.tripTimeS),
                    simulated = nav.simulating,
                    parking = parking,
                    units = units,
                    onDone = vm::finishArrival,
                )
                Spacer(Modifier.height(4.dp))
                Attribution()
            }
        }
        return
    }

    // A trip with stops: the next stop's arrival under the trip pill's, every stop in the overview,
    // and "Arrived at stop 1 of 3" with Continue (stops/).
    val trip = nav.trip
    val stopClock: (Double) -> String = { units.clock(System.currentTimeMillis() + (it * 1000).toLong()) }
    val stopLine = if (hud != null && trip.remaining.isNotEmpty()) StopHud.nextLine(trip, route?.legs, hud.remainingSShown, stopClock) else null
    val stopLines = if (overview && hud != null && trip.remaining.isNotEmpty()) StopHud.overviewLines(trip, route?.legs, routing.destination?.name, hud.remainingSShown, stopClock) else emptyList()
    trip.arrival?.let { arrival ->
        Box(Modifier.fillMaxSize().systemBarsPadding().padding(12.dp), contentAlignment = Alignment.Center) {
            StopArrivalCard(arrival, onContinue = vm::continueFromStop, modifier = Modifier.widthIn(max = 420.dp))
        }
    }

    val cameraAlert = hud?.let { RoadAhead.camera(nav.nextCamera, it.travelled, nav.speed, it.speedLimit) }
    // A mapped railway level crossing ahead (nav/RailCrossingWatch): a note with the speed pill.
    val railAheadM = hud?.let { h -> nav.nextRailCrossing?.let { it.at - h.travelled } }?.takeIf { it > 0 }
    // The notes with the speed pill (ui/DriveNotes), nearest next to it: the camera within reach and the one
    // further ahead, the start of an average-speed check, the railway crossing, the speed breakers, and a limit
    // change while an average-speed check holds the pill's small text.
    val zones = remember(features) { org.orbitmaps.app.features.SpeedZones.along(features) }
    val zoneAhead = if (hud != null && nav.mode.motorised) DriveNotes.nextZoneStart(zones, hud.travelled) else null
    val notes = DriveNotes.ordered(
        cameraAlert?.let { DriveNotes.camera(it, units) },
        DriveNotes.farCamera(nav.alerts.callout, units),
        railAheadM?.let { DriveNotes.rail(it, units) },
        nav.speedBreakers?.let { DriveNotes.breaker(it, units) },
        if (zoneAhead != null && hud != null) DriveNotes.zoneStart(zoneAhead, hud.travelled, units) else null,
        DriveNotes.limitChange(nav.alerts.callout, inZone = nav.alerts.zone != null, units),
    )
    // No pulse in battery saver or when the system removes animations: a steady tint instead.
    if (cameraAlert?.pulse == true) CameraEdgePulse(strong = cameraAlert.speeding, animate = !frost.saver && !LocalReduceMotion.current)
    // Over the limit: the red glow sweeps down the screen edges (composed only while over; steady with reduced motion).
    // Well over an estimated limit: the softer amber edge, one sweep.
    val alerts = nav.alerts
    DriveOverSpeedGlow(alerts, batterySaver = frost.saver, reduceMotion = LocalReduceMotion.current)
    // A new limit: the sign shows it large for a few seconds.
    var limitCue by remember { mutableStateOf(false) }
    LaunchedEffect(alerts.limitSeq) {
        if (alerts.limitSeq == 0) return@LaunchedEffect
        limitCue = true
        delay(LimitChangeDetector.CUE_MS)
        limitCue = false
    }
    // Traffic lights and toll gates still ahead, for the overview sheet: recounted every 50 m, not per fix.
    val signalsKnown by vm.signalsKnown.collectAsStateWithLifecycle()
    val countBucket = hud?.let { AheadCounts.bucket(it.travelled) }
    val counts = remember(features, countBucket, signalsKnown, overview) {
        if (overview && hud != null) AheadCounts.of(features, hud.travelled, signalsKnown) else AheadCounts.NONE
    }

    // TalkBack: one polite announcement per maneuver, reroute or camera, never the countdown.
    val announcer = remember { HudAnnouncer() }
    // Only for a reroute asked for or in flight: not for a car the app keeps on its route (nav/RerouteShown).
    val rerouting = org.orbitmaps.app.nav.RerouteShown.card(nav.recalculating, nav.rerouteAsked, hud?.offRoute == true)
    val rerouteFailed by vm.rerouteFailed.collectAsStateWithLifecycle()
    // Reroute cue: when a reroute that was in progress settles, a brief "New route" chip eases
    // in and, after a moment, eases away — once, then gone. One-shot only; it leaves nothing
    // running once settled, and a fresh reroute hides it again. Reduced motion skips the ease
    // (the chip just appears and goes). The HUD/turn card still says "Rerouting…" while it runs.
    var showNewRoute by remember { mutableStateOf(false) }
    var wasRerouting by remember { mutableStateOf(false) }
    LaunchedEffect(rerouting) {
        val settled = SignatureCue.showsNewRoute(wasRerouting, rerouting, nav.arrived)
        wasRerouting = rerouting
        if (settled) {
            showNewRoute = true
            delay(NEW_ROUTE_MS)
            showNewRoute = false
        } else {
            showNewRoute = false
        }
    }
    val step = hud?.let { HudAnnouncer.Step(it.verb, it.target, it.remainingM - it.distanceToNext, units.distance(it.distanceToNext).toString()) }
    val cameraDistance = cameraAlert?.let { units.distance(it.distance).toString() }
    // "Steps ahead", "Take the footbridge" on a walk (WalkFeatures): on the turn card, and announced once each.
    val walk = hud?.let { h -> org.orbitmaps.app.features.WalkFeatures.next(features, h.travelled) }
    val walkNote = walk?.let { n -> org.orbitmaps.app.features.WalkFeatures.line(n, units.distance(n.distanceM).toString()) }
    val noteSaid = if (walk != null && walkNote != null) HudAnnouncer.Note("${walk.kind}@${walk.feature.at.toLong()}", walkNote) else null
    // The announcer keeps state (what was said), so it is fed after composition, not while composing.
    var announcement by remember { mutableStateOf(announcer.text) }
    LaunchedEffect(step, rerouting, cameraDistance, nav.sound, noteSaid?.key) {
        announcement = announcer.update(
            step, rerouting, cameraDistance, voiceSpeaks = nav.sound.plays(org.orbitmaps.app.nav.SoundSource.TURN_PROMPT), note = noteSaid,
            voiceSaysCameras = nav.sound.plays(org.orbitmaps.app.nav.SoundSource.SPEED_CAMERA),
        )
    }

    // Highway mode: services and tolls ahead on the motorway the car is on. Both the profile
    // (once per route) and the features are in the line's metres, as hud.travelled. The list
    // is rebuilt every 50 m of driving or on a new route, not per fix; distances use the fix.
    val bucket = hud?.let { HighwayAhead.bucket(it.travelled) }
    val highway = remember(route, features, bucket) {
        if (hud != null && route != null) highwayAheadOf(route, features, hud.travelled) else null
    }
    // Electric car: the next charging station when it is the last one in range (ev/ChargingPlan), a line on the
    // highway card. Worked out with the highway list (same 50 m bucket, new route), never on a timer of its own.
    val evCar by vm.evCar.collectAsStateWithLifecycle()
    val evStopAt = remember(route, nav.trip.remaining) {
        route?.let { r -> nav.trip.remaining.firstOrNull { it.kind == EvText.STOP_KIND }?.let { org.orbitmaps.app.geo.projectOnLine(r.line, r.cum, it.position).second } }
    }
    val lastCharger = remember(route, features, bucket, evCar, evStopAt, nav.trip.done) {
        if (hud != null && route != null && (nav.mode == TravelMode.DRIVE || nav.mode == TravelMode.EV)) ChargingPlan.whileDriving(evCar, nav.drivenM, hud.travelled, features, route.lineLength, evStopAt, nav.trip.done) else null
    }
    val evNote = if (lastCharger != null && hud != null) EvText.lastInRange(lastCharger, lastCharger.at - hud.travelled, units) else null
    var highwaySheet by remember { mutableStateOf(false) }
    LaunchedEffect(highway == null) { if (highway == null) highwaySheet = false }
    val reminded by vm.reminded.collectAsStateWithLifecycle()
    // "Add as stop" for a place in the highway sheet or on its card (stops/AheadStops, ui/AheadStopUi).
    val aheadChoice by vm.aheadStops.choice.collectAsStateWithLifecycle()
    val aheadUndo by vm.aheadStops.undo.collectAsStateWithLifecycle()
    val notice by vm.highwayNotice.collectAsStateWithLifecycle()
    val parking = RoadAhead.parking(parkingOptions, hud?.remainingM, arrived = false)
    // The suggestions on the way (ui/OnTheWay), one system for the bottom-left callout: the car parks on the final
    // approach become suggestions like the places on the highway (placed on the rest of the route once, when they
    // appear, not per fix), and one ranking decides the card; what loses it is behind its "+N".
    val parkingStops = remember(route, parking) {
        if (route != null && hud != null && parking.isNotEmpty()) OnTheWay.parkingStops(parking, route.line, route.cum, hud.travelled) else emptyList()
    }
    val onTheWay = if (hud != null) OnTheWay.rank(highway, hud.travelled, parkingStops, evNote != null) else null
    // The callout's full list, in its own panel over the map (OnTheWaySheet); closed again by Close, Continue, the
    // scrim or Back, or when there is nothing left to list.
    var onTheWayList by remember { mutableStateOf(OnTheWay.ListMode.CLOSED) }
    LaunchedEffect(onTheWay == null) { if (onTheWay == null) onTheWayList = OnTheWay.ListMode.CLOSED }
    // guidance-core's schematic for forks and exits (one object per step, mapped once),
    // else the route's own path through the junction with the other roads the map knows there (none
    // where the map says no other road meets a plain turn: that card would only repeat the turn).
    val coreView = hud?.junction
    val core = remember(coreView) { coreView?.takeIf { it.split }?.let(JunctionSchematic::fromCore) }
    val (branchHeadings, noOtherRoad) = remember(coreView) { JunctionSchematic.branchesFor(coreView) }
    // A sharp bend before the maneuver (nav/RouteBends): the picture is still of the maneuver, drawn from before the bend.
    val junctionM = hud?.let { it.bend?.toManeuverM ?: it.distanceToNext }
    val junction = if (hud != null && route != null && junctionM != null) {
        val bendBefore = hud.stepBendM
        val useCore = core != null && JunctionSchematic.beforeFor(bendBefore) == JunctionSchematic.BEFORE_M
        when (JunctionSchematic.source(hud.bend?.maneuver ?: hud.maneuver, junctionM, hud.then != null || bendBefore != null, hasCore = useCore, motorised = nav.mode.motorised, noOtherRoad = noOtherRoad)) {
            JunctionSchematic.Source.CORE -> core
            JunctionSchematic.Source.ROUTE -> {
                // The maneuver sits at a fixed distance along the route: recompute only when that changes.
                val at = hud.travelled + junctionM
                val before = JunctionSchematic.beforeFor(bendBefore)
                remember(route, (at / 10).toInt(), before, branchHeadings) { JunctionSchematic.from(route.line, route.cum, at, before, branchHeadings) }
            }
            null -> null
        }
    } else {
        null
    }

    // The junction picture hangs under the turn card, in its window; not while rerouting (TurnCardJunction).
    // Its lead grows with road speed (the posted/inferred limit stands in for the car's speed) so on a fast
    // road the picture is up well before the turn, not popping in right at it.
    val junctionLeadM = JunctionSchematic.Enlargement.leadFor(
        hud?.shownSpeedLimit?.let { l ->
            val kmh = if (l.unit.equals("mph", ignoreCase = true)) l.value * 1.60934 else l.value.toDouble()
            kmh / 3.6
        }
    )
    val junctionShown = TurnCardJunction.attached(junction, junctionM, rerouting, junctionLeadM)
    // The speed pill slides when the panels above it change; it snaps with reduced motion or battery saver.
    val still = LocalReduceMotion.current || frost.saver
    val openSatellites = {
        gpsDetails = !gpsDetails
        gpsDetailsAuto = false
    }
    HudScaffold(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .onGloballyPositioned { geometry.origin = it.positionInRoot() }
            // The HUD before the car and the camera tint in TalkBack's order; its parts ordered by HudOrder.
            .semantics {
                isTraversalGroup = true
                traversalIndex = -1f
            },
        onFrame = { geometry.frame = it },
        // The overview sheet is taller than the trip pill whose place it takes.
        pillMaxFraction = if (overview) 0.55f else 1f / 3,
        turn = {
            GlassTurnCard(
                hud, units, false, rerouting, routing.destination?.name,
                satellites = { satCount.value },
                simulating = nav.simulating,
                accuracyM = nav.accuracyM,
                satellitesOpen = gpsDetails,
                onSatellites = openSatellites,
                modifier = Modifier.hudOrder(HudOrder.TURN),
                announcement = announcement,
                notice = notice, noticeAnnounced = !nav.sound.plays(org.orbitmaps.app.nav.SoundKind.GUIDANCE),
                walkNote = walkNote,
                rerouteFailed = rerouting && rerouteFailed,
                gpsLine = GpsSignal.line(nav.simulating, nav.locationOff, nav.gpsLost, nav.estimating),
                junction = junction.takeIf { junctionShown },
            )
        },
        pill = {
          // The road being driven, in a small pill centred just above the trip bar (ui/RoadNamePill).
          Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // "Stop added: …" with Undo (ui/AheadStopUi), in this column so the HUD makes room for it.
            aheadUndo?.let { u -> AheadUndoChip(u, onUndo = vm.aheadStops::undoAdd, onGone = vm.aheadStops::dismissUndo, modifier = Modifier.hudOrder(HudOrder.PILL)) }
            RoadNamePill(hud?.road, Modifier.hudOrder(HudOrder.ROAD_LIMIT))
            if (overview) {
                OverviewSheet(
                    hud = hud,
                    units = units,
                    counts = counts,
                    secondsLeft = overviewSecondsLeft,
                    onStay = onStayInOverview,
                    onBack = { onOverview(false) },
                    modifier = Modifier.hudOrder(HudOrder.PILL),
                    stopLines = stopLines,
                    onShareEta = { vm.etaShareText()?.let { shareText(shareContext, it, "Share ETA") } },
                    onSkipStop = if (trip.remaining.isNotEmpty()) vm::skipNextStop else null,
                    onSatellites = {
                        onOverview(false)
                        gpsDetails = true
                        gpsDetailsAuto = false
                    },
                )
            } else {
                DriveTripBar(
                    hud = hud,
                    units = units,
                    simulating = nav.simulating,
                    simSpeed = simSpeed,
                    // The whole trip: what earlier routes of it (reroutes, legs) drove stays driven (nav/TripProgress).
                    progress = route?.let { org.orbitmaps.app.nav.TripProgress.fraction(nav.progressBeforeM, it.length, hud?.remainingM) },
                    // The same question as Back ("End navigation?"), so a stray tap does not end the trip.
                    onEnd = vm::requestEndNavigation,
                    onSimSpeed = onSimSpeed,
                    modifier = Modifier.hudOrder(HudOrder.PILL),
                    stopLine = stopLine,
                )
            }
          }
        },
        attribution = { Attribution(Modifier.hudOrder(HudOrder.CREDIT)) },
        // The trip's progress strip down the right edge (also the thin line on the trip bar), off while the
        // satellite panel spans the screen.
        rail = { DriveRail(route, nav.progressBeforeM, hud?.remainingM, hidden = gpsDetails, Modifier.hudOrder(HudOrder.RAIL)) },
        // The one speed pill, top-left right under the turn card and the panels below it (HudLayout); it
        // slides along when they grow or shrink, and compacts rather than leave when the room is short.
        speed = {
            val limit = hud?.shownSpeedLimit
            Box(Modifier.hudOrder(HudOrder.SPEED).slideToPlace(still)) {
                // A live measured fix shows the driven speed. While the position is dead-reckoned through
                // an outage the coasting estimate shows instead, dimmed ([estimated]); only a true loss
                // (no fix at all, location off) leaves the "—". Over-speed is judged on [live] only.
                val live = GpsSignal.speedLive(nav.simulating, nav.locationOff, nav.gpsLost)
                val estimated = !live && GpsSignal.speedShown(nav.simulating, nav.locationOff, nav.gpsLost, nav.estimating)
                val red = SpeedPill.redFill(alerts, live)
                DriveSpeedPill(
                    nav.speed, units, limit, RoadSigns.speedSign(country),
                    over = red, live = live, estimated = estimated,
                    // The trip's average speed (SpeedCluster) when no limit change or zone is pending.
                    secondary = SpeedPill.secondary(alerts.zone, alerts.callout, units, SpeedCluster.averageMps(nav.drivenM, nav.tripTimeS), red),
                    limitCue = limitCue,
                    // Over the limit: the average speed and the distance left grow under it, as before.
                    overRows = SpeedPill.overRows(red, alerts.zone, nav.drivenM, nav.tripTimeS, SpeedCluster.remainingM(hud?.routeLength, hud?.travelled), units),
                )
                // TalkBack, politely and once: over the limit, into and out of an average-speed zone.
                SpeedAnnouncement(alerts.overSeq, SpeedText.overSpeed(limit, units))
                val zoneText = when (val e = alerts.zoneEvent) {
                    is ZoneTracker.Event.Entered -> SpeedText.zoneEntered(alerts.zone, e, units)
                    is ZoneTracker.Event.Left -> SpeedText.zoneLeft(e, units)
                    null -> null
                }
                SpeedAnnouncement(alerts.zoneSeq, zoneText)
            }
        },
        // The hazard notes go with the pill: under it, nearest first (else beside it); one child each.
        notes = { for (n in notes) DriveNoteView(n, Modifier.hudOrder(HudOrder.SPEED).slideToPlace(still)) },
        // Bottom-left above the trip bar, kept off the car and its ring: the suggestions on the way (OnTheWay), the car
        // parks near the destination first on the final approach, else services, fuel and tolls ahead on the motorway.
        callout = {
            if (onTheWay != null && hud != null) {
                OnTheWayCard(
                    onTheWay, hud.travelled, units,
                    onExpand = { onTheWayList = OnTheWay.opened(onTheWayList) }, modifier = Modifier.hudOrder(HudOrder.ALERTS),
                    // The charger note goes with the highway, as before.
                    note = evNote.takeIf { highway != null },
                    onOpen = if (highway != null) ({ highwaySheet = true }) else null,
                    // Every kind, a car park too: the add-as-stop choice, the detour worked out on the tap.
                    onPlace = { vm.aheadStops.open(it, HighwayText.placeName(it), fromCard = true) },
                )
            }
        },
        buttons = {
            // One column at the right edge, wrapped into a second one when the band is short (ui/DriveButtonColumn).
            DriveButtonColumn(Modifier.hudOrder(HudOrder.BUTTONS)) {
                // As before the calmer redesign: overview, search, compass and sound; re-center once panned (ui/DriveButtons).
                val shown = DriveButtons.of(following, overview, northUp)
                // Emergency first, for the whole trip: the emergency card over the drive, which goes on underneath (ui/DriveEmergency).
                if (shown.emergency) EmergencyHudButton(onClick = vm.tripSafety::openEmergency)
                HudButton(Glyph.OVERVIEW, if (overview) "Back to guidance" else "Route overview", active = overview) { onOverview(!overview) }
                // Fuel, charging, toilets… ahead on the route (ui/SearchCategories, opened over the HUD).
                if (shown.search) HudButton(Glyph.SEARCH, "Search along route") { vm.categories.openAlongRoute() }
                // Compass: points a panned map north (re-centering then follows north-up), or takes a
                // north-up follow back to heading-up, in one eased move.
                if (shown.compass) CompassButton(cameraBearing, DriveButtons.compassLabel(following, northUp), onCompass)
                if (shown.locate) HudButton(Glyph.LOCATE, "Re-center on your position", onClick = onRecenter)
                // Voice, Alerts only or Mute: a tap goes to the next (SoundMode.next).
                HudButton(SoundModeUi.glyph(nav.sound), SoundModeUi.description(nav.sound)) { vm.setSoundMode(nav.sound.next) }
            }
        },
        // On the final approach the callout holds the car parks near the destination: keep its slot so it
        // shows reliably from PARKING_APPROACH_M, never starved by the speed pill or a hazard note.
        calloutPriority = onTheWay?.parkingFirst == true,
        wideStack = gpsDetails,
        turnJunction = junctionShown,
        headingUp = !northUp && nav.mode.headingUp,
        stack = { fitReserve ->
            // The alerts start at the top, under the turn card (the speed pill follows them in portrait).
            PriorityStack(Modifier.hudOrder(HudOrder.ALERTS), gap = 8.dp, onShown = { detailsOnScreen = SAT_PRIORITY in it }, fitReserve = fitReserve, fill = setOf(SAT_PRIORITY)) {
                // Top to bottom (composition order; priority only decides what is left out when there is no
                // room): the satellite panel (opened by the user or the trip's start) comes right under the turn card. The junction
                // picture and the GPS line are on the turn card; the highway card and the car parks near the destination are the callout.
                if (gpsDetails) {
                    SatellitePanel(
                        snapshot = { gnss.value },
                        simulating = nav.simulating,
                        onClose = {
                            gpsDetails = false
                            gpsDetailsAuto = false
                        },
                        modifier = Modifier.priority(SAT_PRIORITY),
                    )
                }
            }
        },
    )

    // The reroute cue floats over the HUD, eased in and out a single time. When hidden the
    // AnimatedVisibility draws nothing, so it costs no frames while idle.
    val reduced = LocalReduceMotion.current
    Box(Modifier.fillMaxSize().systemBarsPadding(), contentAlignment = Alignment.Center) {
        AnimatedVisibility(
            visible = showNewRoute,
            enter = fadeIn(OrbitMotion.spec(reduced)) + scaleIn(OrbitMotion.spec(reduced), initialScale = 0.9f),
            exit = fadeOut(OrbitMotion.spec(reduced)) + scaleOut(OrbitMotion.spec(reduced), targetScale = 0.9f),
        ) {
            NewRouteChip()
        }
    }

    // The callout's full list in its own panel: every suggestion a tap into the add-as-stop choice; under the highway sheet it can open.
    if (onTheWayList == OnTheWay.ListMode.SHEET && onTheWay != null && hud != null && !confirmEnd) {
        OnTheWaySheet(
            onTheWay, hud.travelled, units, onClose = { onTheWayList = OnTheWay.ListMode.CLOSED },
            note = evNote.takeIf { highway != null },
            onSheet = if (highway != null) ({ highwaySheet = true }) else null,
            onPlace = { vm.aheadStops.open(it, HighwayText.placeName(it), fromCard = true) },
        )
    }

    if (highwaySheet && highway != null && hud != null && !confirmEnd) {
        HighwaySheet(
            highway, hud.travelled, units, reminded, onRemind = vm::setReminder, onClose = { highwaySheet = false },
            onPlace = { vm.aheadStops.open(it, HighwayText.placeName(it), fromCard = false) },
        )
    }

    val choice = aheadChoice
    if (choice != null && !confirmEnd) {
        AheadStopChoice(
            choice,
            units,
            onAdd = {
                highwaySheet = false
                onTheWayList = OnTheWay.ListMode.CLOSED
                vm.aheadStops.add()
            },
            onShowOnMap = onShowPlace?.let { show ->
                {
                    vm.aheadStops.close()
                    highwaySheet = false
                    onTheWayList = OnTheWay.ListMode.CLOSED
                    show(choice.place.position)
                }
            },
            // From the card: the highway sheet on a highway, else the card's own list in its panel.
            onAllAhead = if (choice.fromCard && highway != null) {
                {
                    vm.aheadStops.close()
                    highwaySheet = true
                }
            } else if (choice.fromCard && onTheWay != null && onTheWay.all.size > 1) {
                {
                    vm.aheadStops.close()
                    onTheWayList = OnTheWay.opened(onTheWayList)
                }
            } else {
                null
            },
            onCancel = vm.aheadStops::close,
        )
    }

    if (confirmEnd) EndConfirm(onEnd = vm::stopNavigation, onKeepGoing = vm::keepNavigating)
}

/**
 * Measures the HUD parts and places them where [HudLayout] says. Each slot
 * may emit nothing. Measurement uses the turn card's real height, so a lane
 * strip or a "Then" row pushes the rail and the alert column down instead of
 * covering them. In portrait the alert column is measured before the speed
 * pill is placed, right below the column's content (the column's panel choice
 * leaves it room, see `fitReserve`); its hazard notes follow it. The follow
 * car with its compass ring is worked out with the camera's own rules
 * ([HudLayout.carKeepOut]) so the pill, the notes and the callout stay off it.
 */
@Composable
private fun HudScaffold(
    modifier: Modifier,
    onFrame: (HudFrame) -> Unit,
    /** The pill slot's tallest share of the screen (the overview sheet takes more than the pill). */
    pillMaxFraction: Float,
    turn: @Composable () -> Unit,
    pill: @Composable () -> Unit,
    attribution: @Composable () -> Unit,
    rail: @Composable () -> Unit,
    /** The speed pill (top-left, under the column's content). */
    speed: @Composable () -> Unit,
    /** The hazard notes, one child each, nearest first: under the speed pill, as many as fit. */
    notes: @Composable () -> Unit,
    /** The along-the-route callout (bottom-left above the trip pill, clear of the car). */
    callout: @Composable () -> Unit,
    /** The callout holds the car parks near the destination (final approach): it keeps its slot against the speed pill and its notes. */
    calloutPriority: Boolean = false,
    buttons: @Composable () -> Unit,
    /** The alert column; gets the room (px) it must leave free for the speed pill below its content. */
    stack: @Composable (fitReserve: () -> Int) -> Unit,
    /** True while the satellite panel is open: in portrait the alert column spans the full width. */
    wideStack: Boolean = false,
    /** The junction picture hangs under the turn card: the card may be that much taller (HudLayout.turnMaxHeight). */
    turnJunction: Boolean = false,
    /** The camera follows heading-up (the car sits low): the car's place follows the same rule. */
    headingUp: Boolean = true,
) {
    val density = LocalDensity.current.density
    val rules = remember(density) { HudLayout(density) }
    val reserve = remember { IntArray(1) }
    val stackContent: @Composable () -> Unit = { stack { reserve[0] } }
    // The map fills the window and this HUD sits inside the system bars: the car's place is worked out in the map's terms.
    val bars = WindowInsets.systemBars
    val direction = LocalLayoutDirection.current
    Layout(contents = listOf(turn, pill, attribution, rail, speed, buttons, stackContent, notes, callout), modifier = modifier) { m, c ->
        val w = c.maxWidth
        val h = c.maxHeight
        val col = rules.columnWidth(w.toFloat(), h.toFloat()).toInt().coerceAtLeast(0)
        val pillP = m[1].firstOrNull()?.measure(Constraints(minWidth = col, maxWidth = col, maxHeight = (h * pillMaxFraction).toInt()))
        val pillH = pillP?.height ?: 0
        val turnMax = rules.turnMaxHeight(w.toFloat(), h.toFloat(), pillH.toFloat(), turnJunction).toInt().coerceAtLeast(0)
        // Anchored to the top edge: the whole width in portrait, the left column in landscape.
        val turnW = rules.turnWidth(w.toFloat(), h.toFloat()).toInt().coerceAtLeast(0)
        val turnP = m[0].firstOrNull()?.measure(Constraints(minWidth = turnW, maxWidth = turnW, maxHeight = turnMax))
        // The car's place depends only on the free band (turn card, trip pill), never on the buttons, the speed pill or the callout.
        val band = rules.frame(w.toFloat(), h.toFloat(), (turnP?.height ?: 0).toFloat(), pillH.toFloat(), 0f, 0f, 0f, 0f).free
        val car = rules.carKeepOut(
            band, w.toFloat(), h.toFloat(),
            bars.getTop(this).toFloat(), bars.getBottom(this).toFloat(), bars.getLeft(this, direction).toFloat(), bars.getRight(this, direction).toFloat(),
            headingUp,
        )
        // The map buttons: the band's height, and the width beside the car's ring (ui/DriveButtonColumn wraps them in it).
        val buttonsRoom = rules.buttonsRoom(band, car, w.toFloat())
        val buttonsP = m[5].firstOrNull()?.measure(Constraints(maxWidth = buttonsRoom.first.toInt().coerceAtLeast(0), maxHeight = buttonsRoom.second.toInt().coerceAtLeast(0)))
        // The speed pill takes its natural size (over the limit it grows downward); the layout compacts it if need be.
        val speedP = m[4].firstOrNull()?.measure(Constraints(maxWidth = w / 3, maxHeight = h))
        // The notes and the callout take their natural width, up to what is left beside the buttons and the rail.
        val cornerW = rules.cornerMaxWidth(w.toFloat(), h.toFloat(), (buttonsP?.width ?: 0).toFloat()).toInt().coerceAtLeast(0)
        val noteP = m[7].map { it.measure(Constraints(maxWidth = cornerW, maxHeight = h)) }.filter { it.width > 0 && it.height > 0 }
        val calloutM = m[8].firstOrNull()
        val calloutSize = calloutM?.let { cm ->
            val natural = cm.maxIntrinsicWidth(h)
            if (natural <= 0) null else CalloutSize(natural.toFloat()) { width -> cm.maxIntrinsicHeight(width.toInt().coerceAtLeast(0)).toFloat() }
        }
        fun frameFor(contentH: Int, car: Slot?) = rules.frame(
            w.toFloat(), h.toFloat(),
            (turnP?.height ?: 0).toFloat(), pillH.toFloat(),
            (speedP?.width ?: 0).toFloat(), (speedP?.height ?: 0).toFloat(),
            (buttonsP?.width ?: 0).toFloat(), (buttonsP?.height ?: 0).toFloat(),
            wideStack = wideStack, stackContentHeight = contentH.toFloat(),
            notes = noteP.map { it.width.toFloat() to it.height.toFloat() },
            callout = calloutSize, calloutPriority = calloutPriority, car = car,
        )
        // First the alert column, in the room under the turn card: the speed pill shares that room, so the
        // panels it shows are picked to leave the pill's height free below them.
        val box = frameFor(0, car)
        reserve[0] = if (!box.landscape && speedP != null) speedP.height + rules.gap.toInt() else 0
        val stackP = m[6].firstOrNull()?.measure(Constraints(maxWidth = box.stackBox.w.toInt().coerceAtLeast(0), maxHeight = box.stackBox.h.toInt().coerceAtLeast(0)))
        val contentH = stackP?.get(StackContentBottom)?.takeIf { it != AlignmentLine.Unspecified } ?: 0
        val f = if (box.landscape) box else frameFor(contentH, car)
        onFrame(f)
        val attrP = m[2].firstOrNull()?.measure(Constraints(maxWidth = f.attribution.w.toInt().coerceAtLeast(0), maxHeight = f.attribution.h.toInt().coerceAtLeast(0)))
        val railP = f.rail?.let { r -> m[3].firstOrNull()?.measure(Constraints.fixed(r.w.toInt(), r.h.toInt())) }
        val calloutP = f.callout?.let { s -> calloutM?.measure(Constraints(maxWidth = s.w.toInt().coerceAtLeast(0), maxHeight = h)) }
        layout(w, h) {
            turnP?.place(f.turn.x.toInt(), f.turn.y.toInt())
            pillP?.place(f.pill.x.toInt(), f.pill.y.toInt())
            attrP?.place((f.attribution.x + (f.attribution.w - attrP.width) / 2).toInt(), (f.attribution.y + (f.attribution.h - attrP.height) / 2).toInt())
            f.rail?.let { r -> railP?.place(r.x.toInt(), r.y.toInt()) }
            f.buttons?.let { b -> buttonsP?.place(b.x.toInt(), b.y.toInt()) }
            stackP?.place(f.stackBox.x.toInt(), f.stackBox.y.toInt())
            f.callout?.let { s -> calloutP?.place(s.x.toInt(), (s.bottom - calloutP.height).toInt()) }
            // Last, so a compacted pill is never under a panel.
            f.speed?.let { s ->
                speedP?.placeWithLayer(s.x.toInt(), s.y.toInt()) {
                    scaleX = f.speedScale
                    scaleY = f.speedScale
                    transformOrigin = TransformOrigin(0f, 0f)
                }
            }
            f.notes.forEachIndexed { i, s -> noteP.getOrNull(i)?.place(s.x.toInt(), s.y.toInt()) }
        }
    }
}

/**
 * "End navigation?" after Back or the red End button during a trip: guidance never ends on one stray gesture.
 * A tap on the scrim keeps going; for TalkBack it is a pane with its two buttons only
 * (the scrim and the card take taps without being buttons themselves). The card is the
 * app's dialog card ([OrbitDialogCard]); it stays inside the drive screen rather than in a
 * dialog window, so picture-in-picture and the Back order (ui/BackPolicy) work as before.
 */
@Composable
private fun EndConfirm(onEnd: () -> Unit, onKeepGoing: () -> Unit) {
    val colors = LocalOrbitColors.current
    val keepGoing by rememberUpdatedState(onKeepGoing)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x66000000))
            .pointerInput(Unit) { detectTapGestures { keepGoing() } }
            .semantics { paneTitle = "End navigation?" },
        contentAlignment = Alignment.Center,
    ) {
        // Taps on the card itself must not reach the scrim behind it.
        OrbitDialogCard(
            title = { Text("End navigation?") },
            text = { Text("Guidance stops. The destination stays on the map.", color = colors.muted) },
            modifier = Modifier.padding(24.dp).widthIn(max = 360.dp).pointerInput(Unit) { detectTapGestures { } },
        ) {
            SecondaryButton("Keep going", Modifier.weight(1f), onClick = onKeepGoing)
            DangerButton("End", Modifier.weight(1f), onClick = onEnd)
        }
    }
}
