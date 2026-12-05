package org.orbitmaps.app.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

/** Link and text edge cases from the emulator user test (report F11 to F13). */
class UserTestLinkFixesTest {
    private fun reason(link: String): String? = (MapLinks.parse(link) as? LinkTarget.Unresolved)?.reason

    private fun point(target: LinkTarget?): LinkTarget.Point {
        assertTrue("$target", target is LinkTarget.Point)
        return target as LinkTarget.Point
    }

    // ---- Out of range ---------------------------------------------------------------

    @Test
    fun outOfRangeCoordinatesSaySo() {
        for (link in listOf("geo:95,200", "geo:-91,0", "geo:52.3731,181", "https://maps.google.com/?ll=95,200", "https://www.google.com/maps?q=95,200")) {
            assertEquals(link, MapLinks.OUT_OF_RANGE, reason(link))
        }
        // A link with no numbers at all still says it has no position.
        assertEquals(MapLinks.NO_POSITION, reason("geo:"))
        assertEquals(MapLinks.NO_POSITION, reason("https://www.google.com/maps"))
        assertEquals(MapLinks.NO_POSITION, reason("geo:abc,def"))
    }

    // ---- Broken escapes are not names ----------------------------------------------------

    @Test
    fun aBrokenEscapeIsNotAPlaceName() {
        val p = point(MapLinks.parse("https://www.google.com/maps/place/%ZZ/@52.3,4.9,15z"))
        assertNull(p.label)
        assertEquals(52.3, p.lat, 1e-9)
        // Broken UTF-8 in a geo: query is not searched as "�".
        assertEquals(MapLinks.NO_POSITION, reason("geo:0,0?q=%E0%A5"))
        // Cleanly encoded names still read.
        assertEquals("Café Zürich & Bar", point(MapLinks.parse("https://www.google.com/maps/place/Caf%C3%A9+Z%C3%BCrich+%26+Bar/@47.37,8.54,17z")).label)
        assertEquals("100% Coffee", (MapLinks.parse("geo:0,0?q=100%25+Coffee") as LinkTarget.Search).query)
    }

    @Test
    fun decodeOrNullRefusesOnlyBrokenInput() {
        assertNull(UrlText.decodeOrNull("%ZZ", plusIsSpace = false))
        assertNull(UrlText.decodeOrNull("50% off", plusIsSpace = false))
        assertNull(UrlText.decodeOrNull("trailing %", plusIsSpace = false))
        assertNull(UrlText.decodeOrNull("%E0%A5", plusIsSpace = false))
        assertEquals("100% sure", UrlText.decodeOrNull("100%25%20sure", plusIsSpace = false))
        assertEquals("a b", UrlText.decodeOrNull("a+b", plusIsSpace = true))
        assertEquals("🍕", UrlText.decodeOrNull("%F0%9F%8D%95", plusIsSpace = false))
    }

    // ---- 0,0 -------------------------------------------------------------------------------

    @Test
    fun zeroZeroIsNoPositionInEveryLink() {
        for (link in listOf("geo:0,0", "geo:0,0?q=0,0", "https://www.google.com/maps?q=0,0", "https://maps.google.com/?q=0,0", "google.navigation:q=0,0")) {
            assertEquals(link, MapLinks.NO_POSITION, reason(link))
        }
        // 0,0 as the geo: placeholder with a real query still works.
        assertEquals("Vondelpark", (MapLinks.parse("geo:0,0?q=Vondelpark") as LinkTarget.Search).query)
    }

    // ---- Decimal commas ----------------------------------------------------------------------

    @Test
    fun decimalCommasWhereUnambiguous() {
        for (text in listOf("52,3731 4,8922", "52,3731; 4,8922", "52,3731;4,8922", "52,3731, 4,8922", "Here: 52,3731 4,8922")) {
            val p = CoordinateText.find(text)
            assertNotNull(text, p)
            assertEquals(text, 52.3731, p!!.lat, 1e-9)
            assertEquals(text, 4.8922, p.lon, 1e-9)
            val shared = point(SharedText.resolve(text))
            assertEquals(text, 52.3731, shared.lat, 1e-9)
        }
        for (link in listOf("geo:52,3731,4,8922", "https://www.google.com/maps?q=52,3731,4,8922", "geo:0,0?q=52,3731 4,8922")) {
            val p = point(MapLinks.parse(link))
            assertEquals(link, 52.3731, p.lat, 1e-9)
            assertEquals(link, 4.8922, p.lon, 1e-9)
        }
        // Not a position: one number, a number in thousands groups, short decimals with only a space.
        for (text in listOf("52,4", "52,373 4,892", "1,250 2,500", "Total 12,50 13,25", "€ 12,5050 13,2525")) {
            assertNull(text, CoordinateText.find(text))
        }
        // A geo: URI with whole degrees and an altitude is still read the standard way.
        val alt = point(MapLinks.parse("geo:52,4,10"))
        assertEquals(52.0, alt.lat, 1e-9)
        assertEquals(4.0, alt.lon, 1e-9)
    }

