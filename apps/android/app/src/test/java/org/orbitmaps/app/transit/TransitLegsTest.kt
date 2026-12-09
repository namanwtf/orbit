package org.orbitmaps.app.transit

import org.junit.Assert.assertEquals
import org.junit.Test
import org.orbitmaps.transit.Itinerary
import org.orbitmaps.transit.Place
import org.orbitmaps.transit.RideLeg
import org.orbitmaps.transit.StopCall
import org.orbitmaps.transit.TransitMode
import org.orbitmaps.transit.WalkKind
import org.orbitmaps.transit.WalkLeg
import java.time.LocalDate

class TransitLegsTest {
    private fun stop(i: Int, name: String = "S$i") = Place(name, 0.0, i / 1000.0, stop = i)
    private val origin = Place("", 0.0, -0.01)
    private val destination = Place("", 0.0, 0.05)

    private fun ride(from: Place, to: Place, start: Long, end: Long, line: String = "M1") = RideLeg(
        from, to, start, end, TransitMode.SUBWAY, line, "", 0xE3001B, 0xFFFFFF, "Agency", "Delta",
        listOf(StopCall(from, start, start), StopCall(to, end, end)), "t", "r", LocalDate.of(2026, 3, 2),
    )

    /** The feed's rules: 120 s between stops 3 and 4, 90 s at stop 7, nothing else. */
    private val rules: (Int, Int) -> Int = { a, b ->
        when {
            a == 3 && b == 4 -> 120
            a == 7 && b == 7 -> 90
            else -> 0
        }
    }

    @Test
    fun changeTimesComeFromTheFeedForEachChange() {
        val legs = listOf(
            WalkLeg(origin, stop(1), 0, 300, 400, WalkKind.ACCESS),
            ride(stop(1), stop(3), 300, 900),
            WalkLeg(stop(3), stop(4), 900, 1080, 150, WalkKind.TRANSFER),
            ride(stop(4), stop(7), 1200, 1800, "22"),
            ride(stop(7), stop(9), 1900, 2400, "T3"),
            WalkLeg(stop(9), destination, 2400, 2700, 380, WalkKind.EGRESS),
        )
        val times = TransitLegs.changeTimes(legs, rules)
        assertEquals(6, times.size)
        assertEquals(120, times[2]) // the walk between stops 3 and 4
        assertEquals(90, times[3]) // the ride into stop 7, where the next vehicle leaves from the same stop
        assertEquals(0, times[4]) // the last ride: no change after it
        assertEquals(0, times[1]) // followed by a walk: the walk carries the change
    }

    @Test
    fun noRulesNoTimes() {
        val legs = listOf(ride(stop(1), stop(3), 0, 600), WalkLeg(stop(3), stop(4), 600, 700, 120, WalkKind.TRANSFER), ride(stop(4), stop(5), 900, 1200))
        assertEquals(listOf(0, 0, 0), TransitLegs.changeTimes(legs) { _, _ -> 0 })
        // Free coordinates (no stop index) are never looked up; a negative answer is no rule.
        val free = listOf(WalkLeg(Place("x", 0.0, 0.0), stop(4), 0, 60, 50, WalkKind.TRANSFER))
        assertEquals(listOf(0), TransitLegs.changeTimes(free) { _, _ -> error("looked up") })
        assertEquals(listOf(0, 0, 0), TransitLegs.changeTimes(legs) { _, _ -> -5 })
    }

    @Test
    fun theOptionCarriesTheChangeTimesAndTheWalkingTime() {
        val it = Itinerary(
            listOf(
                WalkLeg(origin, stop(1), 0, 300, 390, WalkKind.ACCESS),
                ride(stop(1), stop(3), 300, 900),
                WalkLeg(stop(3), stop(4), 900, 1080, 130, WalkKind.TRANSFER),
                ride(stop(4), stop(7), 1200, 1800, "22"),
                ride(stop(7), stop(9), 1900, 2400, "T3"),
            ),
        )
        val o = TransitPlanner.toOption(it, rules)
        val access = o.legs[0] as TransitLegUi.Walk
        assertEquals(300, access.walkSec) // 390 m at 1.3 m/s
        assertEquals(5, access.minutes)
        assertEquals(true, access.estimated)
        val change = o.legs[2] as TransitLegUi.Walk
        assertEquals(120, change.minChangeSec)
        // The change leg lasts 180 s (the timetable's time); the walk itself is 100 s.
        assertEquals(100, change.walkSec)
        assertEquals(2, change.minutes)
        assertEquals(90, (o.legs[3] as TransitLegUi.Ride).changeHereSec)
        assertEquals(0, (o.legs[4] as TransitLegUi.Ride).changeHereSec)
        // Without a lookup (older callers) nothing is said.
        assertEquals(0, (TransitPlanner.toOption(it).legs[2] as TransitLegUi.Walk).minChangeSec)
    }

    @Test
    fun walkingTimesAndChangeMinutes() {
        assertEquals(0, TransitLegs.estimatedWalkSec(0))
        assertEquals(77, TransitLegs.estimatedWalkSec(100))
        assertEquals(0, TransitLegs.estimatedWalkSec(-5))
        assertEquals(2, TransitLegs.changeMinutes(90))
        assertEquals(2, TransitLegs.changeMinutes(120))
        assertEquals(3, TransitLegs.changeMinutes(121))
        assertEquals(1, TransitLegs.changeMinutes(1))
    }
}
