package org.orbitmaps.app.search

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.places.PlaceDetails
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Search over several downloaded regions at once: which ones, how the hits merge, what stays in memory. */
class AllPacksSearchTest {
    private lateinit var tmp: File
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        tmp = File.createTempFile("all-packs", "").apply { delete(); mkdirs() }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After
    fun tearDown() {
        scope.cancel()
        tmp.deleteRecursively()
    }

    private fun write(name: String, items: String) = File(tmp, "$name-search.json").apply { writeText("""{"v":3,"items":[$items]}""") }

    private fun pack(id: String, bbox: List<Double>, f: File) = SearchPack(id, bbox, f.length()) { f }

    private val delhiBox = listOf(76.8, 28.3, 77.6, 28.9)
    private val jaipurBox = listOf(75.6, 26.7, 76.0, 27.1)
    private val delhi = LngLat(77.209, 28.6139)

    private val delhiFile by lazy {
        write("delhi", """["Cafe Aroma","food",77.21,28.61,30,{"p":"+91 11 1111 1111"}],["Spice Route","food",77.30,28.70,30],["Alwar Gate","landmark",76.99,28.45,75]""")
    }
    private val jaipurFile by lazy {
        write("jaipur", """["Cafe Aroma","food",75.80,26.90,30],["Hawa Mahal","landmark",75.827,26.924,80]""")
    }

    @Test
    fun aPlaceInAnotherDownloadedRegionIsFoundFromTheActiveOne() = runBlocking {
        val all = AllPacksSearch(PlaceSearch(scope, maxSlots = 4))
        val packs = listOf(pack("delhi", delhiBox, delhiFile), pack("jaipur", jaipurBox, jaipurFile))
        val hits = all.search(packs, "hawa mahal", delhi, 5)
        assertEquals("Hawa Mahal", hits.first().name)
        assertEquals("Spice Route", all.search(packs, "spice route", delhi, 5).first().name)
    }

    @Test
    fun theSameNameInTwoRegionsListsTheNearerFirst() = runBlocking {
        val all = AllPacksSearch(PlaceSearch(scope, maxSlots = 4))
        val packs = listOf(pack("jaipur", jaipurBox, jaipurFile), pack("delhi", delhiBox, delhiFile))
        val hits = all.search(packs, "cafe aroma", delhi, 5)
        assertEquals(2, hits.size)
        assertEquals(77.21, hits[0].lon, 1e-9) // Delhi's, 2 km away; Jaipur's is 200 km away
        assertTrue(hits[0].distanceM < hits[1].distanceM)
        assertNotNull(hits[0].details)
    }

    @Test
    fun aPlaceOnTheBorderOfTwoRegionsIsListedOnce() = runBlocking {
        val a = write("a", """["Border Cafe","food",77.5,28.6,30],["Only A","food",77.4,28.6,30]""")
        val b = write("b", """["Border Cafe","food",77.5,28.6,30,{"p":"123"}]""")
        val all = AllPacksSearch(PlaceSearch(scope, maxSlots = 4))
        val hits = all.search(listOf(pack("a", listOf(77.0, 28.0, 77.6, 29.0), a), pack("b", listOf(77.4, 28.0, 78.0, 29.0), b)), "border cafe", LngLat(77.5, 28.6), 5)
        assertEquals(1, hits.size)
        // the copy that has details is kept
        assertEquals("123", hits.single().details?.phone)
    }

    @Test
    fun noRegionsNoHits() = runBlocking {
        assertTrue(AllPacksSearch(PlaceSearch(scope)).search(emptyList(), "x", null).isEmpty())
    }

    @Test
    fun aBrokenFileIsSkippedAndTheOthersAnswer() = runBlocking {
        val broken = write("broken", "")
        broken.writeText("not json")
        val all = AllPacksSearch(PlaceSearch(scope, maxSlots = 4), otherWaitMs = 5_000)
        val packs = listOf(pack("delhi", delhiBox, delhiFile), pack("broken", delhiBox, broken))
        assertEquals("Spice Route", all.search(packs, "spice route", delhi, 5).first().name)
    }

    @Test
    fun theIndexesStayInMemoryAndAreNotReadAgain() = runBlocking {
        val reads = AtomicInteger()
        val search = PlaceSearch(scope, reader = { reads.incrementAndGet(); PlaceIndex.read(it) }, maxSlots = 4)
        val all = AllPacksSearch(search)
        val packs = listOf(pack("delhi", delhiBox, delhiFile), pack("jaipur", jaipurBox, jaipurFile))
        all.search(packs, "cafe", delhi, 5)
        all.search(packs, "cafe a", delhi, 5)
        all.search(packs, "hawa", delhi, 5)
        assertEquals(2, reads.get())
        assertEquals(setOf("delhi", "jaipur"), search.resident())
    }

    @Test
    fun aSlowOtherRegionDoesNotHoldUpTheNearestOne() = runBlocking {
        val gate = CountDownLatch(1)
        val search = PlaceSearch(scope, reader = { f ->
            if (f.name.startsWith("jaipur")) check(gate.await(10, TimeUnit.SECONDS))
            PlaceIndex.read(f)
        }, maxSlots = 4)
        val all = AllPacksSearch(search, otherWaitMs = 100)
        val packs = listOf(pack("delhi", delhiBox, delhiFile), pack("jaipur", jaipurBox, jaipurFile))
        val first = all.search(packs, "cafe aroma", delhi, 5)
        assertEquals(1, first.size) // Delhi's only; Jaipur's index is still loading
        gate.countDown()
        search.index("jaipur") { jaipurFile }
        assertEquals(2, all.search(packs, "cafe aroma", delhi, 5).size)
    }

    // ---- the cache -------------------------------------------------------------

