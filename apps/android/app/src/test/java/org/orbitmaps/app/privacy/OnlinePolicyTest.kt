package org.orbitmaps.app.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.settings.OrbitSettings

class OnlinePolicyTest {
    private val everyPlace = listOf(false, true)

    @Test
    fun withDefaultSettingsAndNoTapNothingGoesOnline() {
        // The rule that matters most: a fresh install, anywhere, with no tap, contacts no server.
        val defaults = OnlineSwitches.of(OrbitSettings())
        assertEquals(OnlineSwitches.DEFAULT, defaults)
        for (service in OnlineService.entries) {
            for (inside in everyPlace) {
                assertFalse("$service inside=$inside", OnlinePolicy.allows(service, defaults, userTapped = false, insideDownloadedRegion = inside))
            }
        }
        assertTrue(OnlinePolicy.withoutTap(defaults).isEmpty())
        assertTrue(OnlinePolicy.withoutTap(defaults, insideDownloadedRegion = true).isEmpty())
    }

    @Test
    fun aTapOpensEveryServiceButTheMapWhichOnlyItsSwitchOpens() {
        for (service in OnlineService.entries) {
            val allowed = OnlinePolicy.allows(service, OnlineSwitches.DEFAULT, userTapped = true)
            assertEquals(service.name, service != OnlineService.MAP_TILES, allowed)
        }
        assertTrue(OnlinePolicy.allows(OnlineService.MAP_TILES, OnlineSwitches(onlineMap = true)))
    }

    @Test
    fun privateModeWinsOverEverySwitchAndEveryTap() {
        val all = OnlineSwitches(
            privateMode = true, onlineMap = true, searchAsYouType = true, autoRouting = true, alwaysOnlineRouting = true,
            autoUpdateCheck = true, autoMapUpdateCheck = true, autoShortLinks = true,
        )
        for (service in OnlineService.entries) {
            for (inside in everyPlace) {
                for (tap in listOf(false, true)) {
                    assertFalse("$service", OnlinePolicy.allows(service, all, userTapped = tap, insideDownloadedRegion = inside))
                }
            }
        }
        assertTrue(OnlinePolicy.withoutTap(OnlineSwitches.of(OrbitSettings(privateMode = true, onlineMap = true, checkUpdates = true))).isEmpty())
    }

    @Test
    fun eachSwitchOpensOnlyItsOwnServiceWithoutATap() {
        val cases = mapOf(
            OnlineSwitches(onlineMap = true) to setOf(OnlineService.MAP_TILES),
            OnlineSwitches(searchAsYouType = true) to setOf(OnlineService.SEARCH),
            OnlineSwitches(autoRouting = true) to setOf(OnlineService.ROUTING),
            OnlineSwitches(alwaysOnlineRouting = true) to setOf(OnlineService.ROUTING),
            OnlineSwitches(autoUpdateCheck = true) to setOf(OnlineService.UPDATE_CHECK),
            OnlineSwitches(autoMapUpdateCheck = true) to setOf(OnlineService.MAP_UPDATE_CHECK),
            OnlineSwitches(autoShortLinks = true) to setOf(OnlineService.SHORT_LINK),
        )
        for ((switches, expected) in cases) assertEquals(switches.toString(), expected, OnlinePolicy.withoutTap(switches))
    }

    @Test
    fun insideADownloadedRegionTheMapAndSearchAsYouTypeStayOnThePhone() {
        val on = OnlineSwitches(onlineMap = true, searchAsYouType = true, autoRouting = true)
        assertFalse(OnlinePolicy.allows(OnlineService.MAP_TILES, on, insideDownloadedRegion = true))
        assertFalse(OnlinePolicy.allows(OnlineService.SEARCH, on, insideDownloadedRegion = true))
        // "Search online" tapped there still goes online.
        assertTrue(OnlinePolicy.allows(OnlineService.SEARCH, on, userTapped = true, insideDownloadedRegion = true))
        // Routing is offline first anyway; the automatic switch covers trips the phone cannot route.
        assertTrue(OnlinePolicy.allows(OnlineService.ROUTING, on, insideDownloadedRegion = true))
    }

    @Test
    fun regionListDownloadsAndReportsOnlyEverOnATap() {
        val all = OnlineSwitches(onlineMap = true, searchAsYouType = true, autoRouting = true, alwaysOnlineRouting = true, autoUpdateCheck = true, autoMapUpdateCheck = true, autoShortLinks = true)
        for (service in listOf(OnlineService.REGION_LIST, OnlineService.DOWNLOAD, OnlineService.MAP_REPORT)) {
            assertFalse(OnlinePolicy.allows(service, all))
            assertTrue(OnlinePolicy.allows(service, all, userTapped = true))
        }
    }

    @Test
    fun theSwitchesAreReadFromTheSettings() {
        val s = OrbitSettings(onlineMap = true, searchAsYouType = true, autoOnlineRouting = true, checkUpdates = true, alwaysOpenShortLinks = true)
        assertEquals(
            OnlineSwitches(onlineMap = true, searchAsYouType = true, autoRouting = true, alwaysOnlineRouting = true, autoUpdateCheck = true, autoMapUpdateCheck = true, autoShortLinks = true),
            OnlineSwitches.of(s, alwaysOnlineRouting = true, autoMapUpdateCheck = true),
        )
    }

    @Test
    fun theWeeklyMapUpdateCheckFollowsThePolicy() {
        assertFalse(org.orbitmaps.app.packs.MapUpdateCheck.mayCheck(enabled = false, privateMode = false))
        assertTrue(org.orbitmaps.app.packs.MapUpdateCheck.mayCheck(enabled = true, privateMode = false))
        assertFalse(org.orbitmaps.app.packs.MapUpdateCheck.mayCheck(enabled = true, privateMode = true))
    }
}
