package org.orbitmaps.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.settings.BreakReminder

class ParkingPolicyTest {
    private fun save(
        mode: TravelMode = TravelMode.DRIVE,
        simulating: Boolean = false,
        privateMode: Boolean = false,
        autoSave: Boolean = true,
        arrived: Boolean = true,
        remainingM: Double? = 0.0,
        drivenM: Double = 5_000.0,
    ) = ParkingPolicy.shouldSave(mode, simulating, privateMode, autoSave, arrived, remainingM, drivenM)

    @Test
    fun arrivalOfADriveIsSaved() = assertTrue(save())

    @Test
    fun privateModeNeverSaves() = assertFalse(save(privateMode = true))

    @Test
    fun settingOffNeverSaves() = assertFalse(save(autoSave = false))

    @Test
    fun onlyDrivesAreRemembered() {
        for (m in TravelMode.entries) assertEquals(m.name, m == TravelMode.DRIVE, save(mode = m))
    }

    @Test
    fun simulatedDriveIsNotARealParkingSpot() = assertFalse(save(simulating = true))

    @Test
    fun endingNearTheDestinationAfterDrivingSaves() {
        assertTrue(save(arrived = false, remainingM = 180.0))
        assertTrue(save(arrived = false, remainingM = ParkingPolicy.NEAR_DESTINATION_M))
    }

    @Test
    fun endingFarFromTheDestinationDoesNot() {
        assertFalse(save(arrived = false, remainingM = 4_000.0))
        assertFalse(save(arrived = false, remainingM = null))
    }

    @Test
    fun aTripThatBarelyMovedDoesNot() = assertFalse(save(arrived = false, remainingM = 100.0, drivenM = 50.0))
}

class ParkedCarTest {
    @Test
    fun roundTrips() {
        val car = ParkedCar(52.373100, 4.892200, 1_700_000_000_000L, manual = true)
        assertEquals(car, ParkedCar.decode(car.encode()))
        assertEquals(car.copy(manual = false), ParkedCar.decode(car.copy(manual = false).encode()))
    }

    @Test
    fun damagedValuesAreNothing() {
        assertNull(ParkedCar.decode(null))
        assertNull(ParkedCar.decode(""))
        assertNull(ParkedCar.decode("1;2;3"))
        assertNull(ParkedCar.decode("abc;2;3;0"))
        assertNull(ParkedCar.decode("95.0;2.0;1000;0"))
        assertNull(ParkedCar.decode("45.0;200.0;1000;0"))
        assertNull(ParkedCar.decode("45.0;20.0;0;0"))
    }

    @Test
    fun agoWords() {
        val t = 10_000_000_000L
        assertEquals("Parked just now", ParkedText.ago(t + 20_000, t))
        assertEquals("Parked 12 min ago", ParkedText.ago(t + 12 * 60_000 + 5_000, t))
        assertEquals("Parked 2 h 05 min ago", ParkedText.ago(t + (2 * 60 + 5) * 60_000L, t))
        assertEquals("Parked 1 day ago", ParkedText.ago(t + 30 * 3_600_000L, t))
        assertEquals("Parked 3 days ago", ParkedText.ago(t + 3 * 86_400_000L + 1, t))
        // A clock that went back is "just now", not negative.
        assertEquals("Parked just now", ParkedText.ago(t - 5_000, t))
    }

    @Test
    fun nextWordChangeIsTheNextMinute() {
        val t = 10_000_000_000L
        assertEquals(45_000L, ParkedText.msUntilChange(t + 15_000, t))
        assertEquals(60_000L, ParkedText.msUntilChange(t + 120_000, t))
    }
}

class ShareTextsTest {
    @Test
    fun etaText() {
        val text = ShareTexts.eta("Dam Square", "6:40 pm", "32 min", "Damrak", 52.3731, 4.8922)
        val lines = text.lines()
        assertEquals("On my way to Dam Square, reaching around 6:40 pm (32 min). I'm near Damrak.", lines[0])
        assertTrue(lines[1].startsWith("Destination: 9F469"))
        assertEquals("https://www.openstreetmap.org/?mlat=52.37310&mlon=4.89220#map=17/52.37310/4.89220", lines[2])
    }

    @Test
    fun etaWithoutNames() {
        val text = ShareTexts.eta(null, "18:40", "5 min", " ", 0.0, 0.0)
        assertEquals("On my way, reaching around 18:40 (5 min).", text.lines()[0])
    }

    @Test
    fun sosText() {
        val text = ShareTexts.sos(-33.8568, 151.2153, "Circular Quay")
        assertTrue(text.startsWith("I need help. My location: -33.85680, 151.21530 (plus code 4RRH46"))
        assertTrue(text.contains(", near Circular Quay."))
        assertTrue(text.endsWith("#map=17/-33.85680/151.21530"))
    }

