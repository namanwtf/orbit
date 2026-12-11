package org.orbitmaps.app.car

import androidx.car.app.model.Distance
import androidx.car.app.navigation.model.Maneuver as Car
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.format.Quantity
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.nav.GuidanceNotice
import org.orbitmaps.app.nav.Lane
import org.orbitmaps.app.nav.Maneuver

class CarGuidanceTest {
    private val metric = Units(UnitSystem.METRIC, "NL")
    private val us = Units(UnitSystem.IMPERIAL, "US")
    private val gb = Units(UnitSystem.IMPERIAL, "GB")
    private val now = 1_700_000_000_000L

    private fun notice(
        maneuver: Maneuver = Maneuver("turn", "right"),
        toNext: Double = 420.0,
        road: String = "Damrak",
        remainingM: Double = 12_345.0,
        remainingS: Double = 1_100.0,
        lanes: List<Lane> = emptyList(),
    ) = GuidanceNotice(maneuver, toNext, road, remainingM, remainingS, totalM = 20_000.0, lanes = lanes)

    @Test
    fun distancesAreRoundedLikeThePhoneAndKeepTheirUnit() {
        assertEquals(CarDistance(350.0, Distance.UNIT_METERS), CarDistances.of(metric, 348.0))
        assertEquals(CarDistance(50.0, Distance.UNIT_METERS), CarDistances.of(metric, 52.0))
        assertEquals(CarDistance(1.2, Distance.UNIT_KILOMETERS_P1), CarDistances.of(metric, 1_230.0))
        assertEquals(CarDistance(12.0, Distance.UNIT_KILOMETERS), CarDistances.of(metric, 12_345.0))
        assertEquals(CarDistance(0.5, Distance.UNIT_MILES_P1), CarDistances.of(us, 805.0))
        assertEquals(CarDistance(15.0, Distance.UNIT_MILES), CarDistances.of(us, 24_140.0))
        assertEquals(CarDistance(150.0, Distance.UNIT_FEET), CarDistances.of(us, 46.0))
        assertEquals(CarDistance(50.0, Distance.UNIT_YARDS), CarDistances.of(gb, 46.0))
        assertEquals(CarDistance(0.0, Distance.UNIT_METERS), CarDistances.of(metric, -5.0))
        assertEquals(CarDistance(7.0, Distance.UNIT_METERS), CarDistances.of(Quantity("7", "m")))
    }

    @Test
    fun theStepCarriesTheCueRoadAndKind() {
        val g = CarGuidanceMapper.from(notice(), metric, now, "Home")
        assertEquals("Turn right onto Damrak", g.step.cue)
        assertEquals("Damrak", g.step.road)
        assertEquals(Car.TYPE_TURN_NORMAL_RIGHT, g.step.kind.type)
        assertEquals(CarDistance(400.0, Distance.UNIT_METERS), g.distanceToStep)
        assertEquals("Home", g.destination)
    }

    @Test
    fun theArrivalStepNamesTheDestination() {
        val g = CarGuidanceMapper.from(notice(maneuver = Maneuver("arrive"), road = ""), metric, now, "Cafe Central")
        assertEquals("Arrive Cafe Central", g.step.cue)
        assertEquals(Car.TYPE_DESTINATION, g.step.kind.type)
    }

    @Test
    fun aRoadWithNoNameLeavesOutTheTarget() {
        val g = CarGuidanceMapper.from(notice(road = ""), metric, now, null)
        assertEquals("Turn right", g.step.cue)
        assertEquals("", g.destination)
    }

    @Test
    fun timesAreRoundedSoASecondOfDrivingChangesNothing() {
        val a = CarGuidanceMapper.from(notice(remainingS = 1_100.0, remainingM = 12_345.0), metric, now, "Home")
        // Three seconds on: the same 12 km, the same minute.
        val b = CarGuidanceMapper.from(notice(remainingS = 1_097.0, remainingM = 12_300.0, toNext = 417.0), metric, now + 3_000, "Home")
        assertEquals(a, b)
        assertEquals(0L, a.remainingSeconds % 60)
        assertEquals(0L, a.arrivalAtMs % 60_000)
        // A minute later something does change.
        val c = CarGuidanceMapper.from(notice(remainingS = 1_040.0), metric, now + 60_000, "Home")
        assertTrue(a != c)
    }

