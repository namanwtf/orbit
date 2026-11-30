package org.orbitmaps.app.tracks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackParserTest {
    private val now = 1_700_000_000_000L
    private fun parse(text: String) = TrackParser.parse(text, now) { "" }

    @Test
    fun gpxTrackWithSegmentsElevationAndTime() {
        val gpx = """
            <?xml version="1.0"?>
            <gpx version="1.1" creator="Test" xmlns="http://www.topografix.com/GPX/1/1">
              <trk><name>City loop</name><trkseg>
                <trkpt lat="52.3731" lon="4.8922"><ele>3.5</ele><time>2025-11-30T00:00:00Z</time></trkpt>
                <trkpt lat="52.3740" lon="4.8930"></trkpt>
              </trkseg></trk>
            </gpx>
        """.trimIndent()
        val tracks = parse(gpx)
        assertEquals(1, tracks.size)
        assertEquals("City loop", tracks[0].name)
        assertEquals(2, tracks[0].points.size)
        val p = tracks[0].points[0]
        assertEquals(52.3731, p.lat, 1e-7)
        assertEquals(4.8922, p.lon, 1e-7)
        assertEquals(3.5, p.ele!!, 1e-7)
        assertEquals(1_764_460_800_000L, p.timeMs)
        // Second point keeps no ele/time.
        assertEquals(null, tracks[0].points[1].ele)
        assertEquals(null, tracks[0].points[1].timeMs)
    }

    @Test
    fun gpxRoutePointsBecomeATrack() {
        val gpx = """
            <gpx version="1.1"><rte><name>Plan</name>
              <rtept lat="1.0" lon="2.0"/><rtept lat="1.1" lon="2.1"/></rte></gpx>
        """.trimIndent()
        val tracks = parse(gpx)
        assertEquals(1, tracks.size)
        assertEquals("Plan", tracks[0].name)
        assertEquals(2, tracks[0].points.size)
    }

    @Test
    fun gpxWaypointsOnlyBecomeOneTrack() {
        val gpx = """
            <gpx version="1.1">
              <wpt lat="1.0" lon="2.0"><name>A</name></wpt>
              <wpt lat="1.1" lon="2.1"><name>B</name></wpt>
            </gpx>
        """.trimIndent()
        val tracks = parse(gpx)
        assertEquals(1, tracks.size)
        assertEquals(2, tracks[0].points.size)
    }

    @Test
    fun gpxWithNamespacePrefixStillParses() {
        val gpx = """
            <g:gpx version="1.1" xmlns:g="http://www.topografix.com/GPX/1/1">
              <g:trk><g:trkseg>
                <g:trkpt lat="1.0" lon="2.0"/><g:trkpt lat="1.1" lon="2.1"/>
              </g:trkseg></g:trk>
            </g:gpx>
        """.trimIndent()
        assertEquals(2, parse(gpx).single().points.size)
    }

    @Test
    fun kmlLineStringBecomesATrack() {
        val kml = """
            <kml xmlns="http://www.opengis.net/kml/2.2"><Document>
              <Placemark><name>Walk</name><LineString>
                <coordinates>
                  4.8922,52.3731,3.5
                  4.8930,52.3740,4.0
                  4.8940,52.3750
                </coordinates>
              </LineString></Placemark>
            </Document></kml>
        """.trimIndent()
        val tracks = parse(kml)
        assertEquals(1, tracks.size)
        assertEquals("Walk", tracks[0].name)
        assertEquals(3, tracks[0].points.size)
        // KML order is lon,lat: lat must come out correct.
        assertEquals(52.3731, tracks[0].points[0].lat, 1e-7)
        assertEquals(4.8922, tracks[0].points[0].lon, 1e-7)
        assertEquals(3.5, tracks[0].points[0].ele!!, 1e-7)
        assertEquals(null, tracks[0].points[2].ele)
    }

    @Test
    fun kmlPointsOnlyBecomeOneTrack() {
        val kml = """
            <kml><Document><name>Pins</name>
              <Placemark><Point><coordinates>2.0,1.0</coordinates></Point></Placemark>
              <Placemark><Point><coordinates>2.1,1.1</coordinates></Point></Placemark>
            </Document></kml>
        """.trimIndent()
        assertEquals(2, parse(kml).single().points.size)
    }

    @Test
    fun malformedOrEmptyInputReturnsEmptyNotACrash() {
        for (bad in listOf("", "   ", "not xml at all", "<gpx><trk><trkseg>", "<gpx></gpx>", "{\"json\":true}", "<html><body>hi</body></html>")) {
            assertTrue("input '$bad'", parse(bad).isEmpty())
        }
    }

    @Test
    fun pointsWithBadCoordinatesAreSkipped() {
        val gpx = """
            <gpx version="1.1"><trk><trkseg>
              <trkpt lat="999" lon="2.0"/>
              <trkpt lat="1.0" lon="2.0"/>
              <trkpt lat="x" lon="y"/>
              <trkpt lat="1.1" lon="2.1"/>
            </trkseg></trk></gpx>
        """.trimIndent()
        assertEquals(2, parse(gpx).single().points.size)
    }

    @Test
    fun doctypeWithExternalEntityIsRefused() {
        // A shared file must not be able to pull in a local file or blow up the parser (XXE).
        val xxe = """
            <?xml version="1.0"?>
            <!DOCTYPE gpx [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
            <gpx version="1.1"><trk><name>&xxe;</name><trkseg>
              <trkpt lat="1.0" lon="2.0"/><trkpt lat="1.1" lon="2.1"/>
            </trkseg></trk></gpx>
        """.trimIndent()
        // DOCTYPE is disallowed, so the parse fails safely and nothing is returned.
        assertTrue(parse(xxe).isEmpty())
    }
}
