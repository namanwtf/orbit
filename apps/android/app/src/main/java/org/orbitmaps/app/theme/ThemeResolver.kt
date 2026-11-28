package org.orbitmaps.app.theme

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.settings.ThemeMode

/**
 * Picks the light or dark palette. Auto is the default and is dark when
 * either is true: it is night at the user's position (sunset to sunrise, polar
 * night included), or the phone is in dark mode. Day and Night are explicit
 * user choices and win over both.
 */
object ThemeResolver {
    fun isDark(mode: ThemeMode, systemDark: Boolean, nowMs: Long, position: LngLat?): Boolean = when (mode) {
        ThemeMode.DAY -> false
        ThemeMode.NIGHT -> true
        ThemeMode.AUTO -> systemDark || (position != null && Sun.isNight(nowMs, position.lat, position.lon))
    }
}
