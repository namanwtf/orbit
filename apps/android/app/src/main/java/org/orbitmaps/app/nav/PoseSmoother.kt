package org.orbitmaps.app.nav

import org.orbitmaps.app.geo.angleDelta
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The pure maths that make the follow camera and the puck glide between the
 * ~1 Hz location fixes instead of teleporting each second.
 *
 * Nothing here holds state or runs a loop: [FollowCamera] calls it once per
 * fix and MapLibre eases the map between the two poses over [followDurationMs],
 * so the smoothing is driven by the fix cadence and the camera ease, never a
 * free-running animation — the app keeps its no-idle-frame stance.
 *
 *  - [easeBearing] turns the camera (and the car) toward a new heading along
 *    the shortest arc, with a dead-zone that swallows GPS heading noise so the
 *    car does not twitch, and a gentle per-fix rate limit so a sharp corner
 *    eases round instead of snapping. A hard step (not an exponential chase)
 *    reaches the target in a finite number of fixes and then stops exactly, so
 *    a steady road asks for no further move;
 *  - [fraction] is the ease-in-out curve of one between-fix glide (0 at the
 *    old pose, 1 at the new one), the shape MapLibre tweens the map along;
 *  - [followDurationMs] runs that glide a little longer than the gap between
 *    fixes, so the map is still moving when the next fix lands (no dead stop on
 *    a late fix) yet, being linear, never overshoots the target.
 */
object PoseSmoother {
    /** Signed shortest turn from [current] to [target], −180..180 (so 359°→1° is +2°, never −358°). */
    fun shortestDelta(current: Double, target: Double): Double = angleDelta(current, target)

    /**
     * The next shown bearing easing [current] toward [target]:
     *  - within [deadZoneDeg] of [current] nothing moves (heading noise, a road that barely bends);
     *  - otherwise a step of at most [maxStepDeg] along the shortest arc.
     *
     * Result normalised to 0..360.
     */
    fun easeBearing(current: Double, target: Double, deadZoneDeg: Double, maxStepDeg: Double): Double {
        val delta = angleDelta(current, target)
        if (abs(delta) <= deadZoneDeg) return norm(current)
        val step = delta.coerceIn(-maxStepDeg, maxStepDeg)
        return norm(current + step)
    }

    /**
     * Ease-in-out position of one between-fix glide: 0 at [elapsedMs] = 0, 1 at
     * (and past) [elapsedMs] = [durationMs], a smoothstep (soft start, soft
     * settle) in between. Clamped, so a late fix never drives it past 1.
     */
    fun fraction(elapsedMs: Long, durationMs: Long): Double {
        if (durationMs <= 0L) return 1.0
        val t = (elapsedMs.toDouble() / durationMs).coerceIn(0.0, 1.0)
        return t * t * (3.0 - 2.0 * t)
    }

    /**
     * How long to ease the map for one fix whose gap to the last was
     * [fixGapMs]. A touch longer than the gap ([FOLLOW_OVERLAP]) so the map is
     * still gliding when the next fix arrives rather than finishing early and
     * standing still on a fix that comes late, clamped to [MAX_FOLLOW_MS]. A
     * tiny gap (reduce motion hands 1 ms for an all-but-instant move) is passed
     * straight through, so "Remove animations" still snaps.
     */
    fun followDurationMs(fixGapMs: Int): Int {
        if (fixGapMs <= REDUCE_MOTION_MS) return fixGapMs
        return (fixGapMs * FOLLOW_OVERLAP).roundToInt().coerceAtMost(MAX_FOLLOW_MS)
    }

    /** Bearing wrapped to 0..360. */
    fun norm(deg: Double): Double = ((deg % 360) + 360) % 360

    /** Below this the follow duration is left alone (reduce motion's ~instant move). */
    const val REDUCE_MOTION_MS = 50

    /** The follow ease runs this many times the gap between fixes, for overlap without a dead stop. */
    const val FOLLOW_OVERLAP = 1.3

    /** A follow ease never runs longer than this (MapLibre's own ceiling is 2 s). */
    const val MAX_FOLLOW_MS = 2_000

    /** Default heading dead-zone (degrees): a bend smaller than this asks for no map rotation. */
    const val DEAD_ZONE_DEG = 2.0

    /** A wider dead-zone while crawling, where GPS heading is noisiest. */
    const val LOW_SPEED_DEAD_ZONE_DEG = 5.0

    /** Below this speed (m/s ≈ 7 km/h) the wider dead-zone is used. */
    const val LOW_SPEED_MPS = 2.0

    /**
     * The camera (and car) turn at most this many degrees per second, so even a
     * hairpin or a stray fix eases round over a few fixes rather than snapping.
     * Gentle enough that an ordinary junction turn passes through unslowed.
     */
    const val MAX_TURN_RATE_DEG_PER_S = 70.0
}
