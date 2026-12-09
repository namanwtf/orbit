package org.orbitmaps.app.settings

import org.orbitmaps.app.ev.EvCar
import org.orbitmaps.app.map.TerrainPrefs
import org.orbitmaps.app.packs.MapUpdatePrefs
import org.orbitmaps.app.trip.Vehicle

/**
 * "Reset to defaults" promises every setting on the Settings screen. Most live in [OrbitSettings];
 * these keep their own files and are reset here: the vehicle (no consumption, price or symbol),
 * the electric car (off, no range or charge),
 * the trip diary (off, no route lines: the privacy defaults), Terrain (on), Check for map
 * updates (off) and Borders (the phone's default again, map/BorderPrefs). Saved trips, places
 * and regions are not settings and are kept.
 */
object SettingsReset {
    fun others(
        setVehicle: (Vehicle) -> Unit,
        setDiary: (DiaryPrefs) -> Unit,
        setTerrain: (Boolean) -> Unit,
        setMapUpdates: (Boolean) -> Unit,
        resetBorders: () -> Unit = {},
        setEv: (EvCar) -> Unit = {},
    ) {
        setVehicle(Vehicle())
        setDiary(DiaryPrefs())
        setTerrain(TerrainPrefs.DEFAULT_ENABLED)
        setMapUpdates(MapUpdatePrefs.DEFAULT_ENABLED)
        resetBorders()
        setEv(EvCar())
    }
}
