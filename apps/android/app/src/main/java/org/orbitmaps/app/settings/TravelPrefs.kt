package org.orbitmaps.app.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.routing.RouteOption
import org.orbitmaps.app.routing.TravelChoice

/**
 * The last travel mode picked in the route sheet (Drive until one is picked)
 * and the route options switched on per mode, in their own preferences file.
 * Kept on the phone only, like every other setting.
 */
class TravelPrefs(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))

    private val state = MutableStateFlow(read(prefs))
    val choice: StateFlow<TravelChoice> = state.asStateFlow()

    fun setMode(mode: TravelMode) = update(state.value.copy(mode = mode))

    fun setOption(option: RouteOption, on: Boolean) = update(state.value.with(option, on))

    /** The mode from before "Walk back" switched to walking, until that walk is over (trip/WalkBackMode). */
    var walkBackBefore: TravelMode?
        get() = prefs.getString(KEY_WALK_BACK_BEFORE, null)?.let { name -> TravelMode.entries.firstOrNull { it.name == name } }
        set(value) {
            prefs.edit().apply { if (value == null) remove(KEY_WALK_BACK_BEFORE) else putString(KEY_WALK_BACK_BEFORE, value.name) }.apply()
        }

    private fun update(next: TravelChoice) {
        if (next == state.value) return
        prefs.edit()
            .putString(KEY_MODE, next.mode.name)
            .putStringSet(KEY_OPTIONS, next.options.mapTo(HashSet()) { it.name })
            .apply()
        state.value = next
    }

    companion object {
        const val FILE = "orbit_travel"
        const val KEY_MODE = "mode"
        const val KEY_OPTIONS = "options"
        const val KEY_WALK_BACK_BEFORE = "walk_back_before"

        /** Unknown names (an option a later build removed) are dropped; no stored mode is Drive. */
        fun read(prefs: SharedPreferences): TravelChoice = TravelChoice(
            mode = TravelMode.parse(prefs.getString(KEY_MODE, null)),
            options = prefs.getStringSet(KEY_OPTIONS, null).orEmpty()
                .mapNotNullTo(LinkedHashSet()) { name -> RouteOption.entries.firstOrNull { it.name == name } },
        )
    }
}
