package org.orbitmaps.app.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

class SharedTextTest {
    private fun at(text: String, lat: Double, lon: Double, eps: Double = 1e-6, subject: String? = null): LinkTarget.Point {
        val r = SharedText.resolve(text, subject)
        val p = r as? LinkTarget.Point ?: run { fail("\"$text\" → $r, expected a point"); throw AssertionError() }
        assertEquals("lat for \"$text\"", lat, p.lat, eps)
        assertEquals("lon for \"$text\"", lon, p.lon, eps)
        return p
    }

    // ---- Coordinates in text ------------------------------------------------------

    @Test
    fun decimalPairs() {
        at("52.3731, 4.8922", 52.3731, 4.8922)
        at("52.3731,4.8922", 52.3731, 4.8922)
        at("-23.5505, -46.6333", -23.5505, -46.6333)
        at("Meet me at 28.6139, 77.2090 tomorrow", 28.6139, 77.2090)
        at("52.37310 4.89220", 52.3731, 4.8922)
        at("lat 35.6812; lon 139.7671", 35.6812, 139.7671)
    }

    @Test
    fun hemispheres() {
        at("19.4326° N, 99.1332° W", 19.4326, -99.1332)
        at("1.2921° S, 36.8219° E", -1.2921, 36.8219)
        at("52.3731N 4.8922E", 52.3731, 4.8922)
        at("N 52.3731 E 4.8922", 52.3731, 4.8922)
        at("S1.2921 E36.8219", -1.2921, 36.8219)
        at("23.5505 S, 46.6333 W", -23.5505, -46.6333)
        // Longitude first, but the letters say which is which.
        at("4.8922° E, 52.3731° N", 52.3731, 4.8922)
    }

    @Test
    fun degreesMinutesSeconds() {
        at("52°22'23.2\"N 4°53'32.0\"E", 52.373111, 4.892222, 1e-5)
        at("28°36′50″N 77°12′32″E", 28.613889, 77.208889, 1e-5)
        at("N 52° 22.386' E 4° 53.532'", 52.3731, 4.8922, 1e-5)
        at("S 23° 33.030' W 46° 37.998'", -23.5505, -46.6333, 1e-5)
        at("35°40'52.3\"N, 139°46'01.6\"E", 35.681194, 139.767111, 1e-5)
    }

    @Test
    fun notCoordinates() {
        assertNull(CoordinateText.find("The bill was 12.5, plus 3.2 tip"))
        assertNull(CoordinateText.find("Call 020 555 1234"))
        assertNull(CoordinateText.find("Version 1.2.3, build 4.5.6"))
        assertNull(CoordinateText.find("95.1234, 10.1234")) // latitude out of range
        assertNull(CoordinateText.find("52.3731, 190.1234"))
        assertNull(CoordinateText.find("52°75'N 4°53'E")) // 75 minutes
        assertNull(CoordinateText.find("Sector 18 Noida"))
    }

    @Test
    fun timesAndPricesAreNotPositions() {
        for (text in listOf(
            "Meet at 12.30, 5.45 pm",
            "Total: 10.50, 20.75 EUR",
            "Prices 1.99; 2.49 and 3.25",
            "Score 21.5, 18.25",
            "Train 8.15, 9.45 from platform 2",
            "0.0000, 0.0000",
        )) {
            val r = SharedText.resolve(text)
            assertTrue("\"$text\" → $r must not be a position", r !is LinkTarget.Point)
            assertNull("\"$text\"", SharedText.findCoordinates(text))
        }
    }

    @Test
    fun bareDecimalsNeedContextOrPrecision() {
        // Four decimals or more on both numbers: a position (about 10 m).
        at("52.3731, 4.8922", 52.3731, 4.8922)
        // Fewer decimals with a coordinate-like context: a label, degrees, hemispheres, a map link.
        at("lat 52.37, lon 4.89", 52.37, 4.89)
        at("GPS: 52.37, 4.89", 52.37, 4.89)
        at("Coordinates 28.61, 77.21", 28.61, 77.21)
        at("52.37° N, 4.89° E", 52.37, 4.89)
        at("52.37N 4.89E", 52.37, 4.89)
        at("Here 52.37, 4.89 https://maps.app.goo.gl/AbCdEf123", 52.37, 4.89)
        // Without context, three decimals are not enough.
        assertTrue(SharedText.resolve("52.373, 4.892") !is LinkTarget.Point)
        // A time first, then a real position: the position is found.
        val p = at("Meet at 12.30, 5.45 pm at 52.3731, 4.8922", 52.3731, 4.8922)
        assertNotNull(p)
    }

