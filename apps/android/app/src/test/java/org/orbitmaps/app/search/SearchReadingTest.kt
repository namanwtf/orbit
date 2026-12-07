package org.orbitmaps.app.search

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** While a region's index is read the list names it, and the query on screen is answered when the read ends. */
class SearchReadingTest {
    private val json = """{"v":1,"items":[["Vondelpark","park",4.868,52.358,9]]}"""
    private lateinit var tmp: File
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        tmp = File.createTempFile("search-reading", "").apply { delete(); mkdirs() }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After
    fun tearDown() {
        scope.cancel()
        tmp.deleteRecursively()
    }

    private val regions = listOf("amsterdam" to "Amsterdam", "utrecht" to "Utrecht", "blank" to " ")

    @Test
    fun theRegionNamedIsTheFirstBeingReadInSearchOrder() {
        assertNull(SearchReading.region(emptySet(), regions))
        assertEquals("Amsterdam", SearchReading.region(setOf("utrecht", "amsterdam"), regions))
        assertEquals("Utrecht", SearchReading.region(setOf("utrecht"), regions))
        // A region no longer installed, or without a name, is not named.
        assertNull(SearchReading.region(setOf("gone"), regions))
        assertNull(SearchReading.region(setOf("blank"), regions))
        assertEquals("Reading places in Amsterdam…", SearchReading.line("Amsterdam"))
    }

    @Test
    fun theLineShowsOnlyForAnUnansweredQueryWithNothingListed() {
        assertTrue(SearchReading.shown("Vondelp", searching = true, hasResults = false, region = "Amsterdam"))
        assertFalse(SearchReading.shown("Vondelp", searching = false, hasResults = false, region = "Amsterdam"))
        assertFalse(SearchReading.shown("Vondelp", searching = true, hasResults = true, region = "Amsterdam"))
        assertFalse(SearchReading.shown("Vondelp", searching = true, hasResults = false, region = null))
        // Too short to be searched: the list stays as it is.
        assertFalse(SearchReading.shown("V", searching = true, hasResults = false, region = "Amsterdam"))
        assertFalse(SearchReading.shown("  ", searching = true, hasResults = false, region = "Amsterdam"))
    }

    @Test
    fun aQueryAnsweredDuringAReadIsAskedAgainWhenItEnds() {
        val reading = setOf("utrecht")
        assertTrue(SearchReading.askAgain("Vondelp", searching = false, onlineInList = false, readingWhenAnswered = reading, readingNow = emptySet()))
        // Still being read, or answered after the read: nothing to ask.
        assertFalse(SearchReading.askAgain("Vondelp", false, false, reading, reading))
        assertFalse(SearchReading.askAgain("Vondelp", false, false, emptySet(), emptySet()))
        // Another read started meanwhile does not count; the one that ended does.
        assertTrue(SearchReading.askAgain("Vondelp", false, false, reading, setOf("amsterdam")))
        // The search still running answers it itself; online hits are not fetched again without a tap.
        assertFalse(SearchReading.askAgain("Vondelp", searching = true, onlineInList = false, readingWhenAnswered = reading, readingNow = emptySet()))
        assertFalse(SearchReading.askAgain("Vondelp", searching = false, onlineInList = true, readingWhenAnswered = reading, readingNow = emptySet()))
        assertFalse(SearchReading.askAgain("", false, false, reading, emptySet()))
    }

    /** A loader that blocks until [gate] opens. */
    private class GatedLoader(val fail: Boolean = false) : (File) -> PlaceIndex {
        val gate = CountDownLatch(1)
        override fun invoke(f: File): PlaceIndex {
            check(gate.await(10, TimeUnit.SECONDS)) { "gate never opened" }
            if (fail) throw IOException("broken index")
            return PlaceIndex.read(f)
        }
    }

    @Test
    fun aRegionIsListedAsBeingReadUntilItsIndexIsBuilt() = runBlocking<Unit> {
        val loader = GatedLoader()
        val places = PlaceSearch(scope, reader = loader)
        val f = File(tmp, "amsterdam-search.json").apply { writeText(json) }
        assertEquals(emptySet<String>(), places.loading.value)
        val search = scope.async { places.index("amsterdam") { f } }
        withTimeout(10_000) { places.loading.first { it == setOf("amsterdam") } }
        loader.gate.countDown()
        assertNotNull(withTimeout(10_000) { search.await() })
        withTimeout(10_000) { places.loading.first { it.isEmpty() } }
        // A built index is not read again.
        places.index("amsterdam") { f }
        assertEquals(emptySet<String>(), places.loading.value)
    }

    @Test
    fun aFailedOrForgottenReadIsNoLongerListed() = runBlocking<Unit> {
        val broken = GatedLoader(fail = true)
        val places = PlaceSearch(scope, reader = broken)
        val f = File(tmp, "utrecht-search.json").apply { writeText(json) }
        val search = scope.async { runCatching { places.index("utrecht") { f } } }
        withTimeout(10_000) { places.loading.first { "utrecht" in it } }
        broken.gate.countDown()
        assertTrue(withTimeout(10_000) { search.await() }.isFailure)
        withTimeout(10_000) { places.loading.first { it.isEmpty() } }

        val slow = GatedLoader()
        val other = PlaceSearch(scope, reader = slow)
        val waiting = scope.async { runCatching { other.index("utrecht") { f } } }
        withTimeout(10_000) { other.loading.first { "utrecht" in it } }
        other.forget("utrecht")
        withTimeout(10_000) { other.loading.first { it.isEmpty() } }
        slow.gate.countDown()
        withTimeout(10_000) { waiting.await() }
    }
}
