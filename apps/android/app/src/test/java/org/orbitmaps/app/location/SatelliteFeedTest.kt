package org.orbitmaps.app.location

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The drive screen's satellite status: the chip's cheap count, the panel's details only while it is open. */
class SatelliteFeedTest {
    /** A status of [used] satellites in the fix out of [inView], with a [cn0] that differs every second like a real one. */
    private class FakeReading(val used: Int, val inView: Int, val cn0: Float, val built: IntArray) : StatusReading {
        override val satelliteCount: Int get() = inView
        override fun usedInFix(index: Int): Boolean = index < used
        override fun snapshot(): GnssSnapshot {
            built[0]++
            return GnssSnapshot(List(inView) { Satellite(Constellation.GPS, it + 1, cn0, 40f, 90f, it < used, null) })
        }
    }

    /** The platform callback, by hand: counts registrations and lets the test deliver statuses. */
    private class FakeSource : StatusSource {
        var registered = 0
        var unregistered = 0
        var listener: ((StatusReading) -> Unit)? = null
        val built = IntArray(1)
        private var second = 0

        override fun register(onStatus: (StatusReading) -> Unit): AutoCloseable {
            registered++
            listener = onStatus
            return AutoCloseable {
                unregistered++
                listener = null
            }
        }

        val active: Boolean get() = listener != null

        fun status(used: Int, inView: Int) {
            second++
            listener?.invoke(FakeReading(used, inView, 20f + second, built))
        }
    }

    private suspend fun settle() = repeat(10) { yield() }

    private fun <T> CoroutineScope.collectInto(flow: Flow<T>, into: MutableList<T>): Job = launch { flow.collect { into += it } }

    @Test
    fun panelClosedRegistersNoDetailsAndBuildsNothingPerSatellite() = runBlocking {
        val source = FakeSource()
        val feed = SatelliteFeed(source)
        assertNull(feed.detailsWhile(simulating = false, panelOpen = false))
        assertNull(feed.detailsWhile(simulating = true, panelOpen = true))
        assertNull(feed.countsWhile(simulating = true))
        // Nothing collected: nothing registered.
        assertEquals(0, source.registered)

        val counts = mutableListOf<SatCount>()
        val chip = collectInto(feed.countsWhile(simulating = false)!!, counts)
        settle()
        assertEquals(1, source.registered)
        repeat(20) {
            source.status(used = 32, inView = 79)
            settle()
        }
        assertEquals(listOf(SatCount(32, anyInView = true)), counts)
        // The chip alone never builds the per-satellite snapshot.
        assertEquals(0, source.built[0])

        chip.cancel()
        settle()
        assertEquals(1, source.unregistered)
        assertTrue(!source.active)
    }

    @Test
    fun countGoesOutOnlyWhenItChanges() = runBlocking {
        val source = FakeSource()
        val feed = SatelliteFeed(source)
        val counts = mutableListOf<SatCount>()
        val chip = collectInto(feed.counts(), counts)
        settle()
        for ((used, inView) in listOf(0 to 0, 0 to 0, 0 to 5, 0 to 7, 4 to 7, 4 to 9, 4 to 9, 5 to 9, 4 to 8)) {
            source.status(used, inView)
            settle()
        }
        assertEquals(
            listOf(SatCount(0, false), SatCount(0, true), SatCount(4, true), SatCount(5, true), SatCount(4, true)),
            counts,
        )
        chip.cancel()
    }

    @Test
    fun panelOpenRegistersDetailsAndClosingStopsThem() = runBlocking {
        val source = FakeSource()
        val feed = SatelliteFeed(source)
        val counts = mutableListOf<SatCount>()
        val chip = collectInto(feed.countsWhile(simulating = false)!!, counts)
        settle()
        source.status(used = 12, inView = 30)
        settle()

        // The panel opens: it starts from the latest status at once, then gets each new one.
        val opening = feed.latest()
        assertEquals(12, opening?.used)
        assertEquals(30, opening?.inView)
        val details = mutableListOf<GnssSnapshot>()
        val panel = collectInto(feed.detailsWhile(simulating = false, panelOpen = true)!!, details)
        settle()
        repeat(3) {
            source.status(used = 12, inView = 30)
            settle()
        }
        assertEquals(3, details.size)
        // One platform callback for both.
        assertEquals(1, source.registered)

        // The panel closes: no more snapshots are built, the chip goes on.
        panel.cancel()
        settle()
        val built = source.built[0]
        source.status(used = 13, inView = 30)
        settle()
        assertEquals(built, source.built[0])
        assertEquals(3, details.size)
        assertEquals(SatCount(13, true), counts.last())
        assertEquals(0, source.unregistered)

        chip.cancel()
        settle()
        assertEquals(1, source.unregistered)
        // Stopped: no stale status is kept for the next opening.
        assertNull(feed.latest())
    }

    @Test
    fun aLateChipStartsFromTheCurrentCountAndAPanelAloneKeepsTheCallback() = runBlocking {
        val source = FakeSource()
        val feed = SatelliteFeed(source)
        val details = mutableListOf<GnssSnapshot>()
        val panel = collectInto(feed.details(), details)
        settle()
        assertEquals(1, source.registered)
        source.status(used = 7, inView = 20)
        settle()
        assertEquals(1, details.size)

        val counts = mutableListOf<SatCount>()
        val chip = collectInto(feed.counts(), counts)
        settle()
        assertEquals(listOf(SatCount(7, true)), counts)
        assertEquals(1, source.registered)
        panel.cancel()
        chip.cancel()
        settle()
        assertEquals(1, source.unregistered)
    }

    @Test
    fun noPermissionRegistersNothingAndTriesAgainNextTime() = runBlocking {
        var tries = 0
        val feed = SatelliteFeed { tries++; null }
        val counts = mutableListOf<SatCount>()
        val a = collectInto(feed.counts(), counts)
        settle()
        a.cancel()
        settle()
        val b = collectInto(feed.counts(), counts)
        settle()
        b.cancel()
        assertEquals(2, tries)
        assertTrue(counts.isEmpty())
    }

    @Test
    fun countMatchesTheSnapshotItReplaces() = runBlocking {
        for ((used, inView) in listOf(0 to 0, 0 to 3, 12 to 30, 48 to 79)) {
            val source = FakeSource()
            val counts = mutableListOf<SatCount>()
            val job = collectInto(SatelliteFeed(source).counts(), counts)
            settle()
            source.status(used, inView)
            settle()
            job.cancel()
            val snapshot = FakeReading(used, inView, 30f, IntArray(1)).snapshot()
            assertEquals(listOf(SatCount(snapshot.used, snapshot.inView > 0)), counts)
        }
    }
}