    @Test
    fun longSharedTextIsCapped() {
        val tail = "\n52.3731, 4.8922"
        // A position past the first 8 KB is not read (a forwarded article is not a place).
        val long = "x ".repeat(SharedText.MAX_TEXT) + tail
        assertTrue(SharedText.resolve(long) !is LinkTarget.Point)
        // Within the cap it is.
        at("Notes\n" + "word ".repeat(1_000) + tail, 52.3731, 4.8922)
        assertEquals(SharedText.MAX_TEXT, SharedText.cap("a".repeat(100_000))!!.length)
        // A surrogate pair at the cut is not split.
        val emoji = "a".repeat(SharedText.MAX_TEXT - 1) + "😀" + "b"
        val capped = SharedText.cap(emoji)!!
        assertEquals(SharedText.MAX_TEXT - 1, capped.length)
        assertNull(SharedText.cap(null))
    }

    @Test
    fun directionsLinkSearchesNearItsMapView() {
        val url = "https://www.google.com/maps/dir/Amsterdam+Centraal/Rijksmuseum/@52.3676,4.8897,14z/data=!3m1!4b1"
        val r = SharedText.open(url, null, null, null) as LinkTarget.Search
        assertEquals("Rijksmuseum", r.query)
        assertEquals(52.3676, r.near!!.lat, 1e-9)
        assertEquals(4.8897, r.near!!.lon, 1e-9)
        // Shared as text too, and with an encoded comma.
        val shared = SharedText.resolve("Route: https://maps.google.co.in/maps/dir/India+Gate/Qutub+Minar/@28.5900%2C77.2100,13z") as LinkTarget.Search
        assertEquals("Qutub Minar", shared.query)
        assertEquals(28.59, shared.near!!.lat, 1e-9)
        // No view in the link: no position made up.
        assertNull((SharedText.open("https://www.google.com/maps/dir/A/Dam+Square", null, null, null) as LinkTarget.Search).near)
        // Not a directions link: untouched.
        assertNull(SharedText.directionsView("https://www.google.com/maps/@52.36,4.8852,17z"))
        assertNull(SharedText.directionsView("https://example.com/maps/dir/a/b/@52.36,4.88,17z"))
    }

    // ---- Links in text -------------------------------------------------------------

    @Test
    fun chatMessagesWithLinks() {
        at("My location: https://maps.google.com/?q=52.3731,4.8922", 52.3731, 4.8922)
        at("https://maps.google.com/maps?q=28.6139%2C77.2090&z=17&hl=en", 28.6139, 77.2090)
        at("Here (https://www.openstreetmap.org/?mlat=52.3731&mlon=4.8922#map=17/52.3731/4.8922).", 52.3731, 4.8922)
        val geo = at("geo:0,0?q=52.3731,4.8922(Dam Square)", 52.3731, 4.8922)
        // A space in an unencoded label ends the link; the rest is read as the label line.
        assertNotNull(geo.label)
        val labelled = at("geo:0,0?q=52.3731,4.8922(Dam%20Square)", 52.3731, 4.8922)
        assertEquals("Dam Square", labelled.label)
    }

    @Test
    fun nameAndLinkFromAMapApp() {
        val p = at("Rijksmuseum\nMuseumstraat 1, 1071 XX Amsterdam\nhttps://www.google.com/maps/@52.36,4.8852,17z", 52.36, 4.8852)
        assertEquals("Rijksmuseum", p.label)
        val organic = at("Dam Square\nom://map?ll=52.3731,4.8922", 52.3731, 4.8922)
        assertEquals("Dam Square", organic.label)
    }

