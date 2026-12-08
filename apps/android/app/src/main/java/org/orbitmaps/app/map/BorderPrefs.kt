package org.orbitmaps.app.map

import android.content.Context
import android.telephony.TelephonyManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * The "Borders" setting (Settings > Map > Borders, [BorderView]). Until the
 * user picks a view the default follows the phone ([Borders.defaultView]:
 * India view in India or with an Indian SIM or region setting, else Local
 * view), read again at each start. Its own preferences file, on the phone only.
 */
class BorderPrefs private constructor(private val context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("orbit_borders", Context.MODE_PRIVATE)
    private val _view = MutableStateFlow(BorderView.byId(prefs.getString(KEY, null)) ?: phoneDefault())
    val view: StateFlow<BorderView> = _view.asStateFlow()

    fun set(view: BorderView) {
        prefs.edit().putString(KEY, view.id).apply()
        _view.value = view
    }

    /** Back to the phone's default ("Reset to defaults"). */
    fun reset() {
        prefs.edit().remove(KEY).apply()
        _view.value = phoneDefault()
    }

    private fun phoneDefault(): BorderView {
        val tm = runCatching { context.applicationContext.getSystemService(TelephonyManager::class.java) }.getOrNull()
        val network = runCatching { tm?.networkCountryIso }.getOrNull()
        val sim = runCatching { tm?.simCountryIso }.getOrNull()
        return Borders.defaultView(network, sim, Locale.getDefault().country)
    }

    companion object {
        private const val KEY = "view"

        @Volatile private var instance: BorderPrefs? = null

        fun get(context: Context): BorderPrefs = instance ?: synchronized(this) { instance ?: BorderPrefs(context.applicationContext).also { instance = it } }
    }
}
