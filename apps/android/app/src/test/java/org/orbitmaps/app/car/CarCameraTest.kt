package org.orbitmaps.app.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.CameraModel
import org.orbitmaps.app.nav.TravelMode

class CarCameraTest {
    private val here = LngLat(4.9, 52.37)

    @Test
    fun browsingIsNorthUpAndFlat() {
        val p = CarCamera.pose(here, heading = 123.0, speedMps = 12.0, navigating = false, lastBearing = 40.0)
        assertEquals(0.0, p.bearing, 0.0)
        assertEquals(0.0, p.tilt, 0.0)
        assertEquals(CarCamera.BROWSE_ZOOM, p.zoom, 0.0)
        assertEquals(here, p.center)
    }

    @Test
    fun navigatingFollowsTheHeadingTiltedAndZoomsOutWithSpeed() {
        val slow = CarCamera.pose(here, 90.0, 2.0, true, 0.0)
        val fast = CarCamera.pose(here, 90.0, 30.0, true, 0.0)
        assertEquals(90.0, slow.bearing, 0.0)
        assertEquals(CarCamera.NAV_TILT, slow.tilt, 0.0)
        assertTrue(fast.zoom < slow.zoom)
        assertTrue(slow.zoom <= CameraModel.MAX_FOLLOW_ZOOM)
        assertTrue(fast.zoom >= CameraModel.MIN_FOLLOW_ZOOM)
        // A car screen is a little further out than the phone at the same speed.
        assertEquals(CameraModel.zoomFor(2.0) + CarCamera.ZOOM_OFFSET, slow.zoom, 1e-9)
    }

    @Test
    fun withoutAHeadingTheLastBearingIsKept() {
        assertEquals(215.0, CarCamera.pose(here, null, 0.0, true, 215.0).bearing, 0.0)
    }

    @Test
    fun theHeadingIsKeptInZeroTo360() {
        assertEquals(350.0, CarCamera.pose(here, -10.0, 5.0, true, 0.0).bearing, 1e-9)
        assertEquals(10.0, CarCamera.pose(here, 370.0, 5.0, true, 0.0).bearing, 1e-9)
    }

    @Test
    fun insetsAreWhatThePanelsCover() {
        // A 1000x600 surface; the host's panel covers the left 300 px and the top 80 px.
        val i = CarCamera.insets(left = 300, top = 80, right = 1000, bottom = 600, width = 1000, height = 600, lowerCar = false)
        assertEquals(CarCamera.Insets(left = 300, top = 80, right = 0, bottom = 0), i)
    }

    @Test
    fun theCarSitsLowerInTheFreeAreaWhileFollowing() {
        val flat = CarCamera.insets(0, 100, 1000, 600, 1000, 600, lowerCar = false)
        val low = CarCamera.insets(0, 100, 1000, 600, 1000, 600, lowerCar = true)
        assertEquals(flat.top + (500 * CarCamera.LOWER_SHARE).toInt(), low.top)
        assertEquals(flat.bottom, low.bottom)
        // The padded viewport's centre (where the car goes): 70 % down the free 500 px, below the middle.
        val carY = low.top + (600 - low.top - low.bottom) / 2
        assertEquals(100 + 350, carY)
    }

    @Test
    fun anEmptyOrNonsenseAreaMeansNoInsets() {
        assertEquals(CarCamera.Insets(0, 0, 0, 0), CarCamera.insets(0, 0, 0, 0, 1000, 600, true))
        assertEquals(CarCamera.Insets(0, 0, 0, 0), CarCamera.insets(500, 500, 100, 100, 1000, 600, false))
        assertEquals(CarCamera.Insets(0, 0, 0, 0), CarCamera.insets(0, 0, 100, 100, 0, 0, false))
    }

    @Test
    fun theInsetsStayInsideTheSurface() {
        val i = CarCamera.insets(-50, -20, 2000, 900, 1000, 600, false)
        assertEquals(CarCamera.Insets(0, 0, 0, 0), i)
    }

    @Test
    fun theDriveModeUsesTheSameSpeedZoomAsThePhone() {
        assertTrue(TravelMode.DRIVE.motorised)
        assertEquals(CameraModel.zoomFor(0.0) + CarCamera.ZOOM_OFFSET, CarCamera.pose(here, 0.0, 0.0, true, 0.0).zoom, 1e-9)
    }
}
