package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The driving car sprite is sized from the map zoom so it sits on the road at
 * its real footprint instead of a fixed screen size — the owner's "why is the
 * car bigger than the building?" bug. These check the pure sizing maths: the
 * car reads as a real car against a real building footprint at a typical nav
 * zoom, it grows with the zoom, and it is clamped so it can neither vanish nor
 * explode. The exact on-screen look still needs the CI emulator frames and a
 * phone; these only pin the arithmetic.
 */
class CarScaleTest {
    /** At a city nav zoom the car's on-road length is far smaller than a building footprint. */
    @Test
    fun theCarReadsSmallerThanABuildingAtACityNavZoom() {
        // Amsterdam, crawling in a city: CameraModel.zoomFor(0) = 18.
        val lat = 52.0
        val zoom = 18.0
        val mpd = CarScale.metersPerDp(lat, zoom)
        // A real 4.5 m car, in dp on the road.
        val carRoadDp = CarScale.CAR_LENGTH_M / mpd
        // A modest 20 m building footprint, in the same dp.
        val buildingDp = 20.0 / mpd
        // The car must read as a car, clearly smaller than the building — the whole point of the fix.
        assertTrue("car $carRoadDp dp should be well under the building $buildingDp dp", carRoadDp < buildingDp * 0.5)
        // Even the sprite canvas (a little larger than the car art) stays under the building.
        val canvasDp = CarScale.rawSpriteDp(lat, zoom)
        assertTrue("sprite canvas $canvasDp dp should stay under the building $buildingDp dp", canvasDp < buildingDp)
    }

    /** The ground resolution halves each zoom level, so the sprite doubles (before clamping). */
    @Test
    fun theSpriteScalesWithTheMap() {
        val lat = 0.0
        val near = CarScale.rawSpriteDp(lat, 19.0)
        val far = CarScale.rawSpriteDp(lat, 18.0)
        assertEquals(2.0, near / far, 1e-6)
        // And the clamped, quantised size never shrinks as the user zooms in.
        var last = 0
        var z = 10.0
        while (z <= 21.0) {
            val s = CarScale.spriteDp(z, lat)
            assertTrue("size must not shrink with zoom (z=$z)", s >= last)
            last = s
            z += 0.5
        }
    }

    /** The ground resolution at lat/zoom is the Web-Mercator 512-dp-tile value. */
    @Test
    fun theGroundResolutionMatchesWebMercator() {
        // 40_075_016.686 / (512 * 2^19) at the equator.
        assertEquals(0.149_291_1, CarScale.metersPerDp(0.0, 19.0), 1e-6)
        // cos(60°) = 0.5, so a mid-high latitude halves the metres per dp.
        assertEquals(
            CarScale.metersPerDp(0.0, 19.0) * 0.5,
            CarScale.metersPerDp(60.0, 19.0),
            1e-9,
        )
    }

    /** Clamped so it can neither vanish when zoomed out nor explode when zoomed in. */
    @Test
    fun theSizeIsClamped() {
        // Zoomed right out: a true-scale car would be sub-pixel, so it floors at MIN_DP.
        assertEquals(CarScale.MIN_DP, CarScale.spriteDp(10.0, 0.0))
        assertEquals(CarScale.MIN_DP, CarScale.spriteDp(3.0, 0.0))
        // Zoomed far in: it caps at MAX_DP rather than filling the screen.
        assertEquals(CarScale.MAX_DP, CarScale.spriteDp(22.0, 0.0))
        // A degenerate (non-positive) resolution falls back to the cap, never a divide blow-up.
        assertEquals(CarScale.MAX_DP.toDouble(), CarScale.rawSpriteDp(0.0, Double.POSITIVE_INFINITY), 0.0)
        // Everything in between stays inside the band.
        var z = 10.0
        while (z <= 21.0) {
            val s = CarScale.spriteDp(z, 40.0)
            assertTrue(s in CarScale.MIN_DP..CarScale.MAX_DP)
            z += 0.25
        }
    }

    /** The zoom is quantised, so small camera eases do not resize the sprite every frame. */
    @Test
    fun theSizeIsQuantisedByZoomStep() {
        // Two zooms within one step round to the same size (no per-frame resize while easing).
        assertEquals(CarScale.spriteDp(19.00, 0.0), CarScale.spriteDp(19.20, 0.0))
        // A full step apart, the size is allowed to differ.
        assertTrue(CarScale.spriteDp(19.0, 0.0) <= CarScale.spriteDp(20.0, 0.0))
    }
}
