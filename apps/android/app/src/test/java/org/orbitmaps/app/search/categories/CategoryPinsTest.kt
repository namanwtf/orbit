package org.orbitmaps.app.search.categories

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.geo.LngLat
import java.util.concurrent.atomic.AtomicInteger

/** The chips' pins on the map: tap, tap again, another chip, clear, a pin's card and back, and the empty states. */
class CategoryPinsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val builds = AtomicInteger()
    private val store = CategoryPlaces.build(
        CategoryCandidates.EMPTY,
        listOf(
            RoadFeature("fuel", LngLat(4.900, 52.370), "In view", ""),
            RoadFeature("fuel", LngLat(4.905, 52.372), "Also in view", ""),
            RoadFeature("fuel", LngLat(4.990, 52.370), "East of the view", ""),
            RoadFeature("parking", LngLat(4.901, 52.371), "", "free"),
            RoadFeature("charging", LngLat(5.600, 52.370), "Far charger", ""),
        ),
    )

    /** A view around (4.90, 52.37), about 3 km wide. */
    private val view = ViewBox(4.88, 52.36, 4.92, 52.38, LngLat(4.90, 52.37))

    private fun pins(places: CategoryPlaces? = store) = CategoryPins(
        scope,
        places = { builds.incrementAndGet(); places },
        worker = Dispatchers.Unconfined,
        debounceMs = 0,
    )

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun nothingIsBuiltUntilAChipIsTappedAndTheTapShowsTheViewsPlaces() {
        val p = pins()
        p.onView(view)
        assertEquals(0, builds.get())
        assertFalse(p.ui.value.active)
        p.tap(SearchCategory.FUEL)
        val ui = p.ui.value
        assertEquals(SearchCategory.FUEL, ui.category)
        assertFalse(ui.loading)
        assertEquals(listOf("In view", "Also in view"), ui.places.map { it.name })
        assertEquals(2, ui.total)
        assertEquals("2 fuel stations in view", CategoryPinsText.note(ui))
    }

    @Test
    fun theSameChipAgainClearsAndAnotherChipReplaces() {
        val p = pins()
        p.onView(view)
        p.tap(SearchCategory.FUEL)
        p.tap(SearchCategory.PARKING)
        assertEquals(SearchCategory.PARKING, p.ui.value.category)
        assertEquals(listOf("Parking"), p.ui.value.places.map { it.name })
        p.tap(SearchCategory.PARKING)
        assertFalse(p.ui.value.active)
        assertTrue(p.ui.value.places.isEmpty())
        assertNull(CategoryPinsText.note(p.ui.value))
    }

    @Test
    fun clearRemovesThePinsAndALaterRestDoesNotBringThemBack() {
        val p = pins()
        p.onView(view)
        p.tap(SearchCategory.FUEL)
        p.clear()
        assertEquals(PinsUi(), p.ui.value)
        val before = builds.get()
        p.onView(view.copy(east = 5.0))
        assertEquals(PinsUi(), p.ui.value)
        assertEquals(before, builds.get())
    }

    @Test
    fun thePinsFollowTheViewWhenTheCameraRests() {
        val p = pins()
        p.onView(view)
        p.tap(SearchCategory.FUEL)
        p.onView(ViewBox(4.88, 52.36, 5.00, 52.38, LngLat(4.94, 52.37)))
        assertEquals(setOf("In view", "Also in view", "East of the view"), p.ui.value.places.map { it.name }.toSet())
        assertEquals(SearchCategory.FUEL, p.ui.value.category)
    }

    @Test
    fun aPinsCardAndBackKeepThePins() {
        val p = pins()
        p.onView(view)
        p.tap(SearchCategory.FUEL)
        val shown = p.ui.value
        // The pin's index and its position as the map gives them back (floats).
        val hit = p.placeAt(1, LngLat(4.905f.toDouble(), 52.372f.toDouble()))
        assertEquals("Also in view", hit?.name)
        // The card opening and closing changes nothing here: Back finds the same pins.
        assertEquals(shown, p.ui.value)
        // A stale index still finds the pin at that spot; nowhere near a pin finds nothing.
        assertEquals("In view", p.placeAt(7, LngLat(4.900, 52.370))?.name)
        assertNull(p.placeAt(0, LngLat(4.95, 52.30)))
    }

    @Test
    fun aTapBeforeTheMapHasRestedWaitsForTheView() {
        val p = pins()
        p.tap(SearchCategory.FUEL)
        assertTrue(p.ui.value.loading)
        assertEquals("Looking for fuel stations…", CategoryPinsText.note(p.ui.value))
        p.onView(view)
        assertFalse(p.ui.value.loading)
        assertEquals(2, p.ui.value.places.size)
    }

    @Test
    fun noneInViewButSomeNearbyAsksTheCameraOnce() {
        val p = pins()
        val fits = ArrayList<List<LngLat>>()
        scope.launch { p.fits.collect { fits.add(it) } }
        val empty = ViewBox(4.95, 52.36, 4.97, 52.38, LngLat(4.96, 52.37))
        p.onView(empty)
        p.tap(SearchCategory.FUEL)
        assertEquals(1, fits.size)
        // The view's centre and the nearest few.
        assertEquals(LngLat(4.96, 52.37), fits[0].first())
        assertTrue(fits[0].size in 2..1 + CategoryPins.FIT_COUNT)
        assertTrue(p.ui.value.loading)
        // The camera's next rest brings the pins; resting on an empty view again does not move it twice.
        p.onView(view)
        assertEquals(2, p.ui.value.places.size)
        p.onView(empty)
        assertEquals(1, fits.size)
        assertEquals(0, p.ui.value.total)
        assertEquals("No fuel stations in view — zoom out", CategoryPinsText.note(p.ui.value))
    }

    @Test
    fun noneInViewAndNoneNearbyLeavesTheCameraAlone() {
        val p = pins()
        val fits = ArrayList<List<LngLat>>()
        scope.launch { p.fits.collect { fits.add(it) } }
        p.onView(view)
        p.tap(SearchCategory.EV_CHARGING) // the only charger is ~48 km away
        assertTrue(fits.isEmpty())
        assertFalse(p.ui.value.loading)
        assertEquals(0, p.ui.value.total)
    }

    @Test
    fun unavailableAndNoData() {
        val p = pins()
        p.onView(view)
        p.tap(SearchCategory.COFFEE) // no tags, no features: this pack cannot answer
        assertTrue(p.ui.value.unavailable)
        assertTrue(CategoryPinsText.note(p.ui.value)!!.startsWith("This region's download has no cafés yet."))
        val none = pins(places = null)
        none.onView(view)
        none.tap(SearchCategory.FUEL)
        assertTrue(none.ui.value.noData)
        assertEquals("Download a region to find fuel stations offline.", CategoryPinsText.note(none.ui.value))
    }

    @Test
    fun noteWording() {
        val one = PinsUi(category = SearchCategory.ATM, places = listOf(place()), total = 1)
        assertEquals("ATM: 1 in view", CategoryPinsText.note(one))
        val capped = PinsUi(category = SearchCategory.ATM, places = listOf(place()), total = 450)
        assertEquals("450 ATMs in view — zoom in to see them all", CategoryPinsText.note(capped))
        assertEquals("Show ATMs on the map", CategoryPinsText.chipAction(SearchCategory.ATM, shown = false))
        assertEquals("Hide pharmacies from the map", CategoryPinsText.chipAction(SearchCategory.PHARMACY, shown = true))
    }

    private fun place() = CategoryPlace("ATM", null, LngLat(4.9, 52.37), null, SearchCategory.ATM)
}
