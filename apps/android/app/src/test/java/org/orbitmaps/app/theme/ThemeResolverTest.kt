package org.orbitmaps.app.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.settings.ThemeMode
import java.time.Instant

class ThemeResolverTest {
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()
    private val amsterdam = LngLat(4.89, 52.37)
    private val delhi = LngLat(77.21, 28.61)
    private val noonAms = ms("2026-11-28T11:30:00Z")
    private val nightAms = ms("2026-11-28T20:00:00Z")

    @Test
    fun defaultIsAuto() {
        assertEquals(ThemeMode.AUTO, OrbitSettings().theme)
    }

    @Test
    fun autoIsDarkAtNightWhereTheUserIs() {
        assertTrue(ThemeResolver.isDark(ThemeMode.AUTO, systemDark = false, nowMs = nightAms, position = amsterdam))
        assertFalse(ThemeResolver.isDark(ThemeMode.AUTO, systemDark = false, nowMs = noonAms, position = amsterdam))
        // Same instants, other side of the world: 16:30 UTC is 22:00 in Delhi, 06:30 UTC is noon.
        assertTrue(ThemeResolver.isDark(ThemeMode.AUTO, false, ms("2026-11-28T16:30:00Z"), delhi))
        assertFalse(ThemeResolver.isDark(ThemeMode.AUTO, false, ms("2026-11-28T06:30:00Z"), delhi))
    }

    @Test
    fun autoIsDarkWhenThePhoneIsInDarkModeEvenAtNoon() {
        assertTrue(ThemeResolver.isDark(ThemeMode.AUTO, systemDark = true, nowMs = noonAms, position = amsterdam))
        assertTrue(ThemeResolver.isDark(ThemeMode.AUTO, systemDark = true, nowMs = noonAms, position = null))
    }

    @Test
    fun autoWithoutAPositionFollowsThePhone() {
        assertFalse(ThemeResolver.isDark(ThemeMode.AUTO, systemDark = false, nowMs = nightAms, position = null))
    }

    @Test
    fun forcedModesWin() {
        assertFalse(ThemeResolver.isDark(ThemeMode.DAY, systemDark = true, nowMs = nightAms, position = amsterdam))
        assertTrue(ThemeResolver.isDark(ThemeMode.NIGHT, systemDark = false, nowMs = noonAms, position = amsterdam))
    }

    @Test
    fun storedValuesFromOlderBuildsMapToAuto() {
        assertEquals(ThemeMode.AUTO, ThemeMode.parse("SYSTEM"))
        assertEquals(ThemeMode.AUTO, ThemeMode.parse("AUTO"))
        assertEquals(ThemeMode.AUTO, ThemeMode.parse(null))
        assertEquals(ThemeMode.AUTO, ThemeMode.parse("garbage"))
        assertEquals(ThemeMode.DAY, ThemeMode.parse("DAY"))
        assertEquals(ThemeMode.NIGHT, ThemeMode.parse("NIGHT"))
    }

    @Test
    fun withoutAPositionTheTimeZoneGivesTheSun() {
        val hour = 3_600_000
        assertEquals(LngLat(0.0, 0.0), ThemeResolver.zoneGuess(0))
        assertEquals(82.5, ThemeResolver.zoneGuess(5 * hour + hour / 2).lon, 1e-9) // India
        assertEquals(-120.0, ThemeResolver.zoneGuess(-8 * hour).lon, 1e-9) // Pacific
        assertEquals(-150.0, ThemeResolver.zoneGuess(14 * hour).lon, 1e-9) // Kiritimati: same time of day as 210 degrees east
        assertEquals(180.0, kotlin.math.abs(ThemeResolver.zoneGuess(12 * hour).lon), 1e-9)
        // Delhi's zone, no fix: dark at 22:00 local, light at noon.
        val india = ThemeResolver.zoneGuess(5 * hour + hour / 2)
        assertTrue(ThemeResolver.isDark(ThemeMode.AUTO, false, ms("2026-11-28T16:30:00Z"), india))
        assertFalse(ThemeResolver.isDark(ThemeMode.AUTO, false, ms("2026-11-28T06:30:00Z"), india))
        // Central Europe in winter at 21:00 local: dark from the zone alone.
        assertTrue(ThemeResolver.isDark(ThemeMode.AUTO, false, nightAms, ThemeResolver.zoneGuess(hour)))
    }
}
