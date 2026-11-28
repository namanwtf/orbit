package org.orbitmaps.app.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

class MapLinksTest {
    private fun point(link: String, ref: LngLat? = null): LinkTarget.Point {
        val r = MapLinks.parse(link, ref)
        return r as? LinkTarget.Point ?: run { fail("$link → $r, expected a point"); throw AssertionError() }
    }

    private fun search(link: String): LinkTarget.Search {
        val r = MapLinks.parse(link)
        return r as? LinkTarget.Search ?: run { fail("$link → $r, expected a search"); throw AssertionError() }
    }

    private fun unresolved(link: String): LinkTarget.Unresolved {
        val r = MapLinks.parse(link)
        return r as? LinkTarget.Unresolved ?: run { fail("$link → $r, expected unresolved"); throw AssertionError() }
    }

    private fun assertAt(p: LinkTarget.Point, lat: Double, lon: Double, eps: Double = 1e-6) {
        assertEquals("lat of $p", lat, p.lat, eps)
        assertEquals("lon of $p", lon, p.lon, eps)
    }

    // ---- geo: ---------------------------------------------------------------------

    @Test
    fun geoPlainCoordinates() {
        assertAt(point("geo:52.3731,4.8922"), 52.3731, 4.8922)
        assertAt(point("GEO:52.3731,4.8922"), 52.3731, 4.8922)
        assertAt(point("geo:-23.5505,-46.6333"), -23.5505, -46.6333)
        assertAt(point("geo:28.6139,77.2090,215"), 28.6139, 77.2090) // with altitude
        assertAt(point("geo:52.3731,4.8922;u=35"), 52.3731, 4.8922) // RFC 5870 uncertainty
        assertAt(point("geo:52.3731,4.8922;crs=wgs84;u=10"), 52.3731, 4.8922)
        assertAt(point("geo://52.3731,4.8922"), 52.3731, 4.8922)
        assertAt(point("  geo:52.3731, 4.8922  "), 52.3731, 4.8922)
        assertAt(point("<geo:35.6812,139.7671>"), 35.6812, 139.7671)
    }

    @Test
    fun geoZoom() {
        val p = point("geo:52.3731,4.8922?z=15")
        assertAt(p, 52.3731, 4.8922)
        assertEquals(15.0, p.zoom!!, 0.0)
        assertNull(point("geo:52.3731,4.8922?z=99").zoom)
    }

    @Test
    fun geoQueryWithLabel() {
        val p = point("geo:0,0?q=52.3731,4.8922(Dam%20Square)")
        assertAt(p, 52.3731, 4.8922)
        assertEquals("Dam Square", p.label)
        assertEquals("Dam Square", point("geo:0,0?q=52.3731,4.8922(Dam+Square)").label)
        assertEquals("Dam Square", point("geo:0,0?q=52.3731,4.8922 (Dam Square)").label)
        assertEquals("Dam Square", point("geo:0,0?q=52.3731%2C4.8922%28Dam%20Square%29").label)
        // Both a view and a pin: the pin in q wins.
        assertAt(point("geo:52.0,4.0?q=52.3731,4.8922(Pin)&z=12"), 52.3731, 4.8922)
        assertAt(point("geo:0,0?q=+52.3731,+4.8922"), 52.3731, 4.8922)
        assertAt(point("geo:0,0?q=loc:52.3731,4.8922"), 52.3731, 4.8922)
        // Non-Latin labels survive percent-encoding.
        assertEquals("इंडिया गेट", point("geo:0,0?q=28.6129,77.2295(%E0%A4%87%E0%A4%82%E0%A4%A1%E0%A4%BF%E0%A4%AF%E0%A4%BE%20%E0%A4%97%E0%A5%87%E0%A4%9F)").label)
        assertEquals("東京駅", point("geo:35.6812,139.7671?q=35.6812,139.7671(東京駅)").label)
    }

    @Test
    fun geoLabelInPath() {
        val p = point("geo:52.3731,4.8922(Dam)")
        assertAt(p, 52.3731, 4.8922)
        assertEquals("Dam", p.label)
    }

    @Test
    fun geoSearch() {
        val s = search("geo:0,0?q=Dam+Square,+Amsterdam")
        assertEquals("Dam Square, Amsterdam", s.query)
        assertNull(s.near)
        assertEquals("1600 Amphitheatre Parkway, Mountain View", search("geo:0,0?q=1600%20Amphitheatre%20Parkway%2C%20Mountain%20View").query)
        val near = search("geo:52.37,4.89?q=coffee")
        assertEquals("coffee", near.query)
        assertEquals(LngLat(4.89, 52.37), near.near)
        assertEquals("India Gate", search("geo:0,0?q=India%20Gate&z=14").query)
    }

