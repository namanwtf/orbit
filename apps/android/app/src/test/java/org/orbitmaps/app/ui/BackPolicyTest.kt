package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    // ---- Panels on the navigation screen -------------------------------------------

    private fun panel(
        onMap: Boolean = true,
        arrived: Boolean = false,
        confirming: Boolean = false,
        satByUser: Boolean = false,
        satShown: Boolean = true,
        overview: Boolean = false,
    ) = BackPolicy.panel(onMap, arrived, confirming, satByUser, satShown, overview)

    @Test
    fun panelsTheUserOpenedCloseFirst() {
        assertEquals(PanelBack.CLOSE_SATELLITES, panel(satByUser = true))
        assertEquals(PanelBack.LEAVE_OVERVIEW, panel(overview = true))
        // Both open: the satellite panel (drawn over the map) goes first, then the overview.
        assertEquals(PanelBack.CLOSE_SATELLITES, panel(satByUser = true, overview = true))
        assertEquals(PanelBack.LEAVE_OVERVIEW, panel(satByUser = false, overview = true))
        // Nothing open: Back goes on to "End navigation?".
        assertNull(panel())
        assertEquals(BackAction.CONFIRM_END, decide(nav = true, dest = true))
    }

    @Test
    fun aHiddenPanelNeverSwallowsBack() {
        // Left out of the alert column for room: Back asks to end navigation instead.
        assertNull(panel(satByUser = true, satShown = false))
        // Open by itself at the start of a ride (it closes after 10 s): not the user's panel.
        assertNull(panel(satByUser = false, satShown = true))
        // Under a full-screen page: the page closes.
        assertNull(panel(onMap = false, satByUser = true, overview = true))
        assertEquals(BackAction.CLOSE_SCREEN, decide(onMap = false, nav = true, dest = true))
    }

    @Test
    fun backOnTheArrivalScreenIsDone() {
        // The satellite panel or the overview may still be "open" from the drive, but they are not drawn.
        assertNull(panel(arrived = true, satByUser = true, overview = true))
        assertEquals(BackAction.FINISH_ARRIVAL, decide(nav = true, arrived = true, dest = true))
    }

    @Test
    fun theEndNavigationCardAnswersBackBeforeAnyPanel() {
        assertNull(panel(confirming = true, satByUser = true, overview = true))
        assertEquals(BackAction.KEEP_NAVIGATING, decide(nav = true, confirming = true, dest = true))
    }
}
