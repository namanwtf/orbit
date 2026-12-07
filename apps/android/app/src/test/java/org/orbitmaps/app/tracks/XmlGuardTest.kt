package org.orbitmaps.app.tracks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.places.PlacesExchange
import java.io.ByteArrayInputStream

/**
 * A DOCTYPE is refused on the file's own bytes, before any parser runs (report:
 * Android's parser ignores the "no DOCTYPE" switches, so internal entities were
 * expanded and the desktop parser in these tests hid it), and a track file is
 * read in the encoding it declares (report: ISO-8859-1 names came out garbled
 * and UTF-16 files failed).
 */
class XmlGuardTest {
    private val gpx = """<gpx version="1.1"><trk><name>Été</name><trkseg><trkpt lat="1.0" lon="2.0"/><trkpt lat="1.1" lon="2.1"/></trkseg></trk></gpx>"""

    private val laughs = """<?xml version="1.0"?>
<!DOCTYPE gpx [
 <!ENTITY a "lol">
 <!ENTITY b "&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;">
 <!ENTITY c "&b;&b;&b;&b;&b;&b;&b;&b;&b;&b;">
]>
<gpx><wpt lat="1" lon="2"><name>&c;</name></wpt></gpx>"""

    @Test
    fun ordinaryFilesPass() {
        assertTrue(XmlGuard.safe(gpx.toByteArray()))
        assertTrue(XmlGuard.safe("""<?xml version="1.0" encoding="UTF-8"?>
<!-- exported by a watch -->
<?xml-stylesheet href="x.css"?>
$gpx""".toByteArray()))
        assertTrue(XmlGuard.safe(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "  \n$gpx".toByteArray()))
        assertTrue(XmlGuard.safe("<kml:kml/>".toByteArray()))
    }

    @Test
    fun aDoctypeOrEntityIsRefusedInAnyCaseAndEncoding() {
        assertFalse(XmlGuard.safe(laughs.toByteArray()))
        assertFalse(XmlGuard.safe("<!doctype gpx><gpx/>".toByteArray()))
        assertFalse(XmlGuard.safe("<!ENTITY x \"y\"><gpx/>".toByteArray()))
        // Behind a comment that looks like the root element, and behind the BOM.
        assertFalse(XmlGuard.safe("<!-- <gpx> --><!DOCTYPE gpx><gpx/>".toByteArray()))
        assertFalse(XmlGuard.safe(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + laughs.toByteArray()))
        // UTF-16 with and without a byte order mark.
        assertFalse(XmlGuard.safe(laughs.toByteArray(Charsets.UTF_16)))
        assertFalse(XmlGuard.safe(laughs.toByteArray(Charsets.UTF_16LE)))
        assertFalse(XmlGuard.safe(laughs.toByteArray(Charsets.UTF_16BE)))
        assertTrue(XmlGuard.safe(gpx.toByteArray(Charsets.UTF_16LE)))
    }

    @Test
    fun junkOrAnEndlessPrologIsRefused() {
        assertFalse(XmlGuard.safe(ByteArray(0)))
        assertFalse(XmlGuard.safe("hello <gpx/>".toByteArray()))
        assertFalse(XmlGuard.safe("<!-- never closed <gpx/>".toByteArray()))
        val longComment = "<!--" + "x".repeat(XmlGuard.MAX_PROLOG) + "--><gpx/>"
        assertFalse(XmlGuard.safe(longComment.toByteArray()))
        // UTF-32 is not read: refused rather than guessed.
        assertFalse(XmlGuard.safe(gpx.toByteArray(charset("UTF-32LE"))))
    }

    @Test
    fun bothReadersRefuseTheEntityFile() {
        assertTrue(TrackParser.parse(laughs.toByteArray(), 1) { "" }.isEmpty())
        assertNull(PlacesExchange.parseGpx(laughs.toByteArray()))
        assertNull(PlacesExchange.parse(laughs.toByteArray()))
    }

    @Test
    fun aTrackIsReadInTheEncodingItDeclares() {
        val latin1 = """<?xml version="1.0" encoding="ISO-8859-1"?>$gpx""".toByteArray(Charsets.ISO_8859_1)
        assertEquals("Été", TrackParser.parse(latin1, 1) { "" }.single().name)
        val utf16 = """<?xml version="1.0" encoding="UTF-16"?>$gpx""".toByteArray(Charsets.UTF_16)
        val track = TrackParser.parse(utf16, 1) { "" }.single()
        assertEquals("Été", track.name)
        assertEquals(2, track.points.size)
    }

    @Test
    fun theImportHandsOverTheBytesUntouched() {
        val latin1 = """<?xml version="1.0" encoding="ISO-8859-1"?>$gpx""".toByteArray(Charsets.ISO_8859_1)
        val read = TrackImport.readCapped(ByteArrayInputStream(latin1))!!
        assertTrue(read.contentEquals(latin1))
        assertNull(TrackImport.readCapped(ByteArrayInputStream(ByteArray(0))))
    }
}