    @Test
    fun shortLinkFallsBackToTheNameOffline() {
        val r = SharedText.resolve("Rijksmuseum\nMuseumstraat 1, 1071 XX Amsterdam\nhttps://maps.app.goo.gl/AbCdEf123")
        assertTrue(r is LinkTarget.Search)
        r as LinkTarget.Search
        assertEquals("Rijksmuseum", r.query)
        assertNotNull(r.note)
        // Only the link and nothing else: say it cannot be read.
        val bare = SharedText.resolve("https://maps.app.goo.gl/AbCdEf123")
        assertEquals(MapLinks.SHORT_LINK, (bare as LinkTarget.Unresolved).reason)
        // The subject line (Google Maps puts the place name there) is used too.
        val withSubject = SharedText.resolve("https://maps.app.goo.gl/AbCdEf123", subject = "India Gate")
        assertEquals("India Gate", (withSubject as LinkTarget.Search).query)
    }

    @Test
    fun searchLinkAndPlainNames() {
        assertEquals("Dam Square", (SharedText.resolve("https://maps.google.com/?q=Dam+Square") as LinkTarget.Search).query)
        assertEquals("Connaught Place", (SharedText.resolve("Connaught Place") as LinkTarget.Search).query)
        assertEquals("Museumstraat 1", (SharedText.resolve("Museumstraat 1\n1071 XX Amsterdam") as LinkTarget.Search).query)
        // A long text without anything map-like is not a place.
        assertNull(SharedText.resolve("x".repeat(300)))
        assertNull(SharedText.resolve("   "))
        assertNull(SharedText.resolve(null))
        // A web page that is not a map.
        assertNull(SharedText.resolve("Look at this https://example.com/article"))
    }

    @Test
    fun plusCodesInText() {
        at("8FVC9G8F+6X", 47.3655625, 8.5249375)
        val p = at("Office: 7JWVJ6G2+QJ New Delhi", 28.627, 77.2015, 2e-4)
        assertEquals("Office: New Delhi", p.label)
        at("9f469vfr+6v", 52.3731, 4.8922, 2e-4) // lower case as typed
        val short = SharedText.resolve("9G8F+6X Zurich", reference = LngLat(8.54, 47.37)) as LinkTarget.Point
        assertEquals(47.3656, short.lat, 1e-3)
        assertEquals(MapLinks.NEEDS_REFERENCE, (SharedText.resolve("9G8F+6X Zurich") as LinkTarget.Unresolved).reason)
        // Short code against a map centre a few km away (Amsterdam Zuid); the town name is only a label.
        val ams = SharedText.resolve("9VFR+6V Amsterdam", reference = LngLat(4.87, 52.34)) as LinkTarget.Point
        assertEquals(52.3731, ams.lat, 2e-4)
        assertEquals(4.8922, ams.lon, 2e-4)
        assertEquals("Amsterdam", ams.label)
        // Delhi NCR, southern hemisphere and western longitudes.
        for ((lat, lon) in listOf(28.6129 to 77.2295, -23.5505 to -46.6333, 19.4326 to -99.1332, -1.2921 to 36.8219)) {
            val full = PlusCode.decode(plusCodeOf(lat, lon))!!
            assertEquals(lat, full.lat, 2e-4)
            assertEquals(lon, full.lon, 2e-4)
            val short = plusCodeOf(lat, lon).substring(4)
            val back = PlusCode.recover(short, lat + 0.2, lon - 0.2)!!
            assertEquals(lat, back.lat, 2e-4)
            assertEquals(lon, back.lon, 2e-4)
        }
    }

    /** A 10-digit plus code, encoded independently of the decoder under test. */
    private fun plusCodeOf(lat0: Double, lon0: Double): String {
        val a = "23456789CFGHJMPQRVWX"
        var lat = lat0 + 90
        var lon = lon0 + 180
        val sb = StringBuilder()
        for (r in listOf(20.0, 1.0, 0.05, 0.0025, 0.000125)) {
            val y = kotlin.math.floor(lat / r).toInt()
            val x = kotlin.math.floor(lon / r).toInt()
            sb.append(a[y]).append(a[x])
            lat -= y * r
            lon -= x * r
        }
        return sb.insert(8, '+').toString()
    }

    @Test
    fun trailingPunctuationIsNotPartOfTheLink() {
        at("See https://osmand.net/go?lat=52.3731&lon=4.8922&z=16.", 52.3731, 4.8922)
        at("(geo:52.3731,4.8922)", 52.3731, 4.8922)
        at("geo:0,0?q=52.3731,4.8922(Dam)!", 52.3731, 4.8922)
    }
}