    @Test
    fun geoWithoutPosition() {
        unresolved("geo:0,0")
        unresolved("geo:0,0?z=10")
        unresolved("geo:")
        unresolved("geo:abc,def")
        unresolved("geo:91.0,10.0") // out of range
        unresolved("geo:10.0,181.0")
    }

    @Test
    fun geoPlusCode() {
        val p = point("geo:0,0?q=8FVC9G8F%2B6X")
        assertAt(p, 47.3655625, 8.5249375)
        // An unescaped '+' in the query still reads as a plus code.
        assertAt(point("geo:0,0?q=8FVC9G8F+6X"), 47.3655625, 8.5249375)
    }

    // ---- google.navigation: --------------------------------------------------------

    @Test
    fun googleNavigation() {
        assertAt(point("google.navigation:q=52.3731,4.8922"), 52.3731, 4.8922)
        assertAt(point("google.navigation:q=52.3731,4.8922&mode=d"), 52.3731, 4.8922)
        assertAt(point("google.navigation:ll=28.6139,77.2090&title=Home"), 28.6139, 77.2090)
        assertEquals("Home", point("google.navigation:ll=28.6139,77.2090&title=Home").label)
        assertAt(point("google.navigation://?q=19.4326,-99.1332"), 19.4326, -99.1332)
        assertEquals("Connaught Place, New Delhi", search("google.navigation:q=Connaught+Place,+New+Delhi&mode=d").query)
        unresolved("google.navigation:mode=d")
    }

    // ---- Google Maps web links -------------------------------------------------------

    @Test
    fun googleView() {
        val p = point("https://www.google.com/maps/@52.3731,4.8922,15z")
        assertAt(p, 52.3731, 4.8922)
        assertEquals(15.0, p.zoom!!, 0.0)
        assertAt(point("https://www.google.co.in/maps/@28.6139,77.209,12.5z?entry=ttu"), 28.6139, 77.209)
        assertAt(point("https://google.com/maps/@-1.2921,36.8219,14z"), -1.2921, 36.8219)
    }

    @Test
    fun googlePlaceUsesThePinNotTheView() {
        val link = "https://www.google.com/maps/place/Rijksmuseum/@52.3599976,4.8830000,17z/data=!3m1!4b1!4m6!3m5!1s0x47c609eec1bb16e5:0xd54373ae6a408585!8m2!3d52.3599976!4d4.8852188!16zL20vMDZ4ZDE?entry=ttu"
        val p = point(link)
        assertAt(p, 52.3599976, 4.8852188)
        assertEquals("Rijksmuseum", p.label)
        assertEquals("Dam Square", point("https://www.google.nl/maps/place/Dam+Square/@52.373,4.893,17z").label)
    }

    @Test
    fun googleQueryParameters() {
        assertAt(point("https://maps.google.com/?q=52.3731,4.8922"), 52.3731, 4.8922)
        assertAt(point("https://maps.google.com/maps?q=52.3731,4.8922&ll=52.3731,4.8922&z=16"), 52.3731, 4.8922)
        assertAt(point("https://maps.google.com/maps?q=loc:-23.5505,-46.6333"), -23.5505, -46.6333)
        assertAt(point("https://www.google.com/maps/search/?api=1&query=52.3731%2C4.8922"), 52.3731, 4.8922)
        assertAt(point("https://www.google.com/maps/dir/?api=1&destination=35.6812,139.7671&travelmode=driving"), 35.6812, 139.7671)
        assertAt(point("https://maps.google.com/maps?daddr=19.4326,-99.1332"), 19.4326, -99.1332)
        assertAt(point("https://www.google.com/maps?ll=52.3731,4.8922&z=15"), 52.3731, 4.8922)
        assertAt(point("https://www.google.com/maps/@?api=1&map_action=map&center=52.3731,4.8922&zoom=15"), 52.3731, 4.8922)
        assertEquals("Mall", point("https://maps.google.com/?q=28.5672,77.3211(Mall)").label)
    }

    @Test
    fun googleSearches() {
        assertEquals("Dam Square", search("https://maps.google.com/?q=Dam+Square").query)
        assertEquals("India Gate New Delhi", search("https://www.google.com/maps/search/?api=1&query=India%20Gate%20New%20Delhi").query)
        val s = search("https://www.google.com/maps/search/coffee/@52.3731,4.8922,15z")
        assertEquals("coffee", s.query)
        assertEquals(LngLat(4.8922, 52.3731), s.near)
        assertEquals("Rijksmuseum", search("https://www.google.com/maps/place/Rijksmuseum").query)
        assertEquals("Rijksmuseum", search("https://www.google.com/maps/dir/Amsterdam+Centraal/Rijksmuseum/").query)
        assertAt(point("https://www.google.com/maps/dir/52.3791,4.9003/52.36,4.8852/@52.37,4.89,14z"), 52.36, 4.8852)
    }

