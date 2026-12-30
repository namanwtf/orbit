package org.orbitmaps.app.nav

/**
 * Small, pure damping helpers that steady the follow camera's *targets* so a
 * parameter sitting on a threshold does not flip back and forth and make the map
 * hunt. The between-fix glide (nav/FollowGlide) already eases smoothly from one
 * target to the next; this keeps those targets from chattering in the first place.
 *
 * Stateless and allocation-free: the follow camera (nav/FollowCamera) holds the
 * little state these need — the bucket last committed to — and calls in once per
 * fix. Nothing here runs a loop, so the app keeps its render-on-change,
 * no-idle-frame stance (docs/battery.md); this only decides *when* a step happens,
 * never adds work between fixes.
 */
object CameraEase {
    /**
     * How far past a speed bucket's edge (m/s) the driver must sustain before the
     * follow zoom commits to the next bucket. A little under half a bucket, so the
     * hold band stays inside the two neighbouring buckets and a single bucket is
     * never skipped. ≈ 3.6 km/h of slack on top of CameraModel's 2.5 m/s (≈ 9 km/h)
     * buckets.
     */
    const val ZOOM_HYSTERESIS_MPS = 1.0

    /**
     * The speed bucket the follow zoom should use this fix, given the one it used
     * last ([prevBucketMps]).
     *
     * [CameraModel.zoomFor] already snaps speed to [CameraModel.SPEED_BUCKET_MPS],
     * so the zoom is a step function and steady cruising asks for no zoom change.
     * But a speed hovering right on a bucket edge — the usual stop-start of town
     * traffic, or a steady cruise whose GPS speed wanders a km/h either side of a
     * boundary — crosses that edge every other fix, so the zoom baseline flips
     * between two levels and the camera hunts in and out. This adds a Schmitt-trigger
     * hold: the bucket committed to last is kept until the raw speed moves a full
     * [ZOOM_HYSTERESIS_MPS] past the edge of that bucket, so the baseline only moves
     * on a real, sustained speed change. A large jump (several buckets at once —
     * pulling onto a motorway, or braking to a stop) is followed at once, never
     * lagged, because the far bucket is already well past the edge.
     *
     * [prevBucketMps] is NaN before the first fix (and after a reset): the plain
     * bucket is used then, so the first follow pose is the speed-based one with no
     * lag. The result is always a multiple of [CameraModel.SPEED_BUCKET_MPS] — exactly
     * what [CameraModel.bucketedSpeedMps] returns — so feeding it back through
     * [CameraModel.zoomFor] changes nothing but the moment the step happens.
     */
    fun zoomBucketMps(prevBucketMps: Double, speedMps: Double): Double {
        val s = speedMps.coerceAtLeast(0.0)
        val plain = CameraModel.bucketedSpeedMps(s)
        if (prevBucketMps.isNaN() || plain == prevBucketMps) return plain
        val half = CameraModel.SPEED_BUCKET_MPS / 2.0
        return if (plain > prevBucketMps) {
            // Speeding up: commit only once the speed is past the shared edge by the margin.
            if (s >= prevBucketMps + half + ZOOM_HYSTERESIS_MPS) plain else prevBucketMps
        } else {
            // Slowing down: likewise, a margin below the edge.
            if (s <= prevBucketMps - half - ZOOM_HYSTERESIS_MPS) plain else prevBucketMps
        }
    }
}
