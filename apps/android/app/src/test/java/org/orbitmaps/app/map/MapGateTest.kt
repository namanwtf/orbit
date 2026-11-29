package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapGateTest {
    @Test
    fun changesApplyAtOnceWhileOpen() {
        val gate = MapGate()
        gate.open()
        val applied = mutableListOf<String>()
        gate.submit("a") { applied += "a" }
        gate.submit("b") { applied += "b" }
        assertEquals(listOf("a", "b"), applied)
        assertTrue(gate.pendingKeys.isEmpty())
    }

    @Test
    fun nothingAppliesWhileClosedAndTheLatestPerKeyAppliesOnOpen() {
        val gate = MapGate()
        val applied = mutableListOf<String>()
        gate.submit(MapGate.source("puck")) { applied += "puck 1" }
        gate.submit(MapGate.CAMERA) { applied += "camera 1" }
        gate.submit(MapGate.source("puck")) { applied += "puck 2" }
        gate.submit(MapGate.NAVIGATION_POIS) { applied += "pois" }
        assertTrue("a closed gate sends nothing to the map", applied.isEmpty())
        // Oldest first; a key submitted again moves behind the others.
        assertEquals(listOf(MapGate.CAMERA, MapGate.source("puck"), MapGate.NAVIGATION_POIS), gate.pendingKeys)

        gate.open()
        assertEquals(listOf("camera 1", "puck 2", "pois"), applied)
        assertTrue(gate.pendingKeys.isEmpty())
        // Opening again replays nothing.
        gate.open()
        assertEquals(3, applied.size)
    }

    @Test
    fun closingHoldsBackLaterChangesOnly() {
        val gate = MapGate()
        gate.open()
        val applied = mutableListOf<String>()
        gate.submit("route") { applied += "route" }
        gate.close()
        assertFalse(gate.isOpen)
        gate.submit("route") { applied += "route again" }
        assertEquals(listOf("route"), applied)
        gate.open()
        assertEquals(listOf("route", "route again"), applied)
    }

    @Test
    fun aChangeThatSubmitsAnotherDuringReplayAppliesItOnce() {
        val gate = MapGate()
        val applied = mutableListOf<String>()
        gate.submit(MapGate.STYLE) {
            applied += "style"
            gate.submit(MapGate.NAVIGATION_POIS) { applied += "pois from style" }
        }
        gate.submit(MapGate.NAVIGATION_POIS) { applied += "pois" }
        gate.open()
        // The nested one applies at once (the gate is open), and replaces the waiting one.
        assertEquals(listOf("style", "pois from style"), applied)
        assertTrue(gate.pendingKeys.isEmpty())
    }

    @Test
    fun clearDropsWhatWaited() {
        val gate = MapGate()
        var applied = 0
        gate.submit("a") { applied++ }
        gate.clear()
        gate.open()
        assertEquals(0, applied)
    }

    @Test
    fun closeAlsoEndsResumed() {
        val gate = MapGate()
        gate.open()
        gate.resumed = true
        gate.close()
        assertFalse(gate.resumed)
    }
}
