package org.orbitmaps.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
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
    LaunchedEffect(map, drive.shown, following, northUp) {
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
        val pose = CameraPose(shown.position, if (northUp) 0.0 else b, zoom, DRIVE_PITCH)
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
            val alpha = if (drive.gpsLost) PuckLook.DIMMED_ALPHA else 1f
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

    // The notes above the speed pill (ui/DriveNotes): the camera within reach and the one further ahead,
    // and a limit change while an average-speed check holds the pill's small text.
    val notes = DriveNotes.ordered(
        cameraAlert?.let { DriveNotes.camera(it, units) },
        DriveNotes.farCamera(alerts.callout, units),
        DriveNotes.limitChange(alerts.callout, inZone = alerts.zone != null, units),
    )

    Box(Modifier.fillMaxSize().systemBarsPadding().padding(12.dp)) {
        // Top right: what the drive is (the road being driven is the pill at the bottom, as while navigating).
        Frosted(Modifier.align(Alignment.TopEnd), RoundedCornerShape(18.dp)) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(Glyph.ROUTE, colors.accentInk, 18.dp)
                Spacer(Modifier.width(6.dp))
                Text("Free drive", color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (drive.shown == null) {
            AlertChip("Waiting for GPS…", Modifier.align(Alignment.Center))
        } else if (drive.gpsLost) {
            // Fixes stopped (a tunnel, indoors, GPS off): said plainly; it goes with the next fix.
            AlertChip("GPS signal lost", Modifier.align(Alignment.Center))
        }
        // Right edge: the compass, and re-center once the map is panned (ui/DriveButtons).
        val shown = DriveButtons.of(following, overview = false, northUp = northUp)
        Column(Modifier.align(Alignment.CenterEnd), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.End) {
            if (shown.compass) CompassButton(cameraBearing, DriveButtons.compassLabel(following, northUp), onCompass)
            if (shown.locate) HudButton(Glyph.LOCATE, "Re-center on your position") { onFollowing(true) }
        }
        // Bottom: what is ahead, the notes and the speed pill, the road being driven centred (ui/RoadNamePill),
        // and the Stop button.
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.widthIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (lines.isNotEmpty()) AheadPanel(lines)
                NotesAbovePill(notes) {
                    Box {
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
                }
            }
            RoadNamePill(drive.road, Modifier.align(Alignment.CenterHorizontally))
            StopButton(onClick = vm::stopFreeDrive)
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
