package org.orbitmaps.app.ui

import androidx.compose.runtime.Composable
import org.orbitmaps.app.nav.OverGlow
import org.orbitmaps.app.nav.SpeedAlerts

/**
 * When the drive screen draws the over-speed edge glow, and how, kept apart
 * from Compose so the rule is unit-tested; navigation and free drive both use
 * it. The glow is drawn exactly while [SpeedAlerts.glow] is not
 * [OverGlow.NONE] (over the limit by the driver's tolerance): red over a
 * posted limit, sweeping again and again; amber clearly over an estimated
 * limit, one sweep. It sweeps unless battery saver or "Remove animations" is
 * on, which leave a steady edge.
 */
object DriveGlow {
    data class Shown(val estimated: Boolean, val animate: Boolean)

    fun of(alerts: SpeedAlerts, batterySaver: Boolean, reduceMotion: Boolean): Shown? =
        when (alerts.glow) {
            OverGlow.NONE -> null
            OverGlow.POSTED -> Shown(estimated = false, animate = !batterySaver && !reduceMotion)
            OverGlow.ESTIMATED -> Shown(estimated = true, animate = !batterySaver && !reduceMotion)
        }
}

/** The edge glow for [alerts] ([DriveGlow]); composed only while it shows, so it costs nothing otherwise. */
@Composable
fun DriveOverSpeedGlow(alerts: SpeedAlerts, batterySaver: Boolean, reduceMotion: Boolean) {
    val g = DriveGlow.of(alerts, batterySaver, reduceMotion) ?: return
    OverSpeedGlow(animate = g.animate, estimated = g.estimated)
}
