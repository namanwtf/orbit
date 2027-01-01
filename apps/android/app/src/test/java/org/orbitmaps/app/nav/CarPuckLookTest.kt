package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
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
    fun theChaseBandCoversTheFullCircleSoEveryFrameReadsAsAThreeDimensionalCar() {
        // The toward-camera frames are now baked in elevation (car3d.ts drops the camera as the car
        // turns to face the viewer), so the upright chase billboard reads as a 3D car at every
        // relative yaw — the band is the full half-circle and every grid frame qualifies.
        assertEquals(180, CarSprite.CHASE_YAW_BAND)
        for (yaw in CarSprite.yaws()) {
            assertTrue("yaw $yaw", CarSprite.readsAsChase(yaw))
        }
        // Rear 3/4, side-on (~90/270) and head-on (~180) all read as a 3D car now.
        assertTrue(CarSprite.readsAsChase(0))
        assertTrue(CarSprite.readsAsChase(60))
        assertTrue(CarSprite.readsAsChase(90))
        assertTrue(CarSprite.readsAsChase(180))
        assertTrue(CarSprite.readsAsChase(270))
        assertTrue(CarSprite.readsAsChase(300))
    }

    @Test
    fun theMapPuckCarIsAlwaysTheFlatGroundPlaneCarAtEveryOrbitAndTilt() {
        // The upright chase billboard is retired (owner ws413): a flat picture stood up to the screen
        // cannot sit on the road as the camera orbits. The car is now always the flat, ground-plane car
        // — [chase] false, no [sprite] — at every camera pitch, camera bearing and car heading. The
        // style layer (map/OrbitStyle PUCK_CAR_LAYER) lays it on the road and turns it by its bearing,
        // so it stays glued to the road and points the right way at every orbit without this choice
        // depending on the camera at all.
        for (pitch in listOf(0.0, 10.0, 25.0, 30.0, 45.0, 60.0, 80.0)) {
            for (camBearing in listOf(0.0, 90.0, 200.0, 350.0)) {
                for (carBearing in listOf(0.0, 45.0, 90.0, 180.0, 270.0, 300.0, 359.0)) {
                    val look = CarPuckLook.of(pitch, camBearing, carBearing)
                    assertFalse("pitch=$pitch cam=$camBearing car=$carBearing should be flat", look.chase)
                    assertNull("pitch=$pitch cam=$camBearing car=$carBearing should have no sprite", look.sprite)
                }
            }
        }
    }

    @Test
    fun aTiltedMapWithTheCarFacingAwayIsStillTheFlatCarNotAnUprightBillboard() {
        // The exact case the retired billboard used to stand up (high tilt, car pointing away from the
        // camera): now flat, so the car never detaches from the road as the camera is moved around it.
        CarPuckLook.of(cameraPitchDeg = 60.0, cameraBearingDeg = 90.0, carBearingDeg = 90.0).let {
            assertFalse(it.chase)
            assertNull(it.sprite)
        }
    }

    @Test
    fun theFocalSpritePathStaysLatinDigitsUnderAnyDeviceLocale() {
        // On a locale whose default digits are not 0-9 (Arabic-Indic here; Devanagari on many
        // Indian phones) a default-locale "%02d" turns the pitch into non-ASCII digits, so the
        // follow car's asset name (ui/NavHud.CarSprite) no longer matches a packaged file, every
        // sprite fails to open, and the 3D car silently falls back to the flat arrow. focalSprite
        // pins the number to Locale.ROOT, so the path is the same in every locale.
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale("ar"))
            for (p in CarSprite.pitches()) {
                val path = CarSprite.focalSprite(p)
                assertEquals(String.format(Locale.ROOT, "car/car-p%02d.png", p), path)
                assertTrue(path, path.matches(Regex("""car/car-p[0-9]{2}\.png""")))
            }
        } finally {
            Locale.setDefault(original)
        }
    }
}
