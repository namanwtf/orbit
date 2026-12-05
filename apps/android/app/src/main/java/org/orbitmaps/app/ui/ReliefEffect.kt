package org.orbitmaps.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.map.MapController
import org.orbitmaps.app.map.ReliefStyle
import org.orbitmaps.app.map.TerrainPrefs

/**
 * Hands the map the terrain of the installed regions (hillshade and contour lines, when the Terrain switch
 * is on) and the unit of peak and contour heights: metres or feet, from the Units setting. Nothing to
 * draw for a region without terrain; the map style only changes when this value does ([ReliefStyle]).
 */
@Composable
fun ReliefEffect(controller: MapController?, vm: AppViewModel) {
    val context = LocalContext.current
    val packs by vm.packs.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val on by TerrainPrefs.get(context).enabled.collectAsState()
    val feet = remember(settings.units) { (context.applicationContext as OrbitApp).units().system == UnitSystem.IMPERIAL }
    LaunchedEffect(controller, packs.installed, on, feet) {
        controller?.setRelief(ReliefStyle.of(packs.installed, on, feet))
    }
}
