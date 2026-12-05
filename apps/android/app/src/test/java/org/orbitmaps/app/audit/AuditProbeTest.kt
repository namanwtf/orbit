package org.orbitmaps.app.audit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.places.CoordinateText
import org.orbitmaps.app.places.LinkTarget
import org.orbitmaps.app.places.MapLinks
import org.orbitmaps.app.places.UrlText
import org.orbitmaps.app.tracks.TrackParser

/** Probes found during the code audit; each documents the behaviour the audit report describes. */
class AuditProbeTest {
    /** A GPX with very deep element nesting must be refused or parsed, never throw (TrackParser says it never throws). */
    @Test
    fun deeplyNestedGpxDoesNotThrow() {
        val depth = 60_000
        val sb = StringBuilder("<gpx>")
        repeat(depth) { sb.append("<a>") }
        repeat(depth) { sb.append("</a>") }
        sb.append("</gpx>")
        val tracks = TrackParser.parse(sb.toString(), 0L) { "" }
        assertTrue(tracks.isEmpty())
    }

    /** Supplementary characters (emoji) in a percent-encoded link label survive decoding. */
    @Test
    fun emojiSurvivesUrlDecode() {
        assertEquals("Pizza 🍕 Place", UrlText.decode("Pizza%20🍕%20Place", plusIsSpace = false))
    }

    @Test
    fun emojiLabelInGeoLink() {
        val u = MapLinks.parse("geo:0,0?q=52.37,4.89(Pizza+🍕)") as? LinkTarget.Point
        assertEquals("Pizza 🍕", u?.label)
    }

    /** A list of prices in a shared message must not read as a position. */
    @Test
    fun pricesAreNotACoordinate() {
        assertNull(CoordinateText.find("Total 12.50, 13.25 EUR"))
    }
}
