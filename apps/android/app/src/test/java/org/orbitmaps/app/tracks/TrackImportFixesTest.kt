package org.orbitmaps.app.tracks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.orbitmaps.app.places.PlaceRole
import org.orbitmaps.app.places.PlacesData
import org.orbitmaps.app.places.PlacesExchange
import org.orbitmaps.app.places.SavedPlace

class TrackImportFixesTest {
    private val tenUtc = 1_714_557_600_000L // 2024-05-01T10:00:00Z

    private fun timeOf(time: String): Long? {
        val gpx = """<gpx version="1.1"><trk><trkseg><trkpt lat="52.0" lon="4.0"><time>$time</time></trkpt></trkseg></trk></gpx>"""
        return TrackParser.parse(gpx, 1L) { "" }.single().points.single().timeMs
    }

    @Test
    fun gpxTimesWithOffsetsFractionsOrNoZoneAreRead() {
        assertEquals(tenUtc, timeOf("2024-05-01T10:00:00Z"))
        assertEquals(tenUtc, timeOf("2024-05-01T10:00:00z"))
        assertEquals(tenUtc, timeOf("2024-05-01T12:00:00+02:00"))
        assertEquals(tenUtc, timeOf("2024-05-01T15:30:00+05:30"))
        assertEquals(tenUtc, timeOf("2024-05-01T03:00:00-0700"))
        assertEquals(tenUtc, timeOf("2024-05-01T12:00:00+02"))
        assertEquals(tenUtc + 123, timeOf("2024-05-01T10:00:00.123Z"))
        assertEquals(tenUtc + 123, timeOf("2024-05-01T12:00:00.123456789+02:00"))
        // No zone: UTC, as the GPX schema says.
        assertEquals(tenUtc, timeOf("2024-05-01T10:00:00"))
        assertEquals(tenUtc + 500, timeOf(" 2024-05-01T10:00:00.5 "))
    }

    @Test
    fun badTimesAreLeftOutNotGuessed() {
        assertNull(timeOf("yesterday"))
        assertNull(timeOf("2024-13-01T10:00:00Z"))
        assertNull(timeOf("2024-05-01"))
        assertNull(timeOf("2024-05-01T10:00:00+25:00"))
        assertNull(timeOf(""))
    }

    private fun track(id: String, name: String = "Walk") =
        Track(id, name, 1L, listOf(TrackPoint(52.0, 4.0, 1.0, tenUtc), TrackPoint(52.1, 4.1, null, null, segStart = true)))

    @Test
    fun theSameFileImportedTwiceIsKeptOnce() {
        val first = TrackEdits.addImported(TracksData(), listOf(track("a")))
        assertEquals(1, first.added)
        assertEquals("a", first.shownId)
        val again = TrackEdits.addImported(first.data, listOf(track("b")))
        assertEquals(0, again.added)
        assertEquals(listOf("a"), again.data.tracks.map { it.id })
        // The one already there is shown.
        assertEquals("a", again.shownId)
        // A track with another name or other points is new.
        val other = TrackEdits.addImported(again.data, listOf(track("c", name = "Run"), track("d").copy(points = listOf(TrackPoint(1.0, 2.0)))))
        assertEquals(2, other.added)
        assertEquals("c", other.shownId)
        assertEquals(setOf("a", "c", "d"), other.data.tracks.map { it.id }.toSet())
        // Two identical tracks in one file: kept once.
        assertEquals(1, TrackEdits.addImported(TracksData(), listOf(track("x"), track("y"))).added)
    }

    @Test
    fun aDuplicateIsFoundAfterTheTracksFileWasWrittenAndReadBack() {
        val data = TrackEdits.addImported(TracksData(), listOf(track("a"))).data
        val reread = TracksJson.decode(TracksJson.encode(data))
        assertEquals(0, TrackEdits.addImported(reread, listOf(track("b"))).added)
    }

    @Test
    fun charactersXmlCannotHoldAreLeftOutOfExports() {
        assertEquals("ab", GpxWriter.escape("a\u0001b"))
        assertEquals("a\tb\nc", GpxWriter.escape("a\tb\nc\u0000"))
        assertEquals("x", GpxWriter.escape("x￿￾"))
        // A whole emoji stays; half of one (a name cut mid-character) goes.
        assertEquals("ok 😀", GpxWriter.escape("ok 😀"))
        assertEquals("cut", GpxWriter.escape("cut\uD83D"))
        assertEquals("&amp;&lt;&gt;&quot;&apos;", GpxWriter.escape("&<>\"'"))
    }

    @Test
    fun aSavedPlacesExportWithAControlCharacterReadsBack() {
        val data = PlacesData(saved = listOf(SavedPlace("1", "Bad\u0001name", null, 52.37, 4.89, PlaceRole.STARRED, 1L, note = "a\u0007b")))
        val parsed = PlacesExchange.parseGpx(PlacesExchange.gpx(data).toByteArray(Charsets.UTF_8))
        assertNotNull(parsed)
        assertEquals("Badname", parsed!!.items.single().name)
        assertEquals("ab", parsed.items.single().note)
    }
}
