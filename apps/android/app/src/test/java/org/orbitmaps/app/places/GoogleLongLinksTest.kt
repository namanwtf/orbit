package org.orbitmaps.app.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Long Google Maps links as short links resolve to, and the API link forms, read offline. */
class GoogleLongLinksTest {
    private fun point(url: String): LinkTarget.Point = MapLinks.parse(url) as? LinkTarget.Point ?: throw AssertionError("$url → ${MapLinks.parse(url)}")

    @Test
    fun placeLinkWithDataBlock() {
        val p = point("https://www.google.com/maps/place/India+Gate/@28.612912,77.2295097,17z/data=!3m1!4b1!4m6!3m5!1s0x390ce2daa9eb4d0b:0x717971125923e5d!8m2!3d28.6129121!4d77.2295097")
        // The pin (!3d!4d) wins over the view centre.
        assertEquals(28.6129121, p.lat, 1e-9)
        assertEquals(77.2295097, p.lon, 1e-9)
        assertEquals("India Gate", p.label)
        assertEquals(17.0, p.zoom!!, 0.0)
    }

    @Test
    fun trackingParametersAreIgnored() {
        val p = point("https://www.google.com/maps/place/Eiffel+Tower/@48.8583701,2.2944813,17z/data=!3m1!4b1!4m6!3m5!1s0x47e66e2964e34e2d:0x8ddca9ee380ef7e0!8m2!3d48.8583701!4d2.2944813!16zL20vMDJqODE?entry=ttu&g_ep=EgoyMDI0MTExMC4wIKXMDSoASAFQAw%3D%3D")
        assertEquals(48.8583701, p.lat, 1e-9)
        assertEquals("Eiffel Tower", p.label)
    }

    @Test
    fun queryWithCoordinates() {
        val p = point("https://maps.google.com/?q=28.61,77.22")
        assertEquals(28.61, p.lat, 1e-9)
        assertEquals(77.22, p.lon, 1e-9)
        val q = point("https://www.google.com/maps?q=28.6129,77.2295&z=15")
        assertEquals(15.0, q.zoom!!, 0.0)
    }

    @Test
    fun apiSearchLinks() {
        val p = point("https://www.google.com/maps/search/?api=1&query=28.6129%2C77.2295")
        assertEquals(28.6129, p.lat, 1e-9)
        assertEquals(77.2295, p.lon, 1e-9)
        val s = MapLinks.parse("https://www.google.com/maps/search/?api=1&query=Rijksmuseum%20Amsterdam&query_place_id=ChIJ5Zq") as LinkTarget.Search
        assertEquals("Rijksmuseum Amsterdam", s.query)
    }

    @Test
    fun apiDirectionsLinks() {
        val p = point("https://www.google.com/maps/dir/?api=1&destination=28.6129,77.2295&travelmode=driving")
        assertEquals(77.2295, p.lon, 1e-9)
        val s = MapLinks.parse("https://www.google.com/maps/dir/?api=1&origin=Paris&destination=Eiffel+Tower") as LinkTarget.Search
        assertEquals("Eiffel Tower", s.query)
    }

    @Test
    fun apiMapAndPanoramaLinks() {
        val m = point("https://www.google.com/maps/@?api=1&map_action=map&center=28.6129,77.2295&zoom=14")
        assertEquals(28.6129, m.lat, 1e-9)
        assertEquals(14.0, m.zoom!!, 0.0)
        val v = point("https://www.google.com/maps/@?api=1&map_action=pano&viewpoint=48.8584,2.2945")
        assertEquals(2.2945, v.lon, 1e-9)
    }

    @Test
    fun placeIdAndIdOnlyLinksHaveNoPosition() {
        assertTrue(MapLinks.parse("https://www.google.com/maps/place/?q=place_id:ChIJLU7jZClu5kcR4PcOOO6p3I0") is LinkTarget.Unresolved)
        assertTrue(MapLinks.parse("https://maps.google.com/?cid=12345678901234567890") is LinkTarget.Unresolved)
        assertTrue(MapLinks.parse("https://www.google.com/maps?ftid=0x3bae1:0x9f") is LinkTarget.Unresolved)
    }

    @Test
    fun sharedTextWithAnIdOnlyLinkFallsBackToTheName() {
        val r = SharedText.resolve("Blue Bottle Coffee\nhttps://maps.google.com/?cid=12345678901234567890") as LinkTarget.Search
        assertEquals("Blue Bottle Coffee", r.query)
    }

    @Test
    fun dirLinkTakesTheLastStop() {
        val s = MapLinks.parse("https://www.google.com/maps/dir/Connaught+Place/India+Gate/@28.62,77.22,14z") as LinkTarget.Search
        assertEquals("India Gate", s.query)
    }
}
