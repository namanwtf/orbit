package org.orbitmaps.app.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

class PlaceLocatorTest {
    private fun locator(): PlaceLocator {
        val b = PlaceLocator.Builder()
        b.add("Gurgaon", "city", 77.03, 28.46, 100)
        b.add("Noida", "city", 77.39, 28.57, 100)
        b.add("Sector 29", "area", 77.060, 28.440, 70)
        b.add("Sector 30", "area", 77.075, 28.447, 70)
        b.add("Max Hospital", "hospital", 77.0608, 28.4405, 60)
        b.add("Corner Kirana", "shop", 77.0604, 28.4401, 25) // nearer, but small
        b.add("Sector 29 Road", "road", 77.0600, 28.4400, 30)
        b.add("H-34, Sector 29, Gurgaon", "address", 77.0600, 28.4400, 10)
        b.add("Far Mall", "mall", 77.2, 28.6, 65)
        // a name variant of the hospital: same kind and position, a second entry
        b.add("Max Super Speciality", "hospital", 77.0608, 28.4405, 60)
        return b.build()
    }

    private val pin = LngLat(77.0600, 28.4401)

    @Test
    fun anImportantPlaceBeatsANearerSmallShop() {
        val l = locator().landmark(pin)!!
        assertEquals("Max Hospital", l.name)
        assertEquals("hospital", l.kind)
    }

    @Test
    fun theShopWinsWhenTheHospitalIsOutOfReach() {
        val l = locator().landmark(pin, maxM = 80.0)!!
        assertEquals("Corner Kirana", l.name)
    }

    @Test
    fun nothingNearMeansNoLandmark() {
        assertNull(locator().landmark(LngLat(77.1, 28.5)))
        assertNull(PlaceLocator.EMPTY.landmark(pin))
    }

    @Test
    fun roadsAddressesAndSettlementsAreNeverLandmarks() {
        val b = PlaceLocator.Builder()
        b.add("Sector 29 Road", "road", 77.0, 28.0, 30)
        b.add("1, Foo", "address", 77.0, 28.0, 10)
        b.add("Gurgaon", "city", 77.0, 28.0, 100)
        b.add("Sector 29", "area", 77.0, 28.0, 70)
        assertNull(b.build().landmark(LngLat(77.0, 28.0)))
    }

    @Test
    fun localityIsTheNearestSuburbAndCity() {
        val l = locator()
        assertEquals("Sector 29", l.area(pin)!!.name)
        assertEquals("Gurgaon", l.city(pin)!!.name)
        assertNull(l.area(LngLat(78.5, 29.5)))
    }

    @Test
    fun describesAPin() {
        assertEquals("Near Max Hospital, Sector 29, Gurgaon", locator().describe(pin))
        // nothing near but a suburb and a city
        assertEquals("Sector 30, Gurgaon", locator().describe(LngLat(77.076, 28.4475)))
        assertNull(PlaceLocator.EMPTY.describe(pin))
    }

    @Test
    fun anIndexFeedsItsLocatorInTheSamePass() {
        val json = """{"v":3,"items":[["Gurgaon","city",77.03,28.46,100],["Sector 29","area",77.06,28.44,70],["Max Hospital","hospital",77.0612,28.4412,60],["Max Super Speciality","hospital",77.0612,28.4412,60]]}"""
        val idx = PlaceIndex.parse(json)
        assertEquals("Near Max Hospital, Sector 29, Gurgaon", idx.locator.describe(LngLat(77.0600, 28.4401)))
        assertNotNull(idx.locator)
        assertEquals(3, idx.locator.size) // the variant is not a second place
    }

    @Test
    fun pinWording() {
        assertEquals("Near A, B, C", PinDescription.compose("A", "B", "C"))
        assertEquals("Near A, B", PinDescription.compose("A", "B", "B"))
        assertEquals("Near A, C", PinDescription.compose("A", null, "C"))
        assertEquals("Near A", PinDescription.compose("A", null, null))
        assertEquals("B, C", PinDescription.compose(null, "B", "C"))
        assertEquals("C", PinDescription.compose(" ", "", "C"))
        assertEquals("Near Gurgaon", PinDescription.compose("Gurgaon", "Gurgaon", null))
        assertNull(PinDescription.compose(null, null, null))
    }

    @Test
    fun placesAroundAPointNearestFirstOfTheKindsAsked() {
        val l = locator()
        val near = l.around(pin, 500.0, setOf("shop", "hospital", "mall", "road", "address"), 10)
        // Roads and addresses are not places; the variant is not a second hospital; the far mall is out of reach.
        assertEquals(listOf("Corner Kirana", "Max Hospital"), near.map { it.name })
        assertEquals(listOf("Max Hospital"), l.around(pin, 500.0, setOf("hospital"), 10).map { it.name })
        assertEquals(1, l.around(pin, 500.0, setOf("shop", "hospital"), 1).size)
        assertEquals(emptyList<LocatedPlace>(), l.around(pin, 500.0, setOf("shop"), 0))
        assertEquals(emptyList<LocatedPlace>(), PlaceLocator.EMPTY.around(pin, 500.0, setOf("shop"), 5))
    }

    @Test
    fun aPlaceIsFoundAtItsOwnPosition() {
        val l = locator()
        assertEquals("Max Hospital", l.at("hospital", 77.0608, 28.4405)?.name)
        assertEquals("Max Hospital", l.at("hospital", 77.0608004, 28.4404996)?.name)
        assertEquals(77.0608, l.at("hospital", 77.0608004, 28.4405)!!.lon, 0.0)
        assertNull(l.at("shop", 77.0608, 28.4405))
        assertNull(l.at("hospital", 77.0609, 28.4405))
        assertNull(l.at("hospital", Double.NaN, 28.4405))
    }
}
