package org.orbitmaps.app.nav

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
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
import java.util.concurrent.atomic.AtomicInteger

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

    /** Runs [block] on a thread of its own and fails if it has not returned within 10 s (it waited). */
    private fun returnsAtOnce(name: String, block: () -> Unit) {
        val t = Thread(block, name)
        t.start()
        t.join(10_000)
        assertFalse("$name waited for the gate", t.isAlive)
    }

    private fun join(vararg threads: Thread) = threads.forEach {
        it.join(10_000)
        assertFalse("$it never finished", it.isAlive)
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

        // End tapped (the main thread) while the fix is between reading the session and calling it:
        // the tap returns at once, and the session is still alive.
        returnsAtOnce("main") { gate.close { core.stopNavigation() } }
        assertFalse(gate.isOpen)
        assertFalse(core.session!!.isDestroyed)

        // The fix goes on into the live session; the session is destroyed right after it.
        go.countDown()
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
        returnsAtOnce("main") { gate.close { events += "stopNavigation" } }
        assertEquals(emptyList<String>(), events)
        go.countDown()
        join(replacer)
        assertFalse(gate.ifOpen { events += "late replaceRoute" })
        assertEquals(listOf("replaceRoute", "stopNavigation"), events)
    }

    @Test
    fun aCloseFromAnotherThreadWhileWorkIsInProgressReturnsAtOnceAndEndsTheSessionOnceAfterIt() {
        val gate = SessionGate()
        val events = Collections.synchronizedList(mutableListOf<String>())
        val inside = CountDownLatch(1)
        val go = CountDownLatch(1)
        val worker = Thread({ gate.ifOpen { inside.countDown(); await(go); events += "work" } }, "ferrostar")
        worker.start()
        await(inside)

        val ends = AtomicInteger()
        returnsAtOnce("main") {
            gate.close {
                ends.incrementAndGet()
                events += "end on ${Thread.currentThread().name}"
            }
        }
        // Nothing more goes in, and the end waits for the work, not the other way round.
        assertFalse(gate.isOpen)
        assertEquals(0, ends.get())
        assertEquals(emptyList<String>(), events)

        go.countDown()
        join(worker)
        // Run by the work's own thread, right after the work, once.
        assertEquals(listOf("work", "end on ferrostar"), events)
        assertEquals(1, ends.get())
        assertFalse(gate.ifOpen { events += "late" })
        assertEquals(1, ends.get())
    }

    @Test
    fun aCloseWithTheGateFreeEndsTheSessionAtOnceOnTheCallersThread() {
        val gate = SessionGate()
        var endedOn: Thread? = null
        gate.close { endedOn = Thread.currentThread() }
        assertEquals(Thread.currentThread(), endedOn)
    }

    @Test(timeout = 30_000)
    fun workWaitingForTheThreadThatEndsTheTripDoesNotDeadlock() {
        // The shape of a hang: the work in the session waits for the thread that ends the trip, which
        // lets it go only once its close has returned. A close that waited for the work would never return.
        val gate = SessionGate()
        val inside = CountDownLatch(1)
        val closeReturned = CountDownLatch(1)
        val ended = CountDownLatch(1)
        val worker = Thread({ gate.ifOpen { inside.countDown(); await(closeReturned) } }, "ferrostar")
        worker.start()
        await(inside)
        val main = Thread({
            gate.close { ended.countDown() }
            closeReturned.countDown()
        }, "main")
        main.start()
        join(main, worker)
        await(ended)
    }

    @Test(timeout = 30_000)
    fun aFixWaitingForTheThreadThatEndsTheTripDoesNotDeadlock() {
        // As above, with the work a fix on Ferrostar's location coroutine, and a new route asked meanwhile.
        val gate = SessionGate()
        val inside = CountDownLatch(1)
        val mainDone = CountDownLatch(1)
        val events = Collections.synchronizedList(mutableListOf<String>())
        val collector = scope.launch {
            flowOf(1, 2).whileOpen(gate) {
                if (it == 1) {
                    inside.countDown()
                    await(mainDone)
                }
                events += "fix $it"
            }.collect { events += "emit $it" }
        }
        await(inside)
        val main = Thread({
            assertTrue(gate.ifOpen { events += "replaceRoute" })
            gate.close { events += "stopNavigation" }
            mainDone.countDown()
        }, "main")
        main.start()
        join(main)
        runBlocking { collector.join() }
        // Fix 1 finishes the app's part, but the trip has ended meanwhile, so it is not handed on to
        // Ferrostar; the new route was asked while the gate was open, but the trip ended before its
        // turn, so it is not put in; then the end; fix 2 never gets in.
        assertEquals(listOf("fix 1", "stopNavigation"), events)
    }

    @Test
    fun anIfOpenWhileWorkIsInProgressIsNotLostAndRunsRightAfterIt() {
        val gate = SessionGate()
        val events = Collections.synchronizedList(mutableListOf<String>())
        val inside = CountDownLatch(1)
        val go = CountDownLatch(1)
        val worker = Thread({ gate.ifOpen { inside.countDown(); await(go); events += "fix" } }, "ferrostar")
        worker.start()
        await(inside)
        var accepted = false
        returnsAtOnce("main") { accepted = gate.ifOpen { events += "replaceRoute on ${Thread.currentThread().name}" } }
        assertTrue(accepted)
        assertEquals(emptyList<String>(), events)
        go.countDown()
        join(worker)
        assertEquals(listOf("fix", "replaceRoute on ferrostar"), events)
        // And the gate is free again: the next call runs at once, here.
        assertTrue(gate.ifOpen { events += "next" })
        assertEquals("next", events.last())
    }

    @Test
    fun anIfOpenHandedOnIsNotRunOnceTheTripHasEnded() {
        val gate = SessionGate()
        val events = Collections.synchronizedList(mutableListOf<String>())
        val inside = CountDownLatch(1)
        val go = CountDownLatch(1)
        val worker = Thread({ gate.ifOpen { inside.countDown(); await(go); events += "fix" } }, "ferrostar")
        worker.start()
        await(inside)
        returnsAtOnce("main") {
            gate.ifOpen { events += "replaceRoute" }
            gate.close { events += "stopNavigation" }
        }
        go.countDown()
        join(worker)
        assertEquals(listOf("fix", "stopNavigation"), events)
    }

    @Test
    fun aCloseFromInsideTheWorkEndsTheSessionThereAndThen() {
        val gate = SessionGate()
        val events = mutableListOf<String>()
        assertTrue(
            gate.ifOpen {
                gate.close { events += "end" }
                events += "after close"
                // Nothing more is let in, from inside either.
                assertFalse(gate.ifOpen { events += "late" })
            },
        )
        assertEquals(listOf("end", "after close"), events)
    }

    @Test
    fun aFixWaitsForTheGateWithoutHoldingItsThread() {
        val gate = SessionGate()
        val events = Collections.synchronizedList(mutableListOf<String>())
        val inside = CountDownLatch(1)
        val go = CountDownLatch(1)
        val holder = Thread({ gate.ifOpen { inside.countDown(); await(go); events += "replaceRoute" } }, "main")
        holder.start()
        await(inside)
        val fixes = Channel<Int>(Channel.UNLIMITED)
        val fixed = CountDownLatch(1)
        val collector = scope.launch {
            fixes.receiveAsFlow().whileOpen(gate) {
                events += "fix $it"
                fixed.countDown()
            }.collect { }
        }
        fixes.trySend(1)
        // The location thread is free while the fix waits: other work of Ferrostar's runs on it.
        val ran = CountDownLatch(1)
        pool.execute { ran.countDown() }
        await(ran)
        assertEquals(emptyList<String>(), events)

        // Once the holder is done the fix goes in.
        go.countDown()
        join(holder)
        await(fixed)
        assertEquals(listOf("replaceRoute", "fix 1"), events)
        collector.cancel()
    }

    @Test
    fun aWaitingFixThatIsCancelledLeavesTheGateFree() {
        val gate = SessionGate()
        val inside = CountDownLatch(1)
        val go = CountDownLatch(1)
        val holder = Thread({ gate.ifOpen { inside.countDown(); await(go) } }, "main")
        holder.start()
        await(inside)
        val told = Collections.synchronizedList(mutableListOf<Int>())
        val fixes = Channel<Int>(Channel.UNLIMITED)
        val collector = scope.launch { fixes.receiveAsFlow().whileOpen(gate) { told += it }.collect { } }
        fixes.trySend(1)
        // Wait until the fix is queued behind the holder (its thread is then idle), then cancel it.
        val idle = CountDownLatch(1)
        pool.execute { idle.countDown() }
        await(idle)
        collector.cancel()
        runBlocking { collector.join() }

        go.countDown()
        join(holder)
        assertEquals(emptyList<Int>(), told)
        // Nobody holds the gate: an end runs at once, here.
        var ended = false
        gate.close { ended = true }
        assertTrue(ended)
    }

    @Test(timeout = 60_000)
    fun manyThreadsNeverMeetInTheSessionAndNothingGoesInAfterTheEnd() {
        repeat(200) { round ->
            val gate = SessionGate()
            val inSession = AtomicInteger()
            val met = AtomicBoolean(false)
            val afterEnd = AtomicBoolean(false)
            val endStarted = AtomicBoolean(false)
            val ends = AtomicInteger()
            val done = AtomicInteger()
            fun enter() {
                if (endStarted.get()) afterEnd.set(true)
                if (inSession.incrementAndGet() != 1) met.set(true)
            }
            fun leave() {
                inSession.decrementAndGet()
                done.incrementAndGet()
            }
            val start = CountDownLatch(1)
            val workers = (1..3).map { n ->
                Thread({
                    start.await()
                    repeat(100) { gate.ifOpen { enter(); leave() } }
                }, "worker $n")
            }
            val fix = Thread({
                start.await()
                runBlocking { (1..100).asFlow().whileOpen(gate) { enter(); leave() }.collect { } }
            }, "ferrostar")
            val closers = (1..2).map { n ->
                Thread({
                    start.await()
                    // End somewhere in the middle of it all.
                    while (done.get() < 20 * n + round % 50 && gate.isOpen) Thread.yield()
                    gate.close {
                        endStarted.set(true)
                        if (inSession.incrementAndGet() != 1) met.set(true)
                        ends.incrementAndGet()
                        inSession.decrementAndGet()
                    }
                }, "closer $n")
            }
            val all = workers + fix + closers
            all.forEach(Thread::start)
            start.countDown()
            join(*all.toTypedArray())
            assertFalse("round $round: two in the session at once", met.get())
            assertFalse("round $round: work after the end", afterEnd.get())
            assertEquals("round $round: each close ends once", 2, ends.get())
            assertFalse(gate.isOpen)
            assertFalse(gate.ifOpen { })
        }
    }
}
