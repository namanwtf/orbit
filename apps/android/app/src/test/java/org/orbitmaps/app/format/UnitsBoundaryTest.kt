package org.orbitmaps.app.format

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/** Rounding at the unit and decimal boundaries, and durations that are not known (report F16). */
class UnitsBoundaryTest {
    private val metric = Units(UnitSystem.METRIC, "NL", use24h = true, locale = Locale.ROOT)
    private val us = Units(UnitSystem.IMPERIAL, "US", use24h = false, locale = Locale.US)

    @Test
    fun neverOneThousandMetres() {
        assertEquals("950 m", metric.distance(974.9).toString())
        for (m in listOf(975.0, 990.0, 999.9, 1000.0, 1049.0)) {
            assertEquals("$m", "1.0 km", metric.distance(m).toString())
        }
        assertEquals("1.1 km", metric.distance(1051.0).toString())
    }

    @Test
    fun neverTenPointZeroKilometres() {
        assertEquals("9.9 km", metric.distance(9_940.0).toString())
        for (m in listOf(9_950.0, 9_990.0, 10_000.0, 10_400.0)) {
            assertEquals("$m", "10 km", metric.distance(m).toString())
        }
        assertEquals("11 km", metric.distance(10_600.0).toString())
    }

    @Test
    fun neverTenPointZeroMiles() {
        assertEquals("9.9 mi", us.distance(9.94 * Units.METERS_PER_MILE).toString())
        assertEquals("10 mi", us.distance(9.96 * Units.METERS_PER_MILE).toString())
    }

    @Test
    fun anUnknownDurationOrSpeedDoesNotThrow() {
        assertEquals("0 min", metric.duration(Double.NaN))
        assertEquals("0 min", metric.duration(-30.0))
        assertEquals("12 min", metric.duration(720.0))
        assertEquals(0, metric.speed(Double.NaN))
    }

    @Test
    fun motorwayDistancesKeepTheirDecimal() {
        // The highway panel counts like the distance markers: one decimal up to 100.
        assertEquals("10.0 km", metric.roadDistance(9_990.0).toString())
        assertEquals("1.0 km", metric.roadDistance(990.0).toString())
    }
}
