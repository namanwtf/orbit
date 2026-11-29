package org.orbitmaps.app.settings

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Test
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.routing.RouteOption
import org.orbitmaps.app.routing.TravelChoice

class TravelPrefsTest {
    /** SharedPreferences in memory (the platform class is a stub on the JVM). */
    private class MemoryPrefs : SharedPreferences {
        val values = HashMap<String, Any?>()
        var commits = 0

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
                commits++
            }
        }
    }

    @Test
    fun driveUntilAModeIsPicked() {
        assertEquals(TravelChoice(TravelMode.DRIVE, emptySet()), TravelPrefs(MemoryPrefs()).choice.value)
    }

    @Test
    fun theLastModeIsRemembered() {
        val prefs = MemoryPrefs()
        TravelPrefs(prefs).setMode(TravelMode.TWO_WHEELER)
        assertEquals(TravelMode.TWO_WHEELER, TravelPrefs(prefs).choice.value.mode)
        TravelPrefs(prefs).setMode(TravelMode.WALK)
        assertEquals(TravelMode.WALK, TravelPrefs(prefs).choice.value.mode)
    }

    @Test
    fun optionsAreKeptPerModeAcrossRestarts() {
        val prefs = MemoryPrefs()
        val p = TravelPrefs(prefs)
        p.setOption(RouteOption.DRIVE_AVOID_TOLLS, true)
        p.setMode(TravelMode.BIKE)
        p.setOption(RouteOption.BIKE_QUIET_STREETS, true)
        p.setOption(RouteOption.WALK_QUIETEST, true)
        p.setOption(RouteOption.WALK_QUIETEST, false)

        val again = TravelPrefs(prefs).choice.value
        assertEquals(TravelMode.BIKE, again.mode)
        assertEquals(setOf(RouteOption.DRIVE_AVOID_TOLLS, RouteOption.BIKE_QUIET_STREETS), again.options)
        assertEquals(setOf(RouteOption.BIKE_QUIET_STREETS), again.active)
        assertEquals(setOf(RouteOption.DRIVE_AVOID_TOLLS), again.copy(mode = TravelMode.DRIVE).active)
    }

    @Test
    fun anUnchangedChoiceIsNotWrittenAgain() {
        val prefs = MemoryPrefs()
        val p = TravelPrefs(prefs)
        p.setMode(TravelMode.DRIVE)
        p.setOption(RouteOption.BIKE_QUIET_STREETS, false)
        assertEquals(0, prefs.commits)
    }

    @Test
    fun unknownStoredNamesFallBack() {
        val prefs = MemoryPrefs()
        prefs.values[TravelPrefs.KEY_MODE] = "HOVERBOARD"
        prefs.values[TravelPrefs.KEY_OPTIONS] = setOf("BIKE_QUIET_STREETS", "AVOID_FERRIES_FROM_A_LATER_BUILD")
        val choice = TravelPrefs(prefs).choice.value
        assertEquals(TravelMode.DRIVE, choice.mode)
        assertEquals(setOf(RouteOption.BIKE_QUIET_STREETS), choice.options)
    }
}
