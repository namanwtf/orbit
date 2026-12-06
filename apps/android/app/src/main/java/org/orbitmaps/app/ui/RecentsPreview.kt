package org.orbitmaps.app.ui

import android.app.Activity
import android.os.Build

/**
 * The recent-apps screen's picture of Orbit: while Private mode is on, Android
 * 13+ shows a blank card instead of a screenshot of the map, the route or a
 * place, so someone flipping through the phone's recent apps cannot see them.
 * Screenshots themselves stay allowed (the window is not marked secure): they are how bugs are
 * reported. Before Android 13 there is no such switch, and nothing changes.
 */
object RecentsPreview {
    /** Whether the recents screenshot is allowed, or null where [sdk] cannot change it (before Android 13). */
    fun screenshotEnabled(privateMode: Boolean, sdk: Int): Boolean? =
        if (sdk < Build.VERSION_CODES.TIRAMISU) null else !privateMode

    fun apply(activity: Activity, privateMode: Boolean) {
        val enabled = screenshotEnabled(privateMode, Build.VERSION.SDK_INT) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(enabled)
    }
}
