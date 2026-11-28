package org.orbitmaps.app.packs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

class RegionSuggestTest {
    private fun region(id: String, name: String, bbox: List<Double>, country: String? = null) = RegionPack(
        id = id, name = name, bbox = bbox,
        center = listOf((bbox[0] + bbox[2]) / 2, (bbox[1] + bbox[3]) / 2),
        version = "1", files = emptyMap(), country = country,
    )

    private val amsterdam = region("amsterdam", "Amsterdam", listOf(4.7, 52.27, 5.1, 52.46), "NL")
    private val netherlands = region("netherlands", "Netherlands", listOf(3.3, 50.7, 7.3, 53.6), "NL")
    private val utrecht = region("utrecht", "Utrecht", listOf(5.0, 52.0, 5.2, 52.15), "NL")
    private val delhi = region("delhi-ncr", "Delhi NCR", listOf(76.8, 28.2, 77.6, 28.9), "IN")
    private val tokyo = region("tokyo", "Tokyo", listOf(139.4, 35.5, 140.0, 35.9)) // no country: table lookup
    private val nairobi = region("nairobi", "Nairobi", listOf(36.6, -1.45, 37.1, -1.15), "KE")
    private val all = listOf(tokyo, netherlands, delhi, utrecht, nairobi, amsterdam)

    @Test
    fun theSmallestRegionAroundThePositionComesFirst() {
        val dam = LngLat(4.8936, 52.3731)
        val c = RegionSuggest.choices(all, dam)
        // Amsterdam (city) before the Netherlands (country); Utrecht is within 50 km.
        assertEquals(listOf("amsterdam", "netherlands", "utrecht"), c.suggested.map { it.region.id })
        assertEquals(0.0, c.suggested[0].distanceM!!, 0.0)
        assertTrue(c.suggested[2].distanceM!! in 10_000.0..50_000.0)
        // The rest by name.
        assertEquals(listOf("delhi-ncr", "nairobi", "tokyo"), c.others.map { it.region.id })
    }

    @Test
    fun leftHandTrafficSparseRegionWorksTheSame() {
        val c = RegionSuggest.choices(all, LngLat(77.209, 28.6139))
        assertEquals(listOf("delhi-ncr"), c.suggested.map { it.region.id })
        assertEquals("India", c.suggested[0].countryName)
    }

    @Test
    fun southernHemisphereAndNegativeLongitudes() {
        assertEquals(listOf("nairobi"), RegionSuggest.choices(all, LngLat(36.82, -1.29)).suggested.map { it.region.id })
        val saoPaulo = region("sao-paulo", "São Paulo", listOf(-47.2, -24.0, -46.2, -23.3), "BR")
        assertEquals(listOf("sao-paulo"), RegionSuggest.choices(all + saoPaulo, LngLat(-46.63, -23.55)).suggested.map { it.region.id })
    }

    @Test
    fun farFromEveryRegionNothingIsSuggested() {
        val c = RegionSuggest.choices(all, LngLat(-122.08, 37.42))
        assertTrue(c.suggested.isEmpty())
        assertEquals(all.size, c.others.size)
    }

    @Test
    fun withoutAPositionTheListIsByNameWithCountries() {
        val c = RegionSuggest.choices(all, null)
        assertTrue(c.suggested.isEmpty())
        assertEquals(listOf("Amsterdam", "Delhi NCR", "Nairobi", "Netherlands", "Tokyo", "Utrecht"), c.others.map { it.region.name })
        assertEquals(listOf("Netherlands", "India", "Kenya", "Netherlands", "Japan", "Netherlands"), c.others.map { it.countryName })
        assertTrue(c.others.all { it.distanceM == null })
    }

    @Test
    fun accentsSortWithTheirLetter() {
        val names = listOf("Zürich", "São Paulo", "Sapporo", "Ålesund", "Amsterdam")
            .mapIndexed { i, name -> region("r$i", name, listOf(0.0, 0.0, 1.0, 1.0)) }
        val sorted = RegionSuggest.choices(names, null).others.map { it.region.name }
        assertEquals(listOf("Ålesund", "Amsterdam", "São Paulo", "Sapporo", "Zürich"), sorted)
    }

    @Test
    fun countryFromTheManifestElseTheOfflineTable() {
        assertEquals("NL", RegionSuggest.countryOf(amsterdam))
        assertEquals("JP", RegionSuggest.countryOf(tokyo))
        assertNull(RegionSuggest.countryOf(region("ocean", "Ocean", listOf(-30.0, -10.0, -29.0, -9.0))))
        assertEquals("Mexico", RegionSuggest.countryName("MX"))
    }

    @Test
    fun distanceToABox() {
        assertEquals(0.0, RegionSuggest.distanceToBox(amsterdam, LngLat(4.9, 52.3)), 0.0)
        // 0.1° of latitude south of the box: ~11 km.
        assertEquals(11_100.0, RegionSuggest.distanceToBox(amsterdam, LngLat(4.9, 52.17)), 200.0)
    }
}
