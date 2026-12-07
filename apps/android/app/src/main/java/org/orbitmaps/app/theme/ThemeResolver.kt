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

    /**
     * Where to take the sun from before any position is known (no fix, no map
     * centre, no downloaded region): the equator at the longitude of the
     * phone's time zone ([rawOffsetMs], its standard offset from UTC without
     * daylight saving; 15 degrees an hour). Good to an hour or so, which keeps
     * the map from starting light at night and switching once a position
     * arrives. Nothing is looked up or sent.
     */
    fun zoneGuess(rawOffsetMs: Int): LngLat {
        val lon = rawOffsetMs / 3_600_000.0 * 15.0
        val wrapped = ((lon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        return LngLat(wrapped, 0.0)
    }
}
