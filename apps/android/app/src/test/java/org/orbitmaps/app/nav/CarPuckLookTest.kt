package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class CarPuckLookTest {
    @Test
    fun theSpriteSetHasAFrameEveryFiveDegreesFromZeroToSixty() {
        assertEquals((0..60 step 5).toList(), CarSprite.pitches())
        assertEquals(13, CarSprite.pitches().size)
    }

    @Test
    fun theBucketIsTheNearestFiveDegreeStepClampedToTheSetAndMirrorsTheFocalCar() {
        // The follow car (ui/NavHud.CarSprite) picks its frame with this exact formula; both call
        // CarSprite.bucket so they can never drift. Pinned here so a change to one is a change to both.
        for (tenth in 0..700) {
            val p = tenth / 10.0
            assertEquals(((p / 5.0).roundToInt() * 5).coerceIn(0, 60), CarSprite.bucket(p))
        }
        assertEquals(0, CarSprite.bucket(0.0))
        assertEquals(0, CarSprite.bucket(2.4))
        assertEquals(5, CarSprite.bucket(6.0))
        assertEquals(45, CarSprite.bucket(44.0))
        assertEquals(60, CarSprite.bucket(60.0))
        // Clamped: a pitch past the set still lands on an existing frame.
        assertEquals(60, CarSprite.bucket(75.0))
        assertTrue(CarSprite.bucket(33.0) in CarSprite.pitches())
    }

    @Test
    fun aTiltedMapWithTheCarPointingAwayGetsTheStandingChaseSprite() {
        // Camera looking the same way the car drives (its rear 3/4): the 3D chase sprite, matching the pitch.
        val look = CarPuckLook.of(cameraPitchDeg = 50.0, cameraBearingDeg = 90.0, carBearingDeg = 90.0)
        assertTrue(look.chase)
        assertEquals(CarSprite.bucket(50.0), look.spritePitch)
        assertEquals(50, look.spritePitch)
    }

    @Test
    fun aNearFlatMapKeepsTheFlatTopDownCarEvenWhenTheCarPointsAway() {
        // Below the pitch threshold the top-down car reads better than a car standing up on flat ground.
        val look = CarPuckLook.of(cameraPitchDeg = 10.0, cameraBearingDeg = 0.0, carBearingDeg = 0.0)
        assertFalse(look.chase)
        assertEquals(0, look.spritePitch)
    }

    @Test
    fun aMapRotatedSoTheCarFacesAcrossOrTowardTheViewerFallsBackToFlat() {
        // Tilted enough, but the car faces across the view (90° off the camera): no rear 3/4, so flat.
        assertFalse(CarPuckLook.of(45.0, cameraBearingDeg = 0.0, carBearingDeg = 90.0).chase)
        // Facing toward the viewer (180° off): flat.
        assertFalse(CarPuckLook.of(45.0, cameraBearingDeg = 0.0, carBearingDeg = 180.0).chase)
    }

    @Test
    fun theThresholdsAreTheEdgeOfTheChaseLook() {
        // Exactly at the pitch floor and the away limit still counts as the rear 3/4 (inclusive).
        assertTrue(CarPuckLook.of(CarPuckLook.MIN_CHASE_PITCH_DEG, 0.0, CarPuckLook.MAX_AWAY_DEG).chase)
        // A hair flatter, or a hair more turned, and it is the flat car.
        assertFalse(CarPuckLook.of(CarPuckLook.MIN_CHASE_PITCH_DEG - 0.1, 0.0, 0.0).chase)
        assertFalse(CarPuckLook.of(45.0, 0.0, CarPuckLook.MAX_AWAY_DEG + 0.1).chase)
    }

    @Test
    fun theAwayAngleIsTheShortestOneAcrossNorth() {
        // Camera at 10°, car at 350°: the gap across north is 20°, well within the limit — chase.
        assertTrue(CarPuckLook.of(45.0, cameraBearingDeg = 10.0, carBearingDeg = 350.0).chase)
        // And it is symmetric: swapping the two gives the same decision.
        assertTrue(CarPuckLook.of(45.0, cameraBearingDeg = 350.0, carBearingDeg = 10.0).chase)
    }
}
