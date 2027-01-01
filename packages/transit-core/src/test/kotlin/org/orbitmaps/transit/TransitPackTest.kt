package org.orbitmaps.transit

import java.nio.file.Files
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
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
    fun `decodes station entrances`() {
        val byName = pack.entrances.associateBy { it.name }
        assertEquals(setOf("Central North", "Kenyatta Avenue"), byName.keys)
        val north = byName.getValue("Central North")
        assertEquals("gtfs-mini:CEN", north.stationId)
        assertEquals(-1.2796, north.lat, 1e-9)
        assertEquals(36.8001, north.lon, 1e-9)
        // Step-free status from the ENTA section: Central North is accessible, Kenyatta Avenue is not.
        assertEquals(1, north.wheelchair)
        assertEquals(2, byName.getValue("Kenyatta Avenue").wheelchair)
        // The entrances' station is the one its platforms name.
        assertEquals(pack.stop(Fixture.stop("C1")).stationId, north.stationId)
        // A pack without the section (older packs, feeds without entrances) has none.
        val older = TransitPack.read(PackBytes.container(PackBytes.sections().apply { remove("ENTR") }))
        assertTrue(older.entrances.isEmpty())
        // A pack with entrances but no accessibility section (older minor version): status unknown (0).
        val noAccess = TransitPack.read(PackBytes.container(PackBytes.sections().apply { remove("ENTA") }))
        assertTrue(noAccess.entrances.isNotEmpty())
        assertTrue(noAccess.entrances.all { it.wheelchair == 0 })
    }

    @Test
    fun `minimum transfer times come from transfers txt only`() {
        val c1 = Fixture.stop("C1")
        val c2 = Fixture.stop("C2")
        val b = Fixture.stop("B")
        val b2 = Fixture.stop("B2")
        // transfers.txt: C1 <-> C2 type 2, 120 s; B -> B type 2, 90 s.
        assertEquals(120, pack.minTransferSec(c1, c2))
        assertEquals(120, pack.minTransferSec(c2, c1))
        assertEquals(90, pack.minTransferSec(b, b))
        // A walking transfer the builder computed (B to B2, 144 m) has no timetable minimum.
        assertEquals(0, pack.minTransferSec(b, b2))
        assertEquals(0, pack.minTransferSec(c1, c1))
        // Stops with no footpath between them, and indices outside the pack.
        assertEquals(0, pack.minTransferSec(Fixture.stop("A"), Fixture.stop("F")))
        assertEquals(0, pack.minTransferSec(-1, b))
        assertEquals(0, pack.minTransferSec(b, pack.stopCount))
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

    @Test
    fun `the rebuilt fixture reads the same`() {
        val again = TransitPack.read(PackBytes.container(PackBytes.sections()))
        assertEquals(pack.meta, again.meta)
        assertEquals(pack.tripCount, again.tripCount)
    }

    @Test
    fun `a pack without a time zone is refused, not read as UTC`() {
        val e = assertFailsWith<PackTimeZoneException> { TransitPack.read(PackBytes.withMeta { remove("timezone") }) }
        assertNull(e.zone)
        assertFalse(e.unknownHere)
        val blank = assertFailsWith<PackTimeZoneException> { TransitPack.read(PackBytes.withMeta { put("timezone", " ") }) }
        assertFalse(blank.unknownHere)
    }

    @Test
    fun `a malformed time zone is a broken pack, an unknown one is new to this device`() {
        val bad = assertFailsWith<PackTimeZoneException> { TransitPack.read(PackBytes.withMeta { put("timezone", "not a zone!") }) }
        assertEquals("not a zone!", bad.zone)
        assertFalse(bad.unknownHere)
        val unknown = assertFailsWith<PackTimeZoneException> { TransitPack.read(PackBytes.withMeta { put("timezone", "Mars/Olympus_Mons") }) }
        assertEquals("Mars/Olympus_Mons", unknown.zone)
        assertTrue(unknown.unknownHere)
        // Valid names still read; a renamed zone resolves under either name.
        assertEquals("UTC", TransitPack.read(PackBytes.withMeta { put("timezone", "UTC") }).timeZone.id)
        assertNotNull(TransitPack.zone("Europe/Kyiv"))
        assertNotNull(TransitPack.zone("Europe/Kiev"))
    }

    @Test
    fun `other format versions say which side needs an update`() {
        val newer = assertFailsWith<UnsupportedPackVersionException> { TransitPack.read(PackBytes.container(PackBytes.sections(), major = 2)) }
        assertTrue(newer.newerThanReader)
        val older = assertFailsWith<UnsupportedPackVersionException> { TransitPack.read(PackBytes.container(PackBytes.sections(), major = 0)) }
        assertFalse(older.newerThanReader)
    }

    @Test
    fun `a file is read one section at a time and unused sections are not read`() {
        // An unknown section with a bad checksum: never inflated or checked, so the pack opens.
        val s = PackBytes.sections().apply { put("ZZZZ", ByteArray(4096) { 7 }) }
        val bytes = PackBytes.container(s, badCrc = setOf("ZZZZ"))
        val file = Files.createTempFile("orbit-pack", ".bin").toFile()
        try {
            file.writeBytes(bytes)
            val fromFile = TransitPack.open(file)
            assertEquals(pack.meta, fromFile.meta)
            assertEquals(pack.stopCount, fromFile.stopCount)
            assertEquals(pack.tripCount, fromFile.tripCount)
            assertEquals((0 until pack.tripCount).map { pack.departure(it, 0) }, (0 until fromFile.tripCount).map { fromFile.departure(it, 0) })
            assertEquals(pack.tripCount, TransitPack.read(bytes).tripCount)
            // A section the reader uses is still checked.
            file.writeBytes(PackBytes.container(PackBytes.sections(), badCrc = setOf("STOP")))
            assertFailsWith<PackFormatException> { TransitPack.open(file) }
            // A size that cannot be true is refused before anything is allocated for it.
            val huge = PackBytes.container(PackBytes.sections())
            java.nio.ByteBuffer.wrap(huge).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(12 + 12, 0x7FFFFFF0) // first entry's raw size
            file.writeBytes(huge)
            assertFailsWith<PackFormatException> { TransitPack.open(file) }
        } finally {
            file.delete()
        }
    }
}
