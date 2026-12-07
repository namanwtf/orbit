package org.orbitmaps.app.map

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The "Terrain" map layer switch (Settings → Map): hillshade and contour lines for the regions that have
 * their terrain downloaded. On by default, so a region's terrain shows as soon as it is installed; it
 * does nothing for a region without it. Its own preferences file, on the phone only.
 */
class TerrainPrefs private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("orbit_terrain", Context.MODE_PRIVATE)
    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY, DEFAULT_ENABLED))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean(KEY, on).apply()
        _enabled.value = on
    }

    companion object {
        private const val KEY = "enabled"

        /** On until the user turns it off. */
        const val DEFAULT_ENABLED = true

        @Volatile private var instance: TerrainPrefs? = null

        fun get(context: Context): TerrainPrefs = instance ?: synchronized(this) { instance ?: TerrainPrefs(context).also { instance = it } }
    }
}
