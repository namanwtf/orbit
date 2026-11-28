package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class BackPolicyTest {
    private fun decide(
        onMap: Boolean = true,
        nav: Boolean = false,
        arrived: Boolean = false,
        confirming: Boolean = false,
        dest: Boolean = false,
    ) = BackPolicy.decide(onMap, nav, arrived, confirming, dest)

    @Test
    fun backWhileNavigatingAsksFirstAndNeverOnlyClearsTheDestination() {
        // The destination is set during every trip: Back must not just drop it while guidance runs.
        assertEquals(BackAction.CONFIRM_END, decide(nav = true, dest = true))
        assertEquals(BackAction.KEEP_NAVIGATING, decide(nav = true, dest = true, confirming = true))
    }

    @Test
    fun backAfterArrivalFinishes() {
        assertEquals(BackAction.FINISH_ARRIVAL, decide(nav = true, arrived = true, dest = true))
    }

    @Test
    fun pagesCloseBeforeAnythingElse() {
        assertEquals(BackAction.CLOSE_SCREEN, decide(onMap = false, nav = true, dest = true))
    }

    @Test
    fun routePreviewAndIdleMap() {
        assertEquals(BackAction.CLEAR_DESTINATION, decide(dest = true))
        assertEquals(BackAction.SYSTEM, decide())
    }
}
