package org.orbitmaps.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.map.Map3d
import org.orbitmaps.app.map.MapController
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The "3D map" switch on the map (map/Map3d): which building layer shows and what the camera's tilt does.
 * On the browse map ([browsing]) the switch decides both (battery saver flattens it); while navigating or
 * driving the buildings follow the "3D buildings" setting ([buildings3d], saver applied) and the drive
 * camera keeps its own tilt. A [routePreview] keeps the tilt it was framed with. Each change is a layer
 * flip or one camera move; nothing runs per frame.
 */
@Composable
fun Map3dEffect(c: MapController?, setting: Boolean, saver: Boolean, buildings3d: Boolean, browsing: Boolean, routePreview: Boolean, still: Boolean) {
    val on = Map3d.shown(setting, saver)
    LaunchedEffect(c, buildings3d, browsing, on) { c?.setBuildings3d(Map3d.buildings(browsing, on, buildings3d)) }
    val mode = Map3d.mode(browsing, on, routePreview)
    LaunchedEffect(c, mode, still) { c?.setBrowseTilt(mode, animated = !still) }
}

/** The "3D map" switch of the map's More menu (ui/MoreMenu); the same setting as Settings → Map → 3D map. */
@Composable
fun map3dMoreItem(vm: AppViewModel): MoreItem {
    val s by vm.settings.collectAsStateWithLifecycle()
    val saver by vm.batterySaver.collectAsStateWithLifecycle()
    val colors = LocalOrbitColors.current
    return MoreItem(
        "3D map",
        { GlyphIcon(Glyph.MAP, colors.accentInk) },
        checked = s.map3d,
        hint = map3dHint(s.map3d, saver, short = true),
    ) { vm.updateSettings { it.copy(map3d = !it.map3d) } }
}

/** The line under the 3D map switch: why it is flat now (battery saver), else what it does (Settings only). */
fun map3dHint(on: Boolean, saver: Boolean, short: Boolean): String? = when {
    on && saver -> "Flat now: battery saver is on."
    short -> null
    else -> "Buildings stand up and the map tilts as you zoom in close."
}
