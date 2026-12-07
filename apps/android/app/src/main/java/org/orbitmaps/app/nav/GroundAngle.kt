package org.orbitmaps.app.nav

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * A direction on the ground as it looks on a tilted map. The road [onScreen]'s groundDeg
 * clockwise from the camera's heading runs at a steeper angle on screen the more the map is
 * tilted, because distances ahead are foreshortened (by the cosine of the tilt) and sideways ones
 * are not. The car sprite is a picture already drawn at the camera's tilt and is only turned flat
 * on the screen, so it is turned by this angle to lie along the road it is on; the arrow and the
 * compass ring tilt with the map themselves and take the ground angle as it is.
 */
object GroundAngle {
    /** On-screen angle (degrees clockwise from straight up, −180..180) of [groundDeg] on a map tilted [pitchDeg]. */
    fun onScreen(groundDeg: Float, pitchDeg: Float): Float {
        val g = groundDeg * PI / 180
        val p = pitchDeg.coerceIn(0f, 85f) * PI / 180
        return (atan2(sin(g), cos(g) * cos(p)) * 180 / PI).toFloat()
    }
}
