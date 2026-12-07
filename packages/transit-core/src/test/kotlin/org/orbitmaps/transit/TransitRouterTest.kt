package org.orbitmaps.transit

import org.orbitmaps.transit.Fixture.at
import org.orbitmaps.transit.Fixture.coord
import org.orbitmaps.transit.Fixture.offset
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TransitRouterTest {
    private val router = TransitRouter(Fixture.pack)
    private val nearA = offset(coord("A"), 0.0, -50.0)
    private val nearF = offset(coord("F"), -55.0, 0.0)

    private fun lines(it: Itinerary) = it.rides.map { r -> r.lineName }

    private fun assertWellFormed(its: List<Itinerary>) {
        for (it in its) {
            for ((a, b) in it.legs.zipWithNext()) {
                assertTrue(a.endEpochSec <= b.startEpochSec, "legs overlap in $it")
                assertEquals(a.to.stop, b.from.stop, "legs are not connected in $it")
            }
            for (leg in it.legs) {
                assertTrue(leg.startEpochSec <= leg.endEpochSec)
                if (leg is RideLeg) {
                    assertEquals(leg.from, leg.stops.first().place)
                    assertEquals(leg.to, leg.stops.last().place)
                    for ((x, y) in leg.stops.zipWithNext()) assertTrue(x.departureEpochSec <= y.arrivalEpochSec)
                }
            }
        }
    }

    @Test
    fun `weekday morning gives the fast change and the direct bus`() {
        val its = router.plan(nearA, nearF, at(2026, 3, 2, 8, 0))
        assertWellFormed(its)
        val best = its.first()
        assertEquals(listOf("M1", "T3"), lines(best))
        assertEquals(1, best.transfers)
        val (m1, t3) = best.rides
        assertEquals(at(2026, 3, 2, 8, 10), m1.startEpochSec)
        assertEquals(at(2026, 3, 2, 8, 13), m1.endEpochSec)
        assertEquals("Bravo", m1.to.name)
        assertEquals("Delta", m1.headsign)
        assertEquals(0xE3001B, m1.color)
        assertEquals(TransitMode.SUBWAY, m1.mode)
        assertEquals(LocalDate.of(2026, 3, 2), m1.serviceDate)
        assertEquals("Bravo Tram", t3.from.name)
        assertEquals(at(2026, 3, 2, 8, 20), t3.startEpochSec)
        assertEquals(at(2026, 3, 2, 8, 32), t3.endEpochSec)
        assertEquals(listOf("Bravo Tram", "Golf", "Foxtrot"), t3.stops.map { it.place.name })
        assertEquals(TransitMode.TRAM, t3.mode)

        val walks = best.legs.filterIsInstance<WalkLeg>()
        assertEquals(listOf(WalkKind.ACCESS, WalkKind.TRANSFER, WalkKind.EGRESS), walks.map { it.kind })
        assertEquals(at(2026, 3, 2, 8, 10), walks[0].endEpochSec, "leave just in time, no wait at the platform")
        assertEquals(180.0, walks[1].distanceMeters.toDouble(), 5.0) // 144 m straight line x 1.25
        assertTrue(best.endEpochSec in at(2026, 3, 2, 8, 32, 30)..at(2026, 3, 2, 8, 33, 30))

        // Pareto: the direct X4 (no change) is offered though it arrives later
        val direct = its.first { lines(it) == listOf("X4") }
        assertEquals(0, direct.transfers)
        assertEquals(at(2026, 3, 2, 8, 30), direct.rides[0].startEpochSec)
        assertEquals(at(2026, 3, 2, 9, 5), direct.rides[0].endEpochSec)
        assertNull(direct.rides[0].color)
        assertEquals(listOf("Bravo"), direct.rides[0].intermediateStops.map { it.place.name })

        // later departures are offered too, and nothing dominated survives
        assertTrue(its.size >= 3)
        assertTrue(its.any { lines(it) == listOf("M1", "22") })
        assertEquals(its.sortedBy { it.endEpochSec }, its)
    }

    @Test
    fun `waits at the origin rather than at the change`() {
        // Earliest metro would be 07:10, but the 07:30 bus is the first it can reach;
        // the 07:20 metro still makes it.
        val its = router.plan(coord("A"), coord("E"), at(2026, 3, 2, 7, 1))
        assertWellFormed(its)
        val best = its.first()
        assertEquals(listOf("M1", "22"), lines(best))
        assertEquals(at(2026, 3, 2, 7, 20), best.rides[0].startEpochSec)
        assertEquals(at(2026, 3, 2, 7, 30), best.rides[1].startEpochSec)
        assertEquals(at(2026, 3, 2, 7, 34), best.endEpochSec)
        assertEquals(at(2026, 3, 2, 7, 20), best.startEpochSec, "no access walk when starting on the platform")
        val change = best.legs.filterIsInstance<WalkLeg>().single()
        assertEquals(WalkKind.TRANSFER, change.kind)
        assertEquals("1", change.from.platform)
        assertEquals("2", change.to.platform)
        assertEquals(120, change.durationSec.toInt(), "GTFS min_transfer_time beats the 55 m walk")
    }

    @Test
    fun `after midnight uses the previous service day`() {
        val its = router.plan(coord("A"), coord("D"), at(2026, 3, 3, 0, 5))
        val ride = its.first().rides.single()
        assertEquals(at(2026, 3, 3, 0, 10), ride.startEpochSec)
        assertEquals(at(2026, 3, 3, 0, 20), ride.endEpochSec)
        assertEquals(LocalDate.of(2026, 3, 2), ride.serviceDate)
        assertEquals("gtfs-mini:M1E@87000", ride.tripId)
    }

    @Test
    fun `late evening reaches into the next calendar day`() {
        val ride = router.plan(coord("A"), coord("D"), at(2026, 3, 2, 23, 55)).first().rides.single()
        assertEquals(at(2026, 3, 3, 0, 0), ride.startEpochSec)
        assertEquals(LocalDate.of(2026, 3, 2), ride.serviceDate)
    }

    @Test
    fun `holiday runs the weekend timetable`() {
        val holiday = router.plan(coord("A"), coord("D"), at(2026, 5, 1, 8, 1)).first().rides.single()
        assertEquals(at(2026, 5, 1, 8, 30), holiday.startEpochSec)
        val friday = router.plan(coord("A"), coord("D"), at(2026, 5, 8, 8, 1)).first().rides.single()
        assertEquals(at(2026, 5, 8, 8, 10), friday.startEpochSec)
    }

    @Test
    fun `no service outside the pack window`() {
        val its = router.plan(coord("A"), coord("D"), at(2027, 3, 1, 8, 0))
        assertTrue(its.isEmpty(), "A-D is too far to walk and the feed has ended")
    }

    @Test
    fun `short trips also offer walking`() {
        val its = router.plan(coord("A"), coord("B"), at(2026, 3, 2, 8, 0))
        val walk = its.single { it.rides.isEmpty() }
        assertEquals(WalkKind.DIRECT, (walk.legs.single() as WalkLeg).kind)
        assertEquals(1069.0, walk.durationSec.toDouble(), 3.0)
        assertTrue(its.any { lines(it) == listOf("M1") && it.durationSec == 180L })
    }

    @Test
    fun `pickup-only stops and mode filters are honoured`() {
        // X4 calls at B for pick-up only, so a bus-only A->B trip is impossible.
        val busOnly = RouterOptions(modes = setOf(TransitMode.BUS))
        assertTrue(router.plan(coord("A"), coord("B"), at(2026, 3, 2, 7, 55), busOnly).all { it.rides.isEmpty() })
        // ...but boarding at B is fine.
        val fromB = router.plan(coord("B"), nearF, at(2026, 3, 2, 8, 5), busOnly)
        val x4 = fromB.first { lines(it) == listOf("X4") }.rides.single()
        assertEquals("Bravo", x4.from.name)
        assertTrue(x4.startEpochSec in at(2026, 3, 2, 8, 10)..at(2026, 3, 2, 8, 12))
    }

    @Test
    fun `step-free avoids stops marked inaccessible`() {
        val its = router.plan(nearA, nearF, at(2026, 3, 2, 8, 0), RouterOptions(stepFree = true))
        assertWellFormed(its)
        assertTrue(its.isNotEmpty())
        for (it in its) for (r in it.rides) {
            assertTrue(r.from.name != "Bravo" && r.to.name != "Bravo", "boarded or left at Bravo: $it")
        }
        assertEquals(listOf("M1", "22"), lines(its.first()))
    }

    @Test
    fun `step-free skips trips marked inaccessible`() {
        // The 08:02 express 22 (wheelchair_accessible = 2) is the fastest from Central...
        val any = router.plan(coord("C2"), coord("F"), at(2026, 3, 2, 8, 1)).first().rides.single()
        assertEquals("gtfs-mini:B22X", any.tripId)
        assertEquals(2, any.wheelchairAccessible)
        assertEquals(at(2026, 3, 2, 8, 7), any.endEpochSec)
        // ...but a step-free journey waits for the next accessible 22.
        val its = router.plan(coord("C2"), coord("F"), at(2026, 3, 2, 8, 1), RouterOptions(stepFree = true))
        assertWellFormed(its)
        assertTrue(its.isNotEmpty())
        assertTrue(its.flatMap { it.rides }.none { it.wheelchairAccessible == 2 }, "rode an inaccessible trip: $its")
        val ride = its.first().rides.single()
        assertEquals(1, ride.wheelchairAccessible)
        assertEquals(at(2026, 3, 2, 8, 15), ride.startEpochSec)
        assertEquals(at(2026, 3, 2, 8, 23), ride.endEpochSec)
    }

    @Test
    fun `transfers are limited by maxTransfers`() {
        val its = router.plan(nearA, nearF, at(2026, 3, 2, 8, 0), RouterOptions(maxTransfers = 0))
        assertTrue(its.isNotEmpty())
        assertTrue(its.all { it.transfers == 0 })
        assertEquals(listOf("X4"), lines(its.first()))
    }

    @Test
    fun `far away origin finds nothing`() {
        assertTrue(router.plan(LatLon(-1.40, 36.90), nearF, at(2026, 3, 2, 8, 0)).isEmpty())
    }

    @Test
    fun `says when no stop is in reach of the start or the destination`() {
        val far = LatLon(-1.40, 36.90)
        val t = at(2026, 3, 2, 8, 0)
        router.search(far, nearF, t).let {
            assertTrue(it.itineraries.isEmpty())
            assertEquals(false to true, it.stopNearOrigin to it.stopNearDestination)
            assertFalse(it.searched)
        }
        router.search(nearA, far, t).let { assertEquals(true to false, it.stopNearOrigin to it.stopNearDestination) }
        router.search(far, LatLon(-1.41, 36.90), t).let {
            assertEquals(false to false, it.stopNearOrigin to it.stopNearDestination)
            assertTrue(it.itineraries.single().rides.isEmpty(), "only the walk")
        }
        router.search(nearA, nearF, t).let {
            assertTrue(it.searched)
            assertEquals(router.plan(nearA, nearF, t), it.itineraries)
        }
    }

    @Test
    fun `the first train of the morning is found from the small hours`() {
        // 01:00 on a Tuesday: the first M1 leaves A at 06:00, more than four hours later.
        val ride = router.plan(coord("A"), coord("D"), at(2026, 3, 3, 1, 0)).first().rides.single()
        assertEquals(at(2026, 3, 3, 6, 0), ride.startEpochSec)
        assertEquals("M1", ride.lineName)
    }

    @Test
    fun `the search bound stays bounded`() {
        assertEquals(12 * 3600, RouterOptions().maxTripDurationSec)
        assertFailsWith<IllegalArgumentException> { RouterOptions(maxTripDurationSec = Int.MAX_VALUE) }
        assertFailsWith<IllegalArgumentException> { RouterOptions(maxTripDurationSec = 0) }
    }

    @Test
    fun `departure board`() {
        val deps = router.departures(Fixture.stop("C2"), at(2026, 3, 2, 8, 0), limit = 5)
        assertEquals(listOf("22"), deps.map { it.route.name }.distinct())
        assertEquals(listOf(at(2026, 3, 2, 8, 0), at(2026, 3, 2, 8, 2), at(2026, 3, 2, 8, 15), at(2026, 3, 2, 8, 30), at(2026, 3, 2, 8, 45)), deps.map { it.departureEpochSec })
        assertEquals("Foxtrot", deps[0].headsign)
        assertEquals(listOf(1, 2), deps.take(2).map { it.wheelchairAccessible }, "the 08:02 express is not accessible")
        // the northbound 22 terminates at C2 and is not a departure
        assertTrue(deps.none { it.headsign == "Central" })
        val f = router.departures(Fixture.stop("F"), at(2026, 3, 2, 8, 0), limit = 3)
        assertNotNull(f.firstOrNull())
        assertTrue(f.none { it.route.name == "X4" }, "X4 does not pick up at F")
    }
}
