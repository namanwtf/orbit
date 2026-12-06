package org.orbitmaps.app.places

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
import org.orbitmaps.app.Place
import org.orbitmaps.app.geo.LngLat
import java.io.File
import java.nio.file.Files

class PlacesStoreTest {
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("orbit-places").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private val dam = LngLat(4.8922, 52.3731)
    private val indiaGate = LngLat(77.2295, 28.6129)

    private fun sample(): PlacesData {
        var d = PlacesData()
        var n = 0
        d = Places.save(d, "Home", null, dam, PlaceRole.HOME, 1000) { "id${n++}" }
        d = Places.save(d, "India Gate", "monument", indiaGate, PlaceRole.STARRED, 2000) { "id${n++}" }
        d = Places.addRecent(d, "Rijksmuseum", "museum", LngLat(4.8852, 52.36), 3000)
        return d
    }

    @Test
    fun firstStartIsEmptyAndNotARecovery() {
        val load = PlacesStore(File(dir, "places")).load()
        assertEquals(PlacesData(), load.data)
        assertEquals(PlacesRecovery.NONE, load.recovery)
    }

    @Test
    fun roundTrip() {
        val store = PlacesStore(File(dir, "places"))
        val d = sample()
        store.write(d)
        val back = PlacesStore(File(dir, "places")).load()
        assertEquals(PlacesRecovery.NONE, back.recovery)
        assertEquals(d, back.data)
        assertEquals("Home", back.data.home?.name)
        assertEquals("monument", back.data.starred.single().kind)
        assertEquals("Rijksmuseum", back.data.recents.single().name)
    }

    /** [d] with one more saved place: a change that only adds. */
    private fun withMore(d: PlacesData): PlacesData =
        Places.save(d, "Vondelpark", "park", LngLat(4.8687, 52.3580), PlaceRole.STARRED, 4000) { "more" }

    @Test
    fun writeLeavesNoTemporaryFileAndKeepsThePreviousAsBackup() {
        val store = PlacesStore(dir)
        val first = sample()
        store.write(first)
        val second = withMore(first)
        store.write(second)
        assertFalse(File(dir, "places.json.tmp").exists())
        assertEquals(second, PlacesJson.decode(File(dir, "places.json").readText()))
        assertEquals(first, PlacesJson.decode(File(dir, "places.json.bak").readText()))
    }

    @Test
    fun clearedRecentsAreNotKeptInTheBackup() {
        val store = PlacesStore(dir)
        val first = sample()
        store.write(first)
        store.write(withMore(first)) // the backup now holds the recents too
        File(dir, "places.json.damaged").writeText(PlacesJson.encode(first)) // an old damaged copy, with them
        val cleared = Places.clearRecents(withMore(first))
        store.write(cleared)
        for (name in listOf("places.json", "places.json.bak")) {
            val text = File(dir, name).readText()
            assertFalse("$name still names the cleared recent", "Rijksmuseum" in text)
            assertEquals(cleared, PlacesJson.decode(text))
        }
        assertFalse(File(dir, "places.json.damaged").exists())
        assertFalse(File(dir, "places.json.tmp").exists())
        // The backup still does its job: damage to the file recovers the cleared state, not the old one.
        File(dir, "places.json").writeText("garbage")
        val load = PlacesStore(dir).load()
        assertEquals(PlacesRecovery.FROM_BACKUP, load.recovery)
        assertEquals(cleared, load.data)
    }

    @Test
    fun aRemovedPlaceIsNotKeptInTheBackup() {
        val store = PlacesStore(dir)
        val first = sample()
        store.write(first)
        val gate = first.saved.first { it.name == "India Gate" }
        store.write(Places.remove(first, gate.id))
        assertFalse("India Gate" in File(dir, "places.json.bak").readText())
        assertFalse("India Gate" in File(dir, "places.json").readText())
    }

    @Test
    fun whatCountsAsForgetting() {
        val d = sample()
        assertFalse(PlacesStore.forgets(d, d))
        assertFalse(PlacesStore.forgets(d, withMore(d)))
        assertFalse(PlacesStore.forgets(PlacesData(), d))
        assertTrue(PlacesStore.forgets(d, Places.clearRecents(d)))
        assertTrue(PlacesStore.forgets(d, Places.setKeepRecents(d, false)))
        assertTrue(PlacesStore.forgets(d, Places.remove(d, d.saved.first().id)))
        assertTrue("a rename drops the old name", PlacesStore.forgets(d, Places.rename(d, d.saved.first().id, "Flat")))
    }

    @Test
    fun interruptedWriteKeepsTheCurrentFile() {
        val store = PlacesStore(dir)
        val d = sample()
        store.write(d)
        // Power lost while the next save was being written: a truncated temporary file.
        val next = PlacesJson.encode(Places.clearRecents(d))
        File(dir, "places.json.tmp").writeText(next.substring(0, next.length / 2))
        val load = PlacesStore(dir).load()
        assertEquals(PlacesRecovery.NONE, load.recovery)
        assertEquals(d, load.data)
        assertFalse("the partial file is cleaned up", File(dir, "places.json.tmp").exists())
    }

    @Test
    fun crashBetweenTheTwoRenamesIsFinishedOnLoad() {
        val store = PlacesStore(dir)
        val old = sample()
        store.write(old)
        // The new file was complete and synced, the current one had become the backup, then the app died.
        val new = Places.clearRecents(old)
        File(dir, "places.json.tmp").writeText(PlacesJson.encode(new))
        File(dir, "places.json").renameTo(File(dir, "places.json.bak"))
        val load = PlacesStore(dir).load()
        assertEquals(PlacesRecovery.NONE, load.recovery)
        assertEquals(new, load.data)
        assertTrue(File(dir, "places.json").exists())
    }

