package org.orbitmaps.app.transit

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackFile
import org.orbitmaps.app.packs.PackIntegrityException
import org.orbitmaps.app.packs.PackStore
import org.orbitmaps.app.packs.RegionPack
import org.orbitmaps.app.packs.TinyHttpServer
import org.orbitmaps.app.ui.transit.TransitMapLayer
import java.io.File
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Offline transit on transit-core's fixture pack (read from packages/, a
 * made-up city in Africa/Nairobi: metro M1 A-B-C1-D, bus 22 C2-E-F, tram T3
 * B2-G-F, express bus X4 A-B-F on weekday mornings).
 */
class TransitTest {
    private val fixture = File("../../../packages/transit-core/src/test/resources/fixture-transit.bin")
    private val planner: TransitPlanner by lazy {
        check(fixture.isFile) { "transit-core fixture not found at ${fixture.absolutePath}" }
        TransitPlanner.open(fixture)
    }
    private val zone = ZoneId.of("Africa/Nairobi")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toEpochSecond()

    private fun stop(gtfs: String): LngLat {
        val p = planner.pack
        val s = (0 until p.stopCount).map(p::stop).first { it.gtfsId == "gtfs-mini:$gtfs" }
        return LngLat(s.lon, s.lat)
    }

    /** ~100 m south-west of a stop, so the journey starts and ends with a short walk. */
    private fun near(gtfs: String) = stop(gtfs).let { LngLat(it.lon - 0.0009, it.lat - 0.0009) }

    private val tmp: File = Files.createTempDirectory("orbit-transit").toFile()
    private var server: TinyHttpServer? = null

    @After
    fun cleanUp() {
        server?.close()
        tmp.deleteRecursively()
    }

    @Test
    fun plansWeekdayJourneysWithLinesTimesAndWalking() {
        val options = planner.plan(near("A"), near("F"), at(2026, 3, 2, 8, 0))
        assertTrue(options.isNotEmpty())
        val best = options.first()
        assertTrue(best.rides.isNotEmpty())
        assertTrue(best.endEpochSec > best.startEpochSec)
        assertTrue(best.legs.first() is TransitLegUi.Walk)
        assertTrue(best.legs.last() is TransitLegUi.Walk)
        assertTrue(best.walkMeters > 0)
        for (r in options.flatMap { it.rides }) {
            assertTrue(r.lineName.isNotBlank())
            assertTrue(r.line.size >= 2) // stop-to-stop geometry for the map
            assertTrue(r.fromName.isNotBlank() && r.toName.isNotBlank())
        }
        // Options are sorted by arrival and the fixture offers a change and a direct bus.
        assertEquals(options.sortedBy { it.endEpochSec }, options)
        assertTrue(options.any { it.transfers >= 1 })
        assertTrue(options.any { it.transfers == 0 && it.rides.size == 1 })
        assertEquals(zone, planner.zone)
    }

    @Test
    fun nearbyTripsWalk() {
        val a = stop("A")
        val options = planner.plan(a, LngLat(a.lon + 0.002, a.lat), at(2026, 3, 2, 8, 0))
        assertTrue(options.first().walkOnly)
    }

    @Test
    fun serviceWindow() {
        assertTrue(planner.covers(at(2026, 3, 2, 8, 0)))
        assertFalse(planner.covers(at(2040, 1, 1, 8, 0)))
        assertFalse(planner.firstDay.isAfter(planner.lastDay))
    }

    @Test
    fun theLastDaysLateTripsAreStillPlanned() {
        // The fixture ends on Thursday 31 December 2026; its metro runs until 00:20 that night.
        assertEquals(java.time.LocalDate.of(2026, 12, 31), planner.lastDay)
        assertTrue(planner.covers(at(2027, 1, 1, 0, 5)))
        assertFalse(planner.covers(at(2027, 1, 1, 4, 30)))
        assertFalse(planner.covers(at(2027, 1, 2, 0, 5)))
        val rides = planner.plan(stop("A"), stop("D"), at(2027, 1, 1, 0, 5)).flatMap { it.rides }
        assertTrue(rides.isNotEmpty())
        assertEquals(at(2027, 1, 1, 0, 10), rides.first().startEpochSec)
    }

