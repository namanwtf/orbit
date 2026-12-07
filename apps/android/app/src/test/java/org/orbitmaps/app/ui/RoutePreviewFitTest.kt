package org.orbitmaps.app.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutePreviewFitTest {
    private val slack = 20f
    private val minRoom = 700f

    @Test
    fun newOptionsAreFittedOnceTheMapHasASize() {
        val f = RoutePreviewFit()
        assertFalse("no map size yet", f.wants(1500f, 0, 0, slack, minRoom))
        assertTrue(f.wants(1500f, 2400, 0, slack, minRoom))
        // A sheet not measured yet still gets its first fit (padding falls back).
        assertTrue(f.wants(Float.NaN, 2400, 0, slack, minRoom))
    }

    @Test
    fun theSheetGrowingAfterTheFitFitsAgain() {
        val f = RoutePreviewFit()
        f.fitted(1500f, 2400, 0)
        // The same resting height (or a pixel off): nothing to do.
        assertFalse(f.wants(1500f, 2400, 0, slack, minRoom))
        assertFalse(f.wants(1510f, 2400, 0, slack, minRoom))
        // The stats row arrived and the sheet grew: the route is fitted above it again.
        assertTrue(f.wants(1420f, 2400, 0, slack, minRoom))
        f.fitted(1420f, 2400, 0)
        assertFalse(f.wants(1420f, 2400, 0, slack, minRoom))
    }

    @Test
    fun aUserMoveStopsTheRefitsUntilNewOptions() {
        val f = RoutePreviewFit()
        f.fitted(1500f, 2400, 3)
        // The user panned (MapController counted a gesture): the camera is theirs.
        assertFalse(f.wants(1300f, 2400, 4, slack, minRoom))
        assertFalse(f.wants(1500f, 2400, 4, slack, minRoom))
        // New options (another travel mode): fitted again, whatever the user did before.
        f.reset()
        assertTrue(f.wants(1300f, 2400, 4, slack, minRoom))
        f.fitted(1300f, 2400, 4)
        assertTrue(f.wants(1100f, 2400, 4, slack, minRoom))
    }

    @Test
    fun aSheetDraggedNearlyToTheTopLeavesTheCameraWhereItWas() {
        val f = RoutePreviewFit()
        f.fitted(1500f, 2400, 0)
        assertFalse(f.wants(400f, 2400, 0, slack, minRoom))
        // Dragged back down: fitted above it again.
        assertTrue(f.wants(1700f, 2400, 0, slack, minRoom))
    }

    // A 1080 × 2400 px map at 2.625 px/dp: 48/150/72 dp sides and top, 24 dp margin, 64 dp span, 112 dp under the search bar.
    private fun pad(sheetTop: Float, w: Int = 1080, h: Int = 2400) =
        RoutePreviewFit.padding(w, h, sheetTop, left = 126, top = 394, right = 189, margin = 63, fallbackBottom = 866, minSpan = 168, minTop = 294)

    @Test
    fun paddingClearsTheSheetWithAMargin() {
        assertArrayEquals(intArrayOf(126, 394, 189, 2400 - 1500 + 63), pad(1500f))
    }

    @Test
    fun paddingFallsBackWhenTheSheetIsNotMeasured() {
        assertArrayEquals(intArrayOf(126, 394, 189, 866), pad(Float.NaN))
        assertArrayEquals(intArrayOf(126, 394, 189, 866), pad(Float.POSITIVE_INFINITY))
    }

    @Test
    fun overATallSheetTheTopGivesWayFirstSoTheRouteStaysClearOfIt() {
        // Seen on the emulator: the route sheet with stats and a hint reaches up to 579 px.
        val p = pad(579f)
        assertArrayEquals(intArrayOf(126, 2400 - 1884 - 168, 189, 1884), p)
        assertTrue("clear of the sheet", 2400 - p[3] <= 579 - 63)
        assertTrue("under the search bar", p[1] >= 294)
    }

    @Test
    fun paddingNeverLeavesLessThanTheMinimumSpan() {
        // A sheet reaching almost to the top: the top stops under the search bar, then the bottom gives way.
        val p = pad(300f)
        assertArrayEquals(intArrayOf(126, 294, 189, 2400 - 294 - 168), p)
        assertTrue(2400 - p[1] - p[3] >= 168)
        // A tiny map: the top gives way too, never negative.
        val tiny = pad(10f, w = 300, h = 200)
        assertTrue(tiny.all { it >= 0 })
        assertArrayEquals(intArrayOf(66, 32, 66, 0), tiny)
        // Sides: the route keeps the minimum width too.
        val narrow = pad(1500f, w = 300)
        assertTrue(300 - narrow[0] - narrow[2] >= 168)
    }
}