    @Test
    fun damagedFileRecoversFromTheBackup() {
        val store = PlacesStore(dir)
        val old = sample()
        store.write(old)
        store.write(withMore(old))
        File(dir, "places.json").writeText("{\"version\":1,\"saved\":[{\"id\":\"a\",\"na") // cut off
        val load = PlacesStore(dir).load()
        assertEquals(PlacesRecovery.FROM_BACKUP, load.recovery)
        assertEquals(old, load.data)
        // The damaged file is kept aside, and the good copy is back in place for the next start.
        assertTrue(File(dir, "places.json.damaged").exists())
        assertEquals(old, PlacesStore(dir).load().data)
        assertEquals(PlacesRecovery.NONE, PlacesStore(dir).load().recovery)
    }

    @Test
    fun damagedFileAndBackupStartEmpty() {
        File(dir, "places.json").writeBytes(ByteArray(64)) // zeros, as after some power losses
        File(dir, "places.json.bak").writeText("not json")
        val load = PlacesStore(dir).load()
        assertEquals(PlacesRecovery.RESET, load.recovery)
        assertEquals(PlacesData(), load.data)
        // Saving afterwards works and does not keep the damaged file as a backup.
        PlacesStore(dir).write(sample())
        assertEquals(sample(), PlacesStore(dir).load().data)
    }

    @Test
    fun emptyAndWrongShapedFilesAreDamage() {
        for (content in listOf("", "[]", "{}", "null", "{\"other\":1}")) {
            File(dir, "places.json").writeText(content)
            File(dir, "places.json.bak").delete()
            val load = PlacesStore(dir).load()
            assertEquals("content '$content'", PlacesRecovery.RESET, load.recovery)
            assertEquals(PlacesData(), load.data)
        }
    }

    @Test
    fun aDamagedFileNeverBecomesTheBackup() {
        val store = PlacesStore(dir)
        store.write(sample())
        store.write(sample()) // backup = sample
        File(dir, "places.json").writeText("garbage")
        // A save while the current file is damaged (no load in between) keeps the good backup.
        store.write(PlacesData())
        assertEquals(sample(), PlacesJson.decode(File(dir, "places.json.bak").readText()))
    }

    @Test
    fun lenientEntries() {
        val text = """
            {"version": 7, "future": {"x": 1}, "keepRecents": true,
             "saved": [
               {"id": "a", "name": "Home", "lat": 52.37, "lon": 4.89, "role": "home"},
               {"id": "b", "name": "Second home", "lat": 52.0, "lon": 4.0, "role": "home"},
               {"id": "c", "name": "Bad", "lat": 123.0, "lon": 4.0, "role": "starred"},
               {"id": "d", "name": "", "lat": 28.61, "lon": 77.23, "role": "garden"},
               {"name": "No id", "lat": 1.0, "lon": 2.0},
               {"id": "a", "name": "Same id", "lat": 3.0, "lon": 4.0},
               "not an object",
               {"id": "e", "name": "No position"}
             ],
             "recents": [
               {"name": "Old", "lat": 1.0, "lon": 1.0, "usedAt": 1},
               {"name": "New", "lat": 2.0, "lon": 2.0, "usedAt": 9},
               {"name": "NaN", "lat": "x", "lon": 2.0, "usedAt": 5}
             ]}
        """.trimIndent()
        val d = PlacesJson.decode(text)
        assertEquals("Home", d.home?.name)
        assertEquals(PlaceRole.STARRED, d.saved.first { it.id == "b" }.role) // a second Home becomes starred
        assertNull(d.saved.firstOrNull { it.id == "c" })
        assertEquals(Places.UNNAMED, d.saved.first { it.id == "d" }.name)
        assertEquals(PlaceRole.STARRED, d.saved.first { it.id == "d" }.role)
        assertEquals(5, d.saved.size)
        assertEquals(d.saved.size, d.saved.map { it.id }.toSet().size)
        assertEquals(listOf("New", "Old"), d.recents.map { it.name })
    }

    @Test
    fun recentsOffDropsStoredRecents() {
        val d = PlacesJson.decode("""{"keepRecents": false, "recents": [{"name": "X", "lat": 1, "lon": 1, "usedAt": 1}]}""")
        assertFalse(d.keepRecents)
        assertTrue(d.recents.isEmpty())
    }

    @Test
    fun bookWaitsForTheFileBeforeEditing() = runBlocking {
        val placesDir = File(dir, "book")
        PlacesStore(placesDir).write(sample())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val book = PlacesBook(scope, placesDir, Dispatchers.IO, clock = { 5000 })
            // An edit that may come before the file is read must not wipe what is stored.
            book.remember(Place("Dam", null, dam))
            book.awaitLoaded()
            withTimeout(5_000) {
                while (book.data.value.recents.size < 2) delay(10)
            }
            assertEquals("Home", book.data.value.home?.name)
            assertEquals(listOf("Dam", "Rijksmuseum"), book.data.value.recents.map { it.name })
            // And it reaches the disk (read directly: a second store's load would race the writer).
            withTimeout(5_000) {
                while (runCatching { PlacesJson.decode(File(placesDir, PlacesStore.FILE).readText()).recents.size }.getOrDefault(0) < 2) delay(10)
            }
        } finally {
            scope.cancel()
        }
    }
}
