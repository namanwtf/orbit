package org.orbitmaps.app.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Region-download and first-start choices, in their own preferences file
 * (on the phone only, like every other setting).
 *
 * - [wifiOnly]: large downloads (over 50 MB, see packs/NetworkRule) wait for
 *   Wi-Fi unless the user allows mobile data for that download. On by default.
 * - [onboardingSeen]: the first-run onboarding (welcome + download your area,
 *   ui/Onboarding) was finished or skipped, so it shows only once.
 * - [welcomeDone]: the first-start welcome was dismissed (Choose a region or Not now).
 * - [notificationsAsked]: the notification permission was asked for once
 *   before a download (Android 13+), so it is not asked again.
 */
class DownloadPrefs(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))

    private val _wifiOnly = MutableStateFlow(prefs.getBoolean(KEY_WIFI_ONLY, true))
    val wifiOnly: StateFlow<Boolean> = _wifiOnly.asStateFlow()

    private val _onboardingSeen = MutableStateFlow(prefs.getBoolean(KEY_ONBOARDING_SEEN, false))
    val onboardingSeen: StateFlow<Boolean> = _onboardingSeen.asStateFlow()

    private val _welcomeDone = MutableStateFlow(prefs.getBoolean(KEY_WELCOME_DONE, false))
    val welcomeDone: StateFlow<Boolean> = _welcomeDone.asStateFlow()

    val notificationsAsked: Boolean get() = prefs.getBoolean(KEY_NOTIFICATIONS_ASKED, false)

    fun setWifiOnly(on: Boolean) {
        if (_wifiOnly.value == on) return
        prefs.edit().putBoolean(KEY_WIFI_ONLY, on).apply()
        _wifiOnly.value = on
    }

    fun finishWelcome() {
        if (_welcomeDone.value) return
        prefs.edit().putBoolean(KEY_WELCOME_DONE, true).apply()
        _welcomeDone.value = true
    }

    /**
     * The first-run onboarding was finished or skipped. Marks the first-start
     * welcome done in the same write, so the map's welcome card never follows
     * the onboarding (they cover the same ground: the onboarding has the
     * Private mode switch too).
     */
    fun finishOnboarding() {
        if (_onboardingSeen.value && _welcomeDone.value) return
        prefs.edit().putBoolean(KEY_ONBOARDING_SEEN, true).putBoolean(KEY_WELCOME_DONE, true).apply()
        _onboardingSeen.value = true
        _welcomeDone.value = true
    }

    fun markNotificationsAsked() {
        prefs.edit().putBoolean(KEY_NOTIFICATIONS_ASKED, true).apply()
    }

    companion object {
        const val FILE = "orbit_downloads"
        const val KEY_WIFI_ONLY = "wifi_only"
        const val KEY_ONBOARDING_SEEN = "onboarding_seen"
        const val KEY_WELCOME_DONE = "welcome_done"
        const val KEY_NOTIFICATIONS_ASKED = "notifications_asked"
    }
}
