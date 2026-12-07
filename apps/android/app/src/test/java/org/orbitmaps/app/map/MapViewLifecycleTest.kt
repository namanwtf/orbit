package org.orbitmaps.app.map

import androidx.lifecycle.Lifecycle.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapViewLifecycleTest {
    /** Records the MapView calls, and whether the gate was open when each was made. */
    private class FakeView : MapViewLifecycle.Target {
        val calls = mutableListOf<String>()
        lateinit var gate: MapGate
        override fun onStart() { calls += "start" }
        override fun onResume() { calls += "resume" }
        override fun onPause() { calls += "pause" }
        override fun onStop() { calls += "stop(gate ${if (gate.isOpen) "open" else "closed"})" }
        override fun onDestroy() { calls += "destroy" }
        override fun onLowMemory() { calls += "lowMemory" }
    }

    private fun driver(): Pair<MapViewLifecycle, FakeView> {
        val view = FakeView()
        val d = MapViewLifecycle(view)
        view.gate = d.gate
        return d to view
    }

    @Test
    fun theMapViewFollowsTheActivityAndTheGateOpensOnlyWhileStarted() {
        val (d, view) = driver()
        assertFalse(d.gate.isOpen)
        d.handle(Event.ON_CREATE)
        d.handle(Event.ON_START)
        assertTrue(d.gate.isOpen)
        assertFalse("not resumed yet", d.gate.resumed)
        d.handle(Event.ON_RESUME)
        assertTrue(d.gate.resumed)
        // Home: pause, then stop.
        d.handle(Event.ON_PAUSE)
        assertFalse(d.gate.resumed)
        assertTrue("paused but still visible: changes still apply", d.gate.isOpen)
        d.handle(Event.ON_STOP)
        assertFalse(d.gate.isOpen)
        assertEquals(listOf("start", "resume", "pause", "stop(gate closed)"), view.calls)
    }

    @Test
    fun aChangeInTheBackgroundWaitsForTheNextStartAndLandsAfterMapViewOnStart() {
        val (d, view) = driver()
        d.handle(Event.ON_START)
        d.handle(Event.ON_RESUME)
        d.handle(Event.ON_PAUSE)
        d.handle(Event.ON_STOP)
        // After leaving navigation and pressing Home: the POI flip and a puck update.
        d.gate.submit(MapGate.NAVIGATION_POIS) { view.calls += "pois" }
        d.gate.submit(MapGate.source("orbit-puck")) { view.calls += "puck" }
        assertEquals(listOf("start", "resume", "pause", "stop(gate closed)"), view.calls)

        d.handle(Event.ON_START)
        assertEquals(listOf("start", "resume", "pause", "stop(gate closed)", "start", "pois", "puck"), view.calls)
    }

    @Test
    fun theCarMapAppliesWhatWaitedBeforeMapViewOnStart() {
        val view = FakeView()
        val d = MapViewLifecycle(view, applyBeforeStart = true)
        view.gate = d.gate
        d.handle(Event.ON_START)
        d.handle(Event.ON_RESUME)
        d.handle(Event.ON_PAUSE)
        d.handle(Event.ON_STOP)
        // Private mode turned on while the car screen was in the background: the style without the online map.
        d.gate.submit(MapGate.STYLE) { view.calls += "style" }
        d.handle(Event.ON_RESUME)
        assertEquals(listOf("start", "resume", "pause", "stop(gate closed)", "style", "start", "resume"), view.calls)
        assertTrue(d.gate.isOpen)
    }

    @Test
    fun repeatedAndOutOfOrderEventsCallTheMapViewOnce() {
        val (d, view) = driver()
        d.handle(Event.ON_RESUME) // a late observer: resume implies start
        d.handle(Event.ON_START)
        d.handle(Event.ON_RESUME)
        d.handle(Event.ON_STOP) // stop implies pause
        d.handle(Event.ON_STOP)
        d.handle(Event.ON_PAUSE)
        assertEquals(listOf("start", "resume", "pause", "stop(gate closed)"), view.calls)
    }

    @Test
    fun destroyStopsARunningMapFirstAndOnlyOnce() {
        val (d, view) = driver()
        d.handle(Event.ON_START)
        d.handle(Event.ON_RESUME)
        view.calls.clear()
        // The composition goes away while resumed, then ON_DESTROY arrives too.
        d.destroy()
        d.handle(Event.ON_DESTROY)
        d.handle(Event.ON_START)
        d.lowMemory()
        assertEquals(listOf("pause", "stop(gate closed)", "destroy"), view.calls)
        assertTrue(d.destroyed)
        assertFalse(d.gate.isOpen)
    }

    @Test
    fun changesWaitingAtDestroyAreDropped() {
        val (d, view) = driver()
        d.handle(Event.ON_START)
        d.handle(Event.ON_STOP)
        d.gate.submit(MapGate.CAMERA) { view.calls += "camera" }
        d.handle(Event.ON_DESTROY)
        assertTrue(d.gate.pendingKeys.isEmpty())
        assertEquals(listOf("start", "stop(gate closed)", "destroy"), view.calls)
    }

    @Test
    fun lowMemoryReachesALiveMap() {
        val (d, view) = driver()
        d.handle(Event.ON_START)
        d.lowMemory()
        assertEquals(listOf("start", "lowMemory"), view.calls)
    }

    @Test
    fun memoryIsReleasedWhenCriticalOrWhenBackgroundedAndNextToGo() {
        // ComponentCallbacks2: RUNNING_MODERATE 5, RUNNING_LOW 10, RUNNING_CRITICAL 15,
        // UI_HIDDEN 20, BACKGROUND 40, MODERATE 60, COMPLETE 80.
        assertFalse(MapViewLifecycle.releasesMemory(5))
        assertFalse(MapViewLifecycle.releasesMemory(10))
        assertTrue(MapViewLifecycle.releasesMemory(15))
        assertFalse("just hidden: keep the tiles for coming back", MapViewLifecycle.releasesMemory(20))
        assertFalse(MapViewLifecycle.releasesMemory(40))
        assertTrue(MapViewLifecycle.releasesMemory(60))
        assertTrue(MapViewLifecycle.releasesMemory(80))
    }
}
