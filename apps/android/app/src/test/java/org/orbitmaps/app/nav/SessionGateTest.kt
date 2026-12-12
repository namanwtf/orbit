package org.orbitmaps.app.nav

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The crash this guards against (CI, scenario walkWithTurnCard, the End tap): Ferrostar's
 * `stopNavigation` cancels its location coroutine and destroys the session at once, while that
 * coroutine is processing a fix it has already read the session for, which then calls into the
 * destroyed session ("NavigationSession object has already been destroyed").
 *
 * Ferrostar's core needs its native library, so [FakeCore] does what `FerrostarCore` 0.59 does
 * (read from its bytecode): it collects the positions on a coroutine of its own, reads the session
 * for each and calls into it; `stopNavigation` cancels that coroutine without waiting for it, then
 * destroys the session. The fix is held right between the read and the call, the moment the crash
 * needs, with latches, so the order is forced and nothing depends on timing.
 */
class SessionGateTest {
    private class FakeSession(private val events: MutableList<String>) {
        private val destroyed = AtomicBoolean(false)
        val isDestroyed: Boolean get() = destroyed.get()

        fun updateUserLocation(fix: Int) {
            // As uniffi's generated code does for a call after destroy().
            check(!destroyed.get()) { "NavigationSession object has already been destroyed" }
            events += "update $fix"
        }

        fun destroy() {
            destroyed.set(true)
            events += "destroy"
        }
    }

    private class FakeCore(val events: MutableList<String>) {
        @Volatile
        var session: FakeSession? = FakeSession(events)
        private var job: Job? = null

        /** Set when a fix reaches a destroyed session: the crash. */
        @Volatile
        var crash: IllegalStateException? = null

        /** Called with the session read, before the call into it (the race window). */
        @Volatile
        var betweenReadAndCall: (Int) -> Unit = {}

        fun startNavigation(scope: CoroutineScope, fixes: Flow<Int>) {
            job = scope.launch {
                fixes.collect { fix ->
                    val s = session ?: return@collect
                    betweenReadAndCall(fix)
                    try {
                        s.updateUserLocation(fix)
                    } catch (e: IllegalStateException) {
                        crash = e
                    }
                }
            }
        }

        fun stopNavigation() {
            job?.cancel()
            job = null
            session?.destroy()
            session = null
        }

        fun awaitCollector(j: Job?) = runBlocking { j?.join() }
        val collector: Job? get() = job
    }

    private val pool = Executors.newSingleThreadExecutor { r -> Thread(r, "ferrostar-location") }
    private val scope = CoroutineScope(pool.asCoroutineDispatcher())

    @After
    fun tearDown() {
        pool.shutdownNow()
    }

    private fun await(latch: CountDownLatch) = assertTrue("timed out", latch.await(10, TimeUnit.SECONDS))

