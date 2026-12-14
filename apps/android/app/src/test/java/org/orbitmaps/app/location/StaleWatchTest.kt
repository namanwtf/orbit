package org.orbitmaps.app.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.location.PositionAge.Stamp

/** The old-position state with one scheduled check at a time, never a ticking timer. */
class StaleWatchTest {
    private var now = 1_800_000_000_000L
    private val pending = mutableListOf<Pair<Long, () -> Unit>>()
    private var scheduled = 0
    private var dueCalls = 0
    private var onDue: () -> Unit = {}

    private val watch = StaleWatch(
        now = { now },
        schedule = { ms, action ->
            scheduled++
            val entry = (now + ms) to action
            pending.add(entry)
            val cancel: () -> Unit = { pending.remove(entry) }
            cancel
        },
        onDue = { dueCalls++; onDue() },
    )

    /** Moves the clock to [t], running what comes due on the way. */
    private fun advanceTo(t: Long) {
        while (true) {
            val next = pending.minByOrNull { it.first } ?: break
            if (next.first > t) break
            pending.remove(next)
            now = next.first
            next.second()
        }
        now = t
    }

    @Test
    fun turnsOldAMinuteAfterTheLastFixWithOneCheck() {
        watch.watch(true)
        assertFalse(watch.stale.value)
        assertEquals(0, pending.size)
        watch.note(Stamp(now, 5f, live = true))
        assertEquals(1, pending.size)
        assertEquals(now + PositionAge.STALE_AFTER_MS, pending.single().first)
        advanceTo(now + 59_000)
        assertFalse(watch.stale.value)
        advanceTo(now + 1_000)
        assertTrue(watch.stale.value)
        assertEquals(1, dueCalls)
        // Old: nothing more is scheduled until a fix comes.
        assertEquals(0, pending.size)
        advanceTo(now + 3_600_000)
        assertEquals(1, dueCalls)
        assertEquals(3_600_000L + 60_000L, watch.ageMs())
    }

    @Test
    fun eachFixMovesTheOneCheck() {
        watch.watch(true)
        val t0 = now
        watch.note(Stamp(t0, 5f, live = true))
        advanceTo(t0 + 30_000)
        watch.note(Stamp(now, 5f, live = true))
        assertEquals(1, pending.size)
        assertEquals(t0 + 90_000, pending.single().first)
        advanceTo(t0 + 89_000)
        assertFalse(watch.stale.value)
        // An older fix than the newest changes nothing.
        watch.note(Stamp(t0, 5f, live = true))
        assertEquals(t0 + 30_000, watch.newest!!.timeMs)
    }

    @Test
    fun aFixWhileOldMakesItCurrentAgain() {
        watch.watch(true)
        watch.note(Stamp(now - 2 * 3_600_000L, 5f, live = true))
        assertTrue(watch.stale.value)
        assertTrue(watch.isOld())
        assertEquals(0, pending.size)
        watch.note(Stamp(now, 1_000f, live = false))
        assertFalse(watch.stale.value)
        assertEquals(1, pending.size)
    }

    @Test
    fun theDueCheckReadsTheKnownFixesFirst() {
        // Standing still the browse stream skips fixes; the GPS's last-known one renews the age and the dot stays live.
        onDue = { watch.note(Stamp(now - 2_000, 5f, live = true)) }
        watch.watch(true)
        val t0 = now
        watch.note(Stamp(t0, 5f, live = true))
        advanceTo(t0 + 60_000)
        assertFalse(watch.stale.value)
        assertEquals(1, dueCalls)
        assertEquals(1, pending.size)
        assertEquals(t0 + 58_000 + 60_000, pending.single().first)
    }

    @Test
    fun notWatchedIsNeverOldAndSchedulesNothing() {
        assertNull(watch.ageMs())
        watch.note(Stamp(now - 3_600_000L, 5f, live = true))
        assertFalse(watch.stale.value)
        assertTrue(watch.isOld())
        watch.note(Stamp(now, 5f, live = true))
        assertEquals(0, pending.size)
        assertEquals(0, scheduled)
        // The map shows it again: the check is scheduled; hidden again: it is cancelled.
        watch.watch(true)
        assertEquals(1, pending.size)
        watch.watch(false)
        assertEquals(0, pending.size)
        assertFalse(watch.stale.value)
        advanceTo(now + 3_600_000L)
        assertEquals(0, dueCalls)
        // Back on the map an hour later: old at once.
        watch.watch(true)
        assertTrue(watch.stale.value)
    }
}
