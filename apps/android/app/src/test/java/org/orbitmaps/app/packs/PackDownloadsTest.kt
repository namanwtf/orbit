package org.orbitmaps.app.packs

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Collections
import kotlin.random.Random

class PackDownloadsTest {
    private class FakeNetwork(initial: NetworkKind) : NetworkWatch {
        val kind = MutableStateFlow(initial)
        override fun current(): NetworkKind = kind.value
        override fun changes(): Flow<NetworkKind> = kind
    }

    private lateinit var root: File
    private lateinit var server: TinyHttpServer
    private lateinit var scope: CoroutineScope
    private val files = HashMap<String, ByteArray>()
    private val http = OkHttpClient()
    private val sleeps: MutableList<Long> = Collections.synchronizedList(mutableListOf())
    private var free = 10_000_000_000L
    private var wifiOnly = true

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun file(name: String) = files.getValue(name).let { PackFile(name, it.size.toLong(), sha(it)) }

    /** Where the store keeps the published map [name] (a name of its own for each version). */
    private fun storedMap(name: String = "amsterdam.pmtiles") = PackStore.storedName(PackKind.MAP, file(name))

    private val region by lazy {
        RegionPack(
            id = "amsterdam", name = "Amsterdam",
            bbox = listOf(4.7, 52.27, 5.1, 52.46), center = listOf(4.9, 52.365), version = "20261101",
            files = mapOf(PackKind.MAP to file("amsterdam.pmtiles"), PackKind.SEARCH to file("amsterdam-search.json")),
            country = "NL",
        )
    }

    private fun downloads(network: NetworkWatch, backoff: Backoff = Backoff(baseMs = 1_000, jitter = 0.0)) = PackDownloads(
        store = PackStore(root, http, routingDefaults = { "{}" }),
        scope = scope,
        network = network,
        space = { free },
        baseUrl = { server.baseUrl },
        wifiOnly = { wifiOnly },
        backoff = backoff,
        sleep = { sleeps += it },
        largeBytes = 100_000,
    )

    @Before
    fun setUp() {
        root = Files.createTempDirectory("downloads").toFile()
        files["amsterdam.pmtiles"] = Random(1).nextBytes(300_000)
        files["amsterdam-search.json"] = """{"v":1,"region":"amsterdam","items":[]}""".toByteArray()
        server = TinyHttpServer(files)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.close()
        root.deleteRecursively()
    }

    private suspend fun PackDownloads.awaitEvent(): DownloadEvent = withTimeout(20_000) { events.first() }

    private suspend fun PackDownloads.awaitStatus(status: DownloadStatus) =
        withTimeout(20_000) { jobs.first { it[region.id]?.status == status } }

    @Test
    fun downloadsAndReportsInstalled() = runBlocking {
        val d = downloads(FakeNetwork(NetworkKind.UNMETERED))
        val event = scope.listen { d.awaitEvent() }
        assertEquals(EnqueueResult.Queued, d.enqueue(region))
        val e = event.await()
        assertTrue(e is DownloadEvent.Installed)
        assertFalse((e as DownloadEvent.Installed).update)
        withTimeout(5_000) { d.jobs.first { it.isEmpty() } }
        assertFalse(d.busy)
        assertTrue(sleeps.isEmpty())
        assertEquals(files.getValue("amsterdam.pmtiles").size.toLong(), File(root, "amsterdam/${storedMap()}").length())
    }

    @Test
    fun serverErrorsAreRetriedWithBackoff() = runBlocking {
        server.failures.set(2)
        val d = downloads(FakeNetwork(NetworkKind.UNMETERED))
        val event = scope.listen { d.awaitEvent() }
        d.enqueue(region)
        assertTrue(event.await() is DownloadEvent.Installed)
        // Two failed attempts: 1 s, then 2 s.
        assertEquals(listOf(1_000L, 2_000L), sleeps.toList())
    }

    @Test
    fun aDroppedConnectionResumesWithARange() = runBlocking {
        server.truncate = "amsterdam.pmtiles" to 100_000
        server.truncateTimes.set(1)
        val d = downloads(FakeNetwork(NetworkKind.UNMETERED))
        val event = scope.listen { d.awaitEvent() }
        d.enqueue(region)
        assertTrue(event.await() is DownloadEvent.Installed)
        assertEquals(1, sleeps.size)
        assertTrue(server.requests.toString(), server.requests.any { it.startsWith("amsterdam.pmtiles bytes=100000-") })
    }

