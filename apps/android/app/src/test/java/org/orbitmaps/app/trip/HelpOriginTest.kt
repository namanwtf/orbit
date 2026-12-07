package org.orbitmaps.app.trip

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import java.io.File

/** The emergency card's "nearest help" follows the measured position (trips QA M4). */
class HelpOriginTest {
    // About 68 m per 0.001 degree of longitude at this latitude.
    private fun east(m: Double) = LngLat(4.9 + m / 68_000.0, 52.37)

    @Test
    fun theListIsMeasuredWhenTheFirstFixArrivesAndAfterMovingOn() {
        val positions = flowOf(null, null, east(0.0), east(50.0), east(150.0), east(260.0), east(300.0), east(700.0))
        val origins = runBlocking { HelpOrigin.origins(positions).toList() }
        // Waiting first, then the first fix; small moves change nothing; past 200 m it is measured again.
        assertEquals(listOf(null, east(0.0), east(260.0), east(700.0)), origins)
    }

    @Test
    fun outOfDateOnlyWhenThereIsSomethingNewToMeasureFrom() {
        assertTrue(HelpOrigin.outdated(null, east(0.0)))
        assertFalse(HelpOrigin.outdated(east(0.0), null))
        assertFalse(HelpOrigin.outdated(null, null))
        assertFalse(HelpOrigin.outdated(east(0.0), east(190.0)))
        assertTrue(HelpOrigin.outdated(east(0.0), east(210.0)))
    }

    @Test
    fun withNoPositionTheCardWaitsInsteadOfSayingTheDataIsMissing() {
        assertFalse(EmergencyServices.WAITING.located)
        assertTrue(EmergencyServices.NONE.located)
        val ui = listOf(File("src/main/java/org/orbitmaps/app/ui/TripSafetyUi.kt"), File("app/src/main/java/org/orbitmaps/app/ui/TripSafetyUi.kt"))
            .first { it.isFile }.readText()
        // Recomputed from the positions the app already has, not once for the card's life.
        assertTrue(ui.contains("HelpOrigin.origins(vm.realFix.map { it?.position }).collectLatest { value = vm.tripSafety.nearestHelp(it) }"))
        assertFalse(ui.contains("produceState<EmergencyServices?>(null) { value = vm.tripSafety.nearestHelp() }"))
        assertTrue(ui.contains("Waiting for your location to find the nearest help."))
        // Never measured from the map centre.
        val safety = listOf(File("src/main/java/org/orbitmaps/app/trip/TripSafety.kt"), File("app/src/main/java/org/orbitmaps/app/trip/TripSafety.kt"))
            .first { it.isFile }.readText()
        assertTrue(safety.contains("if (from == null) return EmergencyServices.WAITING"))
    }
}
