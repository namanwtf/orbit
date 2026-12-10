package org.orbitmaps.app.search.categories

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import java.util.concurrent.atomic.AtomicInteger

/** The controller behind the chips and "Search along route": lazy, one list at a time, honest empty states. */
class CategorySearchTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val builds = AtomicInteger()
    private val store = CategoryPlaces.build(
        CategoryCandidates.EMPTY,
        listOf(
            RoadFeature("fuel", LngLat(4.90, 52.370), "Near", ""),
            RoadFeature("fuel", LngLat(4.95, 52.370), "Far", ""),
            RoadFeature("parking", LngLat(4.92, 52.371), "", "free"),
        ),
    )
    private var route: RouteAhead? = null
    private var origin: SearchOrigin? = SearchOrigin(LngLat(4.89, 52.37), located = true)

    private fun search(places: CategoryPlaces? = store) = CategorySearch(
        scope,
        places = { builds.incrementAndGet(); places },
        origin = { origin },
        route = { route },
        worker = Dispatchers.Unconfined,
    )

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun nothingIsBuiltUntilAChipIsTapped() {
        val s = search()
        assertFalse(s.ui.value.open)
        assertEquals(0, builds.get())
        s.nearby(SearchCategory.FUEL)
        assertEquals(1, builds.get())
        val ui = s.ui.value
        assertEquals(CategoryPanel.NEARBY, ui.panel)
        assertFalse(ui.loading)
        assertTrue(ui.located)
        assertEquals(listOf("Near", "Far"), ui.nearby.map { it.place.name })
    }

    @Test
    fun theSameChipAgainCloses() {
        val s = search()
        s.nearby(SearchCategory.FUEL)
        s.nearby(SearchCategory.PARKING)
        assertEquals(SearchCategory.PARKING, s.ui.value.category)
        assertEquals("Free", s.ui.value.nearby.single().place.detail)
        s.nearby(SearchCategory.PARKING)
        assertFalse(s.ui.value.open)
    }

    @Test
    fun unavailableAndNoData() {
        val s = search()
        s.nearby(SearchCategory.COFFEE) // no tags, no features: this pack cannot answer
        assertTrue(s.ui.value.unavailable)
        val none = search(places = null)
        none.nearby(SearchCategory.FUEL)
        assertTrue(none.ui.value.noData)
        origin = null
        val nowhere = search()
        nowhere.nearby(SearchCategory.FUEL)
        assertTrue(nowhere.ui.value.noData)
    }

    @Test
    fun alongRouteFromTheCar() {
        val line = (0..60).map { LngLat(4.89 + it * 0.001, 52.37) }
        route = RouteAhead(line, cumulative(line), travelled = 1_000.0, corridorM = 500.0, navigating = true)
        val s = search()
        s.openAlongRoute()
        assertEquals(CategoryPanel.ALONG_ROUTE, s.ui.value.panel)
        assertEquals(null, s.ui.value.category)
        assertEquals(500.0, s.ui.value.corridorM, 0.0)
        assertEquals(0, builds.get())
        s.alongRoute(SearchCategory.FUEL)
        // "Near" is 0.7 km from the start, behind a car that has driven 1 km
        assertEquals(listOf("Far"), s.ui.value.along.map { it.place.name })
        s.closeNearby()
        assertTrue(s.ui.value.open)
        s.closeAlongRoute()
        assertFalse(s.ui.value.open)
        route = null
        s.alongRoute(SearchCategory.FUEL)
        assertTrue(s.ui.value.noData)
    }

    @Test
    fun theSearchBoxOpensTheNearbyListForACategoryQuery() {
        val s = search()
        s.nearbyFor(SearchCategory.FUEL)
        assertEquals(CategoryPanel.NEARBY, s.ui.value.panel)
        assertEquals(1, builds.get())
        // The same category on the next keystroke ("fuel" then "fuel "): kept, not searched again, never toggled shut.
        s.nearbyFor(SearchCategory.FUEL)
        assertTrue(s.ui.value.open)
        assertEquals(1, builds.get())
        s.nearbyFor(SearchCategory.PARKING)
        assertEquals(SearchCategory.PARKING, s.ui.value.category)
        // Text that is no category closes the list.
        s.nearbyFor(null)
        assertFalse(s.ui.value.open)
        // An along-route panel is left alone.
        s.openAlongRoute()
        s.nearbyFor(SearchCategory.FUEL)
        assertEquals(CategoryPanel.ALONG_ROUTE, s.ui.value.panel)
        s.nearbyFor(null)
        assertEquals(CategoryPanel.ALONG_ROUTE, s.ui.value.panel)
    }
}