    @Test
    fun aMissingFileFailsWithoutRetrying() = runBlocking {
        val r = region // listed in the manifest, missing on the server
        files.remove("amsterdam-search.json")
        val d = downloads(FakeNetwork(NetworkKind.UNMETERED))
        val event = scope.listen { d.awaitEvent() }
        d.enqueue(r)
        val e = event.await()
        assertTrue(e is DownloadEvent.Failed)
        assertTrue((e as DownloadEvent.Failed).message, e.message.contains("404"))
        assertTrue(sleeps.isEmpty())
        // The event comes first (the service must still see it before the queue empties), then the status.
        d.awaitStatus(DownloadStatus.FAILED)
        assertEquals(DownloadStatus.FAILED, d.jobs.value.getValue(region.id).status)
        // Failed downloads do not hold the queue.
        assertFalse(d.busy)
    }

    /** Publish packs.json listing [regions] (as the pack server's region list names them now). */
    private fun publishList(vararg regions: RegionPack) {
        val list = org.json.JSONArray().apply { regions.forEach { put(it.toJson()) } }
        files["packs.json"] = org.json.JSONObject().put("v", 2).put("generated", "2026-12-07T00:00:00Z").put("regions", list).toString().toByteArray()
    }

    /** [region] as an older region list named it: its search file from a build the server has since pruned. */
    private fun listedBefore(oldSearch: ByteArray) = region.copy(
        files = region.files + (PackKind.SEARCH to PackFile("amsterdam-search.json", oldSearch.size.toLong(), sha(oldSearch), url = server.baseUrl + "amsterdam-search-ba9876543210.json")),
    )

    /** [region] as the region list names it now: the search file under its new content-addressed name. */
    private fun listedNow(): RegionPack {
        files["amsterdam-search-0123456789ab.json"] = files.getValue("amsterdam-search.json")
        return region.copy(files = region.files + (PackKind.SEARCH to file("amsterdam-search.json").copy(url = server.baseUrl + "amsterdam-search-0123456789ab.json")))
    }

    private fun listReads() = server.requests.count { it == "packs.json" }

