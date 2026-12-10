package org.orbitmaps.app.e2e

/**
 * Whether a MapLibre frame is under way, for [MapFrames.idle] (pure, tested by MapRestTest).
 *
 * MapLibre reports each frame's start (will-start-rendering-frame) and end
 * (did-finish-rendering-frame). Its did-become-idle says only that the frame
 * just finished asked for no other; a frame can still begin right after it
 * (seen on CI: 0.3 s after the idle frame of a map world, then one more), and
 * on a slow emulator that frame takes seconds, longer than the quiet time the
 * idle checks wait for. A frame begun and not finished means the map is not
 * at rest, unless it began more than [STUCK_MS] ago: a frame that never
 * reports its end (the surface going away) must not keep every check waiting
 * until its timeout.
 */
object MapRest {
    /** A frame begun this long ago and still not finished no longer counts as under way. */
    const val STUCK_MS = 15_000L

    /**
     * A frame began ([startedSinceDone]: no frame finished since) at
     * [lastStartMs] and it is now [nowMs] (both [android.os.SystemClock.uptimeMillis]).
     */
    fun underWay(startedSinceDone: Boolean, lastStartMs: Long, nowMs: Long): Boolean =
        startedSinceDone && nowMs - lastStartMs < STUCK_MS
}
