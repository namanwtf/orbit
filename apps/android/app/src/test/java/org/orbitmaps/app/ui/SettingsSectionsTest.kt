package org.orbitmaps.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSectionsTest {
    @Test
    fun opensShortWithOnlyMapExpanded() {
        // Settings opens scannable: one group open, the rest (including Advanced) collapsed.
        assertTrue("Map" in SettingsSections.DEFAULT_EXPANDED)
        assertFalse("Advanced" in SettingsSections.DEFAULT_EXPANDED)
        assertFalse("Navigation" in SettingsSections.DEFAULT_EXPANDED)
    }

    @Test
    fun notSearchingFollowsStoredState() {
        assertTrue(SettingsSections.bodyVisible(searching = false, hasMatches = true, expanded = true))
        assertFalse(SettingsSections.bodyVisible(searching = false, hasMatches = true, expanded = false))
        // Without a search, whether the group has matches is irrelevant: the stored flag wins.
        assertTrue(SettingsSections.bodyVisible(searching = false, hasMatches = false, expanded = true))
    }

    @Test
    fun searchForcesMatchingSectionOpenIgnoringStoredState() {
        // A matching group opens even though it was collapsed (expanded = false).
        assertTrue(SettingsSections.bodyVisible(searching = true, hasMatches = true, expanded = false))
        // A group with no matches is not shown even if it was expanded.
        assertFalse(SettingsSections.bodyVisible(searching = true, hasMatches = false, expanded = true))
    }
}
