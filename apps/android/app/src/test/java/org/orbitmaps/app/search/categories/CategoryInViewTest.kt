package org.orbitmaps.app.search.categories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.geo.LngLat

/** The map view's query behind the category pins: the box, its edges, the cap and its order, odd boxes. */
class CategoryInViewTest {
    private fun fuel(name: String, lon: Double, lat: Double) = RoadFeature("fuel", LngLat(lon, lat), name, "")

    private val places = CategoryPlaces.build(
        CategoryCandidates.EMPTY,
        listOf(
            fuel("Centre", 4.900, 52.370),
            fuel("West edge", 4.880, 52.370),
            fuel("North edge", 4.900, 52.380),
            fuel("Corner", 4.920, 52.360),
            fuel("Just outside", 4.92001, 52.370),
            fuel("Far away", 5.200, 52.500),
            RoadFeature("parking", LngLat(4.901, 52.371), "Car park", "free"),
        ),
    )

    private val center = LngLat(4.900, 52.370)

    private fun names(v: InView) = v.places.map { it.name }

    @Test
    fun keepsWhatIsInsideTheBoxEdgesIncluded() {
        val v = places.inView(SearchCategory.FUEL, 4.880, 52.360, 4.920, 52.380, center)
        assertEquals(setOf("Centre", "West edge", "North edge", "Corner"), names(v).toSet())
        assertEquals(4, v.total)
        // Only the chip's category: the car park in the box is not a fuel station.
        assertEquals(listOf("Car park"), names(places.inView(SearchCategory.PARKING, 4.880, 52.360, 4.920, 52.380, center)))
    }

    @Test
    fun nearestToTheCentreFirstAndTheCapKeepsTheNearest() {
        val all = places.inView(SearchCategory.FUEL, 4.0, 52.0, 6.0, 53.0, center)
        assertEquals("Centre", all.places.first().name)
        assertEquals("Far away", all.places.last().name)
        assertEquals(6, all.total)
        val capped = places.inView(SearchCategory.FUEL, 4.0, 52.0, 6.0, 53.0, center, limit = 2)
        assertEquals(2, capped.places.size)
        // The total still counts every place in view, so the note can say there are more.
        assertEquals(6, capped.total)
        assertEquals(listOf("Centre", "North edge"), names(capped))
    }

    @Test
    fun theGridAndTheLinearPassAgree() {
        // Many places elsewhere: a small box walks its few grid cells, a whole-world box is one pass over the category.
        val far = (0 until 500).map { fuel("Elsewhere $it", 10.0 + it * 0.01, 45.0) }
        val big = CategoryPlaces.build(
            CategoryCandidates.EMPTY,
            far + listOf(fuel("Centre", 4.900, 52.370), fuel("West edge", 4.880, 52.370), fuel("Corner", 4.920, 52.360), fuel("Outside", 4.960, 52.370)),
        )
        val near = big.inView(SearchCategory.FUEL, 4.85, 52.35, 4.95, 52.39, center)
        assertEquals(listOf("Centre", "West edge", "Corner"), names(near))
        assertEquals(3, near.total)
        val world = big.inView(SearchCategory.FUEL, -180.0, -85.0, 180.0, 85.0, center, limit = 1_000)
        assertEquals(names(near), names(world).filter { it in names(near) })
        assertEquals(504, world.total)
    }

    @Test
    fun emptyAndOddBoxesFindNothingWithoutCrashing() {
        assertTrue(places.inView(SearchCategory.FUEL, 0.0, 0.0, 1.0, 1.0, LngLat(0.5, 0.5)).places.isEmpty())
        assertTrue(places.inView(SearchCategory.COFFEE, 4.0, 52.0, 6.0, 53.0, center).places.isEmpty())
        assertEquals(0, places.inView(SearchCategory.FUEL, Double.NaN, 52.0, 6.0, 53.0, center).total)
        assertEquals(0, places.inView(SearchCategory.FUEL, 4.0, 53.0, 6.0, 52.0, center).total) // south above north
        assertEquals(0, places.inView(SearchCategory.FUEL, 4.0, 52.0, 6.0, 53.0, center, limit = 0).total)
        assertEquals(0, CategoryPlaces.EMPTY.inView(SearchCategory.FUEL, 4.0, 52.0, 6.0, 53.0, center).total)
        // Poles and huge spans: one pass, no endless cell walk.
        assertEquals(6, places.inView(SearchCategory.FUEL, -1e6, -90.0, 1e6, 90.0, center).total)
    }

    @Test
    fun aBoxAcrossTheAntimeridianReadsBothSides() {
        val pacific = CategoryPlaces.build(
            CategoryCandidates.EMPTY,
            listOf(fuel("Fiji side", 179.5, -17.0), fuel("Samoa side", -179.5, -17.0), fuel("Elsewhere", 170.0, -17.0)),
        )
        val v = pacific.inView(SearchCategory.FUEL, 179.0, -18.0, -179.0, -16.0, LngLat(179.9, -17.0))
        assertEquals(setOf("Fiji side", "Samoa side"), names(v).toSet())
        assertEquals(2, v.total)
    }
}
