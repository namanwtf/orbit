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
 *    15° steps): the map-puck chase car (map/OrbitStyle PUCK_CAR_CHASE_LAYER,
 *    nav/CarPuckLook) picks the frame whose baked-in facing matches the car's
 *    heading relative to the map camera, drawn as an upright screen billboard,
 *    so the car reads as a real vehicle at every map rotation.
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
     * How far either side of straight-behind (relative yaw 0, the rear 3/4) the upright chase
     * billboard still reads as a real 3D vehicle — now the full half-circle, so every baked frame
     * is used and the chase car reads as 3D at every map rotation (sides and front included). The
     * grid's toward-camera frames (~180°) used to render almost top-down, so stood up to the screen
     * they looked like a flat cutout and the flat top-down car was used there instead (owner device
     * feedback). The grid is now baked with the camera dropped toward the horizon as the car turns
     * to face the viewer (apps/web/src/map/car3d.ts), so the windscreen, bonnet, grille and
     * headlights read in elevation and the front is a real 3D front — so there is no longer a yaw
     * where the billboard falls flat, and the only fallback left is the near-flat map
     * ([CarPuckLook.MIN_CHASE_PITCH_DEG]).
     */
    const val CHASE_YAW_BAND = 180

    /** Does the relative-yaw [bucket] fall in the band ([CHASE_YAW_BAND]) where the chase billboard reads as a 3D car? With the full-circle band every frame qualifies. */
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
 * (map/MapPuck, map/OrbitStyle). The flat top-down drawing lies right on the
 * road when seen from straight above, but stood up to the screen it reads as a
 * car "parked on a slope" (owner ws309) — a top-down sprite can't look like a
 * 3D vehicle at any tilt. So on near-flat ground (below [MIN_CHASE_PITCH_DEG])
 * the flat top-down car is kept, where it still reads right from above.
 *
 * Once the map is tilted, the car is drawn as a real 3D vehicle whichever way it
 * points ([CarSprite.CHASE_YAW_BAND], now the full circle): the chase sprite is
 * the frame of the pitch×relative-yaw grid whose baked-in facing matches the car's
 * heading relative to the map camera ([CarSprite]), drawn as an upright screen
 * billboard. Facing away, across or toward the viewer (after a compass tap to
 * north-up, or a hand-rotation of the map) all read as a 3D car, because the grid
 * is baked with the camera dropping toward the horizon as the car turns to face
 * the viewer, so the front is seen in elevation rather than flattened to a
 * top-down plan (apps/web/src/map/car3d.ts). No per-frame 3D work on the phone
 * (docs/battery.md). Pure, so the choice is unit-tested ([CarPuckLookTest]).
 *
 * [sprite] is the chosen chase frame's base name, or null when flat.
 */
data class CarPuckLook(val chase: Boolean, val sprite: String?) {
    companion object {
        /** Below this camera pitch the top-down car reads better than a car standing up on near-flat ground. */
        const val MIN_CHASE_PITCH_DEG = 25.0

        /**
         * The look for the live camera and the car's heading. The flat top-down car ([chase] false, no
         * [sprite]) on a near-flat map; otherwise, once the map is tilted, the 3D chase sprite for the
         * camera pitch and the car's relative bearing ([CarSprite.chaseSprite]), whichever way the car
         * points — the whole grid reads as a 3D car ([CarSprite.readsAsChase], the full-circle band).
         */
        fun of(cameraPitchDeg: Double, cameraBearingDeg: Double, carBearingDeg: Double): CarPuckLook {
            if (cameraPitchDeg < MIN_CHASE_PITCH_DEG) return CarPuckLook(false, null)
            val yaw = CarSprite.yawBucket(carBearingDeg - cameraBearingDeg)
            if (!CarSprite.readsAsChase(yaw)) return CarPuckLook(false, null)
            val pitch = CarSprite.chasePitch(cameraPitchDeg)
            return CarPuckLook(true, CarSprite.chaseSprite(pitch, yaw))
        }
    }
}
