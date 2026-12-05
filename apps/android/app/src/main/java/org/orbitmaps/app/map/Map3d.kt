package org.orbitmaps.app.map

import kotlin.math.abs

/**
 * The "3D map" switch of the browse map (More menu and Settings → Map), pure and JVM-tested.
 *
 * On: the buildings stand up ([Buildings.EXTRUDED], heights from the tiles, the style's own day and
 * night colours) and the camera leans in as the user zooms in close: flat up to [TILT_FROM], easing to
 * [MAX_PITCH] at [TILT_FULL] and back down as they zoom out ([pitchAt]). A two-finger tilt still works and
 * is kept until the zoom moves the lean on ([BrowseTilt]).
 * Off: a flat map (pitch 0, the tilt gesture off) with flat building footprints.
 *
 * Only the browse map: while navigating or driving, the drive camera keeps its own tilt and the
 * "3D buildings" setting decides the buildings ([buildings]). Battery saver (Orbit's or the system's)
 * turns 3D off ([shown]).
 *
 * Default on ([DEFAULT]): the browse buildings were already extruded by default before this switch, so
 * that cost was accepted, and the lean only starts from zoom [TILT_FROM], where few tiles are in view.
 * Extrusions are still the most expensive layer type MapLibre has (docs/architecture.md) and a tilted
 * camera draws more tiles towards the horizon, so battery saver always keeps the map flat ([shown]), and
 * the switch turns it off for good.
 */
object Map3d {
    /** "3D map" for a fresh install. */
    const val DEFAULT = true

    /** Zoom where the lean starts (buildings are rising from zoom 15 to 16 in the style). */
    const val TILT_FROM = 15.5

    /** Zoom where the lean is full. */
    const val TILT_FULL = 16.5

    /** The browse camera's lean when zoomed in close, in degrees (MapController caps pitch at 60). */
    const val MAX_PITCH = 50.0

    /** Easing time of one lean, in ms (one step with "Remove animations"). */
    const val EASE_MS = 450

    /** The 3D map is drawn: the user's switch, unless battery saver is on. */
    fun shown(setting: Boolean, batterySaver: Boolean): Boolean = setting && !batterySaver

    /**
     * Extruded buildings: on the browse map the 3D map switch ([map3d], saver applied); while navigating or
     * driving the "3D buildings" setting ([buildings3d], saver applied) as before.
     */
    fun buildings(browsing: Boolean, map3d: Boolean, buildings3d: Boolean): Boolean = if (browsing) map3d else buildings3d

    /** The lean of the browse camera at [zoom], in degrees: 0 below [TILT_FROM], [MAX_PITCH] from [TILT_FULL], smooth between. */
    fun pitchAt(zoom: Double): Double {
        if (zoom.isNaN() || zoom <= TILT_FROM) return 0.0
        if (zoom >= TILT_FULL) return MAX_PITCH
        val t = (zoom - TILT_FROM) / (TILT_FULL - TILT_FROM)
        return MAX_PITCH * t * t * (3 - 2 * t)
    }

    /** What the camera's tilt does: leaning with the zoom, left to the user, or held flat. */
    enum class Mode {
        /** Browse map, 3D on: the lean follows the zoom ([pitchAt]); a two-finger tilt is kept until the zoom moves it on. */
        LEAN,

        /** Not touched here: the drive camera owns the tilt (navigating, driving), or a route preview is framed. */
        FREE,

        /** Browse map, 3D off: flat, and the tilt gesture is off so the map never stays tilted. */
        FLAT,
    }

    /**
     * The camera mode: [Mode.FREE] unless browsing; [Mode.FLAT] with 3D off ([on] has the saver applied);
     * [Mode.LEAN] otherwise, except over a route preview, which stays as the route was framed ([Mode.FREE]).
     */
    fun mode(browsing: Boolean, on: Boolean, routePreview: Boolean): Mode = when {
        !browsing -> Mode.FREE
        !on -> Mode.FLAT
        routePreview -> Mode.FREE
        else -> Mode.LEAN
    }

    /** The two-finger tilt gesture is allowed (everywhere but the flat browse map). */
    fun tiltGestures(mode: Mode): Boolean = mode != Mode.FLAT

    /** The tilt a fly-to lands on at [zoom]: the lean in [Mode.LEAN], else flat (as fly-tos always were). */
    fun flyPitch(mode: Mode, zoom: Double): Double = if (mode == Mode.LEAN) pitchAt(zoom) else 0.0
}

/**
 * The browse camera's lean, decided when the camera comes to rest (never per frame), so one eased move
 * follows a pinch, a double-tap or a ＋/− step. Its own easing lands on the target it set, so it comes to
 * rest without a further move.
 *
 * In [Map3d.Mode.LEAN] it moves only when the target ([Map3d.pitchAt]) changed since the last one it
 * aimed for: a pan, a twist or a two-finger tilt leaves the zoom (and the target) where it was, so the
 * user's own tilt stays until they zoom on. In [Map3d.Mode.FLAT] any tilt is eased back to 0.
 */
class BrowseTilt {
    var mode: Map3d.Mode = Map3d.Mode.FREE
        private set
    private var target: Double? = null

    /**
     * Switch to [next]; the move to make now (degrees), if any, for the camera at [zoom] and [pitch].
     * Only a switch between [Map3d.Mode.LEAN] and [Map3d.Mode.FLAT] (the user's switch, battery saver)
     * moves at once. Coming from [Map3d.Mode.FREE] (the drive or a route preview ended) it waits for the
     * camera's next rest: the fly back to the map is on its way and must not be cut short.
     */
    fun setMode(next: Map3d.Mode, zoom: Double, pitch: Double): Double? {
        if (next == mode) return null
        val from = mode
        mode = next
        target = null
        return if (from == Map3d.Mode.FREE) null else onRest(zoom, pitch)
    }

    /** The camera came to rest at [zoom] and [pitch]: the tilt to ease to, or null to leave it. */
    fun onRest(zoom: Double, pitch: Double): Double? = when (mode) {
        Map3d.Mode.FREE -> null
        Map3d.Mode.FLAT -> if (pitch > SAME) 0.0 else null
        Map3d.Mode.LEAN -> {
            val next = Map3d.pitchAt(zoom)
            val last = target
            if (last != null && abs(next - last) < STEP) {
                null
            } else {
                target = next
                if (abs(pitch - next) > SAME) next else null
            }
        }
    }

    private companion object {
        /** Degrees the target must move before the camera follows it (a tiny zoom keeps a hand tilt). */
        const val STEP = 1.0

        /** Degrees treated as already there. */
        const val SAME = 0.5
    }
}
