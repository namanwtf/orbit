package org.orbitmaps.app.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import java.util.Locale
import kotlin.random.Random

class GeoJsonTextTest {
    private fun fixed(v: Double) = StringBuilder().also { GeoJsonText.fixed6(it, v) }.toString()

    @Test
    fun sixDecimalsLikeStringFormat() {
        for (v in listOf(0.0, 1.0, -1.0, 114.05, 22.554316, -97.482602, 179.9999994, -0.5, 0.000001, -0.000001, 52.3791, 4.9003, -180.0, 90.0)) {
            assertEquals("$v", String.format(Locale.ROOT, "%.6f", v), fixed(v))
        }
        assertEquals("0.000000", fixed(Double.NaN))
    }

    @Test
    fun randomCoordinatesAgreeWithStringFormatToTheLastDigit() {
        val rnd = Random(7)
        repeat(20_000) {
            val v = rnd.nextDouble(-180.0, 180.0)
            val ours = fixed(v).toDouble()
            val theirs = String.format(Locale.ROOT, "%.6f", v).toDouble()
            // Both round to the micro-degree (11 cm); a tie may round either way.
            assertEquals(theirs, ours, 1.0000001e-6)
        }
    }

    @Test
    fun lineFeatureIsValidGeoJsonWithEveryPoint() {
        val line = (0 until 500).map { LngLat(114.05 + it * 0.001, 22.54 - it * 0.0007) }
        val f = JSONObject(GeoJsonText.lineFeature(line))
        assertEquals("Feature", f.getString("type"))
        val coords = f.getJSONObject("geometry").getJSONArray("coordinates")
        assertEquals(500, coords.length())
        assertEquals(114.05, coords.getJSONArray(0).getDouble(0), 1e-9)
        assertEquals(22.54 - 499 * 0.0007, coords.getJSONArray(499).getDouble(1), 1e-6)
        assertEquals(GeoJsonText.lineFeature(line), MapController.lineFeature(line))
        assertEquals(
            """{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[[4.900300,52.379100],[-0.500000,-1.250000]]}}""",
            GeoJsonText.lineFeature(listOf(LngLat(4.9003, 52.3791), LngLat(-0.5, -1.25))),
        )
        assertEquals("""{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[]}}""", GeoJsonText.lineFeature(emptyList()))
    }
}
