package org.orbitmaps.app.packs

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

class RegionLocatorTest {
    private val sha = "a".repeat(64)

    private fun region(id: String, name: String, bbox: List<Double>, country: String? = null, path: List<String> = emptyList()) = RegionPack(
        id = id, name = name, bbox = bbox,
        center = listOf((bbox[0] + bbox[2]) / 2, (bbox[1] + bbox[3]) / 2),
        version = "1", files = mapOf(PackKind.MAP to PackFile("$id.pmtiles", 1_000, sha)),
        country = country, path = path,
    )

    private val amsterdam = region("amsterdam", "Amsterdam", listOf(4.7, 52.27, 5.1, 52.46), "NL")
    private val noordHolland = region("netherlands-noord-holland", "Noord-Holland", listOf(4.49, 52.16, 5.32, 53.2), "NL", listOf("Netherlands"))
    private val utrecht = region("netherlands-utrecht", "Utrecht", listOf(4.79, 51.84, 5.63, 52.31), "NL", listOf("Netherlands"))
    private val netherlands = region("netherlands", "Netherlands", listOf(3.3, 50.7, 7.3, 53.6), "NL")
    private val locator = RegionLocator(listOf(netherlands, utrecht, noordHolland, amsterdam))

    @Test
    fun theSmallestRegionAtAPointComesFirst() {
        val dam = LngLat(4.893, 52.373)
        assertEquals(listOf("amsterdam", "netherlands-noord-holland", "netherlands"), locator.at(dam).map { it.id })
        // Where the boxes of two provinces overlap, both, the smaller first.
        assertEquals(listOf("netherlands-utrecht", "netherlands-noord-holland", "netherlands"), locator.at(LngLat(5.0, 52.25)).map { it.id })
        // Utrecht city: only the province and the country.
        assertEquals(listOf("netherlands-utrecht", "netherlands"), locator.at(LngLat(5.12, 52.09)).map { it.id })
        // North Sea, Atlantic: nothing.
        assertTrue(locator.at(LngLat(2.5, 53.0)).isEmpty())
        assertTrue(locator.at(LngLat(-30.0, 40.0)).isEmpty())
    }

    @Test
    fun boxesAcrossTheAntimeridianHaveTheirRealSize() {
        // Both boxes cross the antimeridian (west > east), as packs.json gives them.
        val russia = region("russia", "Russia", listOf(19.6, 41.2, -169.0, 81.9), "RU")
        val chukotka = region("russia-chukotka", "Chukotka", listOf(157.0, 61.5, -168.9, 71.6), "RU", listOf("Russia"))
        val anadyr = LngLat(177.5, 64.7)
        assertEquals(listOf("russia-chukotka", "russia"), RegionLocator(listOf(russia, chukotka)).at(anadyr).map { it.id })
        assertEquals(listOf("russia-chukotka", "russia"), RegionLocator(listOf(chukotka, russia)).at(anadyr).map { it.id })
        // 34.1 degrees of longitude, not 325.9: about 1.7 million km²; Russia's box about 41 million.
        val area = RegionSuggest.areaKm2(chukotka)
        assertTrue("Chukotka's box is $area km²", area in 1.4e6..2.0e6)
        assertTrue(RegionSuggest.areaKm2(russia) in 3.6e7..4.4e7)
        // The same box written with an east edge beyond 180 has the same area.
        val east = region("chukotka-east", "Chukotka", listOf(157.0, 61.5, 191.1, 71.6))
        assertEquals(RegionSuggest.areaKm2(east), area, 1.0)
        assertTrue(RegionSuggest.areaKm2(chukotka) < RegionSuggest.areaKm2(russia))
    }

    @Test
    fun bordersDecideWhereTheyAreKnownAndBoxesElsewhere() {
        // Utrecht's real border keeps west of 5.0 and south of 52.2: Amsterdam's south-east is not in it.
        val borders = RingBorders(
            mapOf("netherlands-utrecht" to listOf(listOf(LngLat(4.79, 51.84), LngLat(5.63, 51.84), LngLat(5.63, 52.2), LngLat(4.79, 52.2)))),
        )
        val withBorders = RegionLocator(listOf(netherlands, utrecht, noordHolland), borders)
        val p = LngLat(5.0, 52.28)
        assertTrue("the box alone holds it", RegionLocator(listOf(utrecht)).at(p).isNotEmpty())
        assertEquals(listOf("netherlands-noord-holland", "netherlands"), withBorders.at(p).map { it.id })
        assertTrue(withBorders.holds(utrecht, LngLat(5.12, 52.09)))
        // A region the borders do not know falls back to its box.
        assertTrue(withBorders.holds(netherlands, p))
        assertNull(borders.contains("netherlands", p))
    }

