package org.orbitmaps.app.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.orbitmaps.app.ev.EvCar
import org.orbitmaps.app.trip.FuelType
import org.orbitmaps.app.trip.Vehicle

/** The trip diary switches (Settings, Vehicle and trips). */
data class DiaryPrefs(
    /** Write every finished real trip to the trip diary. Off until the user turns it on (privacy charter: no location history unless asked for). */
    val enabled: Boolean = false,
    /** Also keep each trip's route line (simplified). Off by default: the diary then holds numbers and place names only. */
    val keepRoutes: Boolean = false,
)

/**
 * The vehicle for trip cost, the trip diary switches, the electric car's
 * range and charge, and the one-time "Add fuel cost" hint, in their own
 * preferences file on the phone.
 */
class VehiclePrefs(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))

    private val vehicleState = MutableStateFlow(readVehicle())
    val vehicle: StateFlow<Vehicle> = vehicleState.asStateFlow()

    private val diaryState = MutableStateFlow(DiaryPrefs(prefs.getBoolean(KEY_DIARY, false), prefs.getBoolean(KEY_KEEP_ROUTES, false)))
    val diary: StateFlow<DiaryPrefs> = diaryState.asStateFlow()

    private val evState = MutableStateFlow(readEv())

    /** Settings, Vehicle and trips, Electric car: off until turned on, range and charge as typed. */
    val ev: StateFlow<EvCar> = evState.asStateFlow()

    /** True once the "Add fuel cost" hint has been shown or followed. */
    val hintSeen: Boolean get() = prefs.getBoolean(KEY_HINT_SEEN, false)

    fun markHintSeen() {
        prefs.edit().putBoolean(KEY_HINT_SEEN, true).apply()
    }

    fun setVehicle(v: Vehicle) {
        if (v == vehicleState.value) return
        prefs.edit()
            .putString(KEY_FUEL, v.fuel.name)
            .putString(KEY_PER100, v.per100?.toString().orEmpty())
            .putString(KEY_PRICE, v.price?.toString().orEmpty())
            .putString(KEY_SYMBOL, v.symbol)
            .apply()
        vehicleState.value = v
        if (v.ready) markHintSeen()
    }

    fun setDiary(d: DiaryPrefs) {
        if (d == diaryState.value) return
        prefs.edit().putBoolean(KEY_DIARY, d.enabled).putBoolean(KEY_KEEP_ROUTES, d.keepRoutes).apply()
        diaryState.value = d
    }

    fun setEv(e: EvCar) {
        if (e == evState.value) return
        prefs.edit()
            .putBoolean(KEY_EV_ON, e.enabled)
            .putString(KEY_EV_RANGE, e.fullRangeM?.toString().orEmpty())
            .putInt(KEY_EV_CHARGE, e.chargePct ?: -1)
            .apply()
        evState.value = e
    }

    private fun readEv() = EvCar(
        enabled = prefs.getBoolean(KEY_EV_ON, false),
        fullRangeM = prefs.getString(KEY_EV_RANGE, null)?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 },
        chargePct = prefs.getInt(KEY_EV_CHARGE, -1).takeIf { it in 0..100 },
    )

    private fun readVehicle() = Vehicle(
        fuel = FuelType.parse(prefs.getString(KEY_FUEL, null)),
        per100 = prefs.getString(KEY_PER100, null)?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 },
        price = prefs.getString(KEY_PRICE, null)?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 },
        symbol = prefs.getString(KEY_SYMBOL, "").orEmpty(),
    )

    companion object {
        const val FILE = "orbit_vehicle"
        const val KEY_FUEL = "fuel"
        const val KEY_PER100 = "per100"
        const val KEY_PRICE = "price"
        const val KEY_SYMBOL = "symbol"
        const val KEY_DIARY = "diary"
        const val KEY_KEEP_ROUTES = "keep_routes"
        const val KEY_HINT_SEEN = "hint_seen"
        const val KEY_EV_ON = "ev_on"
        const val KEY_EV_RANGE = "ev_range_m"
        const val KEY_EV_CHARGE = "ev_charge"
    }
}
