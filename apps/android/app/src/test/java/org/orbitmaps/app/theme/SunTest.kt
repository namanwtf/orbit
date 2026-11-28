package org.orbitmaps.app.theme

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.math.abs

class SunTest {
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    private fun near(expected: String, actualMs: Long, minutes: Int = 6) =
        abs(actualMs - ms(expected)) <= minutes * 60_000L

    @Test
    fun amsterdamWinter() {
        // 28 Nov 2026, Amsterdam sunrise ≈ 07:25 UTC, sunset ≈ 15:33 UTC (08:25 and 16:33 CET).
        val t = Sun.times(ms("2026-11-28T12:00:00Z"), 52.37, 4.89)
        assertNotNull(t)
        assertTrue(near("2026-11-28T07:25:00Z", t!!.sunriseMs, 10))
        assertTrue(near("2026-11-28T15:33:00Z", t.sunsetMs, 10))
    }

    @Test
    fun delhiNightAndDay() {
        // Delhi (UTC+5:30): noon is day, 22:00 local is night.
        assertFalse(Sun.isNight(ms("2026-11-28T06:30:00Z"), 28.61, 77.21))
        assertTrue(Sun.isNight(ms("2026-11-28T16:30:00Z"), 28.61, 77.21))
    }

    @Test
    fun southernHemisphereAndAmericas() {
        // São Paulo at 15:00 UTC (noon local) is day; New York at 03:00 UTC (22:00 local) is night.
        assertFalse(Sun.isNight(ms("2026-11-28T15:00:00Z"), -23.55, -46.63))
        assertTrue(Sun.isNight(ms("2026-11-29T03:00:00Z"), 40.71, -74.0))
    }

    @Test
    fun farEastMorningIsDay() {
        // Tokyo 07:00 local = 22:00 UTC the previous UTC day; the sun rose at ~06:30 local.
        assertFalse(Sun.isNight(ms("2026-11-27T22:30:00Z"), 35.68, 139.69))
        assertTrue(Sun.isNight(ms("2026-11-27T20:00:00Z"), 35.68, 139.69))
        // Honolulu 17:00 local = 03:00 UTC next day, before its ~17:50 sunset.
        assertFalse(Sun.isNight(ms("2026-11-29T03:00:00Z"), 21.31, -157.86))
    }

    @Test
    fun polarNightAndMidnightSun() {
        assertNull(Sun.times(ms("2026-12-21T12:00:00Z"), 78.22, 15.65)) // Longyearbyen
        assertTrue(Sun.isNight(ms("2026-12-21T12:00:00Z"), 78.22, 15.65))
        assertFalse(Sun.isNight(ms("2026-06-21T00:00:00Z"), 78.22, 15.65))
    }
}