    /** Waits until [t] is parked (waiting for the gate's lock), or fails after 10 s. */
    private fun awaitParked(t: Thread) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (t.state != Thread.State.WAITING && t.state != Thread.State.TIMED_WAITING) {
            assertTrue("$t never waited (${t.state})", t.isAlive && System.nanoTime() < deadline)
            Thread.yield()
        }
    }

    @Test
    fun withoutTheGateAFixInFlightReachesTheDestroyedSession() {
        // The race as it is in Ferrostar on its own: this is what crashed.
        val events = Collections.synchronizedList(mutableListOf<String>())
        val core = FakeCore(events)
        val fixes = Channel<Int>(Channel.UNLIMITED)
        val read = CountDownLatch(1)
        val go = CountDownLatch(1)
        core.betweenReadAndCall = { read.countDown(); await(go) }
        core.startNavigation(scope, fixes.receiveAsFlow())
        val collector = core.collector
        fixes.trySend(1)
        await(read)
        // End tapped while the fix is between reading the session and calling it.
        core.stopNavigation()
        go.countDown()
        core.awaitCollector(collector)
        assertNotNull("the fix reached the destroyed session", core.crash)
        assertEquals(listOf("destroy"), events)
    }

    @Test
    fun aFixInFlightWhenTheTripEndsFinishesBeforeTheSessionIsDestroyed() {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val core = FakeCore(events)
        val gate = SessionGate()
        val fixes = Channel<Int>(Channel.UNLIMITED)
        val told = Collections.synchronizedList(mutableListOf<Int>())
        val read = CountDownLatch(1)
        val go = CountDownLatch(1)
        core.betweenReadAndCall = { if (it == 1) { read.countDown(); await(go) } }
        core.startNavigation(scope, fixes.receiveAsFlow().whileOpen(gate) { told += it })
        val collector = core.collector
        fixes.trySend(1)
        await(read)

        // End tapped (the main thread) while the fix is between reading the session and calling it.
        val ended = CountDownLatch(1)
        val stopper = Thread {
            gate.close { core.stopNavigation() }
            ended.countDown()
        }
        stopper.start()
        // The stop waits for the fix: the session is still alive.
        awaitParked(stopper)
        assertFalse(core.session!!.isDestroyed)
        assertEquals(1L, ended.count)

        go.countDown()
        await(ended)
        core.awaitCollector(collector)
        assertNull("no fix reached a destroyed session", core.crash)
        assertEquals(listOf("update 1", "destroy"), events)

        // A fix after the end reaches neither the session nor the app's own step check.
        fixes.trySend(2)
        assertFalse(gate.isOpen)
        assertEquals(listOf(1), told)
        assertEquals(listOf("update 1", "destroy"), events)
    }

    @Test
    fun nothingPassesAClosedGate() = runBlocking {
        val gate = SessionGate()
        var ended = 0
        gate.close { ended++ }
        val told = mutableListOf<Int>()
        assertEquals(emptyList<Int>(), flowOf(1, 2, 3).whileOpen(gate) { told += it }.toList())
        assertEquals(emptyList<Int>(), told)
        var replaced = false
        assertFalse(gate.ifOpen { replaced = true })
        assertFalse(replaced)
        assertEquals(1, ended)
    }

    @Test
    fun anOpenGateLetsEveryFixThroughInOrder() = runBlocking {
        val gate = SessionGate()
        val told = mutableListOf<Int>()
        assertEquals(listOf(1, 2, 3), flowOf(1, 2, 3).whileOpen(gate) { told += it }.toList())
        assertEquals(listOf(1, 2, 3), told)
        var replaced = false
        assertTrue(gate.ifOpen { replaced = true })
        assertTrue(replaced)
        assertTrue(gate.isOpen)
    }

    @Test
    fun aTripEndedFromInsideAFixDoesNotWaitForItselfAndThatFixGoesNoFurther() = runBlocking {
        val gate = SessionGate()
        val ends = mutableListOf<Int>()
        // The app's step check for fix 2 ends the trip (on the collector's own thread).
        val emitted = flowOf(1, 2, 3).whileOpen(gate) { if (it == 2) gate.close { ends += it } }.toList()
        assertEquals(listOf(1), emitted)
        assertEquals(listOf(2), ends)
    }

    @Test
    fun aNewRouteBeingPutInHoldsOffTheEndAndNoneGoesInAfterIt() {
        // A reroute's route arriving (Ferrostar's own reroute coroutine) as the trip ends.
        val gate = SessionGate()
        val events = Collections.synchronizedList(mutableListOf<String>())
        val inside = CountDownLatch(1)
        val go = CountDownLatch(1)
        val replacer = Thread {
            gate.ifOpen {
                inside.countDown()
                await(go)
                events += "replaceRoute"
            }
        }
        replacer.start()
        await(inside)
        val stopper = Thread { gate.close { events += "stopNavigation" } }
        stopper.start()
        awaitParked(stopper)
        assertEquals(emptyList<String>(), events)
        go.countDown()
        replacer.join(10_000)
        stopper.join(10_000)
        assertFalse(gate.ifOpen { events += "late replaceRoute" })
        assertEquals(listOf("replaceRoute", "stopNavigation"), events)
    }
}
