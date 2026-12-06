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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TracksStoreTest {
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("orbit-tracks").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun sample(): TracksData {
        val a = Track("a", "Drive", 1000, listOf(TrackPoint(52.37, 4.89, 3.0, 1000), TrackPoint(52.38, 4.90, null, 2000)))
        val b = Track("b", "Walk", 2000, listOf(TrackPoint(28.61, 77.23), TrackPoint(28.62, 77.24)))
        return TracksData(listOf(a, b))
    }

    @Test
    fun firstStartIsEmptyAndNotARecovery() {
        val load = TracksStore(File(dir, "tracks")).load()
        assertEquals(TracksData(), load.data)
        assertEquals(TracksRecovery.NONE, load.recovery)
    }

    @Test
    fun roundTrip() {
        val store = TracksStore(File(dir, "t"))
        val d = sample()
        store.write(d)
        val back = TracksStore(File(dir, "t")).load()
        assertEquals(TracksRecovery.NONE, back.recovery)
        assertEquals(d, back.data)
        assertEquals(3.0, back.data.tracks[0].points[0].ele!!, 1e-9)
        assertEquals(2000L, back.data.tracks[0].points[1].timeMs)
        assertNull(back.data.tracks[1].points[0].timeMs)
    }

    /** [d] with one more track in front: a change that only adds. */
    private fun withMore(d: TracksData): TracksData =
        TracksData(listOf(Track("c", "Ride", 3000, listOf(TrackPoint(51.5, -0.12), TrackPoint(51.51, -0.13)))) + d.tracks)

    @Test
    fun writeKeepsPreviousAsBackupAndNoTempLeftOver() {
        val store = TracksStore(dir)
        val first = sample()
        store.write(first)
        val second = withMore(first)
        store.write(second)
        assertFalse(File(dir, "tracks.json.tmp").exists())
        assertEquals(second, TracksJson.decode(File(dir, "tracks.json").readText()))
        assertEquals(first, TracksJson.decode(File(dir, "tracks.json.bak").readText()))
    }

    @Test
    fun aDeletedTrackIsNotKeptInTheBackup() {
        val store = TracksStore(dir)
        val first = sample()
        store.write(first)
        store.write(withMore(first)) // the backup holds "Walk" too
        File(dir, "tracks.json.damaged").writeText(TracksJson.encode(first))
        val left = TracksData(withMore(first).tracks.filter { it.id != "b" })
        store.write(left)
        for (name in listOf("tracks.json", "tracks.json.bak")) {
            val text = File(dir, name).readText()
            assertFalse("$name still holds the deleted track", "28.61" in text || "Walk" in text)
            assertEquals(left, TracksJson.decode(text))
        }
        assertFalse(File(dir, "tracks.json.damaged").exists())
        // Damage afterwards recovers what is left, never the deleted track.
        File(dir, "tracks.json").writeText("garbage")
        val load = TracksStore(dir).load()
        assertEquals(TracksRecovery.FROM_BACKUP, load.recovery)
        assertEquals(left, load.data)
    }

    @Test
    fun whatCountsAsForgetting() {
        val d = sample()
        assertFalse(TracksStore.forgets(d, d))
        assertFalse(TracksStore.forgets(d, withMore(d)))
        assertTrue(TracksStore.forgets(d, TracksData(d.tracks.take(1))))
        assertTrue(TracksStore.forgets(d, TracksData()))
        assertTrue("a rename drops the old name", TracksStore.forgets(d, TracksData(d.tracks.map { if (it.id == "a") it.copy(name = "Commute") else it })))
    }

    @Test
    fun damagedFileRecoversFromBackup() {
        val store = TracksStore(dir)
        val old = sample()
        store.write(old)
        store.write(withMore(old))
        File(dir, "tracks.json").writeText("""{"version":1,"tracks":[{"id":"a","na""") // cut off
        val load = TracksStore(dir).load()
        assertEquals(TracksRecovery.FROM_BACKUP, load.recovery)
        assertEquals(old, load.data)
        assertTrue(File(dir, "tracks.json.damaged").exists())
        assertEquals(TracksRecovery.NONE, TracksStore(dir).load().recovery)
    }

    @Test
    fun damagedFileAndBackupStartEmpty() {
        File(dir, "tracks.json").writeBytes(ByteArray(64))
        File(dir, "tracks.json.bak").writeText("not json")
        val load = TracksStore(dir).load()
        assertEquals(TracksRecovery.RESET, load.recovery)
        assertEquals(TracksData(), load.data)
    }

    @Test
    fun lenientDecodeSkipsBadPointsAndEmptyTracks() {
        val text = """
            {"version": 9, "extra": 1, "tracks": [
              {"id": "a", "name": "Keep", "createdAt": 5, "points": [
                 {"lat": 1.0, "lon": 2.0}, {"lat": 999, "lon": 2.0}, {"lat": "x", "lon": 1.0}, {"lat": 1.1, "lon": 2.1}]},
              {"id": "b", "name": "No points", "points": []},
              {"id": "c", "name": "All bad", "points": [{"lat": 999, "lon": 1.0}]},
              "not an object",
              {"id": "a", "name": "Dup id", "points": [{"lat": 3.0, "lon": 4.0}]}
            ]}
        """.trimIndent()
        val d = TracksJson.decode(text)
        assertEquals(2, d.tracks.size) // "Keep" and the deduped "Dup id"
        assertEquals(2, d.tracks[0].points.size)
        assertEquals(d.tracks.size, d.tracks.map { it.id }.toSet().size)
    }

    @Test
    fun wrongShapedFilesThrowOnDecode() {
        for (content in listOf("", "{}", "null", "[]", """{"other":1}""")) {
            assertTrue("content '$content'", runCatching { TracksJson.decode(content) }.isFailure)
        }
    }

    @Test
    fun bookWaitsForTheFileBeforeEditing() = runBlocking {
        val tracksDir = File(dir, "book")
        TracksStore(tracksDir).write(sample())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            var n = 0
            val book = TracksBook(scope, tracksDir, Dispatchers.IO, clock = { 5000 }, newId = { "x${n++}" })
            book.rename("a", "Renamed")
            book.awaitLoaded()
            withTimeout(5_000) { while (book.data.value.tracks.firstOrNull { it.id == "a" }?.name != "Renamed") delay(10) }
            assertEquals(2, book.data.value.tracks.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun saveRecordingAddsATrackNewestFirst() = runBlocking {
        val tracksDir = File(dir, "rec")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            var n = 0
            val book = TracksBook(scope, tracksDir, Dispatchers.IO, clock = { 9000 }, newId = { "id${n++}" })
            book.awaitLoaded()
            book.startRecording()
            book.onFix(52.37, 4.89, 3.0, 1000)
            book.onFix(52.3701, 4.8901, 3.0, 1500) // too close/soon: filtered out
            book.onFix(52.40, 4.95, 3.0, 20000) // far enough and later: kept
            book.stopRecording()
            val id = book.saveRecording("My drive")
            assertEquals("id0", id)
            withTimeout(5_000) { while (book.data.value.tracks.isEmpty()) delay(10) }
            val t = book.data.value.tracks.first()
            assertEquals("My drive", t.name)
            assertEquals(2, t.points.size) // the middle fix was thinned out
            assertNull(book.recording.value) // cleared after save
            assertEquals(id, book.shownId.value) // shown on the map
        } finally {
            scope.cancel()
        }
    }
}
