package org.orbitmaps.app.search

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A search from a link on a cold start runs once the place indexes are read, not before (report F6). */
class SearchWhenReadyTest {
    private lateinit var tmp: File
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        tmp = File.createTempFile("when-ready", "").apply { delete(); mkdirs() }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After
    fun tearDown() {
        scope.cancel()
        tmp.deleteRecursively()
    }

    private val amsterdamBox = listOf(4.85, 52.345, 4.94, 52.395)

    private fun amsterdam(): SearchPack {
        val f = File(tmp, "amsterdam-search.json").apply {
            writeText("""{"v":3,"items":[["Vondelpark","park",4.868,52.358,70],["Rijksmuseum","museum",4.885,52.36,80]]}""")
        }
        return SearchPack("amsterdam", amsterdamBox, f.length()) { f }
    }

    @Test
    fun theQueryWaitsForTheIndexThenFindsThePlace() = runBlocking {
        val gate = CountDownLatch(1)
        val places = PlaceSearch(scope, maxSlots = 4, reader = { f -> gate.await(10, TimeUnit.SECONDS); PlaceIndex.read(f) })
        val all = AllPacksSearch(places)
        val packs = listOf(amsterdam())
        val found = CompletableDeferred<List<PlaceHit>>()
        val ran = async(Dispatchers.Default) {
            SearchWhenReady.run(
                "Vondelpark",
                timeoutMs = 10_000,
                current = { "Vondelpark" },
                ready = { all.warm(packs, null) },
                search = { q -> scope.async { found.complete(all.search(packs, q, null)) } },
            )
        }
        delay(200)
        // The index is still being read: nothing was searched (and so nothing answered "No matches").
        assertFalse(found.isCompleted)
        assertFalse(ran.isCompleted)
        assertNull(places.cached("amsterdam"))
        gate.countDown()
        assertTrue(ran.await())
        assertNotNull(places.cached("amsterdam"))
        assertEquals("Vondelpark", found.await().first().name)
    }

    @Test
    fun aQueryTheUserReplacedMeanwhileIsNotRun() = runBlocking {
        var searched: String? = null
        val ran = SearchWhenReady.run("Vondelpark", 1_000, current = { "Rijks" }, ready = {}, search = { searched = it })
        assertFalse(ran)
        assertNull(searched)
    }

    @Test
    fun aSlowIndexDoesNotHoldTheQueryForever() = runBlocking {
        var searched: String? = null
        val ran = SearchWhenReady.run("Vondelpark", 100, current = { "Vondelpark" }, ready = { delay(60_000) }, search = { searched = it })
        assertTrue(ran)
        assertEquals("Vondelpark", searched)
    }

    @Test
    fun warmReadsTheIndexesASearchWouldAsk() = runBlocking {
        val places = PlaceSearch(scope, maxSlots = 4)
        val all = AllPacksSearch(places)
        all.warm(listOf(amsterdam()), LngLat(4.89, 52.37))
        assertNotNull(places.cached("amsterdam"))
        // Nothing to read: returns at once.
        all.warm(emptyList(), null)
    }

    @Test
    fun anUnansweredQueryIsAskedAgainWhenTheRegionsChange() {
        assertTrue(SearchWhenReady.rerun("Vondelpark", answered = false))
        assertFalse(SearchWhenReady.rerun("Vondelpark", answered = true))
        assertFalse(SearchWhenReady.rerun("", answered = false))
        assertFalse(SearchWhenReady.rerun("  ", answered = false))
    }
}