    @Test
    fun theRemainingTimeIsAtLeastAMinute() {
        assertEquals(60L, CarGuidanceMapper.from(notice(remainingS = 3.0), metric, now, "x").remainingSeconds)
        assertEquals(60L, CarGuidanceMapper.from(notice(remainingS = -4.0), metric, now, "x").remainingSeconds)
    }

    @Test
    fun theArrivalIsNowPlusTheRemainingTimeToTheMinute() {
        val g = CarGuidanceMapper.from(notice(remainingS = 600.0), metric, now, "x")
        val expected = (now + 600_000) / 60_000 * 60_000
        assertEquals(expected, g.arrivalAtMs)
    }

    @Test
    fun theArrivalClockAndTheDurationAgree() {
        // 14:01:40 with 4 min 10 s to go: "5 min" and an arrival at 14:06, not 14:05.
        val at = java.time.ZonedDateTime.of(2026, 12, 7, 14, 1, 40, 0, java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
        val g = CarGuidanceMapper.from(notice(remainingS = 250.0), metric, at, "x")
        assertEquals(300L, g.remainingSeconds)
        assertEquals(java.time.ZonedDateTime.of(2026, 12, 7, 14, 6, 0, 0, java.time.ZoneOffset.UTC).toInstant().toEpochMilli(), g.arrivalAtMs)
        // Whatever the second: the minute shown now plus the minutes shown is the arrival shown.
        for (s in 0 until 60) {
            val now = at + s * 1_000L
            val h = CarGuidanceMapper.from(notice(remainingS = 250.0), metric, now, "x")
            assertEquals(now / 60_000 * 60_000 + h.remainingSeconds * 1_000, h.arrivalAtMs)
        }
    }

    @Test
    fun stepSecondsIsTheShareOfTheRemainingTimeByDistance() {
        assertEquals(100L, CarGuidanceMapper.stepSeconds(1_000.0, 10_000.0, 1_000.0))
        assertEquals(0L, CarGuidanceMapper.stepSeconds(100.0, 0.0, 1_000.0))
        assertEquals(0L, CarGuidanceMapper.stepSeconds(100.0, 1_000.0, 0.0))
        // A step farther than the whole trip cannot take longer than the trip.
        assertEquals(500L, CarGuidanceMapper.stepSeconds(9_000.0, 1_000.0, 500.0))
    }

    @Test
    fun lanesFollowTheNoticeAndTheDrivingSide() {
        val lanes = listOf(
            Lane(listOf("left"), valid = false, validIndication = null),
            Lane(listOf("straight", "right"), valid = true, validIndication = "right"),
        )
        val g = CarGuidanceMapper.from(notice(lanes = lanes), metric, now, "x")
        assertEquals(2, g.step.lanes.size)
        assertEquals(listOf(false, true), g.step.lanes[1].map { it.recommended })
        val none = CarGuidanceMapper.from(notice(), metric, now, "x")
        assertTrue(none.step.lanes.isEmpty())
    }

    @Test
    fun aRoundaboutStepKeepsItsExit() {
        val g = CarGuidanceMapper.from(notice(maneuver = Maneuver("roundabout", null, false, 2), road = "N201"), metric, now, "x")
        assertEquals("Take the 2nd exit onto N201", g.step.cue)
        assertEquals(2, g.step.kind.roundaboutExit)
    }

    @Test
    fun theRerouteLineGoesToTheCar() {
        assertNull(CarGuidanceMapper.from(notice(), metric, 0L, "Home").reroute)
        val g = CarGuidanceMapper.from(notice().copy(reroute = "Rerouting…"), metric, 0L, "Home")
        assertEquals("Rerouting…", g.reroute)
    }
}
