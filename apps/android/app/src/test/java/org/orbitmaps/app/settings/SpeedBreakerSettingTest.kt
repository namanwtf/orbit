package org.orbitmaps.app.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Speed breaker warnings" is on by default and turning it off is kept. */
class SpeedBreakerSettingTest {
    private fun context(prefs: SharedPreferences): Context = object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    }

    @Test
    fun onByDefaultAndOffIsKept() {
        assertTrue(OrbitSettings().speedBreakers)
        val prefs = ParkingSettingTest.MemoryPrefs()
        assertTrue(SettingsStore(context(prefs)).value.speedBreakers)
        SettingsStore(context(prefs)).update { it.copy(speedBreakers = false) }
        assertFalse(SettingsStore(context(prefs)).value.speedBreakers)
        // Another setting changed later leaves it off.
        SettingsStore(context(prefs)).update { it.copy(landmarks = false) }
        assertFalse(SettingsStore(context(prefs)).value.speedBreakers)
    }
}
