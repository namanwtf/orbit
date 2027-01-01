package org.orbitmaps.app.transit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.transit.TransitMode
import org.orbitmaps.transit.WalkKind
import java.util.Locale

class JourneyLegsTest {
    private val units = Units(UnitSystem.METRIC, "KE", locale = Locale.ROOT)
    private val clock: (Long) -> String = { "t$it" }

    private val home = LngLat(36.79, -1.27)
    private val central = LngLat(36.80, -1.28)
    private val northDoor = LngLat(36.8001, -1.2796)
    private val delta = LngLat(36.81, -1.28)
    private val dest = LngLat(36.815, -1.281)

    private fun ride(changeHere: Int = 0, stopsBetween: Int = 2, headsign: String = "Delta", line: String = "M1") = TransitLegUi.Ride(
        startEpochSec = 1000, endEpochSec = 1720, line = listOf(central, delta), lineName = line, mode = TransitMode.SUBWAY,
        color = 0xE3001B, textColor = 0xFFFFFF, headsign = headsign, fromName = "Central", toName = "Delta", platform = "1",
        stopsBetween = stopsBetween, agency = "", changeHereSec = changeHere,
    )

    @Test
    fun aJourneyAsACompactList() {
        val access = TransitLegUi.Walk(
            700, 1000, listOf(home, northDoor), 450, "Central", WalkKind.ACCESS,
            toGate = "Use the North entrance", walkSec = 346, toEntrance = "North",
        )
        val egress = TransitLegUi.Walk(1720, 2000, listOf(delta, dest), 610, "", WalkKind.EGRESS, fromGate = "Leave by Gate 2", walkSec = 280, estimated = false)
        val items = JourneyLegs.build(TransitOption(700, 2000, 0, 1060, listOf(access, ride(), egress)), units, clock, "Sarit Centre", dest)
        assertEquals(3, items.size)

        val a = items[0] as LegItem.Walk
        assertEquals("Walk to Central", a.title)
        // Not routed on the streets yet: said to be an estimate.
        assertEquals("About 6 min · 450 m (estimate)", a.detail)
        assertEquals(listOf("Use the North entrance"), a.notes)
        assertEquals(WalkTarget("Central, North", northDoor), a.target)
        assertNull(a.warning)

        val r = items[1] as LegItem.Ride
        assertEquals("Metro M1 towards Delta", r.title)
        assertEquals("t1000 – t1720", r.times)
        assertEquals("3 stops · 12 min", r.stops)
        assertEquals("Central, platform 1 → Delta", r.between)

        val e = items[2] as LegItem.Walk
        assertEquals("Walk to your destination", e.title)
        assertEquals("5 min · 600 m", e.detail)
        assertEquals(listOf("Leave by Gate 2"), e.notes)
        assertEquals(WalkTarget("Sarit Centre", dest), e.target)
    }

    @Test
    fun changesSayTheTimetablesMinimumOnlyWhenItHasOne() {
        val first = ride(changeHere = 90)
        val second = ride(line = "M2", headsign = "")
        val items = JourneyLegs.build(TransitOption(1000, 2500, 1, 0, listOf(first, second)), units, clock, null, null)
        assertEquals(3, items.size)
        assertEquals(LegItem.Change("Change at Delta: allow at least 2 min (timetable)"), items[1])
        assertEquals("Metro M2", (items[2] as LegItem.Ride).title)

        // No rule in the feed: no line about it.
        val none = JourneyLegs.build(TransitOption(1000, 2500, 1, 0, listOf(ride(), second)), units, clock, null, null)
        assertTrue(none.none { it is LegItem.Change })
        // A change time on the last ride (nothing after it) says nothing either.
        assertTrue(JourneyLegs.build(TransitOption(1000, 1720, 0, 0, listOf(ride(changeHere = 60))), units, clock, null, null).none { it is LegItem.Change })

        val walk = TransitLegUi.Walk(1720, 1900, listOf(delta, central), 140, "Central", WalkKind.TRANSFER, walkSec = 108, minChangeSec = 120)
        val w = JourneyLegs.walk(walk, units, null, null)
        assertEquals(listOf("Allow at least 2 min to change (timetable)"), w.notes)
        assertEquals(WalkTarget("Central", central), w.target)
        val noRule = JourneyLegs.walk(walk.copy(minChangeSec = 0), units, null, null)
        assertTrue(noRule.notes.isEmpty())
        val tight = JourneyLegs.walk(walk.copy(tight = true, estimated = false), units, null, null)
        assertEquals("This walk may take longer than the change allows", tight.warning)
    }

    @Test
    fun stepFreeStatusShowsOnRidesAndChanges() {
        // The feed's wheelchair_accessible becomes a short label on the ride.
        assertEquals("Step-free", JourneyLegs.ride(ride().copy(wheelchairAccessible = 1), units, clock).access)
        assertEquals("Not step-free", JourneyLegs.ride(ride().copy(wheelchairAccessible = 2), units, clock).access)
        assertNull(JourneyLegs.ride(ride(), units, clock).access)

        // A change routed step-free over the foot graph says so, after the timetable's change time.
        val change = TransitLegUi.Walk(
            1720, 1900, listOf(delta, central), 120, "Central", WalkKind.TRANSFER,
            walkSec = 93, minChangeSec = 120, stepFree = true,
        )
        assertEquals(
            listOf("Allow at least 2 min to change (timetable)", "Step-free"),
            JourneyLegs.walk(change, units, null, null).notes,
        )
        // Unknown step-free status (straight-line estimate) adds no note.
        assertTrue(JourneyLegs.walk(change.copy(stepFree = null), units, null, null).notes.none { it == "Step-free" })
    }

    @Test
    fun missingNamesAndPlacesFallBackPlainly() {
        assertEquals("1 stop · 12 min", JourneyLegs.ride(ride(stopsBetween = 0), units, clock).stops)
        assertEquals("Metro", JourneyLegs.ride(ride(line = "", headsign = ""), units, clock).title)
        val noPlatform = JourneyLegs.ride(ride().copy(platform = ""), units, clock)
        assertEquals("Central → Delta", noPlatform.between)

        // A walk to a stop with no name.
        val unnamed = TransitLegUi.Walk(0, 120, listOf(home, central), 150, "", WalkKind.ACCESS)
        val u = JourneyLegs.walk(unnamed, units, null, null)
        assertEquals("Walk to the stop", u.title)
        assertEquals(WalkTarget("Stop", central), u.target)
        // The destination's walk without a destination known: its end, unnamed.
        val egress = TransitLegUi.Walk(0, 120, listOf(delta, dest), 150, "", WalkKind.EGRESS)
        assertEquals(WalkTarget("Destination", dest), JourneyLegs.walk(egress, units, " ", null).target)
        // A walk with no line has nowhere to send walking directions.
        assertNull(JourneyLegs.walk(unnamed.copy(line = emptyList()), units, null, null).target)
    }
}
