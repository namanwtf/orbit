package org.orbitmaps.app.settings

import android.content.SharedPreferences
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadPrefsTest {
    /** Just enough SharedPreferences for booleans (the platform class is a stub on the JVM). */
    private class Prefs : SharedPreferences {
        val values = HashMap<String, Boolean>()
        override fun getAll(): Map<String, *> = HashMap(values)
        override fun getString(key: String, defValue: String?): String? = defValue
        override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? = defValues
        override fun getInt(key: String, defValue: Int): Int = defValue
        override fun getLong(key: String, defValue: Long): Long = defValue
        override fun getFloat(key: String, defValue: Float): Float = defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] ?: defValue
        override fun contains(key: String): Boolean = key in values
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            val pending = HashMap<String, Boolean>()
            override fun putString(key: String, value: String?) = this
            override fun putStringSet(key: String, values: Set<String>?) = this
            override fun putInt(key: String, value: Int) = this
            override fun putLong(key: String, value: Long) = this
            override fun putFloat(key: String, value: Float) = this
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun remove(key: String) = this
            override fun clear() = this
            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                values.putAll(pending)
            }
        }
    }

    @Test
    fun wifiOnlyIsOnAndTheWelcomeShowsUntilDismissed() {
        val p = DownloadPrefs(Prefs())
        assertTrue(p.wifiOnly.value)
        assertFalse(p.onboardingSeen.value)
        assertFalse(p.welcomeDone.value)
        assertFalse(p.notificationsAsked)
    }

    @Test
    fun choicesAreRemembered() {
        val store = Prefs()
        DownloadPrefs(store).apply {
            setWifiOnly(false)
            finishWelcome()
            markNotificationsAsked()
        }
        val again = DownloadPrefs(store)
        assertFalse(again.wifiOnly.value)
        assertTrue(again.welcomeDone.value)
        assertTrue(again.notificationsAsked)
    }

    @Test
    fun finishingTheOnboardingIsRememberedAndAlsoEndsTheWelcome() {
        val store = Prefs()
        val p = DownloadPrefs(store)
        p.finishOnboarding()
        assertTrue(p.onboardingSeen.value)
        // The onboarding covers the same ground as the first-start welcome, so that card never follows it.
        assertTrue(p.welcomeDone.value)
        // A later start reads both back.
        val again = DownloadPrefs(store)
        assertTrue(again.onboardingSeen.value)
        assertTrue(again.welcomeDone.value)
    }
}
