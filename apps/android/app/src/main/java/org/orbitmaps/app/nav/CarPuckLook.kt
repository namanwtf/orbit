package org.orbitmaps.app.nav

import org.orbitmaps.app.geo.angleDelta
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The pre-rendered 3D-car sprite set (car-p00…car-p60 in 5° steps,
 * apps/web/scripts/export-car-sprites.mjs). The follow camera's focal car
 * (ui/NavHud.CarSprite) and the map-puck chase car (map/OrbitStyle
 * PUCK_CAR_CHASE_LAYER) both pick a frame from the camera pitch through
 * [bucket], so the two can never drift apart.
 */
object CarSprite {
    const val MIN_PITCH = 0
    const val MAX_PITCH = 60
    const val STEP = 5

    /** Every pitch bucket a sprite exists for: 0, 5, … 60. */
    fun pitches(): List<Int> = (MIN_PITCH..MAX_PITCH step STEP).toList()

    /** The sprite pitch bucket for a camera [pitchDeg]: the nearest 5° step, clamped to 0…60. */
    fun bucket(pitchDeg: Double): Int = ((pitchDeg / STEP).roundToInt() * STEP).coerceIn(MIN_PITCH, MAX_PITCH)
}

/**
 * How the map-puck car is drawn while the user looks around a drive map
 * (map/MapPuck, map/OrbitStyle). The flat top-down drawing lies right on the
 * road when seen from straight above, but stood up to the screen it reads as a
 * car "parked on a slope" (owner ws309) — a top-down sprite can't look like a
 * 3D vehicle at any tilt. So the standing-up chase sprite is used only where a
 * single chase frame is actually right: the map is tilted enough
 * ([MIN_CHASE_PITCH_DEG]) and the car points roughly away from the camera
 * ([MAX_AWAY_DEG]), i.e. the camera sees its rear 3/4, exactly as during
 * follow-nav. Rotate the map so the car faces across or toward the viewer, or
 * flatten it, and it falls back to the flat top-down car, which still looks
 * right from above. Pure, so the choice is unit-tested ([CarPuckLookTest]).
 */
data class CarPuckLook(val chase: Boolean, val spritePitch: Int) {
    companion object {
        /** Below this camera pitch the top-down car reads better than a car standing up on near-flat ground. */
        const val MIN_CHASE_PITCH_DEG = 25.0

        /** The car heading must be within this of the camera heading: the chase sprite shows only its rear 3/4. */
        const val MAX_AWAY_DEG = 55.0

        /**
         * The look for the live camera and the car's heading. [chase] is true (the standing 3D sprite)
         * only on a tilted map with the car pointing roughly away from the camera; the sprite then
         * matches the camera pitch ([CarSprite.bucket]). Otherwise the flat top-down car (pitch 0).
         */
        fun of(cameraPitchDeg: Double, cameraBearingDeg: Double, carBearingDeg: Double): CarPuckLook {
            val away = abs(angleDelta(cameraBearingDeg, carBearingDeg))
            val chase = cameraPitchDeg >= MIN_CHASE_PITCH_DEG && away <= MAX_AWAY_DEG
            return CarPuckLook(chase, if (chase) CarSprite.bucket(cameraPitchDeg) else CarSprite.MIN_PITCH)
        }
    }
}
