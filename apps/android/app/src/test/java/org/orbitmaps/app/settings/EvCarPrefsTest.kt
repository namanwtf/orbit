package org.orbitmaps.app.settings

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.orbitmaps.app.ev.EvCar

class EvCarPrefsTest {
    /** SharedPreferences in memory (the platform class is a stub on the JVM). */
    private class MemoryPrefs : SharedPreferences {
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
            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: Set<String>?) = apply { pending[key] = values?.toSet() }
            override fun putInt(key: String, value: Int) = apply { pending[key] = value }
            override fun putLong(key: String, value: Long) = apply { pending[key] = value }
            override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun remove(key: String) = apply { pending.remove(key) }
            override fun clear() = apply { values.clear() }
            override fun commit(): Boolean {
                values.putAll(pending)
                return true
            }
            override fun apply() {
                commit()
            }
        }
    }

    @Test
    fun offAndUnsetUntilTheUserSetsIt() {
        val ev = VehiclePrefs(MemoryPrefs()).ev.value
        assertEquals(EvCar(), ev)
        assertFalse(ev.enabled)
    }

    @Test
    fun rangeAndChargeAreKeptOnThePhone() {
        val prefs = MemoryPrefs()
        VehiclePrefs(prefs).setEv(EvCar(enabled = true, fullRangeM = 420_000.0, chargePct = 80))
        assertEquals(EvCar(enabled = true, fullRangeM = 420_000.0, chargePct = 80), VehiclePrefs(prefs).ev.value)
        // Cleared numbers read back as unset, not 0.
        VehiclePrefs(prefs).setEv(EvCar(enabled = true))
        assertEquals(EvCar(enabled = true), VehiclePrefs(prefs).ev.value)
    }

    @Test
    fun resetTurnsItOff() {
        var ev = EvCar(enabled = true, fullRangeM = 300_000.0, chargePct = 40)
        SettingsReset.others({}, {}, {}, {}, setEv = { ev = it })
        assertEquals(EvCar(), ev)
    }
}
