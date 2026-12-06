package org.orbitmaps.app.tracks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TrackImportSchemeTest {
    @Test
    fun onlyContentUrisAreRead() {
        assertTrue(TrackImport.isReadableScheme("content"))
        assertTrue(TrackImport.isReadableScheme("CONTENT"))
        for (s in listOf("file", "https", "http", "geo", "", null)) assertFalse("$s", TrackImport.isReadableScheme(s))
    }

    @Test
    fun aTrackGivenAsAFilePathIsRefused() {
        // Another app pointing Orbit at a file in Orbit's own storage, or any other path.
        assertTrue(TrackImport.refused("file", null, "/data/data/org.orbitmaps.app/files/places/places.gpx"))
        assertTrue(TrackImport.refused("file", null, "/sdcard/Download/Walk.GPX"))
        assertTrue(TrackImport.refused("file", null, "/sdcard/Download/route.kml"))
        assertTrue(TrackImport.refused("file", "application/gpx+xml", "/data/data/org.orbitmaps.app/shared_prefs/orbit.xml"))
        assertTrue(TrackImport.refused("file", "application/vnd.google-earth.kml+xml", null))
        assertTrue(TrackImport.refused(null, "application/gpx+xml", null))
    }

    @Test
    fun mapLinksAndSharedFilesAreNotRefused() {
        // A content:// file is read as before.
        assertFalse(TrackImport.refused("content", "application/gpx+xml", "/document/123"))
        assertFalse(TrackImport.refused("content", null, "/tracks/walk.gpx"))
        // Map links go on to the link handling.
        assertFalse(TrackImport.refused("geo", null, null))
        assertFalse(TrackImport.refused("https", null, "/maps/place/Cafe"))
        assertFalse(TrackImport.refused("file", "text/plain", "/sdcard/notes.txt"))
    }

    @Test
    fun theManifestOffersNoFilePaths() {
        val manifest = listOf(File("src/main/AndroidManifest.xml"), File("app/src/main/AndroidManifest.xml")).first { it.isFile }.readText()
        assertFalse(Regex("""android:scheme="file"""").containsMatchIn(manifest))
        assertTrue(Regex("""android:scheme="content"""").containsMatchIn(manifest))
    }
}
