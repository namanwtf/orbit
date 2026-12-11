package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

/**
 * The speech engine's binding (nav/VoiceBinding): a trip's first prompt comes before a newly bound
 * engine is ready, and a free and a start asked close together run in the order asked.
 */
class VoiceBindingTest {
    /** The speech thread, run by hand: tasks wait until [runAll], as behind a voice that is loading. */
    private class ManualQueue : Executor {
        val tasks = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) {
            tasks.addLast(command)
        }

        fun runAll() {
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
        }
    }

    private val queue = ManualQueue()
    private var now = 0L
    private val events = ArrayList<String>()

    /** The engine as the speech thread sees it: null when freed, else its generation. */
    private var engine: Int? = null
    private var generation = 0

    private val binding = VoiceBinding(
        queue = queue,
        startEngine = {
            events += "start"
            if (engine == null) engine = ++generation
        },
        shutdownEngine = {
            events += "shutdown"
            engine = null
        },
        speakTurn = { events += "say:$it" },
        speakNotice = { events += "notice:$it" },
        clockMs = { now },
    )

    /** The bound engine reports it is initialized (on the main thread, some time after the start). */
    private fun initialized() {
        val reported = engine
        binding.onInitialized(isCurrent = { engine != null && engine == reported })
    }

    @Test
    fun theFirstPromptOfATripWaitsForTheEngine() {
        // Start: the engine is bound and the first prompt comes in the same call, before it is ready.
        binding.prepare()
        binding.turnPrompt("Turn left. Then turn right")
        queue.runAll()
        assertFalse(binding.isReady)
        assertEquals(listOf("start"), events)
        now += 1_500
        initialized()
        queue.runAll()
        assertTrue(binding.isReady)
        assertEquals(listOf("start", "say:Turn left. Then turn right"), events)
        // Once ready, prompts go straight through.
        binding.turnPrompt("Bear right")
        queue.runAll()
        assertEquals("say:Bear right", events.last())
    }

    @Test
    fun onlyTheLatestHeldPromptIsSaid() {
        binding.prepare()
        binding.turnPrompt("In 500 metres, turn left")
        binding.turnPrompt("Turn left")
        queue.runAll()
        initialized()
        queue.runAll()
        assertEquals(listOf("start", "say:Turn left"), events)
    }

    @Test
    fun aStaleHeldPromptIsNotSaid() {
        binding.prepare()
        binding.turnPrompt("Turn left")
        queue.runAll()
        now += VoiceBinding.HOLD_MS + 1
        initialized()
        queue.runAll()
        assertTrue(binding.isReady)
        assertEquals(listOf("start"), events)
    }

    @Test
    fun aHeldPromptOfAStoppedTripIsNotSaid() {
        binding.prepare()
        binding.turnPrompt("Turn left")
        queue.execute { binding.dropHeld() }
        queue.runAll()
        initialized()
        queue.runAll()
        assertEquals(listOf("start"), events)
    }

    @Test
    fun aStartRightAfterAFreeIsNeverUndone() {
        // Bound and ready for a route preview.
        binding.prepare()
        queue.runAll()
        initialized()
        queue.runAll()
        // The app goes to the background (free) and comes back to start a trip before the speech
        // thread got to the free: the free still runs first, then the new start.
        binding.release()
        binding.prepare()
        binding.turnPrompt("Turn left")
        queue.runAll()
        assertEquals(listOf("start", "shutdown", "start"), events)
        assertEquals(2, engine)
        assertFalse(binding.isReady)
        initialized()
        queue.runAll()
        assertTrue(binding.isReady)
        assertEquals("say:Turn left", events.last())
    }

    @Test
    fun aFreedEnginesLateReportDoesNotMakeItReady() {
        binding.prepare()
        queue.runAll()
        val reported = engine
        binding.release()
        queue.runAll()
        binding.onInitialized(isCurrent = { engine != null && engine == reported })
        queue.runAll()
        assertFalse(binding.isReady)
    }

    @Test
    fun aFreeForgetsTheHeldPromptAndReadiness() {
        binding.prepare()
        queue.runAll()
        initialized()
        queue.runAll()
        assertTrue(binding.isReady)
        binding.release()
        queue.runAll()
        assertFalse(binding.isReady)
        assertFalse(binding.started)
        // Not bound: a second free does nothing; a prepare binds again, once.
        binding.release()
        binding.prepare()
        binding.prepare()
        queue.runAll()
        assertEquals(listOf("start", "shutdown", "start"), events)
    }

    @Test
    fun anAlertThatBindsTheEngineIsSaidOnceItIsReady() {
        // Alerts only: nothing is bound ahead; a camera alert binds the engine and waits for it.
        binding.prepare()
        binding.notice("Speed camera ahead")
        queue.runAll()
        assertEquals(listOf("start"), events)
        now += 1_200
        initialized()
        queue.runAll()
        assertEquals(listOf("start", "notice:Speed camera ahead"), events)
        // Ready: the next one goes straight through.
        binding.notice("Average speed check for 5 kilometres")
        queue.runAll()
        assertEquals("notice:Average speed check for 5 kilometres", events.last())
    }

    @Test
    fun heldAlertsKeepTheirOrderAfterTheHeldTurn() {
        binding.prepare()
        binding.notice("Speed camera ahead")
        binding.turnPrompt("Turn left")
        binding.notice("Average speed check for 5 kilometres")
        queue.runAll()
        initialized()
        queue.runAll()
        assertEquals(listOf("start", "say:Turn left", "notice:Speed camera ahead", "notice:Average speed check for 5 kilometres"), events)
    }

    @Test
    fun onlyTheNewestFewAlertsAreHeldAndNoneWhenStale() {
        binding.prepare()
        repeat(VoiceBinding.MAX_HELD_NOTICES + 2) { binding.notice("alert $it") }
        queue.runAll()
        initialized()
        queue.runAll()
        assertEquals((2 until VoiceBinding.MAX_HELD_NOTICES + 2).map { "notice:alert $it" }, events.drop(1))
        // A free forgets held alerts; a stale one is not said.
        binding.release()
        binding.prepare()
        binding.notice("Speed camera ahead")
        queue.runAll()
        now += VoiceBinding.HOLD_MS + 1
        initialized()
        queue.runAll()
        assertEquals("start", events.last())
    }

    @Test
    fun aStoppedTripStillSaysItsArrival() {
        // The arrival is said after the trip stopped (which drops a held turn prompt), so held notices stay.
        binding.prepare()
        binding.turnPrompt("Turn left")
        queue.execute { binding.dropHeld() }
        queue.execute { binding.notice("You have arrived") }
        queue.runAll()
        initialized()
        queue.runAll()
        assertEquals(listOf("start", "notice:You have arrived"), events)
    }

    @Test
    fun aFreeDropsHeldAlerts() {
        binding.prepare()
        binding.notice("Speed camera ahead")
        queue.runAll()
        binding.release()
        queue.runAll()
        binding.prepare()
        queue.runAll()
        initialized()
        queue.runAll()
        assertEquals(listOf("start", "shutdown", "start"), events)
    }
}
