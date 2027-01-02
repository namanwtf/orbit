package org.orbitmaps.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.drive.CruiseEssentials
import org.orbitmaps.app.drive.CruiseText
import org.orbitmaps.app.drive.CruiseUi
import org.orbitmaps.app.drive.FreeAheadText
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.map.MapController
import org.orbitmaps.app.map.MapGesture
import org.orbitmaps.app.nav.CameraModel
import org.orbitmaps.app.nav.CameraPose
import org.orbitmaps.app.nav.CarScale
import org.orbitmaps.app.nav.PoseSmoother
import org.orbitmaps.app.nav.PuckLook
import org.orbitmaps.app.search.categories.SearchCategory
import org.orbitmaps.app.ui.theme.LocalFrost
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import org.orbitmaps.app.ui.theme.LocalReduceMotion
import org.orbitmaps.app.ui.theme.ReduceMotion
import kotlin.math.abs

/** Where the car sits on screen while driving (fraction of the map height), as the guided drive. */
private const val DRIVE_FOCAL_Y = 0.68f

/** Camera tilt while driving without a destination. */
private const val DRIVE_PITCH = 45.0

/** Zoom changes smaller than this made by the user's pinch are not a pinch (the follow's own easing). */
private const val PINCH_EPS = 0.05

/**
 * Free drive on the map: the car at the follow camera's focal point, the camera
 * following with the speed-based zoom (a pinch keeps its offset, a drag stops
 * the follow), and the HUD: speed, limit and road, speed warnings, and what is
 * ahead along the road (cameras, average-speed zones, tolls, fuel). It reuses
 * the guided drive's parts and leaves that HUD alone.
 */
