package org.orbitmaps.app.routing

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where routes (and reroutes) are computed. */
enum class RoutingMode {
    /** Valhalla on the phone, over the region pack's routing tiles. No network. */
    ON_DEVICE,

    /** The Valhalla HTTP server set in Settings. Sends start and destination to it. */
    ONLINE,
}

/**
 * The routing mode setting, in its own preferences file. On device is the
 * default; online routing is an explicit opt-in and never a silent fallback.
 */
class RoutingPrefs(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(parse(prefs.getString(KEY_MODE, null)))
    val mode: StateFlow<RoutingMode> = state.asStateFlow()

    fun set(mode: RoutingMode) {
        if (mode == state.value) return
        prefs.edit().putString(KEY_MODE, mode.name).apply()
        state.value = mode
    }

    companion object {
        private const val FILE = "orbit_routing"
        private const val KEY_MODE = "mode"
        val DEFAULT = RoutingMode.ON_DEVICE

        fun parse(stored: String?): RoutingMode = RoutingMode.entries.firstOrNull { it.name == stored } ?: DEFAULT
    }
}
