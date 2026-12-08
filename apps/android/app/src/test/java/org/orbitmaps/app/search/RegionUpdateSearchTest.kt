package org.orbitmaps.app.search

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.MapUpdateCheck
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.PackStore
import org.orbitmaps.app.packs.TinyHttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

/**
 * A region's search file replaced by an update is the one searched afterwards, the way the
 * app does it: installed and updated by [PackStore] from a pack server, then searched through
 * [AllPacksSearch] over the [PlaceSearch] cache the view model keeps (same slots and budget),
 * from Greater Noida, with the same limit.
 *
 * The case behind it: Delhi NCR's index was republished with places from Overture (coworking
 * offices among them) under the same version, and "wework" must find them once the region is
 * updated, also when the search box had already read the old index in this session.
 *
 * With -Porbit.ncrSearch=/path/to/delhi-ncr-search.json (the published file, never part of the
 * repository) the update installs that file instead of the small fixture.
 */
class RegionUpdateSearchTest {
    private lateinit var root: File
    private lateinit var server: TinyHttpServer
    private lateinit var scope: CoroutineScope
    private val served = HashMap<String, ByteArray>()
    private val http = OkHttpClient()

    private val greaterNoida = LngLat(77.45, 28.60)
    private val ncrBox = listOf(76.8, 28.3, 77.6, 28.9)

    private val before = """{"v":3,"loc":["Noida 201301"],"items":[
        ["Sector 18 Market","area",77.3255,28.5703,60],
        ["Pari Chowk","landmark",77.5088,28.4646,60],
        ["Cafe Aroma","food",77.44,28.60,30,{"p":"+91 11 1111 1111","l":0}]
    ]}""".toByteArray()

    /** The same places, then rows from Overture ("s":"o") as the published index writes them. */
    private val after = """{"v":3,"loc":["Noida 201301","Gurgaon 122002"],"items":[
        ["Sector 18 Market","area",77.3255,28.5703,60],
        ["Pari Chowk","landmark",77.5088,28.4646,60],
        ["Cafe Aroma","food",77.44,28.60,30,{"p":"+91 11 1111 1111","l":0}],
        ["WeWork Berger Delhi One","amenity",77.3136,28.57413,24,{"p":"+911800123365365","w":"www.wework.com","a":"Floor 19, C-001/A2","l":0,"s":"o"}],
        ["WeWork","office",77.04897,28.46285,34,{"p":"+911800123999000","w":"www.wework.com","a":"The Galaxy Hotel","l":1,"s":"o"}]
    ]}""".toByteArray()

    private val realFile = System.getProperty("orbit.ncrSearch")?.let(::File)?.takeIf { it.isFile }

    @Before
    fun setUp() {
        root = Files.createTempDirectory("ncr-update").toFile()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        server = TinyHttpServer(served)
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.close()
        root.deleteRecursively()
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun gzip(b: ByteArray): ByteArray = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(b) } }.toByteArray()

    /** packs.json with Delhi NCR's search file [search] (and its gzip copy), always the same version. */
    private fun publish(search: ByteArray) {
        val gz = gzip(search)
        served["delhi-ncr-search.json"] = search
        served["delhi-ncr-search.json.gz"] = gz
        val entry = JSONObject().put("name", "delhi-ncr-search.json").put("bytes", search.size).put("sha256", sha(search))
            .put("gzip", JSONObject().put("name", "delhi-ncr-search.json.gz").put("bytes", gz.size).put("sha256", sha(gz)))
        val region = JSONObject().put("id", "delhi-ncr").put("name", "Delhi NCR").put("country", "IN")
            .put("bbox", JSONArray(ncrBox)).put("center", JSONArray(listOf(77.2, 28.6)))
            .put("version", "20261201")
            .put("files", JSONObject().put("search", entry))
        served["packs.json"] = JSONObject().put("v", 2).put("generated", "2026-12-06T20:24:41Z")
            .put("regions", JSONArray().put(region)).toString().toByteArray()
    }

    private val kinds = setOf(PackKind.SEARCH)

    /** What the view model's offline search does for [q]: every installed region, from where the phone is, 8 hits. */
    private suspend fun search(all: AllPacksSearch, installed: List<InstalledRegion>, q: String): List<PlaceHit> =
        all.search(all.packsOf(installed), q, greaterNoida)

    @Test
    fun anUpdatedSearchFileIsTheOneSearched() = runBlocking {
        val store = PackStore(root, http)
        publish(before)
        store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), kinds)
        val places = PlaceSearch(scope, maxSlots = AllPacksSearch.SLOTS, maxBytes = AllPacksSearch.BUDGET_BYTES)
        val all = AllPacksSearch(places)
        assertTrue(search(all, store.installed(), "wework").none { it.name.startsWith("WeWork") })
        assertEquals("Cafe Aroma", search(all, store.installed(), "cafe aroma").first().name)

        // Republished under the same version: still an update, because the file changed.
        val next = realFile?.readBytes() ?: after
        publish(next)
        val manifest = store.fetchManifest(server.baseUrl)
        assertEquals(listOf("delhi-ncr"), MapUpdateCheck.updates(store.installed(), manifest).map { it.region.id })
        val stale = store.installed()
        store.install(server.baseUrl, manifest.regions.single(), kinds)
        assertTrue(org.orbitmaps.app.packs.PackFiles.open(store.installed().single().file(PackKind.SEARCH)!!).use { it.readBytes() }.contentEquals(next))

        // Even before the view model hears of the update (regions not re-read, cache not dropped),
        // the new file is read: the cache tells files apart by size and time.
        val hits = search(all, stale, "wework")
        assertTrue("WeWork after the update: ${hits.map { it.name }}", hits.isNotEmpty() && hits.all { it.name.startsWith("WeWork") })
        assertEquals(2, places.loads)
        val berger = hits.first { it.name == "WeWork Berger Delhi One" }
        assertEquals("www.wework.com", berger.details?.website)
        assertTrue(berger.distanceM < 20_000)
        assertTrue(MapUpdateCheck.updates(store.installed(), manifest).isEmpty())
    }

    @Test
    fun theRealDelhiNcrIndexFindsWeworkFromGreaterNoida() = runBlocking {
        assumeTrue("no -Porbit.ncrSearch file", realFile != null)
        val store = PackStore(root, http)
        publish(realFile!!.readBytes())
        store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), kinds)
        val all = AllPacksSearch(PlaceSearch(scope, maxSlots = AllPacksSearch.SLOTS, maxBytes = AllPacksSearch.BUDGET_BYTES))
        for (q in listOf("wework", "WeWork", "we work", "Wework ")) {
            val hits = search(all, store.installed(), q)
            println("[ncr] \"$q\": " + hits.joinToString(" · ") { "${it.name} [${it.kind}] ${(it.distanceM / 1000).toInt()} km" })
            assertTrue("\"$q\" finds WeWork offline", hits.any { it.name.startsWith("WeWork") })
            assertFalse(hits.any { it.online })
        }
    }
}
