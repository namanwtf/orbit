package org.orbitmaps.app.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.places.PlaceRole
import org.orbitmaps.app.places.PlacesData
import org.orbitmaps.app.places.SavedPlace
import org.orbitmaps.app.widget.WidgetLabels

class LaunchRoutingTest {
    private val home = SavedPlace("1", "12 Elm Street", null, 50.0, 10.0, PlaceRole.HOME, 0)
    private val work = SavedPlace("2", "Office", "office", 50.1, 10.1, PlaceRole.WORK, 0)
    private val both = PlacesData(saved = listOf(home, work))

    @Test
    fun onlyOurOwnActionsAreRouted() {
        assertEquals(LaunchAction.DRIVE, LaunchRouting.parse("org.orbitmaps.app.action.DRIVE"))
        assertEquals(LaunchAction.NAVIGATE_HOME, LaunchRouting.parse("org.orbitmaps.app.action.NAVIGATE_HOME"))
        assertEquals(LaunchAction.NAVIGATE_WORK, LaunchRouting.parse("org.orbitmaps.app.action.NAVIGATE_WORK"))
        assertEquals(LaunchAction.SEARCH, LaunchRouting.parse("org.orbitmaps.app.action.SEARCH"))
        assertNull(LaunchRouting.parse(null))
        assertNull(LaunchRouting.parse("android.intent.action.VIEW"))
        assertNull(LaunchRouting.parse("org.orbitmaps.app.action.STOP_NAVIGATION"))
        assertNull(LaunchRouting.parse("org.orbitmaps.app.action.drive"))
    }

    @Test
    fun onlyTheAppsOwnEntryMayStartADriveOrATrip() {
        // Through the non-exported alias (the shortcuts, the widget, the tile): every action.
        for (a in LaunchAction.entries) assertEquals(a, LaunchRouting.parse(a.intentAction, LaunchRouting.ENTRY_CLASS))
        // Sent straight to the exported MainActivity by another app: none.
        for (a in LaunchAction.entries) {
            assertNull(LaunchRouting.parse(a.intentAction, "org.orbitmaps.app.MainActivity"))
            assertNull(LaunchRouting.parse(a.intentAction, null))
            assertNull(LaunchRouting.parse(a.intentAction, "com.example.Other"))
        }
        assertNull(LaunchRouting.parse("android.intent.action.VIEW", LaunchRouting.ENTRY_CLASS))
        assertEquals("org.orbitmaps.app.LaunchEntry", LaunchRouting.ENTRY_CLASS)
    }

    @Test
    fun everyActionRoundTrips() {
        for (a in LaunchAction.entries) assertEquals(a, LaunchRouting.parse(a.intentAction))
    }

    @Test
    fun driveStartsFreeDriveUnlessATripIsRunning() {
        assertEquals(LaunchPlan.FreeDrive, LaunchRouting.plan(LaunchAction.DRIVE, PlacesData(), navigating = false))
        assertTrue(LaunchRouting.plan(LaunchAction.DRIVE, PlacesData(), navigating = true) is LaunchPlan.Tell)
        assertEquals(LaunchPlan.Tell("Already driving."), LaunchRouting.plan(LaunchAction.DRIVE, PlacesData(), navigating = false, freeDriving = true))
    }

    @Test
    fun homeAndWorkNavigateToTheSavedPlace() {
        assertEquals(LaunchPlan.Navigate(home), LaunchRouting.plan(LaunchAction.NAVIGATE_HOME, both, navigating = false))
        assertEquals(LaunchPlan.Navigate(work), LaunchRouting.plan(LaunchAction.NAVIGATE_WORK, both, navigating = false))
        // From a free drive too: the view model ends the drive first.
        assertEquals(LaunchPlan.Navigate(home), LaunchRouting.plan(LaunchAction.NAVIGATE_HOME, both, navigating = false, freeDriving = true))
    }

    @Test
    fun anUnsetPlaceTellsAndOpensTheSavedPlaces() {
        val p = LaunchRouting.plan(LaunchAction.NAVIGATE_HOME, PlacesData(saved = listOf(work)), navigating = false) as LaunchPlan.Tell
        assertEquals("Home is not set yet. Save a place as Home first.", p.message)
        assertTrue(p.openSaved)
        assertTrue((LaunchRouting.plan(LaunchAction.NAVIGATE_WORK, PlacesData(), navigating = false) as LaunchPlan.Tell).message.startsWith("Work is not set"))
    }

    @Test
    fun aRunningTripIsNeverReplaced() {
        for (a in listOf(LaunchAction.NAVIGATE_HOME, LaunchAction.NAVIGATE_WORK)) {
            val p = LaunchRouting.plan(a, both, navigating = true)
            assertTrue(p is LaunchPlan.Tell && !p.openSaved)
        }
    }

    @Test
    fun searchJustFocusesTheBox() {
        assertEquals(LaunchPlan.FocusSearch, LaunchRouting.plan(LaunchAction.SEARCH, PlacesData(), navigating = false))
    }

    @Test
    fun widgetLabelsAreNamesOnly() {
        val l = WidgetLabels.of(both)
        assertEquals("Home", l.homeTitle)
        assertEquals("12 Elm Street", l.homeSubtitle)
        assertEquals("Office", l.workSubtitle)
        assertEquals("Navigate home, 12 Elm Street", l.homeDescription())
        val none = WidgetLabels.of(PlacesData())
        assertEquals("Not set", none.homeSubtitle)
        assertEquals("Work, not set", none.workDescription())
        assertEquals(WidgetLabels.NONE, WidgetLabels.of(null))
    }

    @Test
    fun longNamesAreCutWithAnEllipsis() {
        val s = WidgetLabels.subtitle("Flughafen Frankfurt Terminal 1 Abflug")
        assertEquals(WidgetLabels.MAX_NAME, s.length)
        assertTrue(s.endsWith("…"))
        assertEquals("Short", WidgetLabels.subtitle("Short"))
    }
}
