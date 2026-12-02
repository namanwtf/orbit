package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.junit.Test

/** The pan-vs-rotate/tilt/zoom decision: a rotate, tilt or pinch keeps follow, a plain drag pans. */
class GestureClassifierTest {
    private val amsterdam = LngLat(4.9, 52.37)

    /** A centre moved [px] on-screen pixels east of [amsterdam] at [zoom]. */
    private fun movedEast(px: Double, zoom: Double): LngLat {
        val mpp = GestureClassifier.metersPerPixel(amsterdam.lat, zoom)
        return LngLat(amsterdam.lon + (px * mpp) / (111_320 * Math.cos(amsterdam.lat * Math.PI / 180)), amsterdam.lat)
    }

    @Test
    fun aRotateInPlaceKeepsFollow() {
        // Two-finger rotate about an on-screen focal point: the view turned 40° and MapLibre dragged
        // the padded nav target well past the pixel threshold, but nothing was panned — keep follow.
        val drifted = movedEast(90.0, 16.0)
        assertTrue(GestureClassifier.isPan(amsterdam, drifted, 16.0)) // centre-distance alone (the old bug): a pan
        assertFalse(GestureClassifier.isPan(amsterdam, drifted, 16.0, bearingDeltaDeg = 40.0)) // judged by the turn: not a pan
        // A turn across the 360/0 wrap is still a turn (the caller normalises with angleDelta).
        assertFalse(GestureClassifier.isPan(amsterdam, drifted, 16.0, bearingDeltaDeg = 15.0))
    }

    @Test
    fun aTiltKeepsFollow() {
        // Two-finger vertical drag that raised the pitch by 25°: a tilt in place, not a pan.
        val drifted = movedEast(90.0, 16.0)
        assertFalse(GestureClassifier.isPan(amsterdam, drifted, 16.0, pitchDeltaDeg = 25.0))
        assertFalse(GestureClassifier.isPan(amsterdam, drifted, 16.0, pitchDeltaDeg = -25.0))
    }

    @Test
    fun aPinchThatDriftsTheCentreStillKeepsFollow() {
        // A pinch about an off-centre focal point moves the centre, but the zoom change marks it a
        // zoom in place: keep follow (and keep the user's zoom), do not drop to browse.
        val drifted = movedEast(100.0, 17.0)
        assertFalse(GestureClassifier.isPan(amsterdam, drifted, 17.0, zoomDelta = 1.5))
    }

    @Test
    fun aSmallCentreWobbleDuringANudgeKeepsFollow() {
        // A tiny drift with no real turn/tilt/zoom (a few px, well under the pan threshold) is not a pan.
        assertFalse(GestureClassifier.isPan(amsterdam, movedEast(6.0, 17.0), 17.0))
    }

    @Test
    fun aPlainDragStillDropsFollow() {
        // One-finger drag away: the centre moved past the threshold with no turn, tilt or zoom — a pan.
        assertTrue(GestureClassifier.isPan(amsterdam, movedEast(200.0, 16.0), 16.0))
        // Incidental sub-deadband jitter in bearing/pitch/zoom does not save a real drag from panning.
        assertTrue(GestureClassifier.isPan(amsterdam, movedEast(200.0, 16.0), 16.0, bearingDeltaDeg = 1.0, pitchDeltaDeg = 0.5, zoomDelta = 0.02))
    }

    @Test
    fun aLongDragOverridesEvenARotate() {
        // Turning *and* hauling the map a long way is a deliberate relocation: drop follow anyway.
        assertTrue(GestureClassifier.isPan(amsterdam, movedEast(400.0, 16.0), 16.0, bearingDeltaDeg = 60.0))
    }

    @Test
    fun aDragThatAlsoTurnsTheViewReleasesFollowOnceTheCentreMovesFar() {
        // The override is low so a drag that happens to tilt or turn a little does not leave the
        // screen-pinned car riding along with the finger: past it, follow drops.
        assertEquals(120.0, GestureClassifier.PAN_OVERRIDE_PX, 0.0)
        assertTrue(GestureClassifier.isPan(amsterdam, movedEast(150.0, 16.0), 16.0, bearingDeltaDeg = 12.0))
        assertTrue(GestureClassifier.isPan(amsterdam, movedEast(150.0, 16.0), 16.0, pitchDeltaDeg = 8.0, zoomDelta = 0.3))
        // Just under the override a turn/tilt in place still keeps follow.
        assertFalse(GestureClassifier.isPan(amsterdam, movedEast(110.0, 16.0), 16.0, bearingDeltaDeg = 12.0))
    }

    @Test
    fun aStationaryCentreRotateOrTiltNeverPans() {
        // The 3D car must survive a pure rotate/tilt: the centre barely moves, so it is never a pan.
        val wobble = movedEast(4.0, 16.0)
        assertFalse(GestureClassifier.isPan(amsterdam, wobble, 16.0, bearingDeltaDeg = 90.0))
        assertFalse(GestureClassifier.isPan(amsterdam, wobble, 16.0, pitchDeltaDeg = 40.0))
        assertFalse(GestureClassifier.isPan(amsterdam, amsterdam, 16.0, bearingDeltaDeg = 180.0, pitchDeltaDeg = 30.0, zoomDelta = 2.0))
    }

    @Test
    fun aPinchThatKeepsTheCentreIsNotAPan() {
        // Same centre, only the zoom changed (a pinch from 15 to 18): never a pan, however far it zooms.
        assertFalse(GestureClassifier.isPan(amsterdam, amsterdam, 15.0))
        assertFalse(GestureClassifier.isPan(amsterdam, amsterdam, 18.0))
        // A tiny wobble of a few pixels during the pinch still is not a pan.
        val mpp = GestureClassifier.metersPerPixel(amsterdam.lat, 17.0)
        val wobble = LngLat(amsterdam.lon + (5 * mpp) / (111_320 * Math.cos(amsterdam.lat * Math.PI / 180)), amsterdam.lat)
        assertFalse(GestureClassifier.isPan(amsterdam, wobble, 17.0))
    }

    @Test
    fun dragThatMovesTheCentreIsAPan() {
        // A clear drag across the screen (well over the pixel threshold) at a street zoom.
        val mpp = GestureClassifier.metersPerPixel(amsterdam.lat, 16.0)
        val far = LngLat(amsterdam.lon + (200 * mpp) / (111_320 * Math.cos(amsterdam.lat * Math.PI / 180)), amsterdam.lat)
        assertTrue(GestureClassifier.isPan(amsterdam, far, 16.0))
    }

    @Test
    fun theThresholdIsInScreenPixelsNotMetres() {
        // The same ground distance is a pan when zoomed in (many pixels) but not when zoomed far out.
        val north = LngLat(amsterdam.lon, amsterdam.lat + 0.0005) // ~55 m
        assertTrue(haversine(amsterdam, north) > 40.0)
        assertTrue(GestureClassifier.isPan(amsterdam, north, 18.0)) // zoomed in: many pixels
        assertFalse(GestureClassifier.isPan(amsterdam, north, 9.0)) // zoomed out: a pixel or two
    }

    @Test
    fun aDegenerateZoomNeverThrows() {
        assertFalse(GestureClassifier.isPan(amsterdam, amsterdam, Double.NEGATIVE_INFINITY))
    }
}
