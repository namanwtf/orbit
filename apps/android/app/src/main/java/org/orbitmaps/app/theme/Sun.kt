package org.orbitmaps.app.theme

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Sunrise / sunset (NOAA's simplified solar position equations), used by the
 * "Auto" theme: night style from dusk to dawn. Port of apps/web/src/theme/sun.ts;
 * accurate to a few minutes, which is plenty for switching a map palette.
 */
object Sun {
    private const val RAD = PI / 180
    private const val DAY_MS = 86_400_000L
    /** 2000-01-01T12:00Z */
    private const val J2000_MS = 946_728_000_000L

    data class Times(val sunriseMs: Long, val sunsetMs: Long)

    private class Solar(val jTransit: Double, val cosW: Double)

    /**
     * Uses the solar day whose local noon is nearest to [epochMs] (not the UTC
     * day), so far-east and far-west longitudes are right: in Tokyo the sun
     * rises around 21:30 UTC of the previous UTC day.
     */
    private fun solar(epochMs: Long, lat: Double, lon: Double): Solar {
        val n = ((epochMs - J2000_MS).toDouble() / DAY_MS + lon / 360).roundToLong() + 0.0008
        val jStar = n - lon / 360 // mean solar noon
        val m = (357.5291 + 0.98560028 * jStar) % 360 // solar mean anomaly
        val c = 1.9148 * sin(m * RAD) + 0.02 * sin(2 * m * RAD) + 0.0003 * sin(3 * m * RAD)
        val lambda = (m + c + 180 + 102.9372) % 360 // ecliptic longitude
        val jTransit = 2451545 + jStar + 0.0053 * sin(m * RAD) - 0.0069 * sin(2 * lambda * RAD)
        val decl = asin(sin(lambda * RAD) * sin(23.4397 * RAD))
        val cosW = (sin(-0.833 * RAD) - sin(lat * RAD) * sin(decl)) / (cos(lat * RAD) * cos(decl))
        return Solar(jTransit, cosW)
    }

    /** Sunrise and sunset (epoch ms) of the local solar day around [epochMs], or null in polar day/night. */
    fun times(epochMs: Long, lat: Double, lon: Double): Times? {
        val s = solar(epochMs, lat, lon)
        if (s.cosW < -1 || s.cosW > 1) return null
        val w = acos(s.cosW) / RAD / 360
        fun toMs(jd: Double) = ((jd - 2440587.5) * DAY_MS).roundToLong()
        return Times(toMs(s.jTransit - w), toMs(s.jTransit + w))
    }

    /** Is it dark (between sunset and sunrise, or polar night) at this time and place? */
    fun isNight(epochMs: Long, lat: Double, lon: Double): Boolean {
        val s = solar(epochMs, lat, lon)
        if (s.cosW > 1) return true // the sun never rises today
        if (s.cosW < -1) return false // midnight sun
        val t = times(epochMs, lat, lon) ?: return false
        return epochMs < t.sunriseMs || epochMs > t.sunsetMs
    }
}
