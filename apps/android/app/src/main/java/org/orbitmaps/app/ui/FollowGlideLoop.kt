package org.orbitmaps.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.State
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalView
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
import kotlin.math.ceil
import kotlin.math.floor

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

/**
 * How long the follow loop sleeps between frames under its frame cap. Kept apart for unit tests.
 *
 * A frame callback is one wake-up of the main thread on a display refresh, whether it draws or
 * not, so the loop sleeps until just after the refresh before the one its next frame is due on:
 * the frame callback it then asks for runs on that very refresh. At 30 fps that is 30 wake-ups a
 * second on a 60, 90 or 120 Hz screen (all three refresh 33.3 ms after a refresh), never one per
 * refresh, and the frames go out on the same refreshes as with a callback on every refresh.
 */
object FramePacing {
    /**
     * Without the display's refresh period: woken this much before the next frame is due, so the
     * refresh that carries it is not missed when the main thread is a little late (a 120 Hz
     * refresh is 8.3 ms apart). On a 120 Hz screen that wakes it one refresh early: two frame
     * callbacks per frame drawn.
     */
    const val MARGIN_MS = 8L

    /**
     * With the refresh period: woken this long after the refresh before the due one (frame times
     * are whole milliseconds, so this keeps the wake-up past that refresh). The rest of that
     * refresh period (6.8 ms at 120 Hz, 15 ms at 60 Hz) is room for the main thread to be late.
     */
    const val AFTER_REFRESH_MS = 1.5

    /**
     * Sleep before asking for the next frame, [sinceSentMs] after the last one went to the map,
     * frames at least [minGapMs] apart on a display refreshing every [refreshMs] (0 or less:
     * unknown); 0: ask now.
     */
    fun idleMs(sinceSentMs: Long, minGapMs: Long, refreshMs: Double = 0.0): Long {
        if (!(refreshMs >= MIN_REFRESH_MS)) return (minGapMs - sinceSentMs - MARGIN_MS).coerceAtLeast(0L)
        // The first refresh at least minGapMs after the one the last frame went out on.
        val due = ceil(minGapMs / refreshMs - 1e-6) * refreshMs
        return floor(due - refreshMs + AFTER_REFRESH_MS - sinceSentMs).toLong().coerceAtLeast(0L)
    }

    /** The refresh period (ms) of a display refreshing [hz] times a second, 0 when it does not say. */
    fun refreshMs(hz: Float?): Double = if (hz != null && hz in 1f..1000f) 1000.0 / hz else 0.0

    /** A refresh period shorter than this (over 500 Hz) is not believed. */
    private const val MIN_REFRESH_MS = 2.0
}

/**
 * Whether the follow loop runs at all ([FollowGlideLoop]'s `enabled`): navigating towards a
 * destination not yet reached, the camera following, the system's animations on (without them the
 * camera moves once per fix), and the map page in front (not under Settings or Offline regions).
 * The app in the background or the screen off stop it too (the loop runs only while started).
 */
object GlideGate {
    fun runs(navigating: Boolean, arrived: Boolean, following: Boolean, animationsOff: Boolean, mapInFront: Boolean): Boolean =
        navigating && !arrived && following && !animationsOff && mapInFront
}

/**
 * Whether the follow, picking up from the camera on screen (FollowGlide.rebase), keeps the zoom it
 * finds there until the next fix. Only after a hand on the map while following (a pinch or a
 * double-tap zoom): that zoom is the user's, and the next fix brings it back as their offset
 * (FollowCamera.onUserZoom). A fresh follow ([freshFollow]: the trip starting from the route
 * preview, back from the overview or a pan) and the app coming back to the front glide to the
 * follow zoom instead: kept, the route preview's whole-trip zoom stayed on screen for as long as
 * the car stood still at the start, since a standing car sends the glide no new fix.
 */
object SeedZoom {
    fun keeps(handOnMap: Boolean, freshFollow: Boolean): Boolean = handOnMap && !freshFollow
}

/**
 * Runs the glide frame by frame while [enabled] (navigating, following, motion allowed: [GlideGate])
 * and the screen is started: after each fix it draws frames, no faster than [maxFps], until the
 * glide settles (nothing moves: the car stands), then waits for the next fix without asking for a
 * frame. Each frame also ends the driven part of the route under the car (MapController.trailFrame).
 *
 * Per-frame budget, the car moving: one frame callback per frame drawn ([FramePacing]), at most
 * [maxFps] (30 driving, 20 in battery saver, whatever the screen's refresh rate), each one
 * camera move and at most two route gradients sent to the map (map/TrailLayers), and a few small
 * objects (the frame's pose). Not a single callback once the glide has settled (the car standing,
 * held at a stop), nor while the map is covered, the trip is over, or the app is not on screen:
 * the loop then suspends on the next fix, or is not running at all.
 * [puckBearing] gets the car's bearing per frame; [cameraBearing] the bearing the camera
 * was put at (NaN while the glide does not drive it, a hand on the map included), so the car is
 * turned against the very camera it is drawn on.
 * [carAtFocus] false: the camera is still on its way back to the car and the map car marks the
 * position (map/FollowHandover), so the fixes end the driven part under that car, not the frames.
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
    carAtFocus: State<Boolean>,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = LocalView.current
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
                // A hand was on the map since the last pick-up: the zoom it left is the user's (SeedZoom).
                var handOnMap = false
                var seen = -1L
                var lastSent = 0L
                while (true) {
                    driver.wake.first { it != seen }
                    seen = driver.wake.value
                    // Read once per burst of frames: a refresh rate that changes meanwhile only costs
                    // a callback more per frame (FramePacing).
                    val refreshMs = FramePacing.refreshMs(view.display?.refreshRate)
                    var more = true
                    var sentAt: Long
                    while (more) {
                        sentAt = -1L
                        more = withFrameNanos { frameNs ->
                            val now = frameNs / 1_000_000
                            if (c.fingersDown) {
                                // The hand moves the map; afterwards the glide starts from where it left it.
                                seed = true
                                handOnMap = true
                                cameraBearing.floatValue = Float.NaN
                                return@withFrameNanos false
                            }
                            if (seed || driver.glide.needsSeed) {
                                val keepZoom = SeedZoom.keeps(handOnMap, freshFollow = driver.glide.needsSeed)
                                c.cameraPose()?.let { driver.glide.rebase(it, now, keepZoom) }
                                seed = false
                                handOnMap = false
                            }
                            if (now - lastSent < minGapMs) {
                                sentAt = lastSent
                                return@withFrameNanos true
                            }
                            val f = driver.glide.frame(now) ?: return@withFrameNanos false
                            if (!c.followFrame(f.pose, focalY.value)) return@withFrameNanos false
                            lastSent = now
                            sentAt = now
                            // The driven part ends under the car as drawn in this very frame; under the map
                            // car (moved by the fixes) while that one marks the position.
                            if (carAtFocus.value) c.trailFrame(driver.glide.shownLine, driver.glide.shownAlong) else c.trailGlideOff()
                            puckBearing.floatValue = f.puckBearing.toFloat()
                            cameraBearing.floatValue = f.pose.bearing.toFloat()
                            true
                        }
                        // Sleep until just before the next frame is due instead of waking on every
                        // display refresh (60-144 Hz) only to skip it under the 30 (20) fps cap.
                        if (more && sentAt >= 0) {
                            val idle = FramePacing.idleMs(FollowGlideDriver.now() - sentAt, minGapMs, refreshMs)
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
