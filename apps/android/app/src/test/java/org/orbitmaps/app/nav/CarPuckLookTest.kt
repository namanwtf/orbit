package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class CarPuckLookTest {
    @Test
    fun theRearThreeQuarterSetHasAFrameEveryFiveDegreesFromZeroToSixty() {
        assertEquals((0..60 step 5).toList(), CarSprite.pitches())
        assertEquals(13, CarSprite.pitches().size)
    }

    @Test
    fun theRearThreeQuarterBucketIsTheNearestFiveDegreeStepClampedAndMirrorsTheFocalCar() {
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
    fun theChaseGridCoversPitchTwentyFiveToSixtyAndEveryFifteenDegreesOfYaw() {
        assertEquals((25..60 step 5).toList(), CarSprite.chasePitches())
        assertEquals(8, CarSprite.chasePitches().size)
        assertEquals((0 until 360 step 15).toList(), CarSprite.yaws())
        assertEquals(24, CarSprite.yaws().size)
        assertEquals(0, CarSprite.yaws().first())
        assertEquals(345, CarSprite.yaws().last())
    }

    @Test
    fun theChasePitchBucketIsTheNearestFiveDegreeStepClampedToTheGridsTwentyFiveToSixty() {
        assertEquals(25, CarSprite.chasePitch(25.0))
        assertEquals(25, CarSprite.chasePitch(27.0))
        assertEquals(30, CarSprite.chasePitch(28.0))
        assertEquals(45, CarSprite.chasePitch(44.0))
        assertEquals(60, CarSprite.chasePitch(60.0))
        // Clamped to the grid at both ends: a pitch below 25 (used only above 25 anyway) and above 60.
        assertEquals(25, CarSprite.chasePitch(10.0))
        assertEquals(60, CarSprite.chasePitch(80.0))
        for (p in 25..60) assertTrue(CarSprite.chasePitch(p.toDouble()) in CarSprite.chasePitches())
    }

    @Test
    fun theYawBucketIsTheNearestFifteenDegreesWrappedRoundTheClock() {
        // Nearest 15°, normalized to [0, 360). The seam at 0/360 wraps, so angles just under 360 round
        // up to 0 rather than to a 345-and-over step that does not exist.
        assertEquals(0, CarSprite.yawBucket(0.0))
        assertEquals(0, CarSprite.yawBucket(7.0))
        assertEquals(15, CarSprite.yawBucket(8.0)) // 8° is nearer 15 than 0 (7 vs 8)
        assertEquals(90, CarSprite.yawBucket(83.0)) // 83° → 90 (7 vs 8)
        assertEquals(90, CarSprite.yawBucket(90.0))
        assertEquals(180, CarSprite.yawBucket(180.0))
        assertEquals(270, CarSprite.yawBucket(270.0))
        // Wrap-around at the seam.
        assertEquals(345, CarSprite.yawBucket(345.0))
        assertEquals(345, CarSprite.yawBucket(352.0)) // nearer 345 than 360≡0 (7 vs 8)
        assertEquals(0, CarSprite.yawBucket(353.0)) // rounds up across the seam to 360 ≡ 0
        assertEquals(0, CarSprite.yawBucket(358.0))
        assertEquals(0, CarSprite.yawBucket(360.0))
        // Negative and out-of-range inputs normalize first.
        assertEquals(0, CarSprite.yawBucket(-1.0))
        assertEquals(345, CarSprite.yawBucket(-15.0))
        assertEquals(15, CarSprite.yawBucket(375.0))
        // Every bucket is one of the 24 grid yaws.
        for (d in 0 until 3600) assertTrue(CarSprite.yawBucket(d / 10.0) in CarSprite.yaws())
    }

    @Test
    fun theChaseSpriteNameIsZeroPaddedPitchAndYaw() {
        assertEquals("car-p25-y000", CarSprite.chaseSprite(25, 0))
        assertEquals("car-p45-y090", CarSprite.chaseSprite(45, 90))
        assertEquals("car-p60-y345", CarSprite.chaseSprite(60, 345))
        assertEquals("car-p05-y005", CarSprite.chaseSprite(5, 5))
    }

    @Test
    fun theRearBandIsSixtyDegreesEitherSideOfStraightBehind() {
        // The upright chase billboard reads as a 3D car only within 60° of the rear 3/4 (relative
        // yaw 0); outside it the baked frame is a side/front elevation that stands up like a wall.
        assertEquals(60, CarSprite.CHASE_YAW_BAND)
        for (yaw in CarSprite.yaws()) {
            assertEquals("yaw $yaw", yaw <= 60 || yaw >= 300, CarSprite.readsAsChase(yaw))
        }
        // The rear 3/4 and the three-quarter angles are chase; side-on (~90/270) and front (~180) are not.
        assertTrue(CarSprite.readsAsChase(0))
        assertTrue(CarSprite.readsAsChase(60))
        assertTrue(CarSprite.readsAsChase(300))
        assertFalse(CarSprite.readsAsChase(75))
        assertFalse(CarSprite.readsAsChase(90))
        assertFalse(CarSprite.readsAsChase(180))
        assertFalse(CarSprite.readsAsChase(270))
        assertFalse(CarSprite.readsAsChase(285))
    }

    @Test
    fun aTiltedMapGetsTheChaseSpriteWhileTheCarPointsRoughlyAwayFromTheCamera() {
        // Car heading = camera heading: relative yaw 0, the rear 3/4, at the camera's pitch bucket.
        CarPuckLook.of(cameraPitchDeg = 50.0, cameraBearingDeg = 90.0, carBearingDeg = 90.0).let {
            assertTrue(it.chase)
            assertEquals(CarSprite.chaseSprite(50, 0), it.sprite)
            assertEquals("car-p50-y000", it.sprite)
        }
        // Within the rear band either side of straight-behind the frame still reads as a 3D car.
        CarPuckLook.of(45.0, cameraBearingDeg = 0.0, carBearingDeg = 45.0).let {
            assertTrue(it.chase)
            assertEquals(CarSprite.chaseSprite(45, 45), it.sprite)
        }
        CarPuckLook.of(45.0, cameraBearingDeg = 0.0, carBearingDeg = 60.0).let {
            assertTrue(it.chase)
            assertEquals(CarSprite.chaseSprite(45, 60), it.sprite)
        }
        // And on the other side of straight-behind (wrapping past north).
        CarPuckLook.of(45.0, cameraBearingDeg = 60.0, carBearingDeg = 0.0).let {
            assertTrue(it.chase)
            assertEquals(CarSprite.chaseSprite(45, 300), it.sprite)
        }
    }

    @Test
    fun aCarFacingAcrossOrTowardTheViewerFallsBackToTheFlatTopDownCar() {
        // Past the rear band the upright billboard would be a flat side/front cutout "on a wall", so the
        // flat top-down car (OrbitStyle PUCK_CAR, which lies on the road) is used instead — no chase sprite.
        for (rel in listOf(75.0, 90.0, 135.0, 180.0, 225.0, 270.0, 285.0)) {
            val look = CarPuckLook.of(45.0, cameraBearingDeg = 0.0, carBearingDeg = rel)
            assertFalse("rel $rel should fall back to flat", look.chase)
            assertNull(look.sprite)
        }
        // The band edge: 60° off is still chase, but a bucket past it (75°) is flat.
        assertTrue(CarPuckLook.of(45.0, 0.0, 60.0).chase)
        assertFalse(CarPuckLook.of(45.0, 0.0, 75.0).chase)
    }

    @Test
    fun theRelativeBearingWrapsAcrossNorth() {
        // Camera at 10°, car at 350°: relative bearing −20 ≡ 340 → nearest yaw bucket 345.
        assertEquals(CarSprite.chaseSprite(45, 345), CarPuckLook.of(45.0, 10.0, 350.0).sprite)
        // Camera at 350°, car at 10°: relative bearing +20 → yaw bucket 15.
        assertEquals(CarSprite.chaseSprite(45, 15), CarPuckLook.of(45.0, 350.0, 10.0).sprite)
    }

    @Test
    fun aNearFlatMapKeepsTheFlatTopDownCarWhicheverWayTheCarPoints() {
        // Below the pitch threshold the top-down car reads better than a car standing up on flat ground.
        for (bearing in listOf(0.0, 90.0, 180.0, 270.0)) {
            val look = CarPuckLook.of(cameraPitchDeg = 10.0, cameraBearingDeg = 0.0, carBearingDeg = bearing)
            assertFalse(look.chase)
            assertNull(look.sprite)
        }
    }

    @Test
    fun thePitchFloorIsTheEdgeOfTheChaseLook() {
        // Exactly at the pitch floor is chase; a hair flatter is the flat car.
        CarPuckLook.of(CarPuckLook.MIN_CHASE_PITCH_DEG, 0.0, 0.0).let {
            assertTrue(it.chase)
            assertEquals(CarSprite.chaseSprite(25, 0), it.sprite)
        }
        CarPuckLook.of(CarPuckLook.MIN_CHASE_PITCH_DEG - 0.1, 0.0, 0.0).let {
            assertFalse(it.chase)
            assertNull(it.sprite)
        }
    }
}
