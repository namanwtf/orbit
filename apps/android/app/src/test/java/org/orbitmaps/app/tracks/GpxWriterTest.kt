package org.orbitmaps.app.tracks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import java.io.StringReader

class GpxWriterTest {
    private fun track(points: List<TrackPoint>, name: String = "Morning drive") =
        Track("t1", name, createdAt = 1_700_000_000_000L, points = points)

    /** 2025-11-30T00:00:00Z as epoch ms, to check ISO time output. */
    private val t0 = 1_764_460_800_000L

    @Test
    fun wellFormedGpxWithTrackSegmentAndPoints() {
        val gpx = GpxWriter.toGpx(
            track(
                listOf(
                    TrackPoint(52.3731, 4.8922, 3.5, t0),
                    TrackPoint(52.3740, 4.8930, 4.0, t0 + 2000),
                ),
            ),
        )
        // Parses as XML (well-formed).
        val doc = DocumentBuilderFactory.newInstance().also { it.isNamespaceAware = false }
            .newDocumentBuilder().parse(InputSource(StringReader(gpx)))
        assertEquals("gpx", doc.documentElement.nodeName)
        assertEquals("1.1", doc.documentElement.getAttribute("version"))
        assertEquals(1, doc.getElementsByTagName("trk").length)
        assertEquals(1, doc.getElementsByTagName("trkseg").length)
        val pts = doc.getElementsByTagName("trkpt")
        assertEquals(2, pts.length)
        val first = pts.item(0) as org.w3c.dom.Element
        assertEquals(52.3731, first.getAttribute("lat").toDouble(), 1e-7)
        assertEquals(4.8922, first.getAttribute("lon").toDouble(), 1e-7)
        assertTrue(gpx.contains("<ele>3.5</ele>"))
        assertTrue(gpx.contains("<time>2025-11-30T00:00:00Z</time>"))
    }

    @Test
    fun elevationAndTimeAreOptional() {
        val gpx = GpxWriter.toGpx(track(listOf(TrackPoint(1.0, 2.0), TrackPoint(1.1, 2.1))))
        assertFalse("no ele when none given", gpx.contains("<ele>"))
        assertEquals("no trkpt time when none given", -1, gpx.indexOf("<time>", gpx.indexOf("<trkpt")))
        // Still well-formed and has both points.
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(InputSource(StringReader(gpx)))
        assertEquals(2, doc.getElementsByTagName("trkpt").length)
    }

    @Test
    fun nameIsXmlEscapedSoItCannotBreakTheDocument() {
        val gpx = GpxWriter.toGpx(track(listOf(TrackPoint(1.0, 2.0), TrackPoint(1.1, 2.1)), name = """A & B <trk> "x" 'y'"""))
        assertTrue(gpx.contains("A &amp; B &lt;trk&gt; &quot;x&quot; &apos;y&apos;"))
        // Round-trips through a parser to exactly the original text.
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(InputSource(StringReader(gpx)))
        val trkName = doc.getElementsByTagName("trk").item(0).let { trk ->
            (0 until trk.childNodes.length).map { trk.childNodes.item(it) }
                .first { it.nodeName == "name" }.textContent
        }
        assertEquals("""A & B <trk> "x" 'y'""", trkName)
    }

    @Test
    fun fileNameIsSafeAndEndsInGpx() {
        assertEquals("Morning_drive.gpx", GpxWriter.fileName(track(emptyList(), name = "Morning drive")))
        assertEquals("track.gpx", GpxWriter.fileName(track(emptyList(), name = "///")))
    }

    @Test
    fun coordinatesUseADotInEveryLocale() {
        val gpx = GpxWriter.toGpx(track(listOf(TrackPoint(52.37, 4.89), TrackPoint(52.38, 4.90))))
        assertTrue(gpx.contains("""lat="52.37""""))
        assertFalse(gpx.contains(","))
    }
}