@Composable
fun FreeDriveHost(
    vm: AppViewModel,
    map: MapController?,
    units: Units,
    car3d: Boolean,
    /** Battery saver on (Orbit's switch or the system's): the free-drive camera lies flat (2D, no tilt). */
    saver: Boolean = false,
    following: Boolean,
    onFollowing: (Boolean) -> Unit,
    cameraBearing: State<Float>,
    cameraPitch: State<Float>,
    cameraZoom: State<Float>,
    targetBearing: MutableFloatState,
    focalY: MutableFloatState,
    northUp: Boolean,
    onCompass: () -> Unit,
    carAtFocus: Boolean = true,
    /** Where the panels went, for the map's names to keep off them (ui/DriveKeepOut). */
    panels: DrivePanels? = null,
) {
    val drive by vm.freeDrive.ui.collectAsStateWithLifecycle()
    val country by vm.country.collectAsStateWithLifecycle()
    val still = LocalReduceMotion.current
    val frost = LocalFrost.current
    val colors = LocalOrbitColors.current
    val nowFollowing by rememberUpdatedState(following)

    // A new drive starts following, heading-up, at the shared focal point.
    LaunchedEffect(Unit) {
        onFollowing(true)
        focalY.floatValue = DRIVE_FOCAL_Y
    }

    // A pinch keeps the zoom the user chose as an offset on the speed-based zoom; a drag leaves the follow.
    val zoomBias = remember { doubleArrayOf(0.0, Double.NaN) }
    DisposableEffect(map) {
        val m = map
        val previous = m?.onUserGesture
        m?.onUserGesture = { kind, zoom ->
            previous?.invoke(kind, zoom)
            if (kind != MapGesture.PAN && nowFollowing) {
                val sent = zoomBias[1]
                if (!sent.isNaN() && abs(zoom - sent) > PINCH_EPS) {
                    zoomBias[0] = (zoom - (sent - zoomBias[0])).coerceIn(-CameraModel.MAX_ZOOM_BIAS, CameraModel.MAX_ZOOM_BIAS)
                }
            }
        }
        onDispose {
            m?.onUserGesture = previous
            // Leaving the drive: a flat map again, over where the car is.
            vm.location.value?.let { loc -> m?.flyTo(LngLat(loc.longitude, loc.latitude), 16.0, ReduceMotion.cameraMs(600, still)) }
        }
    }

    // The follow camera: one eased move per fix, none while the car is held still.
    val bearingEased = remember { doubleArrayOf(Double.NaN) }
    LaunchedEffect(map, drive.shown, following, northUp, saver) {
        val m = map ?: return@LaunchedEffect
        val shown = drive.shown ?: return@LaunchedEffect
        if (!following) {
            bearingEased[0] = Double.NaN
            return@LaunchedEffect
        }
        // Standing still the fix has no heading: keep the eased one, else the drive's last heading, else north,
        // so the car at the focal point always points somewhere (drive/FreeDriveUi.puckHeading).
        val course = shown.heading ?: if (bearingEased[0].isNaN()) drive.puckHeading else bearingEased[0]
        val dead = if (drive.speedMps < PoseSmoother.LOW_SPEED_MPS) PoseSmoother.LOW_SPEED_DEAD_ZONE_DEG else PoseSmoother.DEAD_ZONE_DEG
        val step = PoseSmoother.MAX_TURN_RATE_DEG_PER_S * (drive.fixIntervalMs.coerceIn(500, 3000) / 1000.0)
        val b = if (bearingEased[0].isNaN()) course else PoseSmoother.easeBearing(bearingEased[0], course, dead, step)
        bearingEased[0] = b
        targetBearing.floatValue = b.toFloat()
        val base = CameraModel.zoomFor(drive.speedMps)
        val zoom = CameraModel.applyZoomBias(base, zoomBias[0])
        zoomBias[1] = zoom
        // Battery saver lays the camera flat (2D, no tilt): fewer tiles towards the horizon.
        val pose = CameraPose(shown.position, if (northUp) 0.0 else b, zoom, if (saver) 0.0 else DRIVE_PITCH)
        m.follow(pose, ReduceMotion.cameraMs(drive.fixIntervalMs + 50, still), focalY.floatValue)
    }

    // The car at the focal point (the map's own puck is hidden while following: MainScreen), once the
    // camera has come back to the car ([carAtFocus]); until then the map car marks it (map/FollowHandover).
    if (following && carAtFocus && drive.shown != null) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val w = constraints.maxWidth
            val h = constraints.maxHeight
            val density = LocalDensity.current
            val carPx = with(density) { 44.dp.roundToPx() }
            val carRotation = remember { derivedStateOf { angleDelta(cameraBearing.value.toDouble(), targetBearing.floatValue.toDouble()).toFloat() } }
            val latBucket = drive.shown?.position?.lat?.toInt() ?: 0
            val carSizeDp by remember(latBucket) { derivedStateOf { CarScale.spriteDp(cameraZoom.value.toDouble(), latBucket.toDouble()) } }
            val spritePx = with(density) { carSizeDp.dp.roundToPx() }
            // GPS signal lost: the car stays where the last fix put it, greyed, as the navigation's estimated puck.
            // Under an overhead deck it is not driving on it is faded too, so the bridge reads as overhead
            // (map/CarUnderDeck); combined so neither dim is lost. The overlay draws over the 3D map, so a
            // deck cannot occlude it — MainScreen feeds the car's position to the controller each fix.
            val underDeck by remember(map) { map?.carUnderDeck ?: kotlinx.coroutines.flow.MutableStateFlow(false) }.collectAsStateWithLifecycle()
            val alpha = minOf(
                if (drive.gpsLost) PuckLook.DIMMED_ALPHA else 1f,
                if (underDeck) org.orbitmaps.app.map.CarUnderDeck.UNDER_OPACITY else 1f,
            )
            val said = if (drive.gpsLost) "Your last known position, GPS signal lost" else "Your position"
            val shadowWpx = with(density) { ContactShadowSize.widthDp(carSizeDp).dp.roundToPx() }
            val shadowHpx = with(density) { ContactShadowSize.heightDp(carSizeDp).dp.roundToPx() }
            val focalPx = org.orbitmaps.app.map.FollowFocus.px(focalY.floatValue, h)
            ContactShadow(cameraPitch, carSizeDp, Modifier.offset { IntOffset(w / 2 - shadowWpx / 2, focalPx - shadowHpx / 2) }, alpha)
            val ringPx = with(density) { COMPASS_RING_DP.dp.roundToPx() }
            CompassRing(cameraBearing, cameraPitch, Modifier.offset { IntOffset(w / 2 - ringPx / 2, focalPx - ringPx / 2) }, carRotation)
            // The car (the arrow with the 3D-car setting off), as while navigating, standing still included:
            // it points along targetBearing, the eased course or the last heading or north.
            val drewSprite = car3d &&
                CarSprite(carRotation, cameraPitch, carSizeDp, Modifier.offset { IntOffset(w / 2 - spritePx / 2, focalPx - spritePx / 2) }, alpha, said)
            if (!drewSprite) CarArrow(carRotation, cameraPitch, Modifier.offset { IntOffset(w / 2 - carPx / 2, focalPx - carPx / 2) }, alpha, said)
        }
    }

    val limit = drive.limit
    val alerts = drive.alerts
    val cameraAlert = drive.camera?.let { RoadAhead.camera(it, 0.0, drive.speedMps, limit?.takeIf { l -> !l.inferred }) }
    if (cameraAlert?.pulse == true) CameraEdgePulse(strong = cameraAlert.speeding, animate = !frost.saver && !still)
    DriveOverSpeedGlow(alerts, batterySaver = frost.saver, reduceMotion = still)
    val lines = remember(drive.ahead, units) { FreeAheadText.lines(drive.ahead, units) }

    // The notes under the speed pill (ui/DriveNotes): the camera within reach and the one further ahead,
    // and a limit change while an average-speed check holds the pill's small text.
    val notes = DriveNotes.ordered(
        cameraAlert?.let { DriveNotes.camera(it, units) },
        DriveNotes.farCamera(alerts.callout, units),
        DriveNotes.limitChange(alerts.callout, inZone = alerts.zone != null, units),
    )

    // The speed pill slides when the notes or room change; it snaps with reduced motion or battery saver.
    val slideStill = still || frost.saver
    Box(Modifier.fillMaxSize().systemBarsPadding().padding(12.dp)) {
        if (drive.shown == null) {
            AlertChip("Waiting for GPS…", Modifier.align(Alignment.Center))
        } else if (drive.gpsLost) {
            // Fixes stopped (a tunnel, indoors, GPS off): said plainly; it goes with the next fix.
            AlertChip("GPS signal lost", Modifier.align(Alignment.Center))
        }
        // Right edge: Emergency (the card over the drive, ui/DriveEmergency), the compass, and re-center once the map is panned (ui/DriveButtons).
        val shown = DriveButtons.of(following, overview = false, northUp = northUp)
        Column(Modifier.align(Alignment.CenterEnd).onGloballyPositioned { panels?.put("buttons", it.boundsInRoot()) }, verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.End) {
            if (shown.emergency) EmergencyHudButton(onClick = vm.tripSafety::openEmergency)
            if (shown.compass) CompassButton(cameraBearing, DriveButtons.compassLabel(following, northUp), onCompass)
            if (shown.locate) HudButton(Glyph.LOCATE, "Re-center on your position") { onFollowing(true) }
        }
        // Top-left the speed pill with its notes, as while navigating; top-right what the drive is; bottom-left what
        // is ahead (kept off the car and its compass ring), the road being driven centred (ui/RoadNamePill), and Stop.
        FreeDriveLayout(
            focalY = focalY.floatValue,
            panels = panels,
            chip = {
                // The mode chip is also the cruise switch: tap it to enter the ambient cruise layer or leave it.
                val cruiseOn = drive.cruise.active
                Frosted(
                    Modifier.clickable(
                        onClickLabel = if (cruiseOn) "Leave cruise" else "Enter cruise",
                        role = Role.Button,
                    ) { if (cruiseOn) vm.leaveCruise() else vm.enterCruise() },
                    RoundedCornerShape(18.dp),
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            .semantics(mergeDescendants = true) { contentDescription = if (cruiseOn) "Cruise on" else "Free drive" },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlyphIcon(Glyph.ROUTE, colors.accentInk, 18.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(if (cruiseOn) "Cruise" else "Free drive", color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            speed = {
                Box(Modifier.slideToPlace(slideStill)) {
                    val live = !drive.gpsLost
                    val red = SpeedPill.redFill(alerts, live)
                    DriveSpeedPill(
                        drive.speedMps, units, limit, RoadSigns.speedSign(country),
                        over = red, live = live,
                        // The trip's average speed (SpeedCluster) when no limit change or zone is pending.
                        secondary = SpeedPill.secondary(alerts.zone, alerts.callout, units, SpeedCluster.averageMps(drive.drivenM, drive.elapsedS), red),
                        // Over the limit: the average speed and the distance left grow under it (no route here: a dash), as before.
                        overRows = SpeedPill.overRows(red, alerts.zone, drive.drivenM, drive.elapsedS, null, units),
                    )
                    SpeedAnnouncement(alerts.overSeq, SpeedText.overSpeed(limit, units))
                }
            },
            notes = { for (n in notes) DriveNoteView(n, Modifier.slideToPlace(slideStill)) },
            ahead = { if (lines.isNotEmpty()) AheadPanel(lines) },
            road = { RoadNamePill(drive.road) },
            stop = { StopButton(onClick = vm::stopFreeDrive) },
        )
        // The calm cruise HUD: the coming junction/exit and the nearest essentials, top-centre under the
        // mode chip, in the drive screen's frosted dark style. Only while cruise is on; drawn over the map.
        if (drive.cruise.active) {
            CruisePanel(drive.cruise, units, Modifier.align(Alignment.TopCenter).padding(top = 52.dp))
        }
    }
}

/**
 * The cruise layer's ambient card: the coming junction or exit with its distance, then the nearest
 * essentials (fuel, charging, rest), each a quiet line. Nothing here duplicates free drive's own HUD —
 * the speed, limit, over-limit cue and camera/toll callouts stay exactly where they were.
 */
@Composable
private fun CruisePanel(cruise: CruiseUi, units: Units, modifier: Modifier) {
    val c = LocalOrbitColors.current
    val ahead = cruise.whatAhead
    if (ahead == null && cruise.essentials.isEmpty()) return
    Frosted(modifier.widthIn(max = 340.dp), RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (ahead != null) {
                Row(
                    Modifier.semantics(mergeDescendants = true) { contentDescription = CruiseText.whatAhead(ahead, units) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlyphIcon(Glyph.ROUTE, c.accentInk, 20.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(ahead.label, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(8.dp))
                    Text("${units.distance(ahead.distanceM)}", color = c.muted, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
            for (e in cruise.essentials) {
                Row(
                    Modifier.semantics(mergeDescendants = true) { contentDescription = CruiseText.essential(e, units) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when (e.kind) {
                        CruiseEssentials.Kind.FUEL -> CategoryIcon(SearchCategory.FUEL, c.muted, 18.dp)
                        CruiseEssentials.Kind.CHARGING -> CategoryIcon(SearchCategory.EV_CHARGING, c.muted, 18.dp)
                        CruiseEssentials.Kind.REST -> GlyphIcon(Glyph.SERVICES, c.muted, 18.dp)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(CruiseText.essential(e, units), color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/**
 * Free drive's own places (dp, inside the system bars and a 12 dp margin): the speed pill top-left with
 * its notes under it ([SpeedCorner]), the "Free drive" chip top-right, Stop bottom-left with the road
 * name centred above it, and what is ahead bottom-left above them, placed by [CalloutPlacement] so it
 * never covers the car and its compass ring at [focalY]. The compass and re-center buttons (centre
 * right) are left a column of their own.
 */
@Composable
private fun FreeDriveLayout(
    focalY: Float,
    panels: DrivePanels?,
    chip: @Composable () -> Unit,
    speed: @Composable () -> Unit,
    notes: @Composable () -> Unit,
    ahead: @Composable () -> Unit,
    road: @Composable () -> Unit,
    stop: @Composable () -> Unit,
) {
    val bars = androidx.compose.foundation.layout.WindowInsets.systemBars
    val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
    val placed = Modifier.onGloballyPositioned { panels?.origin = it.positionInRoot() }
    androidx.compose.ui.layout.Layout(contents = listOf(chip, speed, notes, ahead, road, stop), modifier = Modifier.fillMaxSize().then(placed)) { m, c ->
        val w = c.maxWidth
        val h = c.maxHeight
        val gap = 8.dp.toPx()
        val pad = 12.dp.toPx()
        val loose = androidx.compose.ui.unit.Constraints(maxWidth = w, maxHeight = h)
        val stopP = m[5].firstOrNull()?.measure(loose)
        val roadP = m[4].firstOrNull()?.measure(loose)
        val chipP = m[0].firstOrNull()?.measure(loose)
        val stopY = h - (stopP?.height ?: 0)
        val roadY = stopY - (if (roadP != null && roadP.height > 0) roadP.height + gap.toInt() else 0)
        // The car at the follow camera's focal point, its ring round it, in this layout's terms (the map fills the window).
        val mapH = bars.getTop(this) + h + 2 * pad + bars.getBottom(this)
        val mapW = bars.getLeft(this, direction) + w + 2 * pad + bars.getRight(this, direction)
        val carY = org.orbitmaps.app.map.FollowFocus.px(focalY, mapH.toInt()) - bars.getTop(this) - pad
        val carX = mapW / 2f - bars.getLeft(this, direction) - pad
        val half = COMPASS_RING_DP.dp.toPx() / 2
        val car = Slot(carX - half, carY - half, 2 * half, 2 * half)
        // What is ahead: bottom-left above the road name, at most 420 dp wide, off the car and its ring.
        val aheadM = m[3].firstOrNull()
        val aheadCol = Slot(0f, 0f, minOf(w.toFloat(), 420.dp.toPx()), (roadY - gap).coerceAtLeast(0f))
        var aheadSlot = aheadM?.let { am ->
            val natural = am.maxIntrinsicWidth(h)
            if (natural <= 0) null else CalloutPlacement.place(aheadCol, natural.toFloat(), { am.maxIntrinsicHeight(it.toInt().coerceAtLeast(0)).toFloat() }, car, gap, CalloutPlacement.MIN_BESIDE_DP.dp.toPx())
        }
        // The speed pill and its notes, top-left; they stop short of the buttons' column on the right.
        val buttonsRoom = (48.dp.toPx() + gap)
        val speedP = m[1].firstOrNull()?.measure(androidx.compose.ui.unit.Constraints(maxWidth = w / 3, maxHeight = h))
        val noteMax = (w - buttonsRoom).toInt().coerceIn(0, 300.dp.roundToPx())
        val noteP = m[2].map { it.measure(androidx.compose.ui.unit.Constraints(maxWidth = noteMax, maxHeight = h)) }.filter { it.width > 0 && it.height > 0 }
        val chipSlot = chipP?.let { Slot((w - it.width).toFloat(), 0f, it.width.toFloat(), it.height.toFloat()) }
        val corner = speedP?.takeIf { it.width > 0 && it.height > 0 }?.let { sp ->
            SpeedCorner.place(
                0f, 0f, sp.width.toFloat(), sp.height.toFloat(), noteP.map { it.width.toFloat() to it.height.toFloat() },
                bottomLimit = roadY - gap, rightLimit = w - buttonsRoom, obstacles = listOfNotNull(car, chipSlot), gap = gap, noteGap = 6.dp.toPx(),
            )
        }
        // What is ahead waits while the speed pill or a note needs its place.
        val taken = listOfNotNull(corner?.pill) + (corner?.notes ?: emptyList())
        aheadSlot = aheadSlot?.takeIf { s -> taken.none { it.overlaps(s.grow(gap)) } }
        val aheadP = aheadSlot?.let { s -> aheadM?.measure(androidx.compose.ui.unit.Constraints(maxWidth = s.w.toInt().coerceAtLeast(0), maxHeight = h)) }
        // What the map's names keep off (ui/DriveKeepOut), as placed below.
        panels?.laidOut = listOfNotNull(
            stopP?.let { Slot(0f, stopY.toFloat(), it.width.toFloat(), it.height.toFloat()) },
            roadP?.let { Slot(((w - it.width) / 2).toFloat(), roadY.toFloat(), it.width.toFloat(), it.height.toFloat()) },
            chipP?.let { Slot((w - it.width).toFloat(), 0f, it.width.toFloat(), it.height.toFloat()) },
            aheadSlot?.let { s -> aheadP?.let { Slot(s.x, s.bottom - it.height, it.width.toFloat(), it.height.toFloat()) } },
            corner?.pill,
        ) + (corner?.notes ?: emptyList())
        layout(w, h) {
            stopP?.place(0, stopY)
            roadP?.place((w - roadP.width) / 2, roadY)
            chipP?.place(w - chipP.width, 0)
            aheadSlot?.let { s -> aheadP?.place(s.x.toInt(), (s.bottom - aheadP.height).toInt()) }
            corner?.let { k ->
                speedP?.placeWithLayer(k.pill.x.toInt(), k.pill.y.toInt()) {
                    scaleX = k.scale
                    scaleY = k.scale
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                }
                k.notes.forEachIndexed { i, s -> noteP.getOrNull(i)?.place(s.x.toInt(), s.y.toInt()) }
            }
        }
    }
}

/** The things ahead along the road, one line each. */
@Composable
private fun AheadPanel(lines: List<org.orbitmaps.app.drive.AheadLine>) {
    val c = LocalOrbitColors.current
    Frosted(Modifier, RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (line in lines) {
                Row(Modifier.semantics(mergeDescendants = true) { contentDescription = line.text }, verticalAlignment = Alignment.CenterVertically) {
                    when (line.kind) {
                        org.orbitmaps.app.drive.AheadLine.Kind.ZONE -> GlyphIcon(Glyph.CAMERA, c.muted, 18.dp)
                        org.orbitmaps.app.drive.AheadLine.Kind.TOLL -> GlyphIcon(Glyph.TOLL, c.muted, 18.dp)
                        org.orbitmaps.app.drive.AheadLine.Kind.FUEL -> CategoryIcon(SearchCategory.FUEL, c.muted, 18.dp)
                        org.orbitmaps.app.drive.AheadLine.Kind.SERVICES -> GlyphIcon(Glyph.SERVICES, c.muted, 18.dp)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(line.text, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** The obvious way out of free drive: a wide red button with "Stop". */
@Composable
private fun StopButton(onClick: () -> Unit) {
    val c = LocalOrbitColors.current
    Frosted(
        Modifier.widthIn(min = 160.dp, max = 260.dp).clickable(onClickLabel = "Stop driving", role = Role.Button, onClick = onClick),
        RoundedCornerShape(24.dp),
        tint = c.dangerFill,
    ) {
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 14.dp).semantics(mergeDescendants = true) { contentDescription = "Stop free drive" },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            GlyphIcon(Glyph.STOP, Color.White, 22.dp)
            Spacer(Modifier.width(10.dp))
            Text("Stop", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
    }
}
