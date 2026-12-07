package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.map.MapController
import org.orbitmaps.app.ui.ModeTags
import org.orbitmaps.app.ui.RouteStats

class RoutePrepTest {
    private fun built(info: RouteInfo, property: String): Boolean {
        val f = RouteInfo::class.java.getDeclaredField("$property\$delegate").apply { isAccessible = true }
        return (f.get(info) as Lazy<*>).isInitialized()
    }

    @Test
    fun aLongRouteIsReadyToShowWithNothingLeftToBuild() {
        val routes = (0 until 4).map { LongRoutes.route(seed = it) }
        val ready = RoutePrep.prepare(routes, TravelMode.DRIVE)
        // At most three options, in Valhalla's order.
        assertEquals(3, ready.routes.size)
        assertEquals(listOf(0, 1, 2), ready.routes.map { it.index })
        assertTrue(ready.routes.zip(routes).all { (info, r) -> info.route === r })
        for (info in ready.routes) {
            // What the map and the HUD read lazily was built here (off the main thread in the app).
            assertTrue(built(info, "levelsGeoJson"))
            assertTrue(built(info, "alternateFeatures"))
            assertTrue(built(info, "highway"))
            assertEquals(MapController.lineFeature(info.line), info.lineGeoJson)
            assertEquals(6_000, info.line.size)
            assertTrue(info.runs.isNotEmpty())
            assertTrue(info.length in 120_000.0..130_000.0)
        }
        val plain = ready.routes.map { RouteStats(it.duration, it.length) }
        assertEquals(plain, ready.stats)
        assertEquals(ModeTags.tags(TravelMode.DRIVE, plain), ready.tags)
    }

    @Test
    fun noRoutesNothingToShow() {
        val ready = RoutePrep.prepare(emptyList(), TravelMode.WALK)
        assertTrue(ready.routes.isEmpty() && ready.stats.isEmpty() && ready.tags.isEmpty())
    }

    @Test
    fun oneRouteForAChangedDestination() {
        val r = LongRoutes.route(points = 400)
        val info = RoutePrep.single(r, 0, TravelMode.BIKE)
        assertTrue(info.route === r)
        assertEquals(TravelMode.BIKE, info.mode)
        assertTrue(built(info, "levelsGeoJson"))
    }
}
