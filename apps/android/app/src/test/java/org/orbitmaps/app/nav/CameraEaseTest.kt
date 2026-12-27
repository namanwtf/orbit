package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The follow-zoom hysteresis math (nav/CameraEase): a speed bucket, once committed to, is held
 * until the speed moves a clear margin past its edge, so a speed hovering on a boundary does not
 * flip the zoom between two levels every fix.
 */
class CameraEaseTest {
    private val bucket = CameraModel.SPEED_BUCKET_MPS // 2.5 m/s
    private val margin = CameraEase.ZOOM_HYSTERESIS_MPS // 1.0 m/s

    @Test
    fun firstFixUsesThePlainSpeedBucket() {
        // NaN "no previous bucket": the first follow pose is the speed-based one, no lag.
        for (s in listOf(0.0, 1.0, 2.5, 3.8, 6.0, 6.5, 13.0, 27.0)) {
            assertEquals(
                "first fix at $s",
                CameraModel.bucketedSpeedMps(s),
                CameraEase.zoomBucketMps(Double.NaN, s),
                1e-9,
            )
        }
    }

    @Test
    fun negativeSpeedIsClampedToZero() {
        // A negative/garbage speed never produces a negative bucket, whatever the previous one.
        assertEquals(0.0, CameraEase.zoomBucketMps(Double.NaN, -5.0), 1e-9)
        assertEquals(0.0, CameraEase.zoomBucketMps(2.5, -5.0), 1e-9)
    }

    @Test
    fun theResultIsAlwaysAWholeBucket() {
        var prev = Double.NaN
        for (s in generateSequence(0.0) { it + 0.37 }.takeWhile { it <= 40.0 }) {
            val b = CameraEase.zoomBucketMps(prev, s)
            assertEquals("whole bucket at $s", 0.0, b % bucket, 1e-9)
            assertTrue(b >= 0.0)
            prev = b
        }
    }

    @Test
    fun aSpeedHoveringOnAnEdgeDoesNotFlipTheBucket() {
        // Committed at 5.0 m/s (18 km/h). The 5.0 <-> 7.5 edge is at 6.25; cruise either side of it.
        var prev = 5.0
        for (s in listOf(6.0, 6.5, 6.1, 6.4, 5.9, 6.6, 6.2)) {
            prev = CameraEase.zoomBucketMps(prev, s)
            assertEquals("no flip at $s", 5.0, prev, 1e-9)
        }
    }

    @Test
    fun itCommitsUpOnlyPastTheEdgePlusMargin() {
        val edge = 5.0 + bucket / 2.0 // 6.25
        // Just short of edge + margin: held.
        assertEquals(5.0, CameraEase.zoomBucketMps(5.0, edge + margin - 0.05), 1e-9)
        // At edge + margin: commits to the next bucket.
        assertEquals(7.5, CameraEase.zoomBucketMps(5.0, edge + margin + 0.05), 1e-9)
    }

    @Test
    fun itCommitsDownOnlyBelowTheEdgeMinusMargin() {
        val edge = 7.5 - bucket / 2.0 // 6.25
        // Just above edge - margin: held.
        assertEquals(7.5, CameraEase.zoomBucketMps(7.5, edge - margin + 0.05), 1e-9)
        // At edge - margin: drops to the lower bucket.
        assertEquals(5.0, CameraEase.zoomBucketMps(7.5, edge - margin - 0.05), 1e-9)
    }

    @Test
    fun aLargeJumpIsFollowedAtOnceNotLagged() {
        // Pulling onto a motorway: several buckets up in one fix, taken immediately.
        assertEquals(CameraModel.bucketedSpeedMps(30.0), CameraEase.zoomBucketMps(0.0, 30.0), 1e-9)
        assertEquals(30.0, CameraEase.zoomBucketMps(0.0, 30.0), 1e-9)
        // Braking hard to a stop: taken immediately too.
        assertEquals(0.0, CameraEase.zoomBucketMps(30.0, 0.0), 1e-9)
    }

    @Test
    fun aSteadyRampCommitsEachBucketOnceWithNoSkipOrChatter() {
        // Accelerating smoothly from rest: the bucket only ever rises, one step at a time, and each
        // step lands on a real whole bucket (never skipped, never bounced back).
        var prev = Double.NaN
        var last = -1.0
        for (s in generateSequence(0.0) { it + 0.1 }.takeWhile { it <= 30.0 }) {
            val b = CameraEase.zoomBucketMps(prev, s)
            assertTrue("never steps backwards on a monotonic ramp (s=$s)", b >= (if (prev.isNaN()) 0.0 else prev) - 1e-9)
            if (b != last && last >= 0.0) {
                assertEquals("rises exactly one bucket at a time", bucket, b - last, 1e-9)
            }
            last = b
            prev = b
        }
        assertEquals("reaches the top bucket for 30 m/s", CameraModel.bucketedSpeedMps(30.0), prev, 1e-9)
    }

    @Test
    fun theHoldBandStaysInsideTheTwoNeighbouringBuckets() {
        // The commit thresholds must fall inside the neighbouring buckets' own ranges, so a single
        // bucket is never skipped by the hysteresis. Check every edge up to a high speed.
        var edge = bucket / 2.0
        while (edge < 30.0) {
            val lower = edge - bucket / 2.0
            val upper = edge + bucket / 2.0
            // Committing up from `lower` happens at edge + margin, which must still round to `upper`.
            assertEquals(upper, CameraModel.bucketedSpeedMps(edge + margin), 1e-9)
            // Committing down from `upper` happens at edge - margin, which must still round to `lower`.
            assertEquals(lower, CameraModel.bucketedSpeedMps(edge - margin), 1e-9)
            edge += bucket
        }
    }

    @Test
    fun marginIsSmallerThanHalfABucketSoItCannotSkip() {
        // The commit margin must stay under half a bucket, or a threshold would land in a bucket
        // two away and the hysteresis could skip a level.
        assertTrue("margin must be under half a bucket", margin < bucket / 2.0)
        assertTrue("margin must be positive to have any effect", margin > 0.0)
    }
}
