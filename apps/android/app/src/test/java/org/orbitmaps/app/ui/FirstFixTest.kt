package org.orbitmaps.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A slow first GPS fix (indoors, a cold GPS) moves the map to the user only if nothing else is on
 * it yet: not after the user moved the map, opened directions or started a free drive.
 */
class FirstFixTest {
    @Test
    fun onlyAnUntouchedMapGoesToTheFirstFix() {
        assertTrue(FirstFix.flies(cardFlies = false, userMovedMap = false, routeShown = false, freeDrive = false))
        // Looking around a neighbourhood for half a minute: the map stays there.
        assertFalse(FirstFix.flies(cardFlies = false, userMovedMap = true, routeShown = false, freeDrive = false))
        // Routes fitted on screen: not pulled away from them.
        assertFalse(FirstFix.flies(cardFlies = false, userMovedMap = false, routeShown = true, freeDrive = false))
        // A free drive's own camera follows the car; no second move fights it.
        assertFalse(FirstFix.flies(cardFlies = false, userMovedMap = false, routeShown = false, freeDrive = true))
        // A place opened from a link or a search result keeps the map on it (as before).
        assertFalse(FirstFix.flies(cardFlies = true, userMovedMap = false, routeShown = false, freeDrive = false))
    }

    @Test
    fun theMapScreenAsksIt() {
        val src = listOf(File("src/main/java/org/orbitmaps/app/ui/MainScreen.kt"), File("app/src/main/java/org/orbitmaps/app/ui/MainScreen.kt")).first { it.isFile }.readText()
        assertTrue(src.contains("FirstFix.flies(cardFlies = card?.fly == true, userMovedMap = userMovedMap, routeShown = routing.destination != null, freeDrive = drive.active)"))
        // A drag is what marks the map as moved by the user.
        val pan = src.indexOf("if (kind == MapGesture.PAN) {")
        assertTrue(pan > 0 && src.indexOf("userMovedMap = true", pan) in pan..pan + 80)
    }
}
