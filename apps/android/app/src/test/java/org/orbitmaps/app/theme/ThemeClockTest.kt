package org.orbitmaps.app.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import java.time.Instant

/** The theme clock sleeps while the app is in the background and idle (battery; report: suspected, confirmed). */
class ThemeClockTest {
    @Test
    fun runsOnlyWhileTheMapCanBeSeen() {
        assertTrue(ThemeClock.runs(foreground = true, navigating = false, freeDriving = false))
        assertTrue(ThemeClock.runs(foreground = false, navigating = true, freeDriving = false))
        assertTrue(ThemeClock.runs(foreground = false, navigating = false, freeDriving = true))
        assertFalse(ThemeClock.runs(foreground = false, navigating = false, freeDriving = false))
    }

    private val amsterdam = LngLat(4.89, 52.37)
    private val noon = Instant.parse("2026-11-28T11:30:00Z").toEpochMilli()

    @Test
    fun wakesJustAfterTheNextSunriseOrSunset() {
        val t = Sun.times(noon, amsterdam.lat, amsterdam.lon)!!
        assertEquals(t.sunsetMs - noon + 5_000L, ThemeClock.msUntilNextSunEvent(noon, amsterdam))
        // After sunset: the next sunrise.
        val evening = t.sunsetMs + 60_000L
        val wake = evening + ThemeClock.msUntilNextSunEvent(evening, amsterdam)
        // Tomorrow's sunrise is taken as today's plus a day: within minutes (the clock wakes every 15 anyway).
        val sunrise = Sun.times(wake, amsterdam.lat, amsterdam.lon)!!.sunriseMs
        assertTrue(kotlin.math.abs(wake - sunrise) < 5 * 60_000L)
        // No position known: an hour.
        assertEquals(3_600_000L, ThemeClock.msUntilNextSunEvent(noon, null))
    }

    @Test
    fun sleepsBetweenAMinuteAndFifteenMinutes() {
        assertEquals(ThemeClock.MAX_SLEEP_MS, ThemeClock.sleepMs(noon, amsterdam))
        assertEquals(ThemeClock.MAX_SLEEP_MS, ThemeClock.sleepMs(noon, null))
        val sunset = Sun.times(noon, amsterdam.lat, amsterdam.lon)!!.sunsetMs
        assertEquals(ThemeClock.MIN_SLEEP_MS, ThemeClock.sleepMs(sunset - 10_000L, amsterdam))
        assertEquals(10 * 60_000L + 5_000L, ThemeClock.sleepMs(sunset - 10 * 60_000L, amsterdam))
    }
}
