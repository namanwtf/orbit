package org.orbitmaps.app.places

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** [PlacesStore.peek]: what a reader other than the app (the widget) sees, and that it never touches a file. */
class PlacesPeekTest {
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("orbit-peek").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun home(name: String): PlacesData =
        Places.save(PlacesData(), name, null, LngLat(4.89, 52.37), PlaceRole.HOME, 1000) { "h" }

    private fun file(name: String) = File(dir, name)

    /** Every file in the folder with its bytes and modification time. */
    private fun snapshot(): Map<String, Pair<String, Long>> =
        dir.listFiles().orEmpty().associate { it.name to (it.readText() to it.lastModified()) }

    @Test
    fun aSaveBetweenItsRenamesIsReadAndLeftAlone() {
        // The app's save has moved the current file to the backup and is about to rename the temporary file.
        file("places.json.bak").writeText(PlacesJson.encode(home("Old flat")))
        file("places.json.tmp").writeText(PlacesJson.encode(home("New flat")))
        val before = snapshot()
        assertEquals("New flat", PlacesStore(dir).peek().home?.name)
        assertEquals(before, snapshot())
    }

    @Test
    fun aTemporaryFileBesideTheCurrentOneIsNotDeleted() {
        // The app is writing the temporary file; the current file is still the one to show.
        file("places.json").writeText(PlacesJson.encode(home("Flat")))
        file("places.json.tmp").writeText("{\"saved\":[")
        val before = snapshot()
        assertEquals("Flat", PlacesStore(dir).peek().home?.name)
        assertEquals(before, snapshot())
    }

    @Test
    fun aDamagedFileFallsBackToTheBackupWithoutSettingItAside() {
        file("places.json").writeText("garbage")
        file("places.json.bak").writeText(PlacesJson.encode(home("Flat")))
        val before = snapshot()
        assertEquals("Flat", PlacesStore(dir).peek().home?.name)
        assertEquals(before, snapshot())
    }

    @Test
    fun nothingReadableIsEmpty() {
        assertEquals(PlacesData(), PlacesStore(dir).peek())
        assertEquals(emptyMap<String, Pair<String, Long>>(), snapshot())
        file("places.json").writeText("garbage")
        file("places.json.bak").writeText("also garbage")
        val before = snapshot()
        assertEquals(PlacesData(), PlacesStore(dir).peek())
        assertEquals(before, snapshot())
    }

    @Test
    fun aSaveRacingAPeekStillCompletes() {
        // The app's save: the temporary file is written, then renamed. A peek in between must not take it away.
        val store = PlacesStore(dir)
        store.write(home("Old flat"))
        file("places.json.tmp").writeText(PlacesJson.encode(home("New flat")))
        PlacesStore(dir).peek()
        Files.move(file("places.json.tmp").toPath(), file("places.json").toPath(), StandardCopyOption.REPLACE_EXISTING)
        assertEquals("New flat", PlacesStore(dir).peek().home?.name)
    }
}
