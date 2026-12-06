package org.orbitmaps.app.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.RouteOrigin
import java.io.File

class FixDistanceTest {
    private val now = 1_700_000_000_000L
    private val here = LngLat(4.90, 52.37)
    private val place = LngLat(4.91, 52.37)

    @Test
    fun noFixNoDistance() {
        // Before: the map centre stood in for the fix, which reads as a distance from you.
        assertNull(FixDistance.from(null, null, now, tracking = true, to = place))
        assertNull(FixDistance.from(null, now, now, tracking = true, to = place))
    }

    @Test
    fun aRecentFixGivesTheStraightLineDistance() {
        val d = FixDistance.from(here, now - 5_000, now, tracking = false, to = place)
        assertNotNull(d)
        assertEquals(680.0, d!!, 10.0)
    }

    @Test
    fun anOldCachedFixGivesNoneUnlessTheStreamIsTracking() {
        val old = now - 3 * 60 * 60 * 1000L // a cached position from three hours ago
        assertNull(FixDistance.from(here, old, now, tracking = false, to = place))
        // Standing still while the live stream runs: no new fix comes (they move less than a few metres), the last is current.
        assertNotNull(FixDistance.from(here, old, now, tracking = true, to = place))
    }

    @Test
    fun recentIsTheShortcutStartAge() {
        assertTrue(FixDistance.recent(now - RouteOrigin.FRESH_FIX_MS, now, tracking = false))
        assertFalse(FixDistance.recent(now - RouteOrigin.FRESH_FIX_MS - 1, now, tracking = false))
        assertFalse(FixDistance.recent(null, now, tracking = true))
    }

    @Test
    fun theViewModelMeasuresFromTheFixNeverTheMapCentre() {
        val vm = listOf(File("src/main/java/org/orbitmaps/app/AppViewModel.kt"), File("app/src/main/java/org/orbitmaps/app/AppViewModel.kt"))
            .first { it.isFile }.readText()
        val start = vm.indexOf("fun distanceTo(")
        assertTrue(start > 0)
        val body = vm.substring(start, vm.indexOf("\n    }", start))
        assertTrue(body.contains("FixDistance.from("))
        assertFalse(body.contains("origin()"))
        assertFalse(body.contains("_mapCenter"))
    }
}
