package org.orbitmaps.app.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlusCodeEncoderTest {
    @Test
    fun officialVectors() {
        // From the Open Location Code test vectors.
        assertEquals("8FVC9G8F+6X", PlusCodeEncoder.encode(47.365590, 8.524997))
        assertEquals("7FG49QCJ+2VX", PlusCodeEncoder.encode(20.3701125, 2.782234375, 11))
    }

    @Test
    fun polesAndDateline() {
        // 90 north stays inside the last row: the first digit is the highest one that exists.
        assertTrue(PlusCodeEncoder.encode(90.0, 0.0).startsWith("CF"))
        assertTrue(PlusCodeEncoder.encode(-90.0, -180.0).startsWith("22222222+22"))
        // 180 and -180 are the same meridian.
        assertEquals(PlusCodeEncoder.encode(10.0, -180.0), PlusCodeEncoder.encode(10.0, 180.0))
    }

    @Test
    fun roundTripsThroughTheDecoder() {
        val points = listOf(52.3731 to 4.8922, -33.8568 to 151.2153, 40.7128 to -74.0060, 0.0 to 0.0, -54.8 to -68.3)
        for ((lat, lon) in points) {
            val code = PlusCodeEncoder.encode(lat, lon)
            assertEquals(11, code.length)
            val area = PlusCode.decode(code)
            assertNotNull(code, area)
            // A 10-digit cell is 1/8000 degree: the centre is within half of it.
            assertEquals(lat, area!!.lat, 0.00007)
            assertEquals(lon, area.lon, 0.00007)
        }
    }

    @Test
    fun lengthIsClamped() {
        assertEquals(11, PlusCodeEncoder.encode(1.0, 1.0, 3).length)
        assertEquals(16, PlusCodeEncoder.encode(1.0, 1.0, 40).length)
    }
}
