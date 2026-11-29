package org.orbitmaps.app.packs

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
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
}