    // ---- Labels ---------------------------------------------------------------------------------

    @Test
    fun aSentenceAroundCoordinatesIsNotTheirName() {
        assertNull(point(SharedText.resolve("Meet me at 52.3731, 4.8922 tonight")).label)
        // Another line can still name it.
        assertEquals("Dam Square", point(SharedText.resolve("Meet me at 52.3731, 4.8922 tonight\nDam Square")).label)
        // A name before or after the coordinates, or before a colon, stays.
        assertEquals("Dam Square", point(SharedText.resolve("Dam Square 52.3731, 4.8922")).label)
        assertEquals("Dam Square", point(SharedText.resolve("52.3731, 4.8922 Dam Square")).label)
        assertEquals("Office: New Delhi", point(SharedText.resolve("Office: 28.6139, 77.2090 New Delhi")).label)
        // The subject stands in when the text has no name.
        assertEquals("Party", point(SharedText.resolve("Meet me at 52.3731, 4.8922 tonight", subject = "Party")).label)
    }

    // ---- The search box -----------------------------------------------------------------------

    private val zuid = LngLat(4.87, 52.34)

    @Test
    fun theSearchBoxReadsWhatSharingReads() {
        for (text in listOf(
            "52.3731, 4.8922",
            "52.3731 4.8922",
            "52°22'23\"N 4°53'32\"E",
            "N 52.3731 E 4.8922",
            "geo:52.3731,4.8922",
            "9F469VFR+6V",
            "9VFR+6V Amsterdam",
            "52,3731 4,8922",
            "https://www.google.com/maps/@52.3731,4.8922,14z",
        )) {
            val p = point(SearchBoxInput.read(text, zuid))
            assertEquals(text, 52.373, p.lat, 2e-3)
            assertEquals(text, 4.892, p.lon, 2e-3)
        }
        val short = point(SearchBoxInput.read("52.37, 4.89", zuid))
        assertEquals(52.37, short.lat, 1e-9)
        assertEquals(4.89, short.lon, 1e-9)
    }

    @Test
    fun theSearchBoxLeavesNamesAndNumbersToTheSearch() {
        for (text in listOf("Vondelpark", "Rijks", "Sector 29", "221B Baker Street", "52 4", "12, 34", "H-34 Sector 29", "C++", "0.0, 0.0", "", "ab")) {
            assertNull(text, SearchBoxInput.read(text, zuid))
        }
    }

    @Test
    fun aLinkThatNamesAPlaceSearchesTheName() {
        val s = SearchBoxInput.read("https://www.google.com/maps/place/Dam", zuid)
        assertTrue("$s", s is LinkTarget.Search)
        assertEquals("Dam", (s as LinkTarget.Search).query)
        assertEquals("Vondelpark", (SearchBoxInput.read("geo:0,0?q=Vondelpark", zuid) as LinkTarget.Search).query)
    }

    @Test
    fun anUnreadableLinkSaysWhy() {
        assertEquals(MapLinks.OUT_OF_RANGE, SearchBoxInput.note("geo:95,200"))
        assertEquals(MapLinks.NEEDS_REFERENCE, SearchBoxInput.note("9VFR+6V Amsterdam"))
        assertNull(SearchBoxInput.note("Vondelpark"))
        assertNull(SearchBoxInput.note("52.3731, 4.8922"))
    }

    @Test
    fun theResultRowNamesWhatWasTyped() {
        val typed = "52.3731, 4.8922"
        val hit = SearchBoxInput.hit(point(SearchBoxInput.read(typed, zuid)), typed, null)
        assertEquals("52.37310, 4.89220", hit.name)
        assertEquals(SearchBoxInput.KIND_COORDINATES, hit.kind)
        assertTrue(hit.distanceM.isNaN())
        val code = SearchBoxInput.hit(point(SearchBoxInput.read("9f469vfr+6v", zuid)), "9f469vfr+6v", zuid)
        assertEquals("9F469VFR+6V", code.name)
        assertEquals(SearchBoxInput.KIND_PLUS_CODE, code.kind)
        assertTrue(code.distanceM > 3_000 && code.distanceM < 5_000)
        val link = "https://www.google.com/maps/place/Vondelpark/@52.3579946,4.8686484,15z"
        val named = SearchBoxInput.hit(point(SearchBoxInput.read(link, zuid)), link, zuid)
        assertEquals("Vondelpark", named.name)
        assertEquals(SearchBoxInput.KIND_MAP_LINK, named.kind)
        // The list and the place card have words for these kinds.
        for (k in listOf(SearchBoxInput.KIND_COORDINATES, SearchBoxInput.KIND_PLUS_CODE, SearchBoxInput.KIND_MAP_LINK)) {
            assertNotNull(k, org.orbitmaps.app.search.PlaceIndex.KIND_LABEL[k])
        }
    }
}