    @Test
    fun googleShortLinksAreNotFetched() {
        assertEquals(MapLinks.SHORT_LINK, unresolved("https://maps.app.goo.gl/X1y2Z3abcDEF").reason)
        assertEquals(MapLinks.SHORT_LINK, unresolved("https://goo.gl/maps/abcdEFGH").reason)
        assertEquals(MapLinks.SHORT_LINK, unresolved("https://g.co/kgs/abc123").reason)
    }

    @Test
    fun notGoogleMaps() {
        assertNull(MapLinks.parse("https://www.google.com/search?q=52.37,4.89"))
        assertNull(MapLinks.parse("https://evilgoogle.com/maps/@52.37,4.89,15z"))
        assertNull(MapLinks.parse("https://google.example.com/maps/@52.37,4.89,15z"))
        assertNull(MapLinks.parse("https://example.com/?q=52.37,4.89"))
        assertNull(MapLinks.parse("mailto:someone@example.com"))
        assertNull(MapLinks.parse("just text"))
        assertNull(MapLinks.parse(""))
    }

    // ---- OpenStreetMap ------------------------------------------------------------------

    @Test
    fun openStreetMap() {
        val v = point("https://www.openstreetmap.org/#map=15/52.3731/4.8922")
        assertAt(v, 52.3731, 4.8922)
        assertEquals(15.0, v.zoom!!, 0.0)
        assertAt(point("https://www.openstreetmap.org/#map=12/28.6139/77.2090&layers=C"), 28.6139, 77.2090)
        // The marker beats the view.
        assertAt(point("https://www.openstreetmap.org/?mlat=52.3731&mlon=4.8922#map=12/52.30/4.80"), 52.3731, 4.8922)
        assertAt(point("http://openstreetmap.org/?mlat=-1.2921&mlon=36.8219&zoom=15"), -1.2921, 36.8219)
        assertAt(point("https://www.openstreetmap.org/?lat=52.3731&lon=4.8922&zoom=15"), 52.3731, 4.8922)
        assertEquals("Dam Square", search("https://www.openstreetmap.org/search?query=Dam%20Square#map=15/52.37/4.89").query)
        assertAt(point("https://www.openstreetmap.org/directions?engine=fossgis_osrm_car&route=52.3791%2C4.9003%3B52.3600%2C4.8852#map=14/52.37/4.89"), 52.36, 4.8852)
        assertEquals(MapLinks.OSM_OBJECT, unresolved("https://www.openstreetmap.org/node/2725364473").reason)
        assertEquals(MapLinks.OSM_OBJECT, unresolved("https://www.openstreetmap.org/way/7405290#map=17/52.37/4.89").reason)
    }

    @Test
    fun osmShortLinks() {
        for ((lat, lon, z) in listOf(Triple(52.3731, 4.8922, 15), Triple(28.6139, 77.209, 12), Triple(-23.5505, -46.6333, 17), Triple(35.6812, 139.7671, 16), Triple(19.4326, -99.1332, 10))) {
            val code = OsmShortLink.encode(lat, lon, z)
            val v = OsmShortLink.decode(code)!!
            assertEquals(z, v.zoom)
            // A code is as precise as its zoom: a few metres at street zooms.
            val tol = 360.0 / Math.pow(2.0, z + 8.0) * 2
            assertEquals(lat, v.lat, tol)
            assertEquals(lon, v.lon, tol)
            val p = point("https://osm.org/go/$code?m=")
            assertEquals(lat, p.lat, tol)
            assertEquals(z.toDouble(), p.zoom!!, 0.0)
        }
        // Legacy '@' is the same digit as '~'.
        assertEquals(OsmShortLink.decode("0EEQjE~-"), OsmShortLink.decode("0EEQjE@-"))
        assertNull(OsmShortLink.decode("!!!"))
        assertNull(OsmShortLink.decode("0E-E"))
    }

    // ---- OsmAnd, Organic Maps, Apple, Waze ------------------------------------------------

