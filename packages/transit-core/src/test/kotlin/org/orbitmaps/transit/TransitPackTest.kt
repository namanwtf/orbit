package org.orbitmaps.transit

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TransitPackTest {
    private val pack = Fixture.pack

    @Test
    fun `reads metadata and counts`() {
        assertEquals("fixture", pack.region)
        assertEquals("Fixture City", pack.name)
        assertEquals("Africa/Nairobi", pack.timeZone.id)
        assertEquals("Fixture Transit Open Data", pack.attribution)
        assertEquals(LocalDate.of(2026, 1, 1), pack.firstServiceDay)
        assertEquals(LocalDate.of(2026, 12, 31), pack.lastServiceDay)
        assertEquals(9, pack.stopCount)
        assertEquals(4, pack.routeCount)
        assertEquals(7, pack.patternCount)
        assertEquals(434, pack.tripCount)
    }

    @Test
    fun `decodes stops`() {
        val c1 = pack.stop(Fixture.stop("C1"))
        assertEquals("Central", c1.name)
        assertEquals("1", c1.platform)
        assertEquals("gtfs-mini:CEN", c1.stationId)
        assertEquals(-1.28, c1.lat, 1e-9)
        assertEquals(36.80, c1.lon, 1e-9)
        assertEquals(1, c1.wheelchair)
        assertEquals(2, pack.stop(Fixture.stop("B")).wheelchair)
        assertEquals(90, pack.stopMinChange[Fixture.stop("B")])
    }

    @Test
    fun `decodes trip accessibility`() {
        val byTrip = (0 until pack.tripCount).associate { pack.tripGtfsId(it).substringAfter(':').substringBefore('@') to pack.tripWheelchair(it) }
        assertEquals(2, byTrip.getValue("B22X"))
        assertEquals(1, byTrip.getValue("B22S"))
        assertEquals(1, byTrip.getValue("M1W"))
        assertEquals(0, byTrip.getValue("X4-0800"))
    }

    @Test
    fun `decodes routes and modes`() {
        val routes = (0 until pack.routeCount).map { pack.route(it) }.associateBy { it.gtfsId.substringAfter(':') }
        assertEquals(TransitMode.SUBWAY, routes.getValue("M1").mode)
        assertEquals(0xE3001B, routes.getValue("M1").color)
        assertEquals(0xFFFFFF, routes.getValue("M1").textColor)
        assertEquals(TransitMode.TRAM, routes.getValue("T3").mode)
        assertEquals("22", routes.getValue("B22").name)
        assertNull(routes.getValue("X4").color)
        assertEquals("Fixture Transit", routes.getValue("X4").agency.name)
    }

    @Test
    fun `patterns are FIFO and times decode`() {
        for (p in 0 until pack.patternCount) {
            val k = pack.patternStopStart[p + 1] - pack.patternStopStart[p]
            for (t in pack.patternTripStart[p] + 1 until pack.patternTripStart[p + 1]) {
                for (i in 0 until k) {
                    assertTrue(pack.departure(t - 1, i) <= pack.departure(t, i))
                    assertTrue(pack.arrival(t - 1, i) <= pack.arrival(t, i))
                    assertTrue(pack.arrival(t, i) <= pack.departure(t, i))
                }
            }
        }
    }

    @Test
    fun `nearby stops are sorted and complete`() {
        val b = Fixture.coord("B")
        val near = pack.nearbyStops(b.lat, b.lon, 300.0)
        assertEquals(listOf(Fixture.stop("B"), Fixture.stop("B2")), near.map { it.first })
        assertEquals(0.0, near[0].second, 1e-6)
        assertEquals(144.0, near[1].second, 3.0)
        // brute force over a larger radius
        val all = (0 until pack.stopCount).filter {
            val s = pack.stop(it)
            Geo.distanceMeters(b.lat, b.lon, s.lat, s.lon) <= 1500.0
        }.toSet()
        assertEquals(all, pack.nearbyStops(b.lat, b.lon, 1500.0).map { it.first }.toSet())
    }

    @Test
    fun `mode mapping covers extended route types`() {
        assertEquals(TransitMode.RAIL, TransitMode.fromGtfs(109))
        assertEquals(TransitMode.COACH, TransitMode.fromGtfs(202))
        assertEquals(TransitMode.SUBWAY, TransitMode.fromGtfs(401))
        assertEquals(TransitMode.BUS, TransitMode.fromGtfs(700))
        assertEquals(TransitMode.TROLLEYBUS, TransitMode.fromGtfs(800))
        assertEquals(TransitMode.TRAM, TransitMode.fromGtfs(900))
        assertEquals(TransitMode.FERRY, TransitMode.fromGtfs(1200))
        assertEquals(TransitMode.OTHER, TransitMode.fromGtfs(1700))
    }

    @Test
    fun `rejects corrupt or foreign files`() {
        val bytes = Fixture::class.java.getResourceAsStream("/fixture-transit.bin")!!.use { it.readBytes() }
        assertFailsWith<PackFormatException> { TransitPack.read("NOPE".toByteArray() + bytes.copyOfRange(4, bytes.size)) }
        val flipped = bytes.copyOf().also { it[it.size - 10] = (it[it.size - 10].toInt() xor 0x55).toByte() }
        assertFailsWith<PackFormatException> { TransitPack.read(flipped) }
        assertFailsWith<PackFormatException> { TransitPack.read(bytes.copyOf(bytes.size - 100)) }
        assertFailsWith<PackFormatException> { TransitPack.read(ByteArray(3)) }
    }
}
