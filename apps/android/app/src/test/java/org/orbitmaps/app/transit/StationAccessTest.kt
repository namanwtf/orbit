package org.orbitmaps.app.transit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.StationGate
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.transit.StationEntrance
import org.orbitmaps.transit.TransitMode
import org.orbitmaps.transit.WalkKind

class StationAccessTest {
    // On the equator 0.001 deg is about 111 m both ways.
    private val station = LngLat(0.0, 0.0)
    private fun m(east: Double, north: Double) = LngLat(east / 111_320.0, north / 110_574.0)

    private val north = StationGate("A", "", m(0.0, 150.0), false)
    private val east = StationGate("B", "Sector 18 side", m(150.0, 0.0), false)

    @Test
    fun theEntranceNearestTheWalkingRouteWinsOverTheOneNearestTheStart() {
        val start = m(0.0, 600.0)
        // The streets lead east first, then south, then west into the station.
        val path = listOf(start, m(300.0, 600.0), m(300.0, 0.0), station)
        assertSame(east, StationAccess.entrance(listOf(north, east), station, path, null))
        // Along a straight line from the start, the northern one is on the way.
        assertSame(north, StationAccess.entrance(listOf(north, east), station, listOf(start, station), null))
    }

    @Test
    fun ofTwoEntrancesOnTheRouteTheFirstReachedIsUsed() {
        val far = StationGate("1", "", m(0.0, 200.0), false)
        val near = StationGate("2", "", m(0.0, 60.0), false)
        assertSame(far, StationAccess.entrance(listOf(near, far), station, listOf(m(0.0, 800.0), station), null))
    }

    @Test
    fun anExitOnlyDoorIsNeverAnEntranceButIsAnExit() {
        val exitOnly = StationGate("4", "", m(0.0, 100.0), true)
        val path = listOf(m(0.0, 700.0), station)
        assertSame(east, StationAccess.entrance(listOf(exitOnly, east), station, path, null))
        assertNull(StationAccess.entrance(listOf(exitOnly), station, path, null))
        assertSame(exitOnly, StationAccess.exit(listOf(exitOnly, east), station, m(0.0, 700.0), null))
    }

    @Test
    fun noEntrancesNearTheStationNoChoice() {
        val elsewhere = StationGate("9", "", m(5000.0, 0.0), false)
        assertNull(StationAccess.entrance(listOf(elsewhere), station, listOf(m(0.0, 500.0), station), null))
        assertNull(StationAccess.entrance(emptyList(), station, listOf(m(0.0, 500.0), station), null))
        // A walk with a one-point line: the entrance nearest that point.
        assertSame(north, StationAccess.entrance(listOf(north, east), station, listOf(m(0.0, 400.0)), null))
    }

    @Test
    fun saysOnlyWhatTheDataHolds() {
        fun g(ref: String, name: String) = StationGate(ref, name, station, false)
        assertEquals("Use Gate B, Sector 18 side", StationAccess.enterText(g("B", "Sector 18 side"), "Noida Sector 18"))
        assertEquals("Leave by Gate B, Sector 18 side", StationAccess.exitText(g("B", "Sector 18 side"), null))
        assertEquals("Use Gate 3", StationAccess.enterText(g("3", ""), "Rajiv Chowk"))
        // The station's name in front of the entrance's is not repeated.
        assertEquals("Use Gate 3", StationAccess.enterText(g("3", "Rajiv Chowk Gate 3"), "Rajiv Chowk"))
        assertEquals("Use Rajiv Chowk Gate 3", StationAccess.enterText(g("3", "Rajiv Chowk Gate 3"), "Another"))
        assertEquals("Use the Kenyatta Avenue entrance", StationAccess.enterText(g("", "Kenyatta Avenue"), "Central"))
        assertEquals("Leave by the Kenyatta Avenue exit", StationAccess.exitText(g("", "Kenyatta Avenue"), "Central"))
        assertEquals("Use the North entrance", StationAccess.enterText(g("", "Central North"), "Central"))
        assertEquals("Use the North entrance", StationAccess.enterText(g("", "Central (North)"), "Central"))
        assertEquals("Use the Centralpark entrance", StationAccess.enterText(g("", "Centralpark"), "Central"))
        assertEquals("Use Exit 2", StationAccess.enterText(g("", "Exit 2"), "Central"))
        // Nothing that tells this entrance from another: nothing is said (never a made-up name).
        assertNull(StationAccess.enterText(g("", ""), "Central"))
        assertNull(StationAccess.enterText(g("", "Central"), "Central"))
        assertNull(StationAccess.exitText(g("", " central "), "Central"))
        assertNull(StationAccess.shortLabel(g("", "Central"), "Central"))
    }

    @Test
    fun shortLabelsForWalkingDirections() {
        fun g(ref: String, name: String) = StationGate(ref, name, station, false)
        assertEquals("Gate B, Sector 18 side", StationAccess.shortLabel(g("B", "Sector 18 side"), null))
        assertEquals("Gate 3", StationAccess.shortLabel(g("3", ""), null))
        assertEquals("Gate 3", StationAccess.shortLabel(g("3", "Rajiv Chowk Gate 3"), "Rajiv Chowk"))
        assertEquals("Kenyatta Avenue", StationAccess.shortLabel(g("", "Kenyatta Avenue"), "Central"))
    }

    @Test
    fun timetableEntrancesAreUsedWhereTheMapHasNone() {
        val gtfs = StationAccess.fromPack(
            listOf(
                StationEntrance("Kenyatta Avenue", 0.0, 0.0014, "f:CEN"),
                StationEntrance("Far Away Entrance", 0.0, 0.05, "f:FAR"),
            ),
        )
        assertEquals(listOf("", ""), gtfs.map { it.ref })
        assertEquals(LngLat(0.0014, 0.0), gtfs[0].position)
        assertTrue(gtfs.none { it.exitOnly })
        val osm = listOf(east)
        // The map's gates at the first station win; the second station only has the timetable's.
        assertEquals(listOf(east, gtfs[1]), StationAccess.merge(osm, gtfs))
        assertEquals(gtfs, StationAccess.merge(emptyList(), gtfs))
        assertEquals(osm, StationAccess.merge(osm, emptyList()))
    }

    @Test
    fun aJourneyWalksToTheEntranceEvenWhenNothingCanBeSaidAboutIt() {
        val start = m(0.0, 600.0)
        val anonymous = StationGate("", "Central", m(0.0, 120.0), false)
        val walk = TransitLegUi.Walk(0, 600, listOf(start, station), 750, "Central", WalkKind.ACCESS)
        val ride = TransitLegUi.Ride(
            600, 1200, listOf(station, m(3000.0, 0.0)), "M1", TransitMode.SUBWAY, 0xE3001B, 0xFFFFFF,
            "Delta", "Central", "Delta", "", 2, "",
        )
        val out = TransitGates.apply(TransitOption(0, 1200, 0, 750, listOf(walk, ride)), listOf(anonymous))
        val w = out.legs[0] as TransitLegUi.Walk
        assertEquals(anonymous.position, w.line.last())
        assertNull(w.toGate)
        assertNull(w.toEntrance)
        assertTrue(w.meters < 750)
    }
}
