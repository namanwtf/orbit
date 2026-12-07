package org.orbitmaps.app.theme

import org.orbitmaps.app.geo.LngLat

/**
 * When the day/night theme clock (sunrise and sunset, AppViewModel) runs:
 * only while someone can see the map, on screen or while guiding or driving
 * (the trip's notification and Picture-in-Picture follow the theme). In the
 * background and idle it does not wake the app at all. Pure.
 */
object ThemeClock {
    fun runs(foreground: Boolean, navigating: Boolean, freeDriving: Boolean): Boolean = foreground || navigating || freeDriving

    /** Shortest and longest sleep of the clock: at least every [MAX_SLEEP_MS], in case the position moved far. */
    const val MIN_SLEEP_MS = 60_000L
    const val MAX_SLEEP_MS = 900_000L

    /**
     * Milliseconds from [nowMs] to just after the next sunrise or sunset at
     * [position]; an hour when the position is unknown or the sun does not
     * rise or set there today (polar day or night).
     */
    fun msUntilNextSunEvent(nowMs: Long, position: LngLat?): Long {
        val p = position ?: return HOUR_MS
        val times = Sun.times(nowMs, p.lat, p.lon) ?: return HOUR_MS
        val next = listOf(times.sunriseMs, times.sunsetMs, times.sunriseMs + DAY_MS).filter { it > nowMs }.minOrNull() ?: return HOUR_MS
        return next - nowMs + 5_000L
    }

    /** How long the clock sleeps: until the next sunrise or sunset, within [MIN_SLEEP_MS] and [MAX_SLEEP_MS]. */
    fun sleepMs(nowMs: Long, position: LngLat?): Long = msUntilNextSunEvent(nowMs, position).coerceIn(MIN_SLEEP_MS, MAX_SLEEP_MS)

    private const val HOUR_MS = 3_600_000L
    private const val DAY_MS = 86_400_000L
}
