package org.orbitmaps.app.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.location.PositionAge.Stamp

/** An old position is called old, its age is said in plain words, and a fix the phone already had never beats a newer GPS fix. */
class PositionAgeTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L
    private val hour = 60 * minute

    @Test
    fun aPositionIsOldAfterAMinuteWithoutAFix() {
        assertFalse(PositionAge.stale(now, now))
        assertFalse(PositionAge.stale(now - 59_999, now))
        assertTrue(PositionAge.stale(now - minute, now))
        assertTrue(PositionAge.stale(now - 2 * hour, now))
        // A fix in the future (the phone's clock behind the GPS clock) is not old.
        assertFalse(PositionAge.stale(now + 5_000, now))
        // No time at all: never called old.
        assertFalse(PositionAge.stale(0L, now))
    }

    @Test
    fun theOneCheckIsScheduledWhenTheFixTurnsOld() {
        assertEquals(minute, PositionAge.msUntilStale(now, now))
        assertEquals(15_000L, PositionAge.msUntilStale(now - 45_000, now))
        assertEquals(0L, PositionAge.msUntilStale(now - minute, now))
        assertEquals(0L, PositionAge.msUntilStale(now - hour, now))
        // Exactly when the check comes due, the fix is old.
        val fix = now - 45_000
        assertTrue(PositionAge.stale(fix, now + PositionAge.msUntilStale(fix, now)))
    }

    @Test
    fun theAgeInPlainWords() {
        assertEquals("just now", PositionAge.ago(0))
        assertEquals("just now", PositionAge.ago(59_000))
        assertEquals("1 min ago", PositionAge.ago(minute))
        assertEquals("2 min ago", PositionAge.ago(2 * minute + 30_000))
        assertEquals("59 min ago", PositionAge.ago(59 * minute + 59_000))
        assertEquals("1 h ago", PositionAge.ago(hour))
        assertEquals("2 h ago", PositionAge.ago(2 * hour + 40 * minute))
        assertEquals("23 h ago", PositionAge.ago(23 * hour + 59 * minute))
        assertEquals("1 day ago", PositionAge.ago(24 * hour))
        assertEquals("3 days ago", PositionAge.ago(3 * 24 * hour + hour))
        assertEquals("just now", PositionAge.ago(-5_000))
        assertEquals(0L, PositionAge.ageMs(now + 5_000, now))
        assertEquals(2 * hour, PositionAge.ageMs(now - 2 * hour, now))
    }

    @Test
    fun theFixTimeComesFromTheMonotonicClockWhenThereIsOne() {
        val nowElapsed = 500_000_000_000L
        // Taken 3 s ago on the monotonic clock, whatever the GPS's own date says (here a receiver 1024 weeks back).
        val gpsDate = now - 1024L * 7 * 24 * hour
        assertEquals(now - 3_000, PositionAge.fixTimeMs(gpsDate, nowElapsed - 3_000_000_000L, now, nowElapsed))
        // No monotonic stamp, or one from after now (another boot): the fix's own time.
        assertEquals(gpsDate, PositionAge.fixTimeMs(gpsDate, 0L, now, nowElapsed))
        assertEquals(now - minute, PositionAge.fixTimeMs(now - minute, nowElapsed + 1, now, nowElapsed))
    }

    @Test
    fun timeFirstThenAccuracy() {
        val shownLive = Stamp(now - 10_000, 8f, live = true)
        // Nothing shown: any fix.
        assertTrue(PositionAge.prefer(null, Stamp(now - 5 * hour, 900f, live = false), now))
        // Never an older fix or the same one, however accurate.
        assertFalse(PositionAge.prefer(shownLive, Stamp(now - 20_000, 3f, live = false), now))
        assertFalse(PositionAge.prefer(shownLive, Stamp(now - 10_000, 3f, live = false), now))
        // A cached or passive fix never beats a current GPS fix, newer and more accurate or not.
        assertFalse(PositionAge.prefer(shownLive, Stamp(now - 1_000, 3f, live = false), now))
        assertFalse(PositionAge.prefer(shownLive, Stamp(now - 1_000, 900f, live = false), now))
        // A shown passive fix that is still current: a newer one replaces it only when at least as accurate.
        val shownPassive = Stamp(now - 10_000, 30f, live = false)
        assertTrue(PositionAge.prefer(shownPassive, Stamp(now - 1_000, 30f, live = false), now))
        assertTrue(PositionAge.prefer(shownPassive, Stamp(now - 1_000, 12f, live = false), now))
        assertFalse(PositionAge.prefer(shownPassive, Stamp(now - 1_000, 1_500f, live = false), now))
        assertFalse(PositionAge.prefer(shownPassive, Stamp(now - 1_000, null, live = false), now))
        assertTrue(PositionAge.prefer(Stamp(now - 10_000, null, live = false), Stamp(now - 1_000, 900f, live = false), now))
    }

    @Test
    fun anOldPositionGivesWayToAnyNewerFix() {
        // The report: a GPS fix at work hours ago, the phone now at the airport with a coarse fix from another app.
        val work = Stamp(now - 3 * hour, 5f, live = true)
        assertTrue(PositionAge.prefer(work, Stamp(now - 20_000, 1_200f, live = false), now))
        assertTrue(PositionAge.prefer(work, Stamp(now - 2 * hour, null, live = false), now))
        // Still never an older one.
        assertFalse(PositionAge.prefer(work, Stamp(now - 4 * hour, 3f, live = false), now))
        // Just old (a minute without a fix): the newer fix wins.
        assertTrue(PositionAge.prefer(Stamp(now - minute, 5f, live = true), Stamp(now - 30_000, 50f, live = false), now))
    }

    @Test
    fun aJumpOfAKilometreStartsThePositioningAfresh() {
        // Noida to Delhi airport (about 20 km): afresh, never held as standing still.
        assertTrue(PositionAge.restartsPositioning(20_000.0))
        assertTrue(PositionAge.restartsPositioning(PositionAge.JUMP_M))
        assertTrue(PositionAge.restartsPositioning(null))
        assertTrue(PositionAge.restartsPositioning(Double.NaN))
        // The GPS's own cached fix where the phone stands: through the positioning as any fix.
        assertFalse(PositionAge.restartsPositioning(3.0))
        assertFalse(PositionAge.restartsPositioning(400.0))
    }
}