    @Test
    fun emergencyNumbers() {
        assertEquals("112", EmergencyNumbers.forCountry(null))
        assertEquals("112", EmergencyNumbers.forCountry("DE"))
        assertEquals("112", EmergencyNumbers.forCountry("IN"))
        assertEquals("911", EmergencyNumbers.forCountry("us"))
        assertEquals("911", EmergencyNumbers.forCountry("CA"))
        assertEquals("999", EmergencyNumbers.forCountry("GB"))
        assertEquals("999", EmergencyNumbers.forCountry("UK"))
        assertEquals("000", EmergencyNumbers.forCountry("AU"))
    }
}

class BreakTimerTest {
    private val two = BreakReminder.TWO_HOURS.afterMs
    private val min = 60_000L

    @Test
    fun dueTwoHoursAfterStart() {
        val t = BreakTimer()
        assertNull(t.dueAt(two))
        t.start(1_000)
        assertEquals(1_000 + two, t.dueAt(two))
        assertFalse(t.shouldPrompt(1_000 + two - 1, two))
        assertTrue(t.shouldPrompt(1_000 + two, two))
    }

    @Test
    fun offIsNeverDue() {
        val t = BreakTimer()
        t.start(0)
        assertNull(t.dueAt(BreakReminder.OFF.afterMs))
        assertFalse(t.shouldPrompt(10 * two, BreakReminder.OFF.afterMs))
    }

    @Test
    fun promptsOncePerCount() {
        val t = BreakTimer()
        t.start(0)
        assertTrue(t.shouldPrompt(two, two))
        t.markPrompted()
        assertNull(t.dueAt(two))
        assertFalse(t.shouldPrompt(two + 1, two))
    }

    @Test
    fun aShortStopDoesNotRestartTheCount() {
        val t = BreakTimer()
        t.start(0)
        t.onMotion(30 * min, moving = false)
        assertFalse(t.onMotion(40 * min, moving = true))
        assertEquals(two, t.dueAt(two))
    }

    @Test
    fun aLongStopRestartsTheCountAndAllowsANewPrompt() {
        val t = BreakTimer()
        t.start(0)
        assertTrue(t.shouldPrompt(two, two))
        t.markPrompted()
        t.onMotion(two + 10 * min, moving = false)
        assertTrue(t.onMotion(two + 25 * min, moving = true))
        assertEquals(two + 25 * min + two, t.dueAt(two))
    }

    @Test
    fun noPromptInTheMiddleOfALongStop() {
        val t = BreakTimer()
        t.start(0)
        t.onMotion(100 * min, moving = false)
        // The boundary (2 h) falls 20 min into a stop that is already a break.
        assertFalse(t.shouldPrompt(120 * min, two))
        // A 5 min stop at the boundary still prompts.
        val u = BreakTimer()
        u.start(0)
        u.onMotion(115 * min, moving = false)
        assertTrue(u.shouldPrompt(120 * min, two))
    }

    @Test
    fun stopClearsEverything() {
        val t = BreakTimer()
        t.start(0)
        t.stop()
        assertNull(t.dueAt(two))
        assertFalse(t.onMotion(5, moving = true))
    }

    @Test
    fun words() {
        assertEquals("You've been driving for 2 hours. Fuel stop in 4 km.", BreakText.message(2, BreakText.stopKind("fuel"), "4 km"))
        assertEquals("You've been driving for 3 hours. Take a break at the next safe place.", BreakText.message(3, null, null))
        assertEquals("Rest stop", BreakText.stopKind("rest_area"))
        assertEquals("Service area", BreakText.stopKind("services"))
    }

    @Test
    fun settingValues() {
        assertEquals(2, BreakReminder.TWO_HOURS.hours)
        assertEquals(3, BreakReminder.THREE_HOURS.hours)
        assertEquals(BreakReminder.TWO_HOURS, BreakReminder.parse("junk"))
        assertEquals(BreakReminder.OFF, BreakReminder.parse("OFF"))
    }

    @Test
    fun breakRemindersAreForMotorVehiclesOnly() {
        assertTrue(TripSafety.remindsBreaks(TravelMode.DRIVE, simulating = false))
        assertTrue(TripSafety.remindsBreaks(TravelMode.TWO_WHEELER, simulating = false))
        assertFalse(TripSafety.remindsBreaks(TravelMode.BIKE, simulating = false))
        assertFalse(TripSafety.remindsBreaks(TravelMode.WALK, simulating = false))
        assertFalse(TripSafety.remindsBreaks(TravelMode.DRIVE, simulating = true))
    }
}
