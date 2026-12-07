package org.orbitmaps.app.tracks

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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
import java.nio.file.Files

/** The recording in progress on disk (RecordingStore) and its restore through TracksBook. */
class RecordingPersistenceTest {
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("orbit-recording").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private val points = listOf(
        TrackPoint(52.37, 4.89, 3.5, 1_000),
        TrackPoint(52.371, 4.891, null, 6_000),
        TrackPoint(52.40, 4.95, 7.0, 600_000, segStart = true),
    )

    @Test
    fun storeRoundTripKeepsPointsElevationAndSegments() {
        val store = RecordingStore(dir)
        store.write(Recording(RecordState.RECORDING, 900, points))
        val back = RecordingStore(dir).load()
        assertNotNull(back)
        back!!
        assertEquals(points, back.points)
        assertEquals(900L, back.startedAt)
        // Read back stopped and marked restored: the user chooses to continue or save it.
        assertEquals(RecordState.STOPPED, back.state)
        assertTrue(back.restored)
        assertEquals(3.5, back.points[0].ele!!, 1e-9)
        assertTrue(back.points[2].segStart)
        assertFalse(File(dir, "${RecordingStore.FILE}.tmp").exists())
    }

    @Test
    fun clearRemovesTheFileAndADamagedFileReadsAsNone() {
        val store = RecordingStore(dir)
        store.write(Recording(RecordState.STOPPED, 1, points))
        store.clear()
        assertNull(RecordingStore(dir).load())
        File(dir, RecordingStore.FILE).writeText("{\"points\": [")
        assertNull(RecordingStore(dir).load())
        assertFalse(File(dir, RecordingStore.FILE).exists())
    }

    @Test
    fun aFirstPointNeverStartsASegmentWhenRead() {
        val text = """{"version":1,"state":"recording","startedAt":5,"points":[{"lat":1.0,"lon":2.0,"t":5,"seg":true},{"lat":1.1,"lon":2.0,"t":9}]}"""
        val r = RecordingStore.decode(text)!!
        assertFalse(r.points[0].segStart)
        assertNull(RecordingStore.decode("""{"version":1,"points":[]}"""))
    }

    @Test
    fun alreadySavedRecordingIsRecognised() {
        val r = Recording(RecordState.STOPPED, 900, points)
        assertTrue(RecordingStore.alreadySaved(r, TracksData(listOf(Track("a", "Drive", 900, points)))))
        assertFalse(RecordingStore.alreadySaved(r, TracksData(listOf(Track("a", "Drive", 901, points)))))
    }

    private fun <T> withScope(block: suspend (CoroutineScope) -> T): T = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            block(scope)
        } finally {
            scope.cancel()
        }
    }

    private suspend fun waitFor(what: () -> Boolean) = withTimeout(5_000) { while (!what()) delay(10) }

    /** The file as written now, read without touching it (the book's writer may be busy). */
    private fun peek(d: File): Recording? =
        runCatching { RecordingStore.decode(File(d, RecordingStore.FILE).readText()) }.getOrNull()

    @Test
    fun aRecordingInProgressIsRestoredAfterOrbitCloses() = withScope { scope ->
        val tracksDir = File(dir, "t")
        val book = TracksBook(scope, tracksDir, Dispatchers.IO, clock = { 7_000 }, persistEvery = 2, persistGapMs = 0)
        book.awaitLoaded()
        book.startRecording()
        book.onFix(52.37, 4.89, 3.0, 10_000)
        book.onFix(52.3705, 4.8905, 4.0, 15_000)
        // Two new points: written without a Stop or leaving the screen.
        val file = File(tracksDir, RecordingStore.FILE)
        waitFor { peek(tracksDir)?.pointCount == 2 }

        // "Orbit closes": a new book on the same folder offers the recording again.
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val again = TracksBook(scope2, tracksDir, Dispatchers.IO)
            again.awaitLoaded()
            val r = again.recording.value!!
            assertEquals(RecordState.STOPPED, r.state)
            assertTrue(r.restored)
            assertTrue(again.restored.value)
            assertEquals(2, r.pointCount)
            assertEquals(7_000L, r.startedAt)
            assertEquals(3.0, r.points[0].ele!!, 1e-9)

            // Continue: the first new point starts a new segment, and the gap is not counted.
            val before = r.lengthM
            again.resumeRecording()
            again.onFix(52.38, 4.90, null, 900_000)
            again.onFix(52.3805, 4.9005, null, 905_000)
            val resumed = again.recording.value!!
            assertEquals(4, resumed.pointCount)
            assertTrue(resumed.points[2].segStart)
            assertFalse(resumed.points[3].segStart)
            val seg2 = TrackSegments.lengthM(resumed.points.subList(2, 4))
            assertEquals(before + seg2, resumed.lengthM, 1e-6)

            // Saved: the file goes once the track is on disk.
            again.stopRecording()
            assertNotNull(again.saveRecording("Walk"))
            waitFor { !file.exists() }
            assertNull(again.recording.value)
        } finally {
            scope2.cancel()
        }
    }

    @Test
    fun persistOnLeavingTheScreenAndDiscardDeletes() = withScope { scope ->
        val tracksDir = File(dir, "p")
        val book = TracksBook(scope, tracksDir, Dispatchers.IO, persistEvery = 1_000)
        book.awaitLoaded()
        book.startRecording()
        book.onFix(10.0, 10.0, null, 1_000)
        book.onFix(10.001, 10.0, null, 6_000)
        book.persistRecording() // Orbit left the screen
        waitFor { peek(tracksDir)?.pointCount == 2 }
        book.discardRecording()
        waitFor { !File(tracksDir, RecordingStore.FILE).exists() }
    }

    @Test
    fun aRecordingSavedJustBeforeClosingIsNotOfferedAgain() = withScope { scope ->
        val tracksDir = File(dir, "s")
        val r = Recording(RecordState.RECORDING, 900, points)
        TracksStore(tracksDir).write(TracksData(listOf(Track("a", "Drive", 900, points))))
        RecordingStore(tracksDir).write(r)
        val book = TracksBook(scope, tracksDir, Dispatchers.IO)
        book.awaitLoaded()
        assertNull(book.recording.value)
        assertFalse(book.restored.value)
        waitFor { !File(tracksDir, RecordingStore.FILE).exists() }
    }
}