    @Test
    fun theCacheKeepsTheMostRecentlyUsedWithinItsSlots() = runBlocking {
        val search = PlaceSearch(scope, maxSlots = 2)
        val a = write("a", """["A","food",1.0,1.0,30]""")
        val b = write("b", """["B","food",2.0,2.0,30]""")
        val c = write("c", """["C","food",3.0,3.0,30]""")
        search.index("a") { a }
        search.index("b") { b }
        search.index("a") { a } // a is used again: b is now the least recently used
        search.index("c") { c }
        assertEquals(setOf("a", "c"), search.resident())
        assertNull(search.cached("b"))
        assertNotNull(search.cached("a"))
    }

    @Test
    fun theCacheKeepsTheNewestEvenOverBudget() = runBlocking {
        val search = PlaceSearch(scope, maxSlots = 4, maxBytes = 10)
        val a = write("a", """["A","food",1.0,1.0,30]""")
        val b = write("b", """["B","food",2.0,2.0,30]""")
        search.index("a") { a }
        search.index("b") { b }
        assertEquals(setOf("b"), search.resident())
    }

    // ---- which regions, how the hits merge ------------------------------------------

    private fun cand(id: String, bbox: List<Double>, bytes: Long = 1) = PackOrder.Candidate(id, bbox, bytes)

    @Test
    fun theNearestRegionsAreChosenWithinTheBudget() {
        val here = cand("here", delhiBox, 10)
        val near = cand("near", listOf(77.7, 28.3, 78.0, 28.9), 10)
        val far = cand("far", jaipurBox, 10)
        assertEquals(listOf("here", "near", "far"), PackOrder.select(listOf(far, near, here), delhi, 4, 100))
        assertEquals(listOf("here", "near"), PackOrder.select(listOf(far, near, here), delhi, 2, 100))
        // the budget skips a big region but takes a smaller one behind it; the nearest is always in
        assertEquals(listOf("here", "far"), PackOrder.select(listOf(here, cand("near", near.bbox, 50), far), delhi, 4, 25))
        assertEquals(listOf("here"), PackOrder.select(listOf(cand("here", delhiBox, 500), far), delhi, 4, 100))
    }

    @Test
    fun aCityInsideACountryPackComesFirstAtItsPoint() {
        val country = cand("india", listOf(68.0, 6.0, 98.0, 36.0), 90)
        val city = cand("delhi", delhiBox, 20)
        assertEquals(listOf("delhi", "india"), PackOrder.select(listOf(country, city), delhi, 4, 1000))
    }

    @Test
    fun withoutAnOriginTheGivenOrderStands() {
        assertEquals(listOf("b", "a"), PackOrder.select(listOf(cand("b", delhiBox), cand("a", jaipurBox)), null, 4, 100))
        assertTrue(PackOrder.select(emptyList(), delhi, 4, 100).isEmpty())
    }

    @Test
    fun distanceToABox() {
        assertEquals(0.0, PackOrder.distanceM(delhiBox, delhi), 0.0)
        assertTrue(PackOrder.distanceM(jaipurBox, delhi) in 150_000.0..250_000.0)
    }

    private fun hit(name: String, score: Double, lon: Double = 1.0, details: PlaceDetails? = null, kind: String = "food") =
        PlaceHit(name, kind, lon, 1.0, 30, 100.0, score = score, details = details)

    @Test
    fun mergeOrdersByScoreAndDropsCopies() {
        val a = listOf(hit("X", 900.0), hit("Y", 800.0))
        val b = listOf(hit("Z", 950.0, lon = 5.0), hit("x", 850.0, details = PlaceDetails(phone = "1")), hit("W", 700.0, lon = 9.0))
        val out = HitMerge.merge(listOf(a, b), 10)
        assertEquals(listOf("Z", "X", "Y", "W"), out.map { it.name })
        assertEquals("1", out.first { it.name == "X" }.details?.phone) // the copy's details are kept
        assertEquals(2, HitMerge.merge(listOf(a, b), 2).size)
    }

    @Test
    fun theSameNameFarApartOrOfAnotherKindIsAnotherPlace() {
        val out = HitMerge.merge(listOf(listOf(hit("Cafe", 900.0)), listOf(hit("Cafe", 800.0, lon = 1.5), hit("Cafe", 700.0, kind = "shop"))), 10)
        assertEquals(3, out.size)
    }

    @Test
    fun mergeOfOneListIsThatList() {
        val a = listOf(hit("X", 1.0), hit("Y", 2.0))
        assertEquals(a, HitMerge.merge(listOf(a, emptyList()), 10))
        assertTrue(HitMerge.merge(emptyList(), 10).isEmpty())
    }

    @Test
    fun theIndexesNearAPointAreOnlyReadWhenAsked() = runBlocking {
        val reads = AtomicInteger()
        val search = PlaceSearch(scope, reader = { reads.incrementAndGet(); PlaceIndex.read(it) }, maxSlots = 4)
        val all = AllPacksSearch(search)
        val packs = listOf(pack("delhi", delhiBox, delhiFile), pack("jaipur", jaipurBox, jaipurFile))
        // The place card's way: nothing in memory, nothing read.
        assertTrue(all.indexesNear(packs, delhi, 1_000.0, loadedOnly = true).isEmpty())
        assertEquals(0, reads.get())
        // The nearby list's way: only the region within reach is read.
        assertEquals(1, all.indexesNear(packs, delhi, 1_000.0, loadedOnly = false).size)
        assertEquals(1, reads.get())
        assertEquals(setOf("delhi"), search.resident())
        assertEquals(1, all.indexesNear(packs, delhi, 1_000.0, loadedOnly = true).size)
        assertTrue(all.indexesNear(packs, LngLat(0.0, 0.0), 1_000.0, loadedOnly = false).isEmpty())
    }
}
