package org.orbitmaps.app.widget

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.places.PlaceRole
import org.orbitmaps.app.places.Places
import org.orbitmaps.app.places.PlacesData
import org.orbitmaps.app.places.PlacesJson
import java.io.File
import java.nio.file.Files

/** The widget reads Home and Work without moving or deleting any file of a save the app is making. */
class WidgetLabelsReadTest {
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("orbit-widget").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun data(): PlacesData {
        var d = Places.save(PlacesData(), "Flat", null, LngLat(4.89, 52.37), PlaceRole.HOME, 1000) { "h" }
        d = Places.save(d, "Office", null, LngLat(4.9, 52.38), PlaceRole.WORK, 2000) { "w" }
        return d
    }

    @Test
    fun aPendingSaveIsReadAndItsTemporaryFileStays() {
        // The app's save is between its two renames: the current file is away, the temporary one is complete.
        val tmp = File(dir, "places.json.tmp")
        tmp.writeText(PlacesJson.encode(data()))
        val labels = WidgetLabels.read(dir)
        assertEquals("Flat", labels.homeName)
        assertEquals("Office", labels.workName)
        // The app's own rename (temporary to current) can still happen.
        assertTrue(tmp.exists())
        assertEquals(listOf("places.json.tmp"), dir.list()!!.toList())
    }

    @Test
    fun noFolderIsNotSet() {
        assertEquals(WidgetLabels.NONE, WidgetLabels.read(File(dir, "missing")))
        assertFalse(File(dir, "missing").exists())
    }
}