    @Test
    fun ringsWithHolesUseTheEvenOddRule() {
        val outer = listOf(LngLat(0.0, 0.0), LngLat(10.0, 0.0), LngLat(10.0, 10.0), LngLat(0.0, 10.0), LngLat(0.0, 0.0))
        val hole = listOf(LngLat(4.0, 4.0), LngLat(6.0, 4.0), LngLat(6.0, 6.0), LngLat(4.0, 6.0))
        val b = RingBorders(mapOf("r" to listOf(outer, hole)))
        assertEquals(true, b.contains("r", LngLat(2.0, 2.0)))
        assertEquals(false, b.contains("r", LngLat(5.0, 5.0)))
        assertEquals(false, b.contains("r", LngLat(11.0, 5.0)))
        assertNull(RingBorders(mapOf("r" to emptyList())).contains("r", LngLat(2.0, 2.0)))
    }

    @Test
    fun boxesAcrossTheAntimeridian() {
        // Fiji as west > east, Chukotka with an east edge beyond 180 (Geofabrik's coordinates).
        assertTrue(RegionLocator.boxContains(listOf(176.0, -21.0, -178.0, -12.0), 179.5, -17.0))
        assertTrue(RegionLocator.boxContains(listOf(176.0, -21.0, -178.0, -12.0), -179.0, -17.0))
        assertFalse(RegionLocator.boxContains(listOf(176.0, -21.0, -178.0, -12.0), 0.0, -17.0))
        assertTrue(RegionLocator.boxContains(listOf(157.0, 61.0, 190.0, 72.0), -175.0, 66.0))
        assertTrue(RegionLocator.boxContains(listOf(157.0, 61.0, 190.0, 72.0), 170.0, 66.0))
        assertFalse(RegionLocator.boxContains(listOf(157.0, 61.0, 190.0, 72.0), -160.0, 66.0))
        assertFalse(RegionLocator.boxContains(listOf(157.0, 61.0, 190.0, 72.0), 170.0, 73.0))
        // A ring with longitudes beyond 180 still holds a point given west of the antimeridian.
        val ring = listOf(LngLat(178.0, 64.0), LngLat(185.0, 64.0), LngLat(185.0, 68.0), LngLat(178.0, 68.0))
        assertEquals(true, RingBorders(mapOf("c" to listOf(ring))).contains("c", LngLat(-178.0, 66.0)))
    }

    @Test
    fun townsAreListedWithTheRegionThatHoldsThem() {
        val catalog = RegionCatalog.of(listOf(netherlands, utrecht, noordHolland, amsterdam))
        val hits = listOf(
            TownHit("Utrecht", LngLat(5.12, 52.09)), // the province's own name: says nothing
            TownHit("Amersfoort", LngLat(5.39, 52.16)),
            TownHit("Haarlem", LngLat(4.64, 52.38)),
            TownHit("Amersfoort", LngLat(5.39, 52.16)), // a name variant of the same place
            TownHit("Atlantis", LngLat(-30.0, 40.0)), // in no region
            TownHit("Zaandam", LngLat(4.82, 52.44)),
        )
        val towns = TownRegions.of(hits, catalog, locator, onPhone = setOf("amsterdam"))
        assertEquals(listOf("Amersfoort is in Utrecht", "Haarlem is in Noord-Holland", "Zaandam is in Amsterdam"), towns.map { it.text })
        assertEquals(listOf(false, false, true), towns.map { it.onPhone })
        assertEquals(towns.size, towns.map { it.key }.toSet().size)
        assertEquals(1, TownRegions.of(hits, catalog, locator, emptySet(), limit = 1).size)
    }

    @Test
    fun aTownLookupIsAPlainInterface() = runBlocking {
        val world = TownLookup { q, limit -> listOf(TownHit("Haarlem", LngLat(4.64, 52.38))).filter { it.name.startsWith(q) }.take(limit) }
        assertEquals(1, world.find("Haar", 5).size)
        assertTrue(world.find("Zwolle", 5).isEmpty())
    }
}
