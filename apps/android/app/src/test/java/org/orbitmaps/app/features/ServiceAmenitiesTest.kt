package org.orbitmaps.app.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The service-area extra field: the new key=value format and every older one. */
class ServiceAmenitiesTest {
    @Test
    fun newFormat() {
        val i = ServiceInfo.parse("a=pfctrsh;fuel=Sinopec;ev=State Grid")
        assertEquals(Amenity.entries.toList(), i.amenities)
        assertEquals("Sinopec", i.fuelBrand)
        assertEquals("State Grid", i.chargingOperator)
        assertTrue(i.known)
        assertEquals(listOf(Amenity.FUEL, Amenity.TOILETS), ServiceInfo.parse("a=tf").amenities)
        assertEquals("Shell / BP", ServiceInfo.parse("a=f;fuel=Shell / BP").fuelBrand)
    }

    @Test
    fun oldPacksAndStrayStringsAreUnknown() {
        // Packs built before amenities were indexed: "".
        assertEquals(ServiceInfo.UNKNOWN, ServiceInfo.parse(""))
        assertFalse(ServiceInfo.parse("").known)
        // Other kinds' extra strings, should one ever reach here.
        assertEquals(ServiceInfo.UNKNOWN, ServiceInfo.parse("fee,underground"))
        assertEquals(ServiceInfo.UNKNOWN, ServiceInfo.parse("Shell"))
        assertEquals(ServiceInfo.UNKNOWN, ServiceInfo.parse(";;;"))
    }

    @Test
    fun unknownKeysAndLettersAreSkipped() {
        val i = ServiceInfo.parse("a=pzq;wifi=yes;x;=y;fuel=")
        assertEquals(listOf(Amenity.PARKING), i.amenities)
        assertNull(i.fuelBrand)
        // A brand means the amenity is there even without its letter.
        assertEquals(listOf(Amenity.FUEL, Amenity.CHARGING), ServiceInfo.parse("fuel=Esso;ev=Fastned").amenities)
        // maxspeed=60 (a camera's extra) is a field we do not know: nothing.
        assertEquals(ServiceInfo(emptyList(), null, null), ServiceInfo.parse("maxspeed=60"))
    }

    @Test
    fun indexRowsParseWithTheirExtra() {
        val f = RoadFeatures.parse(
            """{"v":1,"items":[["services",113.002,23.001,"Helong Service Area","a=pfctrs;fuel=Sinopec;ev=State Grid"],["services",113.0,23.05,"Qiaotou",""],["toll",113.0,23.2,"Shatian Toll Station",""]]}""",
        )
        assertEquals(3, f.all.size)
        assertEquals(6, ServiceInfo.parse(f.all[0].extra).amenities.size)
        assertEquals(ServiceInfo.UNKNOWN, ServiceInfo.parse(f.all[1].extra))
        assertEquals("Shatian Toll Station", f.all[2].label)
    }
}
