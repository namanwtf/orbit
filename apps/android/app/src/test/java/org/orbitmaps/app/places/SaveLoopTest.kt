package org.orbitmaps.app.places

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.Place
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.tracks.TrackPoint
import org.orbitmaps.app.tracks.TracksBook
import org.orbitmaps.app.tracks.TracksJson
import org.orbitmaps.app.tracks.TracksStore
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext

/** A failed save is retried and reported, never taken as done. */
class SaveLoopTest {
    private lateinit var dir: File
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("orbit-save").toFile()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After
    fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private suspend fun until(what: String, check: () -> Boolean) {
        withTimeout(5_000) { while (!check()) delay(10) }
        assertTrue(what, check())
    }

    @Test
    fun aFailedWriteIsRetriedUntilItWorks() = runBlocking {
        val state = MutableStateFlow(0)
        val failing = MutableStateFlow(false)
        val calls = AtomicInteger()
        val onDisk = MutableStateFlow(0)
        val broken = MutableStateFlow(true)
        scope.launch {
            SaveLoop.run(state, 0, Dispatchers.IO, failing, retryMs = 20) { v ->
                calls.incrementAndGet()
                if (broken.value) throw java.io.IOException("disk full")
                onDisk.value = v
            }
        }
        state.value = 1
        until("the failure is reported") { failing.value }
        until("it is tried again") { calls.get() >= 3 }
        assertEquals(0, onDisk.value)
        // Space freed: the next try writes the edit, and the failure clears.
        broken.value = false
        until("written") { onDisk.value == 1 }
        until("no longer failing") { !failing.value }
        val after = calls.get()
        delay(100)
        assertEquals("no writes once it is on disk", after, calls.get())
    }

    @Test
    fun aNewerValueReplacesTheOneThatFailed() = runBlocking {
        val state = MutableStateFlow("a")
        val failing = MutableStateFlow(false)
        val written = mutableListOf<String>()
        scope.launch {
            SaveLoop.run(state, "a", Dispatchers.IO, failing, retryMs = 10_000) { v ->
                if (v == "b") throw java.io.IOException("disk full")
                synchronized(written) { written += v }
            }
        }
        state.value = "b"
        until("the failure is reported") { failing.value }
        // A later edit (which carries the earlier one) is written at once, without waiting for the retry.
        state.value = "c"
        until("the newer value is written") { synchronized(written) { written.contains("c") } }
        until("no longer failing") { !failing.value }
    }

    @Test
    fun placesBookKeepsAnEditTheDiskRefusedAndSavesItLater() = runBlocking {
        val placesDir = File(dir, "places")
        PlacesStore(placesDir).write(PlacesData())
        val book = PlacesBook(scope, placesDir, Dispatchers.IO, clock = { 1000 }, retryMs = 20)
        book.awaitLoaded()
        // The folder disappears and a file takes its name: every write fails.
        placesDir.deleteRecursively()
        placesDir.writeText("not a folder")
        book.remember(Place("Dam", null, LngLat(4.8932, 52.3731)))
        until("the failure is reported") { book.saveFailing.value }
        assertEquals(listOf("Dam"), book.data.value.recents.map { it.name })
        // Storage is back: the edit reaches the disk, though nothing else changed since.
        placesDir.delete()
        placesDir.mkdirs()
        until("written") {
            runCatching { PlacesJson.decode(File(placesDir, PlacesStore.FILE).readText()).recents.map { it.name } }.getOrNull() == listOf("Dam")
        }
        until("no longer failing") { !book.saveFailing.value }
    }

    @Test
    fun tracksBookRetriesToo() = runBlocking {
        val tracksDir = File(dir, "tracks")
        val book = TracksBook(scope, tracksDir, Dispatchers.IO, clock = { 1000 }, retryMs = 20)
        book.awaitLoaded()
        tracksDir.deleteRecursively()
        tracksDir.writeText("not a folder")
        book.addImported(listOf(org.orbitmaps.app.tracks.Track("t1", "Walk", 1000, listOf(TrackPoint(52.0, 4.0), TrackPoint(52.1, 4.1)))))
        until("the failure is reported") { book.saveFailing.value }
        tracksDir.delete()
        tracksDir.mkdirs()
        // The flag clears only after the write has returned, so the file is complete by then. (The file
        // shows up a moment before the flag clears: reading the flag the instant the file appears races.)
        until("no longer failing") { !book.saveFailing.value }
        assertEquals(listOf("Walk"), TracksJson.decode(File(tracksDir, TracksStore.FILE).readText()).tracks.map { it.name })
    }

    @Test
    fun aWriteThatLandsWhileANewerValueArrivesStillCounts() = runBlocking {
        val state = MutableStateFlow("a")
        val failing = MutableStateFlow(false)
        val onDisk = AtomicReference("a")
        val writeJob = AtomicReference<Job?>(null)
        val bStarted = CountDownLatch(1)
        val releaseB = CountDownLatch(1)
        // The IO dispatcher, noting the job of the first write so the test can see it cancelled.
        val io = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                writeJob.compareAndSet(null, context[Job])
                Dispatchers.IO.dispatch(context, block)
            }
        }
        scope.launch {
            SaveLoop.run(state, "a", io, failing) { v ->
                if (v == "b") {
                    bStarted.countDown()
                    releaseB.await(5, TimeUnit.SECONDS)
                }
                onDisk.set(v)
            }
        }
        state.value = "b"
        until("b is being written") { bStarted.count == 0L }
        // Back to the value from before (Discard just after a write) while "b" is still being written:
        // the loop cancels that write, and "b" lands only after.
        state.value = "a"
        until("the write of b is cancelled") { writeJob.get()?.isCancelled == true }
        releaseB.countDown()
        until("a is written back over b") { onDisk.get() == "a" }
        until("not failing") { !failing.value }
    }
}
