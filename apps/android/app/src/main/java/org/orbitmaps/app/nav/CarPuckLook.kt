package org.orbitmaps.app.nav

import kotlin.math.roundToInt

/**
 * The pre-rendered 3D-car sprite sets (apps/web/scripts/export-car-sprites.mjs):
 *
 *  - The rear-3/4 set car-p00…car-p60 (5° steps): the follow camera's focal car
 *    (ui/NavHud.CarSprite) picks a frame from the camera pitch through [bucket],
 *    and the flat top-down map puck uses the top-down frame (map/OrbitStyle
 *    PUCK_CAR). Unchanged.
 *  - The chase grid car-p{pitch}-y{yaw} (pitch 25…60 × relative yaw 0…345 in
 *    15° steps): formerly the map-puck chase car, drawn as an upright screen
 *    billboard whose baked-in facing matched the car's heading relative to the
 *    map camera. That billboard is retired ([CarPuckLook]); the grid and its
 *    layer (map/OrbitStyle PUCK_CAR_CHASE_LAYER) remain defined but dormant —
 *    the selection never picks them, so the frames are no longer bundled into
 *    the style at load time (map/MapController).
 */
object CarSprite {
    const val MIN_PITCH = 0
    const val MAX_PITCH = 60
    const val STEP = 5

    /** The chase grid's lowest camera-pitch frame; below it the flat top-down car is used (nav/CarPuckLook). */
    const val CHASE_MIN_PITCH = 25

    /** The chase grid's relative-yaw step: a frame every 15°, 24 frames round the clock. */
    const val YAW_STEP = 15

    /** Every pitch bucket the rear-3/4 set has a frame for: 0, 5, … 60. */
    fun pitches(): List<Int> = (MIN_PITCH..MAX_PITCH step STEP).toList()

    /** The rear-3/4 pitch bucket for a camera [pitchDeg]: the nearest 5° step, clamped to 0…60. */
    fun bucket(pitchDeg: Double): Int = ((pitchDeg / STEP).roundToInt() * STEP).coerceIn(MIN_PITCH, MAX_PITCH)

    /** The chase grid's camera-pitch buckets: 25, 30, … 60. */
    fun chasePitches(): List<Int> = (CHASE_MIN_PITCH..MAX_PITCH step STEP).toList()

    /** The chase grid's relative-yaw buckets: 0, 15, … 345. */
    fun yaws(): List<Int> = (0 until 360 step YAW_STEP).toList()

    /** The chase grid's camera-pitch bucket: the nearest 5° step, clamped to 25…60. */
    fun chasePitch(pitchDeg: Double): Int = ((pitchDeg / STEP).roundToInt() * STEP).coerceIn(CHASE_MIN_PITCH, MAX_PITCH)

    /** The chase grid's yaw bucket for a relative bearing: the nearest 15° step, wrapped to [0, 360). */
    fun yawBucket(relBearingDeg: Double): Int {
        val n = ((relBearingDeg % 360) + 360) % 360
        return ((n / YAW_STEP).roundToInt() * YAW_STEP) % 360
    }

    /**
     * How far either side of straight-behind (relative yaw 0, the rear 3/4) the (now retired) upright
     * chase billboard read as a real 3D vehicle — the full half-circle, so every baked frame qualified.
     * Kept with the dormant chase grid ([CarPuckLook]); the map-puck car is now the flat ground-plane
     * car at every pitch and yaw, so this band is no longer consulted when choosing the look.
     */
    const val CHASE_YAW_BAND = 180

    /** Does the relative-yaw [bucket] fall in the (dormant) chase band ([CHASE_YAW_BAND])? With the full-circle band every frame qualifies. */
    fun readsAsChase(yawBucket: Int): Boolean = yawBucket <= CHASE_YAW_BAND || yawBucket >= 360 - CHASE_YAW_BAND

    /** The asset/base name of the chase sprite for a (pitch, yaw) bucket: car-p{pp}-y{yyy}, e.g. car-p45-y090. */
    fun chaseSprite(pitchBucket: Int, yawBucket: Int): String =
        String.format(java.util.Locale.ROOT, "car-p%02d-y%03d", pitchBucket, yawBucket)

