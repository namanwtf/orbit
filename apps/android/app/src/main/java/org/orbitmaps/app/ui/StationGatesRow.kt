package org.orbitmaps.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.Place
import org.orbitmaps.app.features.StationGate
import org.orbitmaps.app.features.StationGates
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The entrances of a metro or railway station on its place card ("Gates 1, 3, 4 (4 exit only)"),
 * from the region pack's station gates. Shows nothing for other places or packs without gates.
 */
@Composable
fun StationGatesRow(vm: AppViewModel, place: Place) {
    if (place.kind != "metro" && place.kind != "station") return
    val gates by produceState(emptyList<StationGate>(), place.position, place.name) {
        value = runCatching { vm.gatesNear(place.position, place.name) }.getOrDefault(emptyList())
    }
    val text = StationGates.summary(gates) ?: return
    val colors = LocalOrbitColors.current
    Column(Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(10.dp))
        Text("Entrances", color = colors.muted, fontSize = 12.sp)
        Text(text, color = colors.text, fontSize = 14.sp, modifier = Modifier.semantics { contentDescription = "Entrances: $text" })
    }
}
