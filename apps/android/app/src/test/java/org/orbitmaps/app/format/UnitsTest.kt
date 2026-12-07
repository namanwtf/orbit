package org.orbitmaps.app.format

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

class UnitsTest {
    private val metric = Units(UnitSystem.METRIC, "NL", use24h = true, locale = Locale.ROOT)
    private val us = Units(UnitSystem.IMPERIAL, "US", use24h = false, locale = Locale.US)
    private val uk = Units(UnitSystem.IMPERIAL, "GB", use24h = true, locale = Locale.UK)

    @Test
    fun metricDistancesRoundLikeDrivers() {
        assertEquals("40 m", metric.distance(37.0).toString())
        assertEquals("150 m", metric.distance(160.0).toString())
        assertEquals("850 m", metric.distance(860.0).toString())
        assertEquals("1.2 km", metric.distance(1234.0).toString())
        assertEquals("12 km", metric.distance(12_345.0).toString())
        assertEquals("0 m", metric.distance(-5.0).toString())
    }

    @Test
    fun imperialUsesFeetInTheUsAndYardsInTheUk() {
        assertEquals("500 ft", us.distance(152.0).toString())
        assertEquals("175 yd", uk.distance(152.0).toString())
        assertEquals("0.5 mi", us.distance(800.0).toString())
        assertEquals("25 mi", uk.distance(40_000.0).toString())
    }

    @Test
    fun speeds() {
        assertEquals(50, metric.speed(13.89))
        assertEquals(31, us.speed(13.89))
        assertEquals("km/h", metric.speedUnit)
        assertEquals("mph", us.speedUnit)
    }

    @Test
    fun durationsAndClock() {
        assertEquals("12 min", metric.duration(720.0))
        assertEquals("1 h 05 min", metric.duration(3900.0))
        val t = 1_795_000_000_000L // 2026-11-18T11:06:40Z
        assertEquals("11:06", metric.clock(t, ZoneId.of("UTC")))
        assertEquals("6:06 AM", us.clock(t, ZoneId.of("America/New_York")))
    }

    @Test
    fun anArrivalAfterMidnightSaysItIsTomorrow() {
        val utc = ZoneId.of("UTC")
        val leave = java.time.ZonedDateTime.of(2026, 12, 7, 21, 30, 0, 0, utc).toInstant().toEpochMilli()
        // A 6 h trip at 21:30 arrives at 03:30 the next day.
        assertEquals("03:30 +1", metric.clock(leave + 6 * 3_600_000L, utc, nowMs = leave))
        assertEquals("3:30 AM +1", us.clock(leave + 6 * 3_600_000L, utc, nowMs = leave))
        assertEquals("21:30 +2", metric.clock(leave + 48 * 3_600_000L, utc, nowMs = leave))
        // The same day, or a time already past (a fix's "as of"), has no marker.
        assertEquals("23:30", metric.clock(leave + 2 * 3_600_000L, utc, nowMs = leave))
        assertEquals("20:00", metric.clock(leave - 90 * 60_000L, utc, nowMs = leave))
        assertEquals("21:30", metric.clock(leave - 24 * 3_600_000L, utc, nowMs = leave))
    }

    @Test
    fun durationsUseWesternDigitsLikeTheOtherNumbers() {
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG-u-nu-arab"))
            assertEquals("1 h 05 min", metric.duration(3900.0))
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    @Test
    fun autoFollowsTheCountry() {
        assertEquals(UnitSystem.IMPERIAL, Units.systemFor(UnitsMode.AUTO, "US"))
        assertEquals(UnitSystem.IMPERIAL, Units.systemFor(UnitsMode.AUTO, "gb"))
        assertEquals(UnitSystem.METRIC, Units.systemFor(UnitsMode.AUTO, "IN"))
        assertEquals(UnitSystem.METRIC, Units.systemFor(UnitsMode.AUTO, "NL"))
        assertEquals(UnitSystem.METRIC, Units.systemFor(UnitsMode.AUTO, ""))
        assertEquals(UnitSystem.METRIC, Units.systemFor(UnitsMode.METRIC, "US"))
    }
}
