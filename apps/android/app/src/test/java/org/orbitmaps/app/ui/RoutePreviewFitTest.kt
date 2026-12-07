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

    @Test
    fun paddingClearsTheSheetWithAMargin() {
        val p = RoutePreviewFit.padding(1080, 2400, 1500f, left = 126, top = 394, right = 189, margin = 63, fallbackBottom = 866, minSpan = 252)
        assertArrayEquals(intArrayOf(126, 394, 189, 2400 - 1500 + 63), p)
    }

    @Test
    fun paddingFallsBackWhenTheSheetIsNotMeasured() {
        val p = RoutePreviewFit.padding(1080, 2400, Float.NaN, left = 126, top = 394, right = 189, margin = 63, fallbackBottom = 866, minSpan = 252)
        assertArrayEquals(intArrayOf(126, 394, 189, 866), p)
        val inf = RoutePreviewFit.padding(1080, 2400, Float.POSITIVE_INFINITY, left = 126, top = 394, right = 189, margin = 63, fallbackBottom = 866, minSpan = 252)
        assertArrayEquals(intArrayOf(126, 394, 189, 866), inf)
    }

    @Test
    fun paddingNeverLeavesLessThanTheMinimumSpan() {
        // A sheet reaching almost to the top (a tall sheet, landscape): the bottom gives way first.
        val p = RoutePreviewFit.padding(1080, 2400, 300f, left = 126, top = 394, right = 189, margin = 63, fallbackBottom = 866, minSpan = 252)
        assertArrayEquals(intArrayOf(126, 394, 189, 2400 - 252 - 394), p)
        assertTrue(2400 - p[1] - p[3] >= 252)
        // A tiny map: the top gives way too, never negative.
        val tiny = RoutePreviewFit.padding(300, 200, 10f, left = 126, top = 394, right = 189, margin = 63, fallbackBottom = 866, minSpan = 252)
        assertTrue(tiny.all { it >= 0 })
        assertArrayEquals(intArrayOf(24, 0, 24, 0), tiny)
        // Sides: the route keeps the minimum width too.
        val narrow = RoutePreviewFit.padding(400, 2400, 1500f, left = 126, top = 394, right = 189, margin = 63, fallbackBottom = 866, minSpan = 252)
        assertTrue(400 - narrow[0] - narrow[2] >= 252)
    }
}
