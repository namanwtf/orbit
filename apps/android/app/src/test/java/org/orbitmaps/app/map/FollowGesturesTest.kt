package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.map.FollowGestures.Companion.ACTION_CANCEL
import org.orbitmaps.app.map.FollowGestures.Companion.ACTION_DOWN
import org.orbitmaps.app.map.FollowGestures.Companion.ACTION_POINTER_DOWN
import org.orbitmaps.app.map.FollowGestures.Companion.ACTION_POINTER_UP
import org.orbitmaps.app.map.FollowGestures.Companion.ACTION_UP
import org.orbitmaps.app.map.FollowGestures.Threshold

class FollowGesturesTest {
    @Test
    fun aOneFingerDragLetsGoOfFollowAtItsFirstMove() {
        val g = FollowGestures()
        assertNull(g.onTouch(ACTION_DOWN, 1, following = true))
        assertTrue(g.fingersDown)
        // The first move of the drag is the pan: follow ends before the map has moved.
        assertTrue(g.onMoveBegin(1, following = true))
        assertFalse(g.interruptPending)
        assertNull(g.onTouch(ACTION_UP, 1, following = false))
        assertFalse(g.fingersDown)
    }

    @Test
    fun aDragWhileNotFollowingIsStillADrag() {
        // Free look, the overview or the browse map: a drag is reported (it ends the overview) and moves the map.
        val g = FollowGestures()
        g.onTouch(ACTION_DOWN, 1, following = false)
        assertTrue(g.onMoveBegin(1, following = false))
        g.onTouch(ACTION_POINTER_DOWN, 2, following = false)
        assertEquals(Threshold.DEFAULT, g.threshold)
        assertTrue(g.onMoveBegin(2, following = false))
    }

    @Test
    fun aPinchOrTwistWhileFollowingDoesNotSlideTheMap() {
        val g = FollowGestures()
        g.onTouch(ACTION_DOWN, 1, following = true)
        // The second finger raises the move threshold before MapLibre sees it, so the centre
        // wander of a pinch or twist does not drag the map out from under the car.
        assertEquals(Threshold.MULTI_FINGER, g.onTouch(ACTION_POINTER_DOWN, 2, following = true))
        assertEquals(2, g.pointers)
        // Moved past even the raised bar: a deliberate two-finger drag, which lets go of follow.
        assertTrue(g.onMoveBegin(2, following = true))
        // All fingers up: back to MapLibre's own threshold for the next gesture.
        assertNull(g.onTouch(ACTION_POINTER_UP, 2, following = true))
        assertEquals(1, g.pointers)
        assertEquals(Threshold.DEFAULT, g.onTouch(ACTION_UP, 1, following = true))
        assertEquals(Threshold.DEFAULT, g.threshold)
    }

    @Test
    fun aSeveralFingerMoveThatBeganBelowTheRaisedBarIsStoppedNotPanned() {
        // Both fingers landed in one frame and MapLibre began a move before the bar was raised.
        val g = FollowGestures()
        g.onTouch(ACTION_DOWN, 1, following = true)
        g.threshold.let { assertEquals(Threshold.DEFAULT, it) }
        assertFalse(g.onMoveBegin(2, following = true))
        assertEquals(Threshold.MULTI_FINGER, g.threshold)
        assertTrue(g.interruptPending)
        g.interrupted()
        assertFalse(g.interruptPending)
        // Once past the raised bar it is a drag.
        assertTrue(g.onMoveBegin(2, following = true))
    }

    @Test
    fun theFollowCameraHoldsItsMovesWhileAnyFingerIsDown() {
        val g = FollowGestures()
        assertFalse(g.fingersDown)
        g.onTouch(ACTION_DOWN, 1, following = true)
        g.onTouch(ACTION_POINTER_DOWN, 2, following = true)
        g.onTouch(ACTION_POINTER_UP, 2, following = true)
        assertTrue(g.fingersDown)
        g.onTouch(ACTION_CANCEL, 1, following = true)
        assertFalse(g.fingersDown)
        assertFalse(g.interruptPending)
        assertEquals(Threshold.DEFAULT, g.threshold)
    }

    @Test
    fun theActionCodesAreAndroidsMaskedActions() {
        assertEquals(android.view.MotionEvent.ACTION_DOWN, ACTION_DOWN)
        assertEquals(android.view.MotionEvent.ACTION_UP, ACTION_UP)
        assertEquals(android.view.MotionEvent.ACTION_CANCEL, ACTION_CANCEL)
        assertEquals(android.view.MotionEvent.ACTION_POINTER_DOWN, ACTION_POINTER_DOWN)
        assertEquals(android.view.MotionEvent.ACTION_POINTER_UP, ACTION_POINTER_UP)
    }
}
