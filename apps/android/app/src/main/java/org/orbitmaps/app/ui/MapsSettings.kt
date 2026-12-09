package org.orbitmaps.app.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.map.TerrainPrefs
import org.orbitmaps.app.packs.MapUpdateScheduler
import org.orbitmaps.app.packs.MapUpdatePrefs
import org.orbitmaps.app.packs.MoveUi
import org.orbitmaps.app.packs.PackDownloads
import org.orbitmaps.app.packs.StorageChoice
import org.orbitmaps.app.packs.StorageLocation
import org.orbitmaps.app.packs.StorageMove
import org.orbitmaps.app.packs.StorageVolume
import org.orbitmaps.app.places.MapNoteSender
import org.orbitmaps.app.places.MapNotes
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.ui.theme.LocalOrbitColors

@Composable
private fun Note(text: String) {
    val colors = LocalOrbitColors.current
    Text(text, color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
}

/**
 * Settings, "Offline maps": the Terrain layer switch, where the maps are kept (phone or SD card, with the
 * free space of each and a move with progress), the weekly "Check for map updates" switch, the reports
 * waiting to be sent and the row that opens Help improve the map ([HelpImproveMapScreen]). A group of its own
 * so SettingsScreen only has to list it.
 */
internal fun mapsSettingsEntries(s: OrbitSettings, vm: AppViewModel, onHelpMap: () -> Unit = {}): List<SettingsEntry> = buildList {
    add(
        SettingsEntry(listOf("Terrain", "hillshade", "contour", "contours", "elevation", "height", "relief", "mountain", "peaks")) {
            val context = LocalContext.current
            val prefs = remember { TerrainPrefs.get(context) }
            val on by prefs.enabled.collectAsState()
            Toggle("Terrain", on) { prefs.setEnabled(it) }
            Note("Hillshade and contour lines with heights, for regions whose terrain you downloaded in Offline regions. Heights follow the Units setting. Heights © Copernicus DEM.")
        },
    )
    add(
        SettingsEntry(listOf("Storage location", "SD card", "internal", "move maps", "storage", "free space", "memory card")) {
            StorageSection(vm)
        },
    )
    add(
        SettingsEntry(listOf("Check for map updates", "map updates", "update", "weekly", "notification", "wifi")) {
            val context = LocalContext.current
            val prefs = remember { MapUpdatePrefs(context) }
            val on by prefs.enabled.collectAsState()
            Toggle("Check for map updates", on && !s.privateMode) {
                prefs.setEnabled(it)
                MapUpdateScheduler.sync(context, it)
            }
            Note(
                if (s.privateMode) {
                    "Off in Private mode: Orbit never checks."
                } else {
                    "About once a week, on Wi-Fi or another unmetered network, with the battery not low, Orbit fetches the list of regions (nothing about you) and tells you if a downloaded one has newer data. It never downloads by itself."
                },
            )
        },
    )
    add(
        SettingsEntry(listOf("Reports waiting", "report a problem", "map notes", "openstreetmap", "send now", "queued")) {
            ReportsWaiting(s.privateMode)
        },
    )
    add(
        SettingsEntry(listOf("Help improve the map", "questions", "opening hours", "wheelchair", "address", "openstreetmap", "contribute", "answers")) {
            HelpImproveMapRow(onHelpMap)
        },
    )
}

@Composable
private fun StorageSection(vm: AppViewModel) {
    val colors = LocalOrbitColors.current
    val context = LocalContext.current
    val app = context.applicationContext as OrbitApp
    val storage = app.storage
    val move = remember { StorageMove.get(app) }
    val wanted by storage.wanted.collectAsState()
    val moveUi by move.state.collectAsState()
    var volumes by remember { mutableStateOf<List<StorageVolume>>(emptyList()) }
    // The free space comes from the disk: read it off the main thread, again when a move ends.
    LaunchedEffect(wanted, moveUi is MoveUi.Running, moveUi) {
        storage.refresh()
        volumes = withContext(Dispatchers.IO) { storage.volumes() }
    }
    val resolution = remember(wanted, volumes) { storage.resolution() }
    Label("Storage location")
    if (resolution.unavailable) {
        Text(StorageLocation.SD_UNAVAILABLE, color = colors.warningInk, fontSize = 15.sp)
        Note(StorageLocation.SD_UNAVAILABLE_DETAIL)
    }
    val busy = moveUi is MoveUi.Running
    Segmented(
        listOf(StorageChoice.INTERNAL to "Phone", StorageChoice.SD_CARD to "SD card"),
        resolution.using,
    ) { choice ->
        if (!busy && choice != resolution.using) move.start(choice) { vm.refreshRegions() }
    }
    for (v in volumes) {
        Note("${v.choice.label}: ${StorageLocation.volumeLine(v, PackDownloads::formatSize)}")
    }
    if (volumes.none { it.choice == StorageChoice.SD_CARD && it.available }) {
        Note("No SD card found. Orbit only uses its own folder on the card, so no storage permission is needed.")
    }
    when (val m = moveUi) {
        MoveUi.Idle -> Note("Choosing the other place moves the downloaded maps there: copied, checked, then removed from the old place. If anything fails, the maps stay where they were.")
        is MoveUi.Running -> {
            Spacer(Modifier.height(4.dp))
            val frac = if (m.totalBytes > 0) (m.doneBytes.toFloat() / m.totalBytes).coerceIn(0f, 1f) else 0f
            Text("Moving maps to ${m.target.label.lowercase()}: ${PackDownloads.formatSize(m.doneBytes)} of ${PackDownloads.formatSize(m.totalBytes)}", color = colors.text, fontSize = 14.sp)
            LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp), color = colors.accent)
            SecondaryButton("Cancel move") { move.cancel() }
        }
        is MoveUi.Finished -> {
            Note(m.message)
            SecondaryButton("OK") { move.dismiss() }
        }
        is MoveUi.Failed -> {
            Text(m.message, color = colors.warningInk, fontSize = 14.sp, modifier = Modifier.padding(vertical = 4.dp))
            SecondaryButton("OK") { move.dismiss() }
        }
    }
}

@Composable
private fun ReportsWaiting(privateMode: Boolean) {
    val context = LocalContext.current
    val app = context.applicationContext as OrbitApp
    val sender = remember { MapNoteSender.get(app) }
    var waiting by remember { mutableStateOf(sender.queued().size) }
    var message by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Label("Map reports")
    if (waiting == 0) {
        Note("Reports you could not send (no connection) wait here until you tap Send now. Orbit never sends them by itself.")
        return
    }
    Note("$waiting report${if (waiting == 1) "" else "s"} waiting on this phone. They are public, anonymous OpenStreetMap notes, sent only when you tap Send now.")
    if (privateMode) {
        Note(MapNotes.PRIVATE_MODE_WAITING)
    } else {
        message?.let { Note(it) }
        SecondaryButton(if (sending) "Sending..." else "Send now") {
            if (sending) return@SecondaryButton
            sending = true
            scope.launch {
                val r = withContext(Dispatchers.IO) { sender.sendQueued() }
                waiting = r.remaining
                message = r.message ?: "Sent ${r.sent}."
                sending = false
            }
        }
    }
    // The waiting reports hold the reported points: they can be deleted without sending them.
    SecondaryButton("Delete waiting reports") {
        if (sending) return@SecondaryButton
        scope.launch {
            withContext(Dispatchers.IO) { sender.discardAll() }
            waiting = 0
            message = null
        }
    }
}
