package org.orbitmaps.app.packs

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class DownloadRequestsTest {
    private class FakeNetwork(initial: NetworkKind) : NetworkWatch {
        val kind = MutableStateFlow(initial)
        override fun current(): NetworkKind = kind.value
        override fun changes(): Flow<NetworkKind> = kind
    }

    private lateinit var root: File
    private lateinit var server: TinyHttpServer
    private lateinit var scope: CoroutineScope
    private lateinit var io: ExecutorCoroutineDispatcher
    private val files = HashMap<String, ByteArray>()
    private val http = OkHttpClient()

    /** Threads the storage check ran on. */
    private val spaceThreads: MutableList<String> = Collections.synchronizedList(mutableListOf())
    @Volatile private var free = 10_000_000_000L
    @Volatile private var gate: CountDownLatch? = null
    private var queued = 0

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun file(name: String) = files.getValue(name).let { PackFile(name, it.size.toLong(), sha(it)) }

    private val region by lazy {
        RegionPack(
            id = "amsterdam", name = "Amsterdam",
            bbox = listOf(4.7, 52.27, 5.1, 52.46), center = listOf(4.9, 52.365), version = "20261101",
            files = mapOf(PackKind.MAP to file("amsterdam.pmtiles"), PackKind.SEARCH to file("amsterdam-search.json")),
            country = "NL",
        )
    }

    private fun requests(network: NetworkWatch, wifiOnly: Boolean = true): DownloadRequests {
        val store = PackStore(root, http, routingDefaults = { "{}" })
        val space = FreeSpace {
            spaceThreads += Thread.currentThread().name
            gate?.await(10, TimeUnit.SECONDS)
            free
        }
        val engine = PackDownloads(
            store = store, scope = scope, network = network, space = space,
            baseUrl = { server.baseUrl }, wifiOnly = { wifiOnly }, sleep = { }, largeBytes = 100_000,
        )
        return DownloadRequests(engine, store, space, network, { wifiOnly }, scope, io, largeBytes = 100_000, onQueued = { queued++ })
    }

    @Before
    fun setUp() {
        root = Files.createTempDirectory("requests").toFile()
        files["amsterdam.pmtiles"] = Random(1).nextBytes(300_000)
        files["amsterdam-search.json"] = """{"v":1,"region":"amsterdam","items":[]}""".toByteArray()
        server = TinyHttpServer(files)
        io = Executors.newSingleThreadExecutor { r -> Thread(r, "test-io") }.asCoroutineDispatcher()
        scope = CoroutineScope(SupervisorJob() + io)
    }

    @After
    fun tearDown() {
        gate?.countDown()
        scope.cancel()
        io.close()
        server.close()
        root.deleteRecursively()
    }

    @Test
    fun aRequestReturnsAtOnceAndChecksOffTheCallersThread() = runBlocking {
        val r = requests(FakeNetwork(NetworkKind.NONE))
        val latch = CountDownLatch(1).also { gate = it }
        val caller = Thread.currentThread().name.substringBefore(" @")
        val started = System.nanoTime()
        val job = r.request(region)
        // The storage check is blocked, yet the call came back: nothing ran on this thread.
        assertTrue((System.nanoTime() - started) < 2_000_000_000L)
        withTimeout(5_000) { r.checking.first { region.id in it } }
        assertTrue(r.engine.jobs.value.isEmpty())
        latch.countDown()
        job.join()
        assertTrue(r.checking.value.isEmpty())
        // Queued (waiting for a network), the service asked to start, every disk read on the io thread.
        assertEquals(DownloadStatus.WAITING_FOR_NETWORK, withTimeout(5_000) { r.engine.jobs.first { it[region.id]?.status == DownloadStatus.WAITING_FOR_NETWORK } }.getValue(region.id).status)
        assertEquals(1, queued)
        assertTrue(spaceThreads.isNotEmpty())
        assertFalse(spaceThreads.toString(), spaceThreads.any { it.startsWith(caller) })
        assertTrue(spaceThreads.toString(), spaceThreads.all { it.startsWith("test-io") })
        assertNull(r.prompt.value)
    }

    @Test
    fun aSupersededRegionIsNeverDownloadedOrUpdated() = runBlocking {
        val r = requests(FakeNetwork(NetworkKind.UNMETERED))
        val split = region.copy(supersededBy = listOf("amsterdam-centrum", "amsterdam-noord"))
        // Not on the phone: a tap from anywhere queues nothing (the app does not offer it either).
        r.request(split).join()
        r.requestAll(listOf(split)).join()
        assertTrue(r.engine.jobs.value.isEmpty())
        assertNull(r.prompt.value)
        assertEquals(0, queued)
        // The same region unmarked downloads as usual.
        r.request(region).join()
        withTimeout(10_000) { r.engine.jobs.first { region.id !in it } }
        assertTrue(PackStore(root, http).installed(region.id) != null)
        assertEquals(1, queued)
        // Installed, the mark changes nothing for a single request: it is up to date, nothing is queued.
        r.request(split).join()
        assertTrue(r.engine.jobs.value.isEmpty())
        // Installed, then marked superseded: Update all leaves it alone even with changed files.
        val changed = split.copy(version = "20261201", files = split.files + (PackKind.MAP to PackFile("amsterdam.pmtiles", 7, "e".repeat(64))))
        assertFalse(r.engine.need(changed).isEmpty)
        r.requestAll(listOf(changed)).join()
        assertTrue(r.engine.jobs.value.isEmpty())
        assertEquals(1, queued)
    }

    @Test
    fun aLargeDownloadOnMobileDataAsksFirst() = runBlocking {
        val r = requests(FakeNetwork(NetworkKind.METERED))
        r.request(region).join()
        val p = r.prompt.value as DownloadPrompt.MobileData
        assertEquals(region.id, p.region.id)
        assertTrue(r.engine.jobs.value.isEmpty())
        r.answerMobileData(true)
        val jobs = withTimeout(5_000) { r.engine.jobs.first { it.containsKey(region.id) } }
        assertTrue(jobs.getValue(region.id).allowMetered)
        assertNull(r.prompt.value)
    }

    @Test
    fun notEnoughStorageIsRefusedWithAMessage() = runBlocking {
        free = 1_000
        val r = requests(FakeNetwork(NetworkKind.UNMETERED))
        r.request(region).join()
        val p = r.prompt.value as DownloadPrompt.NoSpace
        assertTrue(p.message, p.message.startsWith("Not enough storage for Amsterdam"))
        assertTrue(r.engine.jobs.value.isEmpty())
        assertEquals(0, queued)
    }

    /** A first download that failed for good (the first-start card then offers Retry). */
    private suspend fun failedDownload(r: DownloadRequests) {
        server.failures.set(1_000)
        r.request(region).join()
        withTimeout(10_000) { r.engine.jobs.first { it[region.id]?.status == DownloadStatus.FAILED } }
        server.failures.set(0)
    }

    @Test
    fun retryOfAFailedDownloadRefusesWhenStorageRanOut() = runBlocking {
        val r = requests(FakeNetwork(NetworkKind.UNMETERED))
        failedDownload(r)
        assertNull(r.prompt.value)
        free = 1_000
        // Retry on the first-start card: the refusal arrives as a prompt, which the main screen shows.
        r.retry(region.id)
        val p = withTimeout(5_000) { r.prompt.first { it != null } } as DownloadPrompt.NoSpace
        assertEquals(region.id, p.region.id)
        assertTrue(r.engine.jobs.value.isEmpty())
        r.dismissPrompt()
        assertNull(r.prompt.value)
    }

    @Test
    fun retryOfAFailedDownloadAsksBeforeMobileData() = runBlocking {
        val net = FakeNetwork(NetworkKind.UNMETERED)
        val r = requests(net)
        failedDownload(r)
        net.kind.value = NetworkKind.METERED
        r.retry(region.id)
        val p = withTimeout(5_000) { r.prompt.first { it != null } } as DownloadPrompt.MobileData
        assertEquals(region.id, p.region.id)
        r.answerMobileData(false)
        assertNull(r.prompt.value)
        val job = withTimeout(5_000) { r.engine.jobs.first { it[region.id]?.status == DownloadStatus.WAITING_FOR_WIFI } }.getValue(region.id)
        assertFalse(job.allowMetered)
    }

    @Test
    fun retryUsesTheRegionAsListedNowNotAsQueued() = runBlocking {
        val r = requests(FakeNetwork(NetworkKind.UNMETERED))
        failedDownload(r)
        // Republished meanwhile under the same version: new search places, a new hash. The failed job still
        // holds the old entry; the region list read for the retry has the new one.
        files["amsterdam-search.json"] = """{"v":1,"region":"amsterdam","items":[{"name":"Coworking"}]}""".toByteArray()
        val current = region.copy(files = region.files + (PackKind.SEARCH to file("amsterdam-search.json")))
        assertEquals(region.version, current.version)
        val done = async(start = CoroutineStart.UNDISPATCHED) { r.engine.events.first { it is DownloadEvent.Installed || it is DownloadEvent.Failed } }
        r.retry(region.id, current)
        // Installed with the new file: with the old hash the search file would fail its check and never install.
        assertTrue(withTimeout(10_000) { done.await() } is DownloadEvent.Installed)
        val installed = PackStore(root, http).installed(region.id)!!
        assertEquals(current.files.getValue(PackKind.SEARCH).sha256, installed.pack.files.getValue(PackKind.SEARCH).sha256)
        assertEquals(current.files.getValue(PackKind.SEARCH).bytes, installed.file(PackKind.SEARCH)!!.length())
    }

    @Test
    fun sizesAreReadOffTheCallersThread() = runBlocking {
        val r = requests(FakeNetwork(NetworkKind.UNMETERED))
        val caller = Thread.currentThread().name.substringBefore(" @")
        val sizes = r.sizes(listOf(region), emptyList())
        assertEquals(free, sizes.freeBytes)
        assertEquals(region.bytesFor(PackKind.DEFAULT), sizes.needs.getValue(region.id).downloadBytes)
        assertFalse(spaceThreads.any { it.startsWith(caller) })
        val (installed, incomplete) = r.regionsOnDisk()
        assertTrue(installed.isEmpty() && incomplete.isEmpty())
    }

    @Test
    fun sizesOfAWorldListOnlyLookAtRegionsOnThePhone() = runBlocking {
        val r = requests(FakeNetwork(NetworkKind.UNMETERED))
        // A stopped first download on the phone: its need counts the bytes already there.
        File(root, region.id).mkdirs()
        File(root, "${region.id}/amsterdam.pmtiles.part").writeBytes(ByteArray(1_000))
        val world = (1..1_000).map { region.copy(id = "region-$it", name = "Region $it") }
        val sizes = r.sizes(world + region, emptyList())
        assertEquals(1_001, sizes.needs.size)
        assertEquals(region.bytesFor(PackKind.DEFAULT), sizes.needs.getValue("region-500").installedBytes)
        assertEquals(sizes.needs.getValue("region-1").peakBytes - 1_000, sizes.needs.getValue(region.id).peakBytes)
    }

    @Test
    fun updateAllQueuesEveryRegionWithoutAQuestionPerRegion() = runBlocking {
        // On mobile data with "Wi-Fi only": large downloads are queued to wait for Wi-Fi, none asks.
        val r = requests(FakeNetwork(NetworkKind.METERED))
        val other = region.copy(id = "utrecht", name = "Utrecht")
        r.requestAll(listOf(region, other)).join()
        assertNull(r.prompt.value)
        // Both queued in order: the first waits for Wi-Fi, the second behind it.
        val jobs = withTimeout(5_000) {
            r.engine.jobs.first { j -> j[region.id]?.status == DownloadStatus.WAITING_FOR_WIFI && j[other.id] != null }
        }
        assertEquals(listOf(region.id, other.id), jobs.keys.toList())
        assertFalse(jobs.values.any { it.allowMetered })
        assertTrue(r.checking.value.isEmpty())
        assertTrue(queued >= 1)
        // "Use mobile data" on one row lets that one run; the next one then waits for Wi-Fi.
        r.engine.allowMetered(region.id)
        val after = withTimeout(10_000) { r.engine.jobs.first { region.id !in it && it[other.id]?.status == DownloadStatus.WAITING_FOR_WIFI } }
        assertFalse(after.getValue(other.id).allowMetered)
    }

    @Test
    fun anUpdateOfTerrainOnThePhoneIsSizedAndQueuedLikeTheUpdateCheckCountsIt() = runBlocking {
        files["amsterdam-terrain.pmtiles"] = Random(4).nextBytes(20_000)
        files["amsterdam-contours.pmtiles"] = Random(5).nextBytes(10_000)
        val terrain = mapOf(PackKind.TERRAIN to file("amsterdam-terrain.pmtiles"), PackKind.CONTOURS to file("amsterdam-contours.pmtiles"))
        val withTerrain = region.copy(files = region.files + terrain)
        val r = requests(FakeNetwork(NetworkKind.UNMETERED))
        var done = async(start = CoroutineStart.UNDISPATCHED) { r.engine.events.first { it is DownloadEvent.Installed || it is DownloadEvent.Failed } }
        r.request(withTerrain, PackKind.DEFAULT + PackKind.TERRAIN_SET).join()
        assertTrue(withTimeout(10_000) { done.await() } is DownloadEvent.Installed)
        val store = PackStore(root, http)
        val before = store.installed(region.id)!!
        assertEquals(PackKind.DEFAULT + PackKind.TERRAIN_SET, MapUpdateCheck.kinds(before))
        // Republished with new terrain only: the weekly check announces it…
        files["amsterdam-terrain.pmtiles"] = Random(6).nextBytes(20_000)
        val newer = withTerrain.copy(files = withTerrain.files + (PackKind.TERRAIN to file("amsterdam-terrain.pmtiles")))
        val announced = MapUpdateCheck.updates(listOf(before), PackManifest(2, "2026-12-07T00:00:00Z", listOf(newer)))
        assertEquals(20_000L, announced.single().downloadBytes)
        // …Offline regions shows the same update and its size…
        val need = r.sizes(listOf(newer), listOf(before)).needs.getValue(region.id)
        assertFalse(need.isEmpty)
        assertEquals(20_000L, need.downloadBytes)
        // …and Update all (and Update on the row) fetches it.
        server.requests.clear()
        done = async(start = CoroutineStart.UNDISPATCHED) { r.engine.events.first { it is DownloadEvent.Installed || it is DownloadEvent.Failed } }
        r.requestAll(listOf(newer)).join()
        assertTrue(withTimeout(10_000) { done.await() } is DownloadEvent.Installed)
        assertEquals(listOf("amsterdam-terrain.pmtiles"), server.requests.toList())
        val after = store.installed(region.id)!!
        assertEquals(newer.files.getValue(PackKind.TERRAIN).sha256, after.pack.files.getValue(PackKind.TERRAIN).sha256)
        assertTrue(MapUpdateCheck.updates(listOf(after), PackManifest(2, "2026-12-07T00:00:00Z", listOf(newer))).isEmpty())
        assertTrue(r.engine.need(newer).isEmpty)
    }

    @Test
    fun updateAllSkipsRegionsWithNothingToFetchAndRefusesOnlyWhatDoesNotFit() = runBlocking {
        val r = requests(FakeNetwork(NetworkKind.UNMETERED))
        r.request(region).join()
        withTimeout(10_000) { r.engine.jobs.first { region.id !in it } }
        assertTrue(PackStore(root, http).installed(region.id) != null)
        free = 1_000
        val big = region.copy(id = "utrecht", name = "Utrecht")
        r.requestAll(listOf(region, big)).join()
        // Amsterdam is up to date (no job, no refusal); Utrecht does not fit.
        val p = r.prompt.value as DownloadPrompt.NoSpace
        assertEquals("utrecht", p.region.id)
        assertTrue(r.engine.jobs.value.isEmpty())
    }
}
