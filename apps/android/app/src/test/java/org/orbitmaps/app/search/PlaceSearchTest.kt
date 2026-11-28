package org.orbitmaps.app.search

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The index load is shared by all keystrokes and survives their cancellation. */
class PlaceSearchTest {
    private val json = """{"v":1,"items":[["Dam","square",4.893,52.373,9],["Damrak","street",4.894,52.376,7]]}"""
    private lateinit var tmp: File
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        tmp = File.createTempFile("place-search", "").apply { delete(); mkdirs() }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After
    fun tearDown() {
        scope.cancel()
        tmp.deleteRecursively()
    }

    private fun file(name: String, text: String = json) = File(tmp, name).apply { writeText(text) }

    /** A loader that blocks until [gate] opens, counting parses. */
    private class SlowLoader(var fail: Boolean = false) : (File) -> PlaceIndex {
        val gate = CountDownLatch(1)
        val calls = AtomicInteger()
        override fun invoke(f: File): PlaceIndex {
            calls.incrementAndGet()
            check(gate.await(10, TimeUnit.SECONDS)) { "gate never opened" }
            if (fail) throw IOException("broken index")
            return PlaceIndex.read(f)
        }
    }

    @Test
    fun fastTypingDuringTheFirstLoadParsesOnce() = runBlocking<Unit> {
        val loader = SlowLoader()
        val places = PlaceSearch(scope, reader = loader)
        val f = file("amsterdam-search.json")
        // Ten keystrokes while the file is still being read, each cancelling the one before.
        var keystroke: Job? = null
        repeat(10) {
            keystroke?.cancelAndJoin()
            keystroke = scope.launch { places.index("amsterdam") { f } }
            delay(5)
        }
        assertEquals(1, loader.calls.get())
        assertNull(places.cached("amsterdam"))
        // The last keystroke gets the index once the single load finishes.
        val last = scope.async { places.index("amsterdam") { f } }
        loader.gate.countDown()
        val idx = withTimeout(10_000) { last.await() }!!
        assertEquals("Dam", places.search(idx, "dam", null).first().name)
        assertSame(idx, places.cached("amsterdam"))
        assertSame(idx, places.index("amsterdam") { f })
        assertEquals(1, loader.calls.get())
        assertEquals(1, places.loads)
        keystroke?.cancel()
    }

    @Test
    fun aFailedLoadIsRetriedAndARegionChangeReloads() = runBlocking<Unit> {
        val loader = SlowLoader(fail = true).also { it.gate.countDown() }
        val places = PlaceSearch(scope, reader = loader)
        val a = file("a-search.json")
        try {
            places.index("a") { a }
            fail("broken index accepted")
        } catch (e: IOException) {
            // expected
        }
        loader.fail = false
        assertNotNull(places.index("a") { a })
        assertEquals(2, loader.calls.get())

        // Another region replaces the cached one; the first one is read again when it comes back.
        val b = file("b-search.json")
        assertNotNull(places.index("b") { b })
        assertNull(places.cached("a"))
        assertNotNull(places.index("a") { a })
        assertEquals(4, loader.calls.get())

        // An updated file of the same region (new size) is read again; no file, no index.
        a.writeText(json.replace("Damrak", "Damstraat"))
        assertEquals("Damstraat", places.search(places.index("a") { a }!!, "damstraat", null).first().name)
        assertEquals(5, loader.calls.get())
        assertNull(places.index("c") { null })
    }

    @Test
    fun forgetReleasesWaiters() = runBlocking<Unit> {
        val loader = SlowLoader()
        val places = PlaceSearch(scope, reader = loader)
        val f = file("x-search.json")
        val waiting = scope.async { places.index("x") { f } }
        while (loader.calls.get() == 0) delay(5)
        places.forget("x")
        try {
            withTimeout(5_000) { waiting.await() }
            fail("a forgotten load still delivered")
        } catch (e: CancellationException) {
            assertTrue(e !is kotlinx.coroutines.TimeoutCancellationException)
        }
        loader.gate.countDown()
        assertNotNull(places.index("x") { f })
        assertEquals(2, loader.calls.get())
    }
}
