package org.orbitmaps.app.nav

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.geo.LngLat

class CameraNoticeTest {
    private val camera = RoadFeature("camera", LngLat(77.21, 28.63), "", "maxspeed=50")
    private val other = RoadFeature("camera", LngLat(77.25, 28.60), "", "maxspeed=60")

    @Test
    fun aCameraIsAnnouncedOnce() {
        assertTrue(CameraNotice.isNew(RouteFeature(camera, 1_200.0), null))
        assertFalse(CameraNotice.isNew(RouteFeature(camera, 1_200.0), camera))
    }

    @Test
    fun theSameCameraAfterARerouteIsNotAnnouncedAgain() {
        // The reroute matched the features onto the new route: the camera has a new distance along it.
        assertFalse(CameraNotice.isNew(RouteFeature(camera, 340.0, offset = 2.0), camera))
    }

    @Test
    fun theNextCameraIsAnnounced() {
        assertTrue(CameraNotice.isNew(RouteFeature(other, 2_000.0), camera))
        assertFalse(CameraNotice.isNew(null, camera))
    }
}