    /**
     * The full asset path of the follow-camera focal sprite for a [pitch] (0..60 in 5° steps):
     * car/car-p{pp}.png. Locale-fixed to [java.util.Locale.ROOT] so the number is always Latin
     * digits: on a device locale whose digits are not 0-9 (e.g. Devanagari, Arabic-Indic) a
     * default-locale format would build a name like car-p०५.png that no asset matches, and the
     * 3D car would silently fall back to the flat arrow.
     */
    fun focalSprite(pitch: Int): String =
        String.format(java.util.Locale.ROOT, "car/car-p%02d.png", pitch)
}

/**
 * How the map-puck car is drawn while the user looks around a drive map
 * (map/MapPuck, map/OrbitStyle). The car is always the flat, ground-plane car
 * ([chase] false, no [sprite]): it lies in the road plane (map/OrbitStyle
 * PUCK_CAR_LAYER, icon-pitch-alignment=map) and turns with the car's own
 * bearing (icon-rotation-alignment=map, icon-rotate=bearing), so a tilted,
 * orbited map foreshortens and turns it exactly as it does the road under it.
 * The car stays glued to the road and points the right way at every camera
 * orbit and tilt, and its baked contact shadow (apps/web/src/map/car3d.ts)
 * keeps it sitting on the ground. No per-frame or per-move sprite work on the
 * phone — the GPU re-projects the one flat icon as the camera moves, so nothing
 * is rewritten while the map orbits (docs/battery.md).
 *
 * It used to stand the car up as an upright screen billboard once the map was
 * tilted, picking a frame of a pitch×relative-yaw sprite grid
 * ([CarSprite]) whose baked-in facing matched the camera. A flat picture stood
 * up to the screen cannot sit on the road as the camera orbits: the car read as
 * a detached cutout that swivelled and snapped between baked frames as the
 * relative heading crossed each 15° step (owner ws413 — "the car starts to look
 * off as soon as you move the camera around it"). The billboard is retired. The
 * chase grid, its style layer and this type's [chase]/[sprite] fields remain so
 * the change is self-contained and the rendering path is documented, but the
 * selection below never picks them.
 *
 * The 2D/3D and battery-saver settings are unchanged: with the 3D car off (or
 * battery saver on) the puck is the flat arrow, not a car at all (map/Car3d,
 * map/MapPuck.wantsCar); this type only governs how the car, once chosen, looks.
 *
 * Pure, so the choice is unit-tested ([CarPuckLookTest]).
 *
 * [sprite] is the (dormant) chase frame's base name, or null — always null now.
 *
 * TODO(3d-car): for true upright 3D at every orbit — a car with real height that
 * sits on the ground plane and is never foreshortened to a flat decal — render a
 * small low-poly model in the map's own 3D scene rather than a sprite. On this
 * app's OpenGL MapLibre Native build (org.maplibre.gl:android-sdk-opengl 13.8)
 * that means a GL CustomLayer (raw draw with the map's projection matrix) or a
 * LocationIndicatorLayer; neither can be compiled or verified off-device, so the
 * flat ground-plane car here is the robust, battery-cheap fix that never detaches.
 */
data class CarPuckLook(val chase: Boolean, val sprite: String?) {
    companion object {
        /** The flat, ground-plane car: the one look the selection produces now. */
        private val FLAT = CarPuckLook(chase = false, sprite = null)

        /**
         * The look for the live camera and the car's heading: always the flat, ground-plane car
         * ([FLAT]). It lies on the road and is turned by the car's true bearing by its style layer
         * (map/OrbitStyle PUCK_CAR_LAYER), so it stays glued to the road and rotates correctly at
         * every camera orbit and tilt — no upright billboard, nothing to swivel or snap.
         *
         * The camera pitch and bearings are no longer read (the flat car needs no per-camera frame);
         * they are kept in the signature so this stays the single place the map-puck car's look is
         * decided and so the focal car and callers stay in step (map/MapController.carLookFor).
         */
        @Suppress("UNUSED_PARAMETER")
        fun of(cameraPitchDeg: Double, cameraBearingDeg: Double, carBearingDeg: Double): CarPuckLook = FLAT
    }
}
