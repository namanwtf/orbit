package org.orbitmaps.app.tracks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackParserDepthTest {
    private fun nested(depth: Int, inner: String = ""): String {
        val sb = StringBuilder("<gpx>")
        repeat(depth) { sb.append("<a>") }
        sb.append(inner)
        repeat(depth) { sb.append("</a>") }
        return sb.append("</gpx>").toString()
    }

    @Test
    fun aVeryDeeplyNestedFileIsRefusedWithoutThrowing() {
        // A crafted file: tens of thousands of nested elements. It used to overflow the stack (an Error, not
        // an Exception) and take the app down; now it is refused like any unreadable file.
        assertTrue(TrackParser.parse(nested(60_000), 0L) { "" }.isEmpty())
        assertTrue(TrackParser.parse(nested(60_000, """<trk><trkseg><trkpt lat="1" lon="2"/></trkseg></trk>"""), 0L) { "" }.isEmpty())
    }

    @Test
    fun aFileJustPastTheDepthLimitIsRefused() {
        val inner = """<trk><trkseg><trkpt lat="1" lon="2"/></trkseg></trk>"""
        assertTrue(TrackParser.parse(nested(TrackParser.MAX_DEPTH), 0L) { "" }.isEmpty())
        assertTrue(TrackParser.parse(nested(TrackParser.MAX_DEPTH, inner), 0L) { "" }.isEmpty())
    }

    @Test
    fun normalNestingStillReads() {
        // KML folders inside folders, a few dozen deep, still parse.
        val sb = StringBuilder("<kml><Document>")
        repeat(40) { sb.append("<Folder>") }
        sb.append("<Placemark><name>Deep</name><LineString><coordinates>4.89,52.37 4.90,52.38</coordinates></LineString></Placemark>")
        repeat(40) { sb.append("</Folder>") }
        sb.append("</Document></kml>")
        val tracks = TrackParser.parse(sb.toString(), 0L) { "id" }
        assertEquals(1, tracks.size)
        assertEquals("Deep", tracks[0].name)
        assertEquals(2, tracks[0].points.size)
    }

    @Test
    fun pointsKeepDocumentOrderAcrossSegments() {
        val gpx = """<gpx><trk><name>T</name>
            <trkseg><trkpt lat="1" lon="1"/><trkpt lat="2" lon="2"/></trkseg>
            <trkseg><trkpt lat="3" lon="3"/></trkseg>
            </trk></gpx>"""
        val t = TrackParser.parse(gpx, 0L) { "id" }.single()
        assertEquals(listOf(1.0, 2.0, 3.0), t.points.map { it.lat })
    }
}
