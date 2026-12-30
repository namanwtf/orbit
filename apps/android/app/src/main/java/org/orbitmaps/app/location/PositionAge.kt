package org.orbitmaps.app.location

/**
 * How old the shown position is, and which of two fixes the map should show. Pure.
 *
 * Indoors the GPS sees no satellites, so no new fix arrives and the blue dot
 * would keep showing the last one as if it were current, however far the
 * phone has gone since. A position whose newest fix is [STALE_AFTER_MS] old
 * or more is drawn as an old position (grey, without direction), and says
 * how old it is when the user asks for it.
 *
 * Besides the GPS stream, the browse map may show a fix the phone already
 * has: one another app or the system obtained (heard through the passive
 * provider, which only listens) or the last-known cache. Such a fix replaces
 * the shown one only by [prefer]: never an older fix, and never over a
 * current GPS fix.
 */
object PositionAge {
    /** A shown position with no newer fix for this long is old (60 s: six or more missed browse fixes). */
    const val STALE_AFTER_MS = 60_000L

    /** A fix as [prefer] weighs it: when it was taken (UTC ms), how accurate (m, null when unknown), and whether it came from the GPS. */
    data class Stamp(val timeMs: Long, val accuracyM: Float?, val live: Boolean)

    /** How old a fix taken at [fixTimeMs] is at [nowMs] (never negative: a phone clock behind the GPS clock reads as new). */
    fun ageMs(fixTimeMs: Long, nowMs: Long): Long = (nowMs - fixTimeMs).coerceAtLeast(0L)

    /**
     * When a fix was taken, on the phone's wall clock at [nowMs]: from its age on the monotonic clock
     * ([elapsedNanos], the fix's elapsed-realtime stamp, at [nowElapsedNanos]) when it has one, which
     * stays right when the GPS clock is off (some receivers report a date years back); else its own
     * [timeMs].
     */
    fun fixTimeMs(timeMs: Long, elapsedNanos: Long, nowMs: Long, nowElapsedNanos: Long): Long {
        if (elapsedNanos <= 0L || elapsedNanos > nowElapsedNanos) return timeMs
        return nowMs - (nowElapsedNanos - elapsedNanos) / 1_000_000L
    }

    /** Whether a position whose newest fix was taken at [fixTimeMs] is old at [nowMs]. A fix without a time (0) is never called old. */
    fun stale(fixTimeMs: Long, nowMs: Long): Boolean = fixTimeMs > 0L && nowMs - fixTimeMs >= STALE_AFTER_MS

    /** How long from [nowMs] until a fix taken at [fixTimeMs] is old (0 when it already is): the one check to schedule. */
    fun msUntilStale(fixTimeMs: Long, nowMs: Long): Long = (fixTimeMs + STALE_AFTER_MS - nowMs).coerceAtLeast(0L)

    /**
     * Whether [candidate] (a fix the phone already had: passive or cached, never the GPS stream's own)
     * should replace the [shown] one at [nowMs]. Time first, then accuracy:
     *
     *  - nothing shown: yes;
     *  - not newer than the shown fix: no, whatever its accuracy;
     *  - the shown fix is old ([stale]): yes, the newer one says better where the phone is;
     *  - the shown fix is current and from the GPS: no; the GPS stream refines it itself;
     *  - the shown fix is current and was itself passive or cached: only when the newer one is at least
     *    as accurate (a known accuracy beats an unknown one).
     */
    fun prefer(shown: Stamp?, candidate: Stamp, nowMs: Long): Boolean {
        if (shown == null) return true
        if (candidate.timeMs <= shown.timeMs) return false
        if (stale(shown.timeMs, nowMs)) return true
        if (shown.live) return false
        val c = candidate.accuracyM ?: return false
        val s = shown.accuracyM ?: return true
        return c <= s
    }

    /** A passive or cached fix this far (m) from the shown position is a jump: the positioning starts afresh there. */
    const val JUMP_M = 1_000.0

    /**
     * Whether the browse positioning (location/fusion/Positioner) starts afresh for a passive or cached
     * fix [distanceM] from the shown position (null: none shown): a jump of a kilometre or more (the
     * airport, not the office) is never held as standing still or turned towards from the old place.
     * A fix near the shown one goes through it as any fix: standing still, nothing on screen moves.
     */
    fun restartsPositioning(distanceM: Double?): Boolean = distanceM == null || !distanceM.isFinite() || distanceM >= JUMP_M

    /** The age in plain words: "just now", "5 min ago", "2 h ago", "3 days ago". */
    fun ago(ageMs: Long): String {
        val min = ageMs.coerceAtLeast(0L) / 60_000L
        return when {
            min < 1 -> "just now"
            min < 60 -> "$min min ago"
            min < 24 * 60 -> "${min / 60} h ago"
            min < 2 * 24 * 60 -> "1 day ago"
            else -> "${min / (24 * 60)} days ago"
        }
    }
}