    @Test
    fun aFileReplacedOnTheServerContinuesFromTheNewList() = runBlocking {
        val oldSearch = """{"v":1,"region":"amsterdam","items":[["Old","city",4.9,52.3,1]]}""".toByteArray()
        val old = listedBefore(oldSearch)
        val now = listedNow()
        publishList(now)
        // Bytes of the old build received by an earlier attempt: never resumed into the new file.
        File(root, "amsterdam").mkdirs()
        File(root, "amsterdam/amsterdam-search.json.part").writeBytes(oldSearch.copyOf(20))
        val d = downloads(FakeNetwork(NetworkKind.UNMETERED))
        val event = scope.listen { d.awaitEvent() }
        assertEquals(EnqueueResult.Queued, d.enqueue(old))
        val e = event.await()
        assertTrue(e.toString(), e is DownloadEvent.Installed)
        val installed = (e as DownloadEvent.Installed).region
        assertEquals(now.files.getValue(PackKind.SEARCH), installed.pack.files.getValue(PackKind.SEARCH))
        assertTrue(installed.file(PackKind.SEARCH)!!.readBytes().contentEquals(files.getValue("amsterdam-search.json")))
        // The list was read once; the map, already verified, was not fetched again; the new file came whole.
        assertEquals(1, listReads())
        assertEquals(1, server.requests.count { it.startsWith("amsterdam.pmtiles") })
        assertTrue(server.requests.toString(), "amsterdam-search-0123456789ab.json" in server.requests)
        withTimeout(5_000) { d.jobs.first { it.isEmpty() } }
        // No failed attempt was counted and nothing waited.
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun aGoneFileTheNewListStillNamesFailsAfterOneRead() = runBlocking {
        val old = listedBefore("old".toByteArray())
        publishList(old)
        val d = downloads(FakeNetwork(NetworkKind.UNMETERED))
        val event = scope.listen { d.awaitEvent() }
        d.enqueue(old)
        val e = event.await() as DownloadEvent.Failed
        assertEquals("A file of this region is missing on the server (HTTP 404)", e.message)
        assertEquals(1, listReads())
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun aNewFileThatIsAlsoGoneFailsWithoutReadingTheListAgain() = runBlocking {
        val old = listedBefore("old".toByteArray())
        val now = listedNow()
        files.remove("amsterdam-search-0123456789ab.json")
        publishList(now)
        val d = downloads(FakeNetwork(NetworkKind.UNMETERED))
        val event = scope.listen { d.awaitEvent() }
        d.enqueue(old)
        val e = event.await() as DownloadEvent.Failed
        assertTrue(e.message, e.message.contains("HTTP 404"))
        // Never a loop: one read of the list for that file in this download.
        assertEquals(1, listReads())
        assertEquals(1, server.requests.count { it == "amsterdam-search-0123456789ab.json" })
        assertTrue(sleeps.isEmpty())
        d.awaitStatus(DownloadStatus.FAILED)
        assertEquals(setOf(PackKind.SEARCH), d.jobs.value.getValue(region.id).listReread)
    }

    @Test
    fun aFileGoneForGoodWithNoListToReadFails() = runBlocking {
        // HTTP 410, and the region list cannot be read either (here: not on the server).
        server.statusFor["amsterdam-search.json"] = 410
        val d = downloads(FakeNetwork(NetworkKind.UNMETERED))
        val event = scope.listen { d.awaitEvent() }
        d.enqueue(region)
        val e = event.await() as DownloadEvent.Failed
        assertEquals("A file of this region is missing on the server (HTTP 410)", e.message)
        assertEquals(1, listReads())
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun aFailedFirstDownloadIsNotInstalledAndRetryFetchesOnlyWhatIsMissing() = runBlocking {
        val r = region // listed with the search file, which then goes missing on the server
        val search = files.remove("amsterdam-search.json")!!
        val d = downloads(FakeNetwork(NetworkKind.UNMETERED))
        var event = scope.listen { d.awaitEvent() }
        d.enqueue(r)
        assertTrue(event.await() is DownloadEvent.Failed)
        // The event comes before the status (PackDownloads.fail): retry only takes a job marked failed.
        d.awaitStatus(DownloadStatus.FAILED)
        val store = PackStore(root, http)
        // The map is verified, but the region is not installed: it never shows on the map half-done.
        assertNull(store.installed(region.id))
        assertEquals(setOf(PackKind.SEARCH), store.stored(region.id)!!.pending)
        files["amsterdam-search.json"] = search
        server.requests.clear()
        event = scope.listen { d.awaitEvent() }
        assertEquals(EnqueueResult.Queued, d.retry(region.id))
        val job = d.jobs.value.getValue(region.id)
        assertFalse("still a new region, not an update", job.update)
        assertEquals(search.size.toLong(), job.downloadBytes)
        val e = event.await() as DownloadEvent.Installed
        assertFalse(e.update)
        assertEquals(listOf("amsterdam-search.json"), server.requests.toList())
        assertNotNull(store.installed(region.id))
    }

    @Test
    fun cancellingAFailedFirstDownloadRemovesTheRegion() = runBlocking {
        val r = region
        files.remove("amsterdam-search.json")
        val d = downloads(FakeNetwork(NetworkKind.UNMETERED))
        var event = scope.listen { d.awaitEvent() }
        d.enqueue(r)
        assertTrue(event.await() is DownloadEvent.Failed)
        assertTrue(File(root, "amsterdam/${storedMap()}").isFile)
        event = scope.listen { d.awaitEvent() }
        d.cancel(region.id)
        val cancelled = event.await() as DownloadEvent.Cancelled
        assertTrue(cancelled.freedBytes >= files.getValue("amsterdam.pmtiles").size)
        assertFalse(File(root, "amsterdam").exists())
        assertTrue(d.jobs.value.isEmpty())
    }

    @Test
    fun givesUpAfterTheLastAttempt() = runBlocking {
        server.failures.set(100)
        val d = downloads(FakeNetwork(NetworkKind.UNMETERED), Backoff(baseMs = 1_000, maxAttempts = 3, jitter = 0.0))
        val event = scope.listen { d.awaitEvent() }
        d.enqueue(region)
        assertTrue(event.await() is DownloadEvent.Failed)
        assertEquals(listOf(1_000L, 2_000L), sleeps.toList())
        assertEquals(3, d.jobs.value.getValue(region.id).attempt)
    }

    @Test
    fun waitsForWifiOnMobileDataThenStarts() = runBlocking {
        val net = FakeNetwork(NetworkKind.METERED)
        val d = downloads(net)
        val event = scope.listen { d.awaitEvent() }
        d.enqueue(region)
        d.awaitStatus(DownloadStatus.WAITING_FOR_WIFI)
        assertTrue(server.requests.isEmpty())
        net.kind.value = NetworkKind.UNMETERED
        assertTrue(event.await() is DownloadEvent.Installed)
    }

    private fun delhi(): RegionPack {
        files["delhi.pmtiles"] = Random(3).nextBytes(50_000)
        return RegionPack(
            "delhi-ncr", "Delhi NCR", listOf(76.8, 28.2, 77.6, 28.9), listOf(77.2, 28.6), "1",
            mapOf(PackKind.MAP to file("delhi.pmtiles")), "IN",
        )
    }

    @Test
    fun aDownloadWaitingForWifiDoesNotHoldUpOneThatMayRun() = runBlocking {
        val net = FakeNetwork(NetworkKind.METERED)
        val d = downloads(net)
        // Amsterdam is large (waits for Wi-Fi on mobile data), Delhi small (may use mobile data); Amsterdam is first.
        d.enqueue(region)
        d.awaitStatus(DownloadStatus.WAITING_FOR_WIFI)
        val delhi = delhi()
        val first = scope.listen { d.awaitEvent() }
        d.enqueue(delhi)
        val e = first.await() as DownloadEvent.Installed
        assertEquals("delhi-ncr", e.region.pack.id)
        assertTrue(server.requests.toString(), server.requests.none { it.startsWith("amsterdam") })
        // Amsterdam still waits, and still counts as pending (the service stays up for it).
        val waiting = withTimeout(5_000) { d.jobs.first { "delhi-ncr" !in it } }
        assertEquals(DownloadStatus.WAITING_FOR_WIFI, waiting.getValue(region.id).status)
        assertTrue(d.busy)
        // On Wi-Fi it continues by itself.
        val second = scope.listen { d.awaitEvent() }
        net.kind.value = NetworkKind.UNMETERED
        assertEquals("amsterdam", (second.await() as DownloadEvent.Installed).region.pack.id)
        withTimeout(5_000) { d.jobs.first { it.isEmpty() } }
        // Nothing listens to the network once nothing waits for it.
        withTimeout(5_000) { net.kind.subscriptionCount.first { it == 0 } }
        Unit
    }

    @Test
    fun eachWaitingDownloadShowsWhatItWaitsFor() = runBlocking {
        val net = FakeNetwork(NetworkKind.NONE)
        val d = downloads(net)
        d.enqueue(region)
        d.enqueue(delhi())
        withTimeout(5_000) {
            d.jobs.first { j -> j.values.size == 2 && j.values.all { it.status == DownloadStatus.WAITING_FOR_NETWORK } }
        }
        // Mobile data: the small one may run, the large one waits for Wi-Fi instead.
        val event = scope.listen { d.awaitEvent() }
        net.kind.value = NetworkKind.METERED
        assertEquals("delhi-ncr", (event.await() as DownloadEvent.Installed).region.pack.id)
        assertEquals(DownloadStatus.WAITING_FOR_WIFI, d.awaitStatus(DownloadStatus.WAITING_FOR_WIFI).getValue(region.id).status)
    }

    @Test
    fun theNotificationShowsTheRunningDownload() {
        val job = DownloadJob(region, PackKind.DEFAULT, allowMetered = false, update = false, downloadBytes = 1)
        val wifi = job.copy(status = DownloadStatus.WAITING_FOR_WIFI)
        val failed = job.copy(status = DownloadStatus.FAILED)
        // The notification shows the download that runs, not the one waiting ahead of it.
        val running = job.copy(region = region.copy(id = "utrecht"), status = DownloadStatus.RUNNING)
        assertEquals("utrecht", PackDownloads.headline(listOf(wifi, running))!!.id)
        assertEquals(wifi, PackDownloads.headline(listOf(failed, wifi)))
        assertNull(PackDownloads.headline(listOf(failed)))
    }

    @Test
    fun anOldMapLeftByAnUpdateTheAppWasClosedInIsRemovedOnlyWhenNothingDownloadsIt() = runBlocking {
        val net = FakeNetwork(NetworkKind.UNMETERED)
        val d = downloads(net)
        val event = scope.listen { d.awaitEvent() }
        d.enqueue(region)
        event.await()
        withTimeout(5_000) { d.jobs.first { it.isEmpty() } }
        // What an update stopped right after its new map was in leaves: an older map region.json no longer lists.
        val old = File(root, "amsterdam/amsterdam.0123456789abcdef.pmtiles").apply { writeBytes(ByteArray(2_000)) }
        val part = File(root, "amsterdam/amsterdam-search.json.part").apply { writeBytes(ByteArray(10)) }
        // While a download of the region is queued, nothing is touched.
        files["amsterdam-search.json"] = """{"v":1,"region":"amsterdam","items":[["Dam","square",4.89,52.37,1]]}""".toByteArray()
        net.kind.value = NetworkKind.NONE
        d.enqueue(region.copy(version = "2", files = region.files + (PackKind.SEARCH to file("amsterdam-search.json"))))
        d.awaitStatus(DownloadStatus.WAITING_FOR_NETWORK)
        assertEquals(0L, d.sweep())
        assertTrue(old.isFile)
        // The next start of the app (an empty queue) removes it, and only it.
        assertEquals(2_000L, downloads(net).sweep())
        assertFalse(old.exists())
        assertTrue(part.isFile)
        val installed = PackStore(root, http).installed(region.id)!!
        assertTrue(installed.file(PackKind.MAP)!!.isFile)
        assertTrue(installed.file(PackKind.SEARCH)!!.isFile)
    }

    @Test
    fun mobileDataAllowedForTheDownloadStartsAtOnce() = runBlocking {
        val d = downloads(FakeNetwork(NetworkKind.METERED))
        val event = scope.listen { d.awaitEvent() }
        d.enqueue(region, allowMetered = true)
        assertTrue(event.await() is DownloadEvent.Installed)
    }

    @Test
    fun allowingMobileDataLaterReleasesAWaitingDownload() = runBlocking {
        val d = downloads(FakeNetwork(NetworkKind.METERED))
        val event = scope.listen { d.awaitEvent() }
        d.enqueue(region)
        d.awaitStatus(DownloadStatus.WAITING_FOR_WIFI)
        d.allowMetered(region.id)
        assertTrue(event.await() is DownloadEvent.Installed)
    }

    @Test
    fun smallDownloadsUseMobileData() = runBlocking {
        val d = PackDownloads(
            PackStore(root, http, routingDefaults = { "{}" }), scope, FakeNetwork(NetworkKind.METERED), { free },
            { server.baseUrl }, { true }, sleep = { sleeps += it }, largeBytes = 10_000_000,
        )
        val event = scope.listen { d.awaitEvent() }
        d.enqueue(region)
        assertTrue(event.await() is DownloadEvent.Installed)
    }

    @Test
    fun waitsForANetworkWithoutUsingAttempts() = runBlocking {
        val net = FakeNetwork(NetworkKind.NONE)
        val d = downloads(net)
        val event = scope.listen { d.awaitEvent() }
        d.enqueue(region)
        d.awaitStatus(DownloadStatus.WAITING_FOR_NETWORK)
        net.kind.value = NetworkKind.UNMETERED
        assertTrue(event.await() is DownloadEvent.Installed)
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun refusesWhenStorageIsShort() {
        free = 300_000L + StorageCheck.MARGIN_BYTES - 1
        val d = downloads(FakeNetwork(NetworkKind.UNMETERED))
        val r = d.enqueue(region)
        assertTrue(r.toString(), r is EnqueueResult.NotEnoughSpace)
        assertTrue(d.jobs.value.isEmpty())
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun anInstalledRegionIsUpToDate() = runBlocking {
        val d = downloads(FakeNetwork(NetworkKind.UNMETERED))
        val event = scope.listen { d.awaitEvent() }
        d.enqueue(region)
        event.await()
        withTimeout(5_000) { d.jobs.first { it.isEmpty() } }
        assertEquals(EnqueueResult.UpToDate, d.enqueue(region))
    }

    @Test
    fun cancelDeletesWhatANewRegionDownloaded() = runBlocking {
        val net = FakeNetwork(NetworkKind.NONE)
        val d = downloads(net)
        // A partial file left by an earlier attempt.
        File(root, "amsterdam").mkdirs()
        File(root, "amsterdam/amsterdam.pmtiles.part").writeBytes(ByteArray(1_000))
        d.enqueue(region)
        d.awaitStatus(DownloadStatus.WAITING_FOR_NETWORK)
        val event = scope.listen { d.awaitEvent() }
        d.cancel(region.id)
        val e = event.await()
        assertTrue(e is DownloadEvent.Cancelled)
        assertEquals(1_000L, (e as DownloadEvent.Cancelled).freedBytes)
        assertFalse(File(root, "amsterdam").exists())
        assertTrue(d.jobs.value.isEmpty())
    }

    @Test
    fun oneRegionAtATimeInOrder() = runBlocking {
        files["delhi.pmtiles"] = Random(3).nextBytes(50_000)
        val delhi = RegionPack(
            "delhi-ncr", "Delhi NCR", listOf(76.8, 28.2, 77.6, 28.9), listOf(77.2, 28.6), "1",
            mapOf(PackKind.MAP to file("delhi.pmtiles")), "IN",
        )
        val d = downloads(FakeNetwork(NetworkKind.UNMETERED))
        val done = Collections.synchronizedList(mutableListOf<String>())
        val collector = scope.listen {
            d.events.first { e ->
                if (e is DownloadEvent.Installed) done += e.region.pack.id
                done.size == 2
            }
        }
        d.enqueue(region)
        d.enqueue(delhi)
        assertEquals(EnqueueResult.AlreadyQueued, d.enqueue(delhi))
        withTimeout(20_000) { collector.await() }
        assertEquals(listOf("amsterdam", "delhi-ncr"), done.toList())
        val first = server.requests.indexOfFirst { it.startsWith("amsterdam") }
        val second = server.requests.indexOfFirst { it.startsWith("delhi") }
        assertTrue(first in 0 until second)
        assertNotNull(PackStore(root, http).installed("delhi-ncr"))
    }

    @Test
    fun anUpdateDownloadsAndCountsOnlyTheChangedFile() = runBlocking {
        val d = downloads(FakeNetwork(NetworkKind.UNMETERED))
        var event = scope.listen { d.awaitEvent() }
        d.enqueue(region)
        event.await()
        withTimeout(5_000) { d.jobs.first { it.isEmpty() } }
        // A new search index, same map.
        files["amsterdam-search.json"] = """{"v":1,"region":"amsterdam","items":[["Dam","square",4.89,52.37,1]]}""".toByteArray()
        val newer = region.copy(version = "20261201", files = region.files + (PackKind.SEARCH to file("amsterdam-search.json")))
        assertEquals(files.getValue("amsterdam-search.json").size.toLong(), d.need(newer).downloadBytes)
        server.requests.clear()
        event = scope.listen { d.awaitEvent() }
        d.enqueue(newer)
        val e = event.await() as DownloadEvent.Installed
        assertTrue(e.update)
        assertEquals(listOf("amsterdam-search.json"), server.requests.toList())
        assertEquals("20261201", e.region.pack.version)
    }

    @Test
    fun cancellingAnUpdateKeepsTheInstalledRegion() = runBlocking {
        val net = FakeNetwork(NetworkKind.UNMETERED)
        val d = downloads(net)
        var event = scope.listen { d.awaitEvent() }
        d.enqueue(region)
        event.await()
        withTimeout(5_000) { d.jobs.first { it.isEmpty() } }
        val installedMap = storedMap()
        files["amsterdam.pmtiles"] = Random(9).nextBytes(300_000)
        val newer = region.copy(version = "2", files = region.files + (PackKind.MAP to file("amsterdam.pmtiles")))
        net.kind.value = NetworkKind.NONE
        d.enqueue(newer)
        d.awaitStatus(DownloadStatus.WAITING_FOR_NETWORK)
        File(root, "amsterdam/${storedMap()}.part").writeBytes(ByteArray(500))
        event = scope.listen { d.awaitEvent() }
        d.cancel(region.id)
        assertEquals(500L, (event.await() as DownloadEvent.Cancelled).freedBytes)
        val still = PackStore(root, http).installed(region.id)
        assertNotNull(still)
        assertEquals("20261101", still!!.pack.version)
        assertTrue(File(root, "amsterdam/$installedMap").isFile)
    }
}

/** Starts [block] at once (up to its first suspension, e.g. subscribing to events) before the caller goes on. */
private fun <T> CoroutineScope.listen(block: suspend CoroutineScope.() -> T): Deferred<T> =
    async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED, block = block)