    @Test
    fun noStopNearTheStartIsSaidAsSuch() = runBlocking<Unit> {
        val far = LngLat(36.90, -1.40)
        val result = planner.search(far, near("F"), at(2026, 3, 2, 8, 0))
        assertFalse(result.stopNearStart)
        assertTrue(result.stopNearDestination)
        assertFalse(result.searched)
        assertEquals(1000.0, result.walkReachMeters, 0.0)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val controller = TransitController(scope, TransitPacks(File(tmp, "transit"), OkHttpClient()), packsBaseUrl = { "http://127.0.0.1:9/" }, clock = { at(2026, 3, 2, 8, 0) })
            controller.open(regionWithFixture(), far, "Map centre", near("F"), "F")
            val ui = withTimeout(10_000) { controller.ui.first { it.pack is PackState.Ready && !it.planning && !it.stopNearStart } }
            // Not "No connection in the offline timetables": they were never searched.
            assertNull(ui.message)
            assertTrue(ui.stopNearDestination)
        } finally {
            scope.cancel()
        }
    }

    private fun regionWithFixture(bytes: ByteArray = fixture.readBytes()): InstalledRegion {
        val regionDir = File(tmp, "packs/mini").apply { mkdirs() }
        File(regionDir, "mini-transit.bin").writeBytes(bytes)
        return InstalledRegion(RegionPack("mini", "Mini City", listOf(36.7, -1.4, 36.9, -1.2), listOf(36.8, -1.3), "1", emptyMap()), regionDir)
    }

    @Test
    fun aTimetableTooLargeForMemoryIsAMessageNotACrash() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val controller = TransitController(
                scope, TransitPacks(File(tmp, "transit"), OkHttpClient()), packsBaseUrl = { "http://127.0.0.1:9/" },
                clock = { at(2026, 3, 2, 8, 0) }, openPlanner = { throw OutOfMemoryError("Failed to allocate") },
            )
            controller.open(regionWithFixture(), near("A"), "Your location", near("F"), "F")
            val failed = withTimeout(10_000) { controller.ui.first { it.pack is PackState.Failed } }.pack as PackState.Failed
            assertEquals(TransitText.TOO_LARGE, failed.reason)
            assertEquals(FailAction.NONE, failed.action)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun anUnreadableTimetableIsNotDownloadedAgainWhenTheServerHasTheSameFile() = runBlocking<Unit> {
        val broken = fixture.readBytes().also { it[0] = 0 } // no longer "ORTP"
        val region = regionWithFixture(broken)
        val sha = PackStore.sha256(File(region.dir, "mini-transit.bin"))
        val files = mutableMapOf("packs.json" to packsJson(sha, broken.size.toLong()).toByteArray())
        val srv = TinyHttpServer(files).also { server = it }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val controller = TransitController(scope, TransitPacks(File(tmp, "transit"), OkHttpClient()), packsBaseUrl = { srv.baseUrl }, clock = { at(2026, 3, 2, 8, 0) })
            controller.open(region, near("A"), "Your location", near("F"), "F")
            val failed = withTimeout(10_000) { controller.ui.first { it.pack is PackState.Failed } }.pack as PackState.Failed
            assertEquals(TransitController.READ_FAILED, failed.reason)
            assertEquals(FailAction.TRY_AGAIN, failed.action)

            // "Try again": the server lists the very same file, so no download is offered (it would fail again).
            controller.check()
            val same = withTimeout(10_000) { controller.ui.first { it.pack is PackState.Failed || it.pack is PackState.Available } }.pack
            assertEquals(PackState.Failed(TransitText.SAME_FILE, FailAction.CHECK_FOR_UPDATE), same)

            // Once the server has another file, it is offered.
            files["packs.json"] = packsJson(PackStore.sha256(fixture), fixture.length()).toByteArray()
            controller.check()
            withTimeout(10_000) { controller.ui.first { it.pack is PackState.Available } }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun stationGatesAreParsedOnceAndOffTheMainThread() = runBlocking<Unit> {
        val main = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "fake-main") }
        val mainDispatcher = main.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val threads = java.util.Collections.synchronizedSet(mutableSetOf<String>())
        try {
            val now = at(2026, 3, 2, 8, 0)
            val controller = TransitController(
                scope, TransitPacks(File(tmp, "transit"), OkHttpClient()), packsBaseUrl = { "http://127.0.0.1:9/" }, clock = { now },
                gates = {
                    calls.incrementAndGet()
                    threads.add(Thread.currentThread().name)
                    listOf(org.orbitmaps.app.features.StationGate("1", "", LngLat(0.0, 0.0), false))
                },
            )
            controller.open(regionWithFixture(), near("A"), "Your location", near("F"), "F")
            var last = withTimeout(10_000) { controller.ui.first { it.pack is PackState.Ready && !it.planning && it.options.isNotEmpty() } }
            for (step in 1..2) {
                controller.shiftDeparture(15)
                val before = last.options
                last = withTimeout(10_000) { controller.ui.first { it.departEpochSec == now + step * 900 && !it.planning && it.options.isNotEmpty() && it.options !== before } }
            }
            assertEquals(1, calls.get())
            assertFalse(threads.toString(), threads.contains("fake-main"))
        } finally {
            scope.cancel()
            mainDispatcher.close()
        }
    }

    @Test
    fun lineColoursAndContrast() {
        assertEquals(0xFFFFFF, TransitPlanner.contrastText(0x1D4ED8))
        assertEquals(0x111827, TransitPlanner.contrastText(0xFDE047))
        val option = planner.plan(near("A"), near("F"), at(2026, 3, 2, 8, 0)).first()
        val json = TransitMapLayer.geoJson(option)
        assertTrue(json.contains("\"kind\":\"ride\""))
        assertTrue(json.contains("\"kind\":\"walk\""))
        assertTrue(Regex("\"color\":\"#[0-9A-F]{6}\"").containsMatchIn(json))
        assertEquals("""{"type":"FeatureCollection","features":[]}""", TransitMapLayer.geoJson(null))
    }

    private fun packsJson(sha: String, bytes: Long, withTransit: Boolean = true) = """
        {"v":2,"generated":"2026-11-28T00:00:00Z","regions":[
          {"id":"other","name":"Other","bbox":[0,0,1,1],"center":[0.5,0.5],"version":"1","files":{}},
          {"id":"mini","name":"Mini City","bbox":[36.7,-1.4,36.9,-1.2],"center":[36.8,-1.3],"version":"1",
           "files":{"map":{"name":"mini.pmtiles","bytes":1,"sha256":"${"0".repeat(64)}"}
             ${if (withTransit) ""","transit":{"name":"mini-transit.bin","bytes":$bytes,"sha256":"$sha"}""" else ""}}}]}
    """.trimIndent()

    @Test
    fun readsTheOptionalTransitEntry() {
        val f = TransitPacks.transitEntry(packsJson("a".repeat(64), 42), "mini")!!
        assertEquals("mini-transit.bin", f.name)
        assertEquals(42L, f.bytes)
        assertNull(TransitPacks.transitEntry(packsJson("a".repeat(64), 42, withTransit = false), "mini"))
        assertNull(TransitPacks.transitEntry(packsJson("a".repeat(64), 42), "other"))
        assertNull(TransitPacks.transitEntry(packsJson("a".repeat(64), 42), "missing"))
    }

    @Test
    fun downloadsAndVerifiesTheTimetable() = runBlocking {
        val bytes = fixture.readBytes()
        val sha = PackStore.sha256(fixture)
        val files = mutableMapOf("packs.json" to packsJson(sha, bytes.size.toLong()).toByteArray(), "mini-transit.bin" to bytes)
        val srv = TinyHttpServer(files).also { server = it }
        val packs = TransitPacks(File(tmp, "transit"), OkHttpClient())
        assertNull(packs.installed("mini"))
        val ref = packs.lookup(srv.baseUrl, "mini")!!
        val installed = packs.install(srv.baseUrl, "mini", ref)
        assertEquals(sha, PackStore.sha256(installed))
        assertEquals(installed, packs.installed("mini"))
        assertEquals(planner.pack.stopCount, TransitPlanner.open(installed).pack.stopCount)

        // A tampered file is rejected and leaves the installed one alone.
        files["mini-transit.bin"] = bytes.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        try {
            packs.install(srv.baseUrl, "mini", ref)
            fail("tampered file accepted")
        } catch (e: PackIntegrityException) {
            // expected
        }
        assertEquals(sha, PackStore.sha256(packs.installed("mini")!!))
        assertTrue(packs.delete("mini"))
        assertNull(packs.installed("mini"))
    }

    @Test
    fun stopsReadingWhenTheServerSendsTooMuch() = runBlocking<Unit> {
        val bytes = fixture.readBytes()
        val sha = PackStore.sha256(fixture)
        val files = mutableMapOf("packs.json" to packsJson(sha, bytes.size.toLong()).toByteArray(), "mini-transit.bin" to bytes)
        val srv = TinyHttpServer(files).also { server = it }
        val packs = TransitPacks(File(tmp, "transit"), OkHttpClient())
        val ref = packs.lookup(srv.baseUrl, "mini")!!
        val installed = packs.install(srv.baseUrl, "mini", ref)

        // The same name, now followed by 8 MB the manifest does not list: with and without a Content-Length.
        files["mini-transit.bin"] = bytes + ByteArray(8 shl 20) { 7 }
        for (omit in listOf(false, true)) {
            srv.omitLength = omit
            var most = 0L
            try {
                packs.install(srv.baseUrl, "mini", ref) { done, _ -> most = maxOf(most, done) }
                fail("oversized timetable accepted (omitLength=$omit)")
            } catch (e: PackIntegrityException) {
                // expected
            }
            assertTrue("wrote $most B of ${ref.bytes}", most <= ref.bytes)
            // Nothing left behind, and the installed timetable is untouched.
            assertEquals(listOf("mini-transit.bin", "transit.json"), installed.parentFile!!.list()!!.sorted())
            assertEquals(sha, PackStore.sha256(packs.installed("mini")!!))
        }
    }

    @Test
    fun anUpdateReplacesTheTimetableOnlyOnceVerified() = runBlocking<Unit> {
        val bytes = fixture.readBytes()
        val sha = PackStore.sha256(fixture)
        val files = mutableMapOf("mini-transit.bin" to bytes, "mini-transit-2.bin" to bytes)
        val srv = TinyHttpServer(files).also { server = it }
        val packs = TransitPacks(File(tmp, "transit"), OkHttpClient())
        val v1 = packs.install(srv.baseUrl, "mini", PackFile("mini-transit.bin", bytes.size.toLong(), sha))

        // A new version under another name that fails verification: v1 stays installed and listed.
        val v2 = PackFile("mini-transit-2.bin", bytes.size.toLong(), sha)
        files["mini-transit-2.bin"] = bytes.copyOf().also { it[0] = (it[0] + 1).toByte() }
        try {
            packs.install(srv.baseUrl, "mini", v2)
            fail("tampered update accepted")
        } catch (e: PackIntegrityException) {
            // expected
        }
        assertEquals(v1, packs.installed("mini"))
        assertEquals(listOf("mini-transit.bin", "transit.json"), v1.parentFile!!.list()!!.sorted())

        // A good one replaces it: the reference moves to the new file, the old file goes.
        files["mini-transit-2.bin"] = bytes
        val installed = packs.install(srv.baseUrl, "mini", v2)
        assertEquals("mini-transit-2.bin", installed.name)
        assertEquals(installed, packs.installed("mini"))
        assertEquals(listOf("mini-transit-2.bin", "transit.json"), installed.parentFile!!.list()!!.sorted())
        assertEquals(planner.pack.stopCount, TransitPlanner.open(installed).pack.stopCount)

        // File names that would overwrite the bookkeeping are refused.
        for (bad in listOf("transit.json", "transit.json.tmp", "x.bin.part")) {
            try {
                packs.install(srv.baseUrl, "mini", PackFile(bad, 1, sha))
                fail("$bad accepted")
            } catch (e: IllegalArgumentException) {
                // expected
            }
        }
    }

    @Test
    fun theControllerReadsFilesOffTheCallingThread() = runBlocking<Unit> {
        val main = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "fake-main") }
        val ioThreads = java.util.Collections.synchronizedSet(mutableSetOf<String>())
        val io = object : kotlinx.coroutines.CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                Dispatchers.IO.dispatch(context) {
                    ioThreads.add(Thread.currentThread().name)
                    block.run()
                }
            }
        }
        val mainDispatcher = main.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
        try {
            val packs = TransitPacks(File(tmp, "transit"), OkHttpClient())
            val controller = TransitController(scope, packs, packsBaseUrl = { "http://127.0.0.1:9/" }, clock = { at(2026, 3, 2, 8, 0) }, io = io)
            val regionDir = File(tmp, "packs/mini").apply { mkdirs() }
            // The timetable sits in the region folder: found and opened through the IO dispatcher.
            fixture.copyTo(File(regionDir, "mini-transit.bin"))
            val region = InstalledRegion(RegionPack("mini", "Mini City", listOf(36.7, -1.4, 36.9, -1.2), listOf(36.8, -1.3), "1", emptyMap()), regionDir)
            controller.open(region, near("A"), "Your location", near("F"), "F")
            withTimeout(10_000) { controller.ui.first { it.pack is PackState.Ready } }
            assertTrue(ioThreads.isNotEmpty())
            assertFalse(ioThreads.contains("fake-main"))
        } finally {
            scope.cancel()
            mainDispatcher.close()
        }
    }

    @Test
    fun screenFlowFromNoTimetablesToJourneys() = runBlocking {
        val bytes = fixture.readBytes()
        val files = mutableMapOf("packs.json" to packsJson("", 0, withTransit = false).toByteArray())
        val srv = TinyHttpServer(files).also { server = it }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val packs = TransitPacks(File(tmp, "transit"), OkHttpClient())
            val now = at(2026, 3, 2, 8, 0)
            val controller = TransitController(scope, packs, packsBaseUrl = { srv.baseUrl }, clock = { now })
            val regionDir = File(tmp, "packs/mini").apply { mkdirs() }
            val region = InstalledRegion(RegionPack("mini", "Mini City", listOf(36.7, -1.4, 36.9, -1.2), listOf(36.8, -1.3), "1", emptyMap()), regionDir)

            suspend fun await(what: String, test: (TransitUi) -> Boolean): TransitUi =
                withTimeout(10_000) { controller.ui.first(test) }.also { assertNotNull(what, it) }

            controller.open(null, null, "Map centre", null, null)
            assertEquals(PackState.NoRegion, controller.ui.value.pack)

            controller.open(region, near("A"), "Your location", near("F"), "F")
            await("not installed") { it.pack == PackState.NotInstalled }
            controller.check()
            await("none for region") { it.pack == PackState.NoneForRegion } // the honest empty state

            files["packs.json"] = packsJson(PackStore.sha256(fixture), bytes.size.toLong()).toByteArray()
            files["mini-transit.bin"] = bytes
            controller.check()
            await("available") { it.pack is PackState.Available }
            controller.download()
            val ready = await("journeys") { it.pack is PackState.Ready && !it.planning && (it.options.isNotEmpty() || it.message != null) }
            assertTrue(ready.message, ready.options.isNotEmpty())
            assertEquals(0, ready.selected)
            assertTrue((ready.pack as PackState.Ready).validUntil.isNotBlank())

            controller.select(1)
            assertEquals(1, controller.ui.value.selected)
            controller.shiftDeparture(15)
            val later = await("replanned") { it.departEpochSec == now + 900 && !it.planning && it.options.isNotEmpty() }
            assertTrue(later.options.first().startEpochSec >= now + 900 - 1800)

            // Without a destination the screen asks for one instead of planning.
            controller.open(region, near("A"), "Your location", null, null)
            val noDest = await("asks for a destination") { it.pack is PackState.Ready && it.message != null }
            assertTrue(noDest.options.isEmpty())
            controller.close()
            assertFalse(controller.ui.value.open)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun noConnectionSaysSoInPlainWords() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val packs = TransitPacks(File(tmp, "transit"), OkHttpClient())
            // Nothing listens on port 9: the check cannot reach the pack server.
            val controller = TransitController(scope, packs, packsBaseUrl = { "http://127.0.0.1:9/" }, clock = { at(2026, 3, 2, 8, 0) })
            val regionDir = File(tmp, "packs/mini").apply { mkdirs() }
            val region = InstalledRegion(RegionPack("mini", "Mini City", listOf(36.7, -1.4, 36.9, -1.2), listOf(36.8, -1.3), "1", emptyMap()), regionDir)
            controller.open(region, near("A"), "Your location", near("F"), "F")
            withTimeout(10_000) { controller.ui.first { it.pack == PackState.NotInstalled } }
            controller.check()
            val failed = withTimeout(10_000) { controller.ui.first { it.pack is PackState.Failed } }.pack as PackState.Failed
            // Not the exception's text ("Failed to connect to /127.0.0.1:9"), which means nothing to a rider.
            assertEquals(TransitController.CHECK_FAILED, failed.reason)
            assertFalse(failed.reason.contains("127.0.0.1"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun aPlannerErrorIsAMessageNotACrash() = runBlocking {
        assertNull(TransitController.planOrNull { error("Raptor: no round") })
        assertEquals(emptyList<TransitOption>(), TransitController.planOrNull { emptyList() })
        try {
            TransitController.planOrNull { throw kotlinx.coroutines.CancellationException("left the screen") }
            fail("cancelling must still cancel")
        } catch (e: kotlinx.coroutines.CancellationException) {
            // expected
        }
        Unit
    }

    @Test
    fun aChangeBetweenPlatformsCarriesTheTimetablesMinimumChangeTime() {
        // M1 to Central (C1), change on foot to the bus platform C2 (transfers.txt: 120 s), bus 22 to Echo.
        val options = planner.plan(near("A"), near("E"), at(2026, 3, 2, 8, 0))
        val changes = options.flatMap { o -> o.legs.filterIsInstance<TransitLegUi.Walk>().filter { it.kind == org.orbitmaps.transit.WalkKind.TRANSFER } }
        val central = changes.filter { it.line.first() == stop("C1") && it.line.last() == stop("C2") }
        assertTrue(options.toString(), central.isNotEmpty())
        assertTrue(central.all { it.minChangeSec == 120 })
        // Any other change in the fixture has no rule in transfers.txt.
        assertTrue((changes - central.toSet()).all { it.minChangeSec == 0 })
    }

    @Test
    fun theTimetablesOwnEntrancesAreReadAndWalkedTo() = runBlocking<Unit> {
        assertEquals(setOf("Central North", "Kenyatta Avenue"), planner.entrances.map { it.name }.toSet())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val routed = java.util.concurrent.atomic.AtomicInteger()
        try {
            val controller = TransitController(
                scope, TransitPacks(File(tmp, "transit"), OkHttpClient()), packsBaseUrl = { "http://127.0.0.1:9/" }, clock = { at(2026, 3, 2, 8, 0) },
                // No map gates (an older features pack): the timetable's entrances are used.
                gates = { emptyList() },
                walks = WalkRouter { from, to ->
                    routed.incrementAndGet()
                    WalkPath(listOf(from, to), (org.orbitmaps.app.geo.haversine(from, to) * 1.2).toInt(), 200)
                },
            )
            // From 330 m north of Central to Alpha, by M1 westbound from Central.
            val start = stop("C1").let { LngLat(it.lon, it.lat + 0.003) }
            controller.open(regionWithFixture(), start, "Your location", near("A"), "Alpha")
            val ui = withTimeout(10_000) {
                controller.ui.first { u -> !u.planning && u.options.isNotEmpty() && u.options.all { o -> o.legs.filterIsInstance<TransitLegUi.Walk>().none { it.estimated } } }
            }
            assertTrue(routed.get() > 0)
            val metro = ui.options.first { o -> o.rides.firstOrNull()?.fromName == "Central" }
            val access = metro.legs.first() as TransitLegUi.Walk
            assertEquals("Use the North entrance", access.toGate)
            assertEquals("North", access.toEntrance)
            val north = planner.entrances.first { it.name == "Central North" }.position
            assertEquals(north, access.line.last())
        } finally {
            scope.cancel()
        }
    }
}
