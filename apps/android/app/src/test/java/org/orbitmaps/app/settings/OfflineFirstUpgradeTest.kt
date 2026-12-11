package org.orbitmaps.app.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.settings.ParkingSettingTest.MemoryPrefs

class OfflineFirstUpgradeTest {
    private fun context(prefs: SharedPreferences): Context = object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    }

    @Test
    fun aNewInstallHasNothingBeforeAndNoCard() {
        assertNull(OfflineFirstUpgrade.before(false, false, null, null, null, true, true))
        assertFalse(OfflineFirstUpgrade.showCard(null, onboardingSeen = true))
        val prefs = MemoryPrefs()
        val store = SettingsStore(context(prefs))
        assertNull(store.offlineFirst.pending.value)
        val s = store.value
        assertFalse(s.onlineMap || s.searchAsYouType || s.autoOnlineRouting || s.checkUpdates)
        // Settings written later (the e2e setup, the first change) never bring a card.
        store.update { it.copy(theme = ThemeMode.NIGHT) }
        assertNull(SettingsStore(context(prefs)).offlineFirst.pending.value)
    }

    @Test
    fun anOlderInstallWithTheOldDefaultsGetsTheCardWithEverythingOff() {
        val prefs = MemoryPrefs()
        // What an older version stored with every change: the old defaults, the daily check on.
        prefs.values["private_mode"] = false
        prefs.values["tiles_url"] = OrbitSettings.DEFAULT_TILES_URL
        prefs.values["search_url"] = OrbitSettings.DEFAULT_SEARCH_URL
        prefs.values["valhalla_url"] = OrbitSettings.DEFAULT_VALHALLA_URL
        prefs.values["check_updates"] = true
        prefs.values["updates_url"] = OrbitSettings.OFFICIAL_UPDATES_URL
        val store = SettingsStore(context(prefs))
        val s = store.value
        // Off until the user decides: nothing goes online before the card is answered.
        assertFalse(s.onlineMap || s.searchAsYouType || s.autoOnlineRouting || s.checkUpdates)
        val before = store.offlineFirst.pending.value!!
        assertTrue(before.onlineMap && before.searchAsYouType && before.autoRouting)
        // Unit tests build the debug variant: no updater, so the update check is not listed.
        assertEquals(org.orbitmaps.app.BuildConfig.UPDATER, before.autoUpdateCheck)
        assertFalse(prefs.contains("check_updates"))
        // Still pending on the next start, until a button is tapped.
        assertEquals(before, SettingsStore(context(prefs)).offlineFirst.pending.value)
        // "Keep them on as before": one tap, everything back.
        store.update { before.restore(it) }
        store.offlineFirst.close()
        val kept = SettingsStore(context(prefs))
        assertNull(kept.offlineFirst.pending.value)
        assertTrue(kept.value.onlineMap && kept.value.searchAsYouType && kept.value.autoOnlineRouting)
    }

    @Test
    fun doneKeepsTheNewDefaultsForGood() {
        val prefs = MemoryPrefs()
        prefs.values["sound_mode"] = "MUTE"
        val store = SettingsStore(context(prefs))
        assertTrue(store.offlineFirst.pending.value!!.any)
        store.offlineFirst.close()
        val again = SettingsStore(context(prefs))
        assertNull(again.offlineFirst.pending.value)
        assertFalse(again.value.onlineMap)
    }

    @Test
    fun aPrivateModeUserHadNothingOnlineSoGetsNoCard() {
        val before = OfflineFirstUpgrade.before(true, privateMode = true, null, null, null, checkUpdates = true, updater = true)!!
        assertFalse(before.any)
        assertFalse(OfflineFirstUpgrade.showCard(before, onboardingSeen = true))
        val prefs = MemoryPrefs()
        prefs.values["private_mode"] = true
        assertNull(SettingsStore(context(prefs)).offlineFirst.pending.value)
    }

    @Test
    fun beforeFollowsTheServersTheUserHadSet() {
        val b = OfflineFirstUpgrade.before(true, false, tilesUrl = "", searchUrl = " ", valhallaUrl = null, checkUpdates = false, updater = true)!!
        assertEquals(OnlineBefore(onlineMap = false, searchAsYouType = false, autoRouting = true, autoUpdateCheck = false), b)
        // The update check only in a build that has the updater, and only if it was on.
        assertTrue(OfflineFirstUpgrade.before(true, false, null, null, null, checkUpdates = true, updater = true)!!.autoUpdateCheck)
        assertFalse(OfflineFirstUpgrade.before(true, false, null, null, null, checkUpdates = true, updater = false)!!.autoUpdateCheck)
    }

    @Test
    fun theCardWaitsForTheOnboarding() {
        val b = OnlineBefore(onlineMap = true)
        assertFalse(OfflineFirstUpgrade.showCard(b, onboardingSeen = false))
        assertTrue(OfflineFirstUpgrade.showCard(b, onboardingSeen = true))
    }

    @Test
    fun beforeIsKeptAndRestoredExactly() {
        val b = OnlineBefore(onlineMap = true, searchAsYouType = false, autoRouting = true, autoUpdateCheck = true)
        assertEquals(b, OnlineBefore.decode(b.encode()))
        assertNull(OnlineBefore.decode(""))
        assertNull(OnlineBefore.decode(null))
        val restored = b.restore(OrbitSettings(theme = ThemeMode.DAY))
        assertTrue(restored.onlineMap && restored.autoOnlineRouting && restored.checkUpdates)
        assertFalse(restored.searchAsYouType)
        assertEquals(ThemeMode.DAY, restored.theme)
        // Something the user turned on since is never turned off by it.
        assertTrue(OnlineBefore().restore(OrbitSettings(searchAsYouType = true)).searchAsYouType)
    }

    @Test
    fun theDailyUpdateCheckIsOffForANewInstall() {
        assertFalse(OrbitSettings().checkUpdates)
        // Turning it on is kept.
        val prefs = MemoryPrefs()
        SettingsStore(context(prefs)).update { it.copy(checkUpdates = true) }
        assertTrue(SettingsStore(context(prefs)).value.checkUpdates)
    }
}
