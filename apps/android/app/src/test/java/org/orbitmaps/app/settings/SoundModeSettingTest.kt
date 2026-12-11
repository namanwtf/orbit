package org.orbitmaps.app.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.orbitmaps.app.nav.SoundMode

/** The sound mode in the settings, and the old "Voice guidance" switch moved onto it once. */
class SoundModeSettingTest {
    private fun context(prefs: SharedPreferences): Context = object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    }

    private fun stored(prefs: ParkingSettingTest.MemoryPrefs) = SettingsStore(context(prefs)).value.sound

    @Test
    fun aNewInstallStartsWithTheVoice() {
        assertEquals(SoundMode.VOICE, OrbitSettings().sound)
        assertEquals(SoundMode.VOICE, stored(ParkingSettingTest.MemoryPrefs()))
    }

    @Test
    fun voiceGuidanceOffBecomesMuteOnce() {
        val prefs = ParkingSettingTest.MemoryPrefs()
        prefs.values["voice"] = false
        assertEquals(SoundMode.MUTE, stored(prefs))
        // Moved: the old key is gone and the mode is kept under its own.
        assertFalse(prefs.contains("voice"))
        assertEquals("MUTE", prefs.values["sound_mode"])
        assertEquals(SoundMode.MUTE, stored(prefs))
    }

    @Test
    fun voiceGuidanceOnStaysVoice() {
        val prefs = ParkingSettingTest.MemoryPrefs()
        prefs.values["voice"] = true
        assertEquals(SoundMode.VOICE, stored(prefs))
        assertFalse(prefs.contains("voice"))
    }

    @Test
    fun theModeIsKeptAcrossStarts() {
        val prefs = ParkingSettingTest.MemoryPrefs()
        for (m in SoundMode.entries) {
            SettingsStore(context(prefs)).update { it.copy(sound = m) }
            assertEquals(m, stored(prefs))
        }
        // Another setting changed later leaves it alone.
        SettingsStore(context(prefs)).update { it.copy(sound = SoundMode.ALERTS) }
        SettingsStore(context(prefs)).update { it.copy(landmarks = false) }
        assertEquals(SoundMode.ALERTS, stored(prefs))
        assertFalse(prefs.contains("voice"))
    }
}
