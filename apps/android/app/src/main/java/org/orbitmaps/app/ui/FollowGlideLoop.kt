package org.orbitmaps.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.State
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.orbitmaps.app.map.MapController
import org.orbitmaps.app.nav.CameraPose
import org.orbitmaps.app.nav.FollowGlide
import org.orbitmaps.app.nav.HudState
import org.orbitmaps.app.nav.RouteInfo
import org.orbitmaps.app.nav.TravelMode

/**
 * The navigation follow camera's per-frame glide (nav/FollowGlide) for the drive screen: [onFix]
 * once per fix, and [FollowGlideLoop] draws the frames in between while the car moves.
 */
class FollowGlideDriver {
    val glide = FollowGlide()
    private val fixes = MutableStateFlow(0L)

    /** Frames are wanted from now on (a fix, or a stop that settles the car). */
    internal val wake: MutableStateFlow<Long> get() = fixes

    /**
     * A fix for the follow camera: the shown position on or off the route line, the pose it asks for.
     * [northUp] is the compass toggle; on foot ([mode]) the camera stays north-up whatever it says.
     */
    fun onFix(route: RouteInfo, hud: HudState, pose: CameraPose, puckBearing: Double, speedMps: Double, intervalMs: Int, northUp: Boolean, mode: TravelMode) {
        glide.onFix(
            FollowGlide.Target(
                line = route.line,
                cum = route.cum,
                onLine = hud.onRouteLine,
                along = hud.travelled,
                position = hud.position,
                heading = puckBearing,
                speedMps = if (hud.held) 0.0 else speedMps,
                zoom = pose.zoom,
                pitch = pose.pitch,
                northUp = FollowGlide.northUp(northUp, mode),
                intervalMs = intervalMs,
                leftHandTraffic = route.leftHandTraffic,
            ),
            now(),
        )
        fixes.value++
    }

    /** The car is held at a stop: the glide settles where it is heading and stops drawing. */
    fun hold() {
        glide.hold(now())
        fixes.value++
    }

    /**
     * The compass was tapped while gliding: the camera turns north-up or back to heading-up from where
     * it is, frame by frame, even with the car standing. False when the glide has nothing to follow yet.
     */
    fun northUp(compass: Boolean, mode: TravelMode): Boolean {
        if (!glide.setNorthUp(FollowGlide.northUp(compass, mode))) return false
        fixes.value++
        return true
    }

    /** The camera stopped following (a pan, the overview, the trip ended): the next follow starts from the screen. */
    fun reset() {
        glide.reset()
    }

    companion object {
        /** The frame clock's time base (withFrameNanos gives System.nanoTime-based frame times). */
        fun now(): Long = System.nanoTime() / 1_000_000
    }
}

/** How long the follow loop sleeps between frames under its frame cap. Kept apart for unit tests. */
object FramePacing {
    /**
     * Woken this much before the next frame is due, so the display refresh that carries it is not
     * missed when the main thread is a little late (a 120 Hz refresh is 8.3 ms apart).
     */
    const val MARGIN_MS = 8L

    /** Sleep before asking for the next frame, [sinceSentMs] after the last one went to the map; 0: ask now. */
    fun idleMs(sinceSentMs: Long, minGapMs: Long): Long = (minGapMs - sinceSentMs - MARGIN_MS).coerceAtLeast(0L)
}

/**
 * Runs the glide frame by frame while [enabled] (navigating, following, motion allowed) and the
 * screen is started: after each fix it draws frames, no faster than [maxFps], until the glide
 * settles (nothing moves: the car stands), then waits for the next fix without asking for a
 * frame. Each frame also ends the driven part of the route under the car (MapController.trailFrame).
 * [puckBearing] gets the car's bearing per frame; [cameraBearing] the bearing the camera
 * was put at (NaN while the glide does not drive it, a hand on the map included), so the car is
 * turned against the very camera it is drawn on.
 */
@Composable
fun FollowGlideLoop(
    driver: FollowGlideDriver,
    controller: MapController?,
    enabled: Boolean,
    focalY: State<Float>,
    maxFps: Int,
    puckBearing: MutableFloatState,
    cameraBearing: MutableFloatState,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(driver, controller, enabled, maxFps) {
        cameraBearing.floatValue = Float.NaN
        val c = controller ?: return@LaunchedEffect
        if (!enabled) {
            // The fixes move the end of the driven part again (map/TrailLayers).
            c.trailGlideOff()
            return@LaunchedEffect
        }
        val minGapMs = (1000 / maxFps.coerceAtLeast(1)) - 2L
        try {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Back on screen: pick up from wherever the camera is.
                var seed = true
                var seen = -1L
                var lastSent = 0L
                while (true) {
                    driver.wake.first { it != seen }
                    seen = driver.wake.value
                    var more = true
                    var sentAt: Long
                    while (more) {
                        sentAt = -1L
                        more = withFrameNanos { frameNs ->
                            val now = frameNs / 1_000_000
                            if (c.fingersDown) {
                                // The hand moves the map; afterwards the glide starts from where it left it.
                                seed = true
                                cameraBearing.floatValue = Float.NaN
                                return@withFrameNanos false
                            }
                            if (seed || driver.glide.needsSeed) {
                                c.cameraPose()?.let { driver.glide.rebase(it, now) }
                                seed = false
                            }
                            if (now - lastSent < minGapMs) {
                                sentAt = lastSent
                                return@withFrameNanos true
                            }
                            val f = driver.glide.frame(now) ?: return@withFrameNanos false
                            if (!c.followFrame(f.pose, focalY.value)) return@withFrameNanos false
                            lastSent = now
                            sentAt = now
                            // The driven part ends under the car as drawn in this very frame.
                            c.trailFrame(driver.glide.shownLine, driver.glide.shownAlong)
                            puckBearing.floatValue = f.puckBearing.toFloat()
                            cameraBearing.floatValue = f.pose.bearing.toFloat()
                            true
                        }
                        // Sleep until just before the next frame is due instead of waking on every
                        // display refresh (60-144 Hz) only to skip it under the 30 (20) fps cap.
                        if (more && sentAt >= 0) {
                            val idle = FramePacing.idleMs(FollowGlideDriver.now() - sentAt, minGapMs)
                            if (idle > 0) delay(idle)
                        }
                    }
                }
            }
        } finally {
            cameraBearing.floatValue = Float.NaN
            c.trailGlideOff()
        }
    }
}
