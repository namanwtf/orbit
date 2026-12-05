package org.orbitmaps.app.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Emoji in links and prices in shared text. */
class LinkTextFixesTest {
    // ---- Characters outside the BMP survive decoding ------------------------------

    @Test
    fun emojiInARawLinkSurvivesDecoding() {
        assertEquals("Pizza 🍕 Place", UrlText.decode("Pizza%20🍕%20Place", plusIsSpace = false))
        assertEquals("Pizza 🍕 Place", UrlText.decode("Pizza+🍕+Place", plusIsSpace = true))
        assertEquals("🍕", UrlText.decode("🍕", plusIsSpace = true))
        // Two in a row, and a non-Latin script next to one.
        assertEquals("東京 🗼🍣", UrlText.decode("東京%20🗼🍣", plusIsSpace = false))
    }

    @Test
    fun percentEncodedEmojiStillDecodes() {
        assertEquals("Pizza 🍕", UrlText.decode("Pizza%20%F0%9F%8D%95", plusIsSpace = false))
        assertEquals("🍕 x 🍕", UrlText.decode("%F0%9F%8D%95+x+🍕", plusIsSpace = true))
    }

    @Test
    fun malformedInputIsStillLenient() {
        // A broken escape is kept as typed; a lone surrogate does not throw.
        assertEquals("100%", UrlText.decode("100%", plusIsSpace = false))
        assertEquals("a%zz", UrlText.decode("a%zz", plusIsSpace = false))
        assertNotNull(UrlText.decode("x%20\uD83C", plusIsSpace = false))
    }

    @Test
    fun emojiLabelInAGeoLink() {
        val p = MapLinks.parse("geo:0,0?q=52.37,4.89(Pizza+🍕)") as? LinkTarget.Point
        assertNotNull(p)
        assertEquals("Pizza 🍕", p!!.label)
        assertEquals(52.37, p.lat, 1e-9)
    }

    // ---- Prices are not positions ---------------------------------------------------

    @Test
    fun pricesAreNotCoordinates() {
        // A currency sign or code next to the pair, or a number in thousands groups: never a position.
        for (text in listOf(
            "Total 12.50, 13.25 EUR",
            "₹ 12.50, 13.25",
            "₹12.505, 13.250",
            "Rs. 45.500, 60.250 each",
            "Paid 12.505, 13.255 USD",
            "€ 12.5050, 13.2525",
            "12.5050, 13.2525 €",
            "Prices: 12.505, 13.255 dollars",
            "₹ 1,250.50, 13.25",
            "Sold 1,12.5050, 13.2525",
        )) {
            assertNull("\"$text\"", CoordinateText.find(text))
            assertTrue("\"$text\" via shared text", SharedText.resolve(text) !is LinkTarget.Point)
            // Not even with a coordinate word in the same message.
            assertTrue("\"GPS $text\" via shared text", SharedText.resolve("GPS tracker: $text") !is LinkTarget.Point)
        }
        // Without a currency, shared text still needs a coordinate context or four decimals.
        for (text in listOf("Total 12.50, 13.25", "Bill ₹ 1,250.50 and 12.75, 13.20")) {
            assertTrue("\"$text\" via shared text", SharedText.resolve(text) !is LinkTarget.Point)
        }
    }

    @Test
    fun aPriceNextToAMapLinkDoesNotReplaceIt() {
        // A map link in the text makes bare pairs count as positions; a price with its currency is still not one.
        val r = SharedText.resolve("Dinner ₹ 12.50, 13.25 at https://maps.app.goo.gl/AbCdEf12345")
        assertTrue("$r", r !is LinkTarget.Point)
    }

    @Test
    fun realCoordinatesStillRead() {
        for ((text, lat, lon) in listOf(
            Triple("52.3731, 4.8922", 52.3731, 4.8922),
            Triple("Meet me at 28.6139, 77.2090 tomorrow", 28.6139, 77.2090),
            Triple("52.37310 4.89220", 52.3731, 4.8922),
            Triple("-23.5505, -46.6333", -23.5505, -46.6333),
            Triple("Spot: 12.505, 13.255 (the north gate)", 12.505, 13.255),
            Triple("52.37, 4.895", 52.37, 4.895),
        )) {
            val p = CoordinateText.find(text)
            assertNotNull("\"$text\"", p)
            assertEquals("\"$text\"", lat, p!!.lat, 1e-9)
            assertEquals("\"$text\"", lon, p.lon, 1e-9)
        }
        // Degrees, hemispheres and labels are never money.
        assertNotNull(CoordinateText.find("19.43° N, 99.13° W"))
        assertNotNull(CoordinateText.find("lat 12.50, lon 13.25"))
    }
}
