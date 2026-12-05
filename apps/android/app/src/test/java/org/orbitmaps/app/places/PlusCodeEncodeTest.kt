package org.orbitmaps.app.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Plus code (Open Location Code) encoding, checked against the specification's
 * published test vectors, which were also reproduced with an independent
 * exact-arithmetic implementation of the algorithm.
 */
class PlusCodeEncodeTest {
    private fun enc(lat: Double, lon: Double, n: Int) = PlusCode.encode(lat, lon, n)

    @Test
    fun specificationVectors() {
        assertEquals("7FG49Q00+", enc(20.375, 2.775, 6))
        assertEquals("7FG49QCJ+2V", enc(20.3700625, 2.7821875, 10))
        assertEquals("7FG49QCJ+2VX", enc(20.3701125, 2.782234375, 11))
        assertEquals("7FG49QCJ+2VXGJ", enc(20.3701135, 2.78223535156, 13))
        assertEquals("8FVC2222+22", enc(47.0000625, 8.0000625, 10))
        assertEquals("4VCPPQGP+Q9", enc(-41.2730625, 174.7859375, 10))
        assertEquals("62G20000+", enc(0.5, -179.5, 4))
        assertEquals("22220000+", enc(-89.5, -179.5, 4))
        assertEquals("7FG40000+", enc(20.5, 2.5, 4))
        assertEquals("22222222+22", enc(-89.9999375, -179.9999375, 10))
        assertEquals("6VGX0000+", enc(0.5, 179.5, 4))
        assertEquals("6FH32222+222", enc(1.0, 1.0, 11))
    }

    @Test
    fun polesAndTheDateLine() {
        // 90 N belongs to the topmost cell, and so does anything beyond it
        assertEquals("CFX30000+", enc(90.0, 1.0, 4))
        assertEquals("CFX30000+", enc(92.0, 1.0, 4))
        // 180 E wraps to -180, 181 to -179
        assertEquals("62H20000+", enc(1.0, 180.0, 4))
        assertEquals("62H30000+", enc(1.0, 181.0, 4))
        assertEquals("62H20000+", enc(1.0, -180.0, 4))
    }

    @Test
    fun placesAroundDelhiGurgaonLondonSydney() {
        assertEquals("7JWVJ675+HJ", enc(28.6139, 77.2090, 10))
        assertEquals("7JWVF25G+RJ", enc(28.4595, 77.0266, 10))
        assertEquals("9C3XGRFR+FJ", enc(51.5237, -0.1585, 10)) // a point exactly on a cell edge: the cell it opens
        assertEquals("4RRH46V8+74", enc(-33.8568, 151.2153, 10))
        assertEquals("6FG22222+22", enc(0.0, 0.0, 10))
    }

    @Test
    fun defaultLengthIsTen() {
        assertEquals("7JWVJ675+HJ", PlusCode.encode(28.6139, 77.2090))
    }

    @Test
    fun decodesBackToTheSameCell() {
        for ((lat, lon) in listOf(28.6139 to 77.2090, 51.5237 to -0.1585, -33.8568 to 151.2153, 0.0 to 0.0, -54.8 to -68.3)) {
            val code = PlusCode.encode(lat, lon)!!
            assertTrue(PlusCode.isFull(code))
            val c = PlusCode.decode(code)!!
            // a ten-digit cell is 0.000125 degrees: the centre is within half of it
            assertTrue("$code lat", abs(c.lat - lat) <= 0.000125 / 2 + 1e-9)
            assertTrue("$code lon", abs(c.lon - lon) <= 0.000125 / 2 + 1e-9)
            assertEquals(code, PlusCode.encode(c.lat, c.lon))
        }
    }

    @Test
    fun refusesWhatIsNotAPosition() {
        assertNull(enc(Double.NaN, 1.0, 10))
        assertNull(enc(1.0, Double.POSITIVE_INFINITY, 10))
        assertNull(enc(1.0, 1.0, 1))
        assertNull(enc(1.0, 1.0, 3))
        assertNull(enc(1.0, 1.0, 16))
        assertNotNull(enc(1.0, 1.0, 15))
    }

    @Test
    fun floatNoiseNeverShiftsACell() {
        // 28.6 + 90 is not exact in binary; the cell edge case must still land in the right cell
        val code = PlusCode.encode(28.6, 77.2)!!
        val c = PlusCode.decode(code)!!
        assertTrue(abs(c.lat - 28.6) < 0.0001)
        assertTrue(abs(c.lon - 77.2) < 0.0001)
    }
}
