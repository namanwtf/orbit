package org.orbitmaps.app.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.nav.TravelMode

/** "Walk back" to the car walks once; the next trip is in the mode the user had (report: suspected, confirmed). */
class WalkBackModeTest {
    @Test
    fun theModeFromBeforeComesBackOnce() {
        val w = WalkBackMode()
        assertEquals(TravelMode.WALK, w.begin(TravelMode.DRIVE))
        assertEquals(TravelMode.DRIVE, w.end())
        assertNull(w.end())
    }

    @Test
    fun aModeTheUserPicksStays() {
        val w = WalkBackMode()
        w.begin(TravelMode.DRIVE)
        w.userChose()
        assertNull(w.end())
    }

    @Test
    fun alreadyWalkingChangesNothing() {
        val w = WalkBackMode()
        assertEquals(TravelMode.WALK, w.begin(TravelMode.WALK))
        assertNull(w.end())
    }

    @Test
    fun theModeFromBeforeSurvivesTheAppBeingClosed() {
        var stored: TravelMode? = null
        val w = WalkBackMode(load = { stored }, save = { stored = it })
        w.begin(TravelMode.DRIVE)
        assertEquals(TravelMode.DRIVE, stored)
        // The system closed the app during the walk: the next start puts Drive back, once.
        val next = WalkBackMode(load = { stored }, save = { stored = it })
        assertEquals(TravelMode.DRIVE, next.end())
        assertNull(stored)
        assertNull(WalkBackMode(load = { stored }, save = { stored = it }).end())
    }

    @Test
    fun aModePickedMeanwhileIsNotPutBackAfterARestartEither() {
        var stored: TravelMode? = null
        val w = WalkBackMode(load = { stored }, save = { stored = it })
        w.begin(TravelMode.BIKE)
        w.userChose()
        assertNull(stored)
        assertNull(WalkBackMode(load = { stored }, save = { stored = it }).end())
    }

    @Test
    fun theViewModelKeepsItAndPutsItBackAtTheNextStart() {
        val vm = listOf(java.io.File("src/main/java/org/orbitmaps/app/AppViewModel.kt"), java.io.File("app/src/main/java/org/orbitmaps/app/AppViewModel.kt"))
            .first { it.isFile }.readText()
        assertTrue(vm.contains("WalkBackMode(load = { travelPrefs.walkBackBefore }, save = { travelPrefs.walkBackBefore = it })"))
        assertTrue(vm.contains(".also { w -> w.end()?.let(travelPrefs::setMode) }"))
    }
}
