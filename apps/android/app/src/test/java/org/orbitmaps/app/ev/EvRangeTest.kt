package org.orbitmaps.app.ev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EvRangeTest {
    private val full = 400_000.0 // 400 km on a full charge

    @Test
    fun electricCarIsOffAndUnsetByDefault() {
        val car = EvCar()
        assertFalse(car.enabled)
        assertNull(car.fullRangeM)
        assertNull(car.chargePct)
        assertFalse(car.ready)
    }

    @Test
    fun readyOnlyWhenOnWithBothNumbers() {
        assertFalse(EvCar(enabled = true, fullRangeM = full).ready)
        assertFalse(EvCar(enabled = true, chargePct = 80).ready)
        assertFalse(EvCar(enabled = false, fullRangeM = full, chargePct = 80).ready)
        assertFalse(EvCar(enabled = true, fullRangeM = 0.0, chargePct = 80).ready)
        assertTrue(EvCar(enabled = true, fullRangeM = full, chargePct = 0).ready)
    }

    @Test
    fun rangeNowIsFullRangeTimesCharge() {
        assertEquals(320_000.0, EvRange.rangeNowM(full, 80.0), 1e-6)
        assertEquals(0.0, EvRange.rangeNowM(full, 0.0), 1e-6)
        assertEquals(full, EvRange.rangeNowM(full, 100.0), 1e-6)
    }

    @Test
    fun usableRangeKeepsTheTenPercentMargin() {
        assertEquals(10, EvRange.MARGIN_PCT)
        // 80 % of 400 km, less 10 % of 400 km in hand: 280 km.
        assertEquals(280_000.0, EvRange.usableM(full, 80.0), 1e-6)
        // At or under the margin nothing is usable.
        assertEquals(0.0, EvRange.usableM(full, 10.0), 1e-6)
        assertEquals(0.0, EvRange.usableM(full, 4.0), 1e-6)
    }

    @Test
    fun chargeAfterDriving() {
        assertEquals(30.0, EvRange.chargeAfter(full, 80.0, 200_000.0), 1e-9)
        assertEquals(-20.0, EvRange.chargeAfter(full, 80.0, 400_000.0), 1e-9)
        assertEquals(80.0, EvRange.chargeAfter(full, 80.0, 0.0), 1e-9)
    }

    @Test
    fun exactlyAtTheMarginStillReaches() {
        // 50 % of 400 km with 10 % kept: exactly 160 km.
        assertTrue(EvRange.reaches(full, 50.0, 160_000.0))
        assertTrue(EvRange.reaches(full, 50.0, 160_000.4))
        assertFalse(EvRange.reaches(full, 50.0, 160_001.0))
        // Odd numbers that do not divide evenly in floating point.
        assertTrue(EvRange.reaches(333_333.0, 37.0, 333_333.0 * 0.27))
    }

    @Test
    fun underTheMarginNothingReaches() {
        assertFalse(EvRange.reaches(full, 8.0, 0.0))
        assertTrue(EvRange.reaches(full, 10.0, 0.0))
    }

    @Test
    fun shownChargeRoundsDownAndNeverBelowZero() {
        assertEquals(23, EvRange.shownPct(23.99))
        assertEquals(10, EvRange.shownPct(10.0))
        assertEquals(10, EvRange.shownPct(9.9999999999))
        assertEquals(0, EvRange.shownPct(-12.0))
    }

    @Test
    fun rangeIsTypedInTheDisplayUnits() {
        assertEquals(420_000.0, EvRange.parseRange("420", imperial = false)!!, 1e-6)
        assertEquals(262.5 * 1609.344, EvRange.parseRange("262,5", imperial = true)!!, 1e-6)
        assertEquals("420", EvRange.rangeField(420_000.0, imperial = false))
        // Kept in metres: switching units converts the number shown.
        assertEquals("261", EvRange.rangeField(420_000.0, imperial = true))
        assertEquals("261", EvRange.rangeField(EvRange.parseRange("261", imperial = true)!!, imperial = true))
        assertEquals("420", EvRange.rangeField(EvRange.parseRange("261", imperial = true)!!, imperial = false))
        assertEquals("km", EvRange.unitLabel(false))
        assertEquals("miles", EvRange.unitLabel(true))
    }

    @Test
    fun unusableRangesAreNotTaken() {
        assertNull(EvRange.parseRange("", false))
        assertNull(EvRange.parseRange("abc", false))
        assertNull(EvRange.parseRange("5", false))
        assertNull(EvRange.parseRange("5000", false))
        assertNull(EvRange.parseRange("NaN", false))
        assertEquals(10_000.0, EvRange.parseRange("10", false)!!, 1e-6)
    }

    @Test
    fun chargeIsAWholePercent() {
        assertEquals(80, EvRange.parseCharge("80"))
        assertEquals(80, EvRange.parseCharge(" 80 % "))
        assertEquals(73, EvRange.parseCharge("72,6"))
        assertEquals(0, EvRange.parseCharge("0"))
        assertEquals(100, EvRange.parseCharge("100"))
        assertNull(EvRange.parseCharge("101"))
        assertNull(EvRange.parseCharge("-1"))
        assertNull(EvRange.parseCharge(""))
    }

    @Test
    fun stepperStaysInRange() {
        assertEquals(85, EvRange.step(80, 5))
        assertEquals(100, EvRange.step(98, 5))
        assertEquals(0, EvRange.step(3, -5))
    }
}