    @Test
    fun osmand() {
        val p = point("https://osmand.net/go?lat=52.3731&lon=4.8922&z=16")
        assertAt(p, 52.3731, 4.8922)
        assertEquals(16.0, p.zoom!!, 0.0)
        assertAt(point("https://osmand.net/go.html?lat=28.6139&lon=77.209&z=14&name=India+Gate"), 28.6139, 77.209)
        assertEquals("India Gate", point("https://osmand.net/go.html?lat=28.6139&lon=77.209&z=14&name=India+Gate").label)
        assertAt(point("https://osmand.net/map?pin=52.3731,4.8922#16/52.30/4.80"), 52.3731, 4.8922)
        assertAt(point("https://osmand.net/map/?pin=52.3731%2C4.8922"), 52.3731, 4.8922)
        assertAt(point("https://osmand.net/map#16/-23.5505/-46.6333"), -23.5505, -46.6333)
        unresolved("https://osmand.net/map")
    }

    @Test
    fun organicMapsAppleWaze() {
        val om = point("om://map?ll=52.3731,4.8922&n=Dam%20Square")
        assertAt(om, 52.3731, 4.8922)
        assertEquals("Dam Square", om.label)
        assertEquals(MapLinks.ORGANIC_SHORT, unresolved("https://omaps.app/o4B4pYZsRs/Dam_Square").reason)
        val apple = point("https://maps.apple.com/?ll=35.6812,139.7671&q=Tokyo%20Station")
        assertAt(apple, 35.6812, 139.7671)
        assertEquals("Tokyo Station", apple.label)
        assertAt(point("https://maps.apple.com/?daddr=19.4326,-99.1332"), 19.4326, -99.1332)
        assertAt(point("https://maps.apple.com/?q=52.3731,4.8922"), 52.3731, 4.8922)
        assertEquals("Rijksmuseum", search("https://maps.apple.com/?q=Rijksmuseum").query)
        assertAt(point("https://waze.com/ul?ll=52.3731%2C4.8922&navigate=yes"), 52.3731, 4.8922)
        assertAt(point("https://www.waze.com/ul?ll=-1.2921,36.8219&navigate=yes&zoom=17"), -1.2921, 36.8219)
        // Waze's geohash links: u173zq4rkt is Dam Square.
        val wz = point("https://waze.com/ul/hu173zq4rkt")
        assertEquals(52.3731, wz.lat, 1e-4)
        assertEquals(4.8922, wz.lon, 1e-4)
        assertNull(Geohash.decode("u17a")) // 'a' is not a geohash digit
        assertEquals("Dam", search("https://www.waze.com/ul?q=Dam").query)
    }

    // ---- Plus codes ---------------------------------------------------------------------

    @Test
    fun plusCodes() {
        // Reference values from the Open Location Code test data.
        val a = PlusCode.decode("7FG49Q00+")!!
        assertEquals(20.375, a.lat, 1e-9)
        assertEquals(2.775, a.lon, 1e-9)
        val full = PlusCode.decode("9C3W9QCJ+2VX")!!
        val rec = PlusCode.recover("CJ+2VX", 51.3701125, -1.217765625)!!
        assertEquals(full.lat, rec.lat, 1e-9)
        assertEquals(full.lon, rec.lon, 1e-9)
        val rec4 = PlusCode.recover("9QCJ+2VX", 51.3701125, -1.217765625)!!
        assertEquals(full.lat, rec4.lat, 1e-9)
        assertEquals(full.lon, rec4.lon, 1e-9)
        assertTrue(PlusCode.isFull("8FVC9G8F+6X"))
        assertTrue(PlusCode.isShort("9G8F+6X"))
        assertTrue(!PlusCode.isFull("22+") && !PlusCode.isShort("22+"))
        assertNull(PlusCode.decode("ZZZZZZZZ+ZZ"))
        assertNull(PlusCode.decode("8FVC9G8F+6"))
        // A short code needs a reference: without one, the link says so.
        assertEquals(MapLinks.NEEDS_REFERENCE, (MapLinks.parse("geo:0,0?q=9G8F%2B6X%20Zurich") as LinkTarget.Unresolved).reason)
        val near = point("geo:0,0?q=9G8F%2B6X%20Zurich", ref = LngLat(8.54, 47.37))
        assertEquals(47.3656, near.lat, 1e-3)
        assertEquals(8.5248, near.lon, 1e-3)
        assertEquals("Zurich", near.label)
    }

    @Test
    fun lenientDecoding() {
        assertEquals("100% sure", UrlText.decode("100%25%20sure", plusIsSpace = false))
        assertEquals("50% off", UrlText.decode("50% off", plusIsSpace = false)) // malformed escape kept
        assertEquals("a b", UrlText.decode("a+b", plusIsSpace = true))
        assertEquals("a+b", UrlText.decode("a+b", plusIsSpace = false))
        assertEquals("trailing %", UrlText.decode("trailing %", plusIsSpace = false))
        assertEquals("%zz", UrlText.decode("%zz", plusIsSpace = false))
    }
}
