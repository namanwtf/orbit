package org.orbitmaps.app.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Remember where I parked when a drive ends" is off by default, for a new install and, once, for an
 * older one: its stored "on" was written with every settings change, so it cannot tell a choice
 * from the old default. Turning it on is kept from then on.
 */
class ParkingSettingTest {
    /** SharedPreferences in memory (the platform class is a stub on the JVM). */
    internal class MemoryPrefs : SharedPreferences {
        val values = HashMap<String, Any?>()

        override fun getAll(): Map<String, *> = HashMap(values)
        override fun getString(key: String, defValue: String?): String? = values[key] as String? ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? = (values[key] as Set<String>?)?.toSet() ?: defValues
        override fun getInt(key: String, defValue: Int): Int = values[key] as Int? ?: defValue
        override fun getLong(key: String, defValue: Long): Long = values[key] as Long? ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = values[key] as Float? ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as Boolean? ?: defValue
        override fun contains(key: String): Boolean = key in values
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            val pending = HashMap<String, Any?>()
            val removed = HashSet<String>()
            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: Set<String>?) = apply { pending[key] = values?.toSet() }
            override fun putInt(key: String, value: Int) = apply { pending[key] = value }
            override fun putLong(key: String, value: Long) = apply { pending[key] = value }
            override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun remove(key: String) = apply { removed += key }
            override fun clear() = apply { removed += values.keys }
            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                removed.forEach { values.remove(it) }
                values.putAll(pending)
            }
        }
    }

    /** A context whose only job is to hand out [prefs]. */
    private fun context(prefs: SharedPreferences): Context = object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    }

    @Test
    fun aNewInstallStartsOff() {
        assertFalse(OrbitSettings().autoSaveParking)
        assertFalse(SettingsStore(context(MemoryPrefs())).value.autoSaveParking)
    }

    @Test
    fun anOlderInstallsStoredOnIsTurnedOffOnce() {
        val prefs = MemoryPrefs()
        prefs.values["auto_save_parking"] = true
        prefs.values["sound_mode"] = "MUTE"
        val s = SettingsStore(context(prefs)).value
        assertFalse(s.autoSaveParking)
        assertFalse(prefs.contains("auto_save_parking"))
        // Nothing else moves.
        assertEquals(org.orbitmaps.app.nav.SoundMode.MUTE, s.sound)
        // Still off on the next start.
        assertFalse(SettingsStore(context(prefs)).value.autoSaveParking)
    }

    @Test
    fun turningItOnIsKept() {
        val prefs = MemoryPrefs()
        prefs.values["auto_save_parking"] = true
        SettingsStore(context(prefs)).update { it.copy(autoSaveParking = true) }
        assertTrue(SettingsStore(context(prefs)).value.autoSaveParking)
        // Another setting changed later leaves it on.
        SettingsStore(context(prefs)).update { it.copy(sound = org.orbitmaps.app.nav.SoundMode.MUTE) }
        assertTrue(SettingsStore(context(prefs)).value.autoSaveParking)
    }

    @Test
    fun changingAnotherSettingLeavesItOff() {
        val prefs = MemoryPrefs()
        SettingsStore(context(prefs)).update { it.copy(sound = org.orbitmaps.app.nav.SoundMode.MUTE) }
        assertFalse(SettingsStore(context(prefs)).value.autoSaveParking)
    }
}
