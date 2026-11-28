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
}
