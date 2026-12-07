package org.orbitmaps.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import java.io.File

class EmergencyFixTest {
    private val now = 1_800_000_000_000L
    private fun fix(ageMs: Long, accuracy: Double? = 40.0) = RealFix(LngLat(4.89, 52.37), now - ageMs, accuracy)

    @Test
    fun aRecentFixIsWhereYouAre() {
        assertTrue(EmergencyFix.isFresh(fix(5_000), now))
        assertNull(EmergencyFix.staleLine(fix(EmergencyFix.FRESH_MS), now))
        // A phone clock a little behind the GPS's is not "stale".
        assertNull(EmergencyFix.staleLine(fix(-10_000), now))
    }

    @Test
    fun anOldFixSaysItIsTheLastKnownWithAgeAndAccuracy() {
        assertEquals("Last known, 12 min ago, ±40 m", EmergencyFix.staleLine(fix(12 * 60_000L), now))
        // The 6 h cached fix a cold start may show.
        assertEquals("Last known, 6 h ago, ±1.5 km", EmergencyFix.staleLine(fix(6 * 3_600_000L, 1_500.0), now))
        assertEquals("Last known, 2 min ago", EmergencyFix.staleLine(fix(2 * 60_000L, null), now))
        assertFalse(EmergencyFix.isFresh(fix(2 * 60_000L), now))
    }

    @Test
    fun agesAndAccuracies() {
        assertEquals("less than a minute ago", EmergencyFix.ago(30_000))
        assertEquals("59 min ago", EmergencyFix.ago(59 * 60_000L))
        assertEquals("1 h ago", EmergencyFix.ago(60 * 60_000L))
        assertEquals("1 h 20 min ago", EmergencyFix.ago(80 * 60_000L))
        assertEquals("1 day ago", EmergencyFix.ago(25 * 3_600_000L))
        assertEquals("3 days ago", EmergencyFix.ago(72 * 3_600_000L))
        assertEquals("±8 m", EmergencyFix.accuracy(7.6))
        assertEquals("±2 km", EmergencyFix.accuracy(2_000.0))
        assertNull(EmergencyFix.accuracy(0.0))
        assertNull(EmergencyFix.accuracy(Double.NaN))
    }

    @Test
    fun accuracyFollowsTheUnitsSetting() {
        val us = Units(UnitSystem.IMPERIAL, "US")
        val uk = Units(UnitSystem.IMPERIAL, "GB")
        val metric = Units(UnitSystem.METRIC, "DE")
        assertEquals("±150 ft", EmergencyFix.accuracy(40.0, us))
        assertEquals("±20 ft", EmergencyFix.accuracy(7.6, us))
        assertEquals("±40 yd", EmergencyFix.accuracy(40.0, uk))
        assertEquals("±0.9 mi", EmergencyFix.accuracy(1_500.0, us))
        // Never "±0 ft": the smallest step instead.
        assertEquals("±10 ft", EmergencyFix.accuracy(1.0, us))
        assertNull(EmergencyFix.accuracy(0.0, us))
        // Metric stays exact, as before.
        assertEquals("±8 m", EmergencyFix.accuracy(7.6, metric))
        assertEquals("±1.5 km", EmergencyFix.accuracy(1_500.0, metric))
        assertEquals("Last known, 12 min ago, ±150 ft", EmergencyFix.staleLine(fix(12 * 60_000L), now, us))
        val text = ShareTexts.sos(52.37, 4.89, null, asOf = "2:05 PM", accuracyM = 40.0, units = us)
        assertTrue(text, text.startsWith("I need help. My last known location, as of 2:05 PM (±150 ft): "))
    }

    @Test
    fun theSmsOfAFreshFixIsUnchanged() {
        val text = ShareTexts.sos(52.37, 4.89, "Central Station")
        assertTrue(text.startsWith("I need help. My location: "))
        assertTrue(text.contains(", near Central Station."))
        assertFalse(text.contains("as of"))
    }

    @Test
    fun theSmsOfAnOldFixSaysAsOfWhenAndHowExact() {
        val text = ShareTexts.sos(52.37, 4.89, null, asOf = "14:05", accuracyM = 40.0)
        assertTrue(text, text.startsWith("I need help. My last known location, as of 14:05 (±40 m): "))
        assertTrue(text.contains("openstreetmap.org"))
        val noAccuracy = ShareTexts.sos(52.37, 4.89, null, asOf = "14:05", accuracyM = null)
        assertTrue(noAccuracy, noAccuracy.startsWith("I need help. My last known location, as of 14:05: "))
    }

    @Test
    fun theEmergencyCardUsesTheMeasuredFixNotTheShownPosition() {
        // Before: vm.location, which is the simulated car during a simulated drive and an old cached fix at a cold start.
        val ui = listOf(File("src/main/java/org/orbitmaps/app/ui/TripSafetyUi.kt"), File("app/src/main/java/org/orbitmaps/app/ui/TripSafetyUi.kt"))
            .first { it.isFile }.readText()
        val card = ui.substringAfter("fun EmergencyScreen(").substringBefore("\n}\n")
        assertTrue(card.contains("vm.realFix"))
        assertFalse(card.contains("vm.location"))
        assertTrue(card.contains("EmergencyFix.staleLine"))
        val vm = listOf(File("src/main/java/org/orbitmaps/app/AppViewModel.kt"), File("app/src/main/java/org/orbitmaps/app/AppViewModel.kt"))
            .first { it.isFile }.readText()
        // Simulated and dead-reckoned positions never become the measured fix.
        assertTrue(vm.contains("if (!ui.simulating && !estimatedFix) noteRealFix("))
    }
}
