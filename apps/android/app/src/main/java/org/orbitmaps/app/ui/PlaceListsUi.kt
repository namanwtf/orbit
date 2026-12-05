package org.orbitmaps.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.Place
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.places.ListColors
import org.orbitmaps.app.places.PlaceList
import org.orbitmaps.app.places.Places
import org.orbitmaps.app.places.PlacesData
import org.orbitmaps.app.places.PlacesExchange
import org.orbitmaps.app.places.SavedPlace
import org.orbitmaps.app.places.ShortLinks
import org.orbitmaps.app.places.TransferUi
import org.orbitmaps.app.ui.theme.LocalOrbitColors

private fun listColor(id: String): Color = Color(android.graphics.Color.parseColor(ListColors.hex(id)))

/** The question for a short map link: asking Google where it points is one request, so the user says yes first. */
@Composable
fun ShortLinkDialog(vm: AppViewModel) {
    val colors = LocalOrbitColors.current
    val pending by vm.shortLinks.pending.collectAsStateWithLifecycle()
    if (pending == null) return
    AlertDialog(
        onDismissRequest = vm::cancelShortLink,
        title = { Text("Short link") },
        text = { Text(ShortLinks.PROMPT) },
        confirmButton = { TextButton(onClick = vm::confirmShortLink) { Text("Open", color = colors.accent) } },
        dismissButton = { TextButton(onClick = vm::cancelShortLink) { Text("Cancel", color = colors.muted) } },
        containerColor = colors.panelSolid,
        titleContentColor = colors.text,
        textContentColor = colors.text,
    )
}

// ---- On the place card -------------------------------------------------------------

/**
 * Under Save on the place card: the lists (tap to put the place in or take it
 * out; a place that is not saved yet is saved into the list), a new list, and
 * the place's note once it is saved.
 */
@Composable
fun PlaceListChoices(vm: AppViewModel, place: Place, saved: SavedPlace?) {
    val colors = LocalOrbitColors.current
    val data by vm.savedPlaces.data.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    var noting by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Text("Lists", color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (l in data.lists) {
                val member = saved != null && l.id in saved.lists
                ListChip(l.name, listColor(l.color), member) {
                    when {
                        saved == null -> vm.savedPlaces.saveToList(place, l.id)
                        member -> vm.savedPlaces.removeFromList(saved.id, l.id)
                        else -> vm.savedPlaces.addToList(saved.id, l.id)
                    }
                }
            }
            ListChip("New list", null, false) { creating = true }
        }
        if (saved != null) {
            Text(
                saved.note.ifEmpty { "Add a note" },
                color = if (saved.note.isEmpty()) colors.accentInk else colors.text,
                fontSize = 14.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { noting = true }.minTouchHeight().padding(top = 12.dp)
                    .semantics { contentDescription = if (saved.note.isEmpty()) "Add a note" else "Note: ${saved.note}. Edit" },
            )
        }
    }
    if (creating) {
        ListDialog("New list", "", null, onDismiss = { creating = false }) { name, color ->
            creating = false
            vm.savedPlaces.saveToNewList(place, name, color)
        }
    }
    if (noting && saved != null) {
        TextDialog("Note", saved.note, Places.MAX_NOTE, multiline = true, onDismiss = { noting = false }) {
            noting = false
            vm.savedPlaces.setNote(saved.id, it)
        }
    }
}

@Composable
private fun ListChip(text: String, dot: Color?, selected: Boolean, onClick: () -> Unit) {
    val c = LocalOrbitColors.current
    val shape = RoundedCornerShape(OrbitRadii.control)
    Row(
        Modifier
            .minTouchHeight()
            .clip(shape)
            .background(if (selected) c.accent.copy(alpha = 0.2f) else c.inset)
            .border(1.dp, if (selected) c.accent.copy(alpha = 0.7f) else c.glassEdge, shape)
            .selectable(selected = selected, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot != null) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(6.dp))
        } else {
            Text("+", color = c.accentInk, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 6.dp))
        }
        Text(text, color = if (selected) c.accentInk else c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---- On the Saved places page -------------------------------------------------------------

/** How many places of an open list are drawn at first; the rest follow on request, so a big import stays smooth. */
private const val PAGE = 100

/** "My lists": each list with its colour, count and map switch; open one to see its places. */
@Composable
fun ListsSection(
    vm: AppViewModel,
    data: PlacesData,
    units: Units,
    expandedPlace: String?,
    onExpandPlace: (String) -> Unit,
    onRename: (SavedPlace) -> Unit,
    onNote: (SavedPlace) -> Unit,
) {
    val colors = LocalOrbitColors.current
    var creating by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<String?>(null) }
    var shown by remember { mutableIntStateOf(PAGE) }
    var editing by remember { mutableStateOf<PlaceList?>(null) }
    var deleting by remember { mutableStateOf<PlaceList?>(null) }

    Spacer(Modifier.height(6.dp))
    SectionLabel("My lists", action = "New list", actionDescription = "Create a list", onAction = { creating = true })
    if (data.lists.isEmpty()) {
        SavedHint("Put places into lists (Save → a list on a place's card), give each list a colour, and show or hide its markers on the map.")
    }
    for (l in data.lists) {
        val places = data.inList(l.id)
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { open = if (open == l.id) null else l.id; shown = PAGE }
                    .minTouchHeight()
                    .padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(16.dp).clip(CircleShape).background(listColor(l.color)))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(l.name, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (places.size == 1) "1 place" else "${places.size} places", color = colors.muted, fontSize = 13.sp)
                }
                Text("On map", color = colors.muted, fontSize = 12.sp, modifier = Modifier.padding(end = 6.dp))
                Switch(
                    checked = l.onMap,
                    onCheckedChange = { vm.savedPlaces.setListOnMap(l.id, it) },
                    colors = SwitchDefaults.colors(checkedTrackColor = colors.accent),
                    modifier = Modifier.semantics { contentDescription = "Show ${l.name} on the map" },
                )
            }
            if (open == l.id) {
                FlowRow(Modifier.fillMaxWidth().padding(start = 40.dp, end = 8.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallAction("Rename or colour") { editing = l }
                    SmallAction("Delete list", danger = true) { deleting = l }
                }
                if (places.isEmpty()) SavedHint("No places in this list yet.")
                for (p in places.take(shown)) {
                    SavedRow(vm, p, units, expandedPlace == p.id, onExpand = { onExpandPlace(p.id) }, onRename = { onRename(p) }, onNote = { onNote(p) }, fromList = l.id)
                }
                if (places.size > shown) {
                    Box(Modifier.padding(start = 40.dp)) { SmallAction("Show ${minOf(PAGE, places.size - shown)} more of ${places.size - shown}") { shown += PAGE } }
                }
            }
        }
    }
    if (creating) {
        ListDialog("New list", "", null, onDismiss = { creating = false }) { name, color ->
            creating = false
            vm.savedPlaces.createList(name, color)
        }
    }
    editing?.let { l ->
        ListDialog("Rename list", l.name, l.color, onDismiss = { editing = null }) { name, color ->
            editing = null
            vm.savedPlaces.renameList(l.id, name)
            vm.savedPlaces.setListColor(l.id, color ?: l.color)
        }
    }
    deleting?.let { l ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete “${l.name}”?") },
            text = { Text("The list goes away. Its places stay saved.") },
            confirmButton = { TextButton(onClick = { deleting = null; if (open == l.id) open = null; vm.savedPlaces.deleteList(l.id) }) { Text("Delete", color = colors.dangerInk) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel", color = colors.muted) } },
            containerColor = colors.panelSolid,
            titleContentColor = colors.text,
            textContentColor = colors.text,
        )
    }
}

/** Import from Google Takeout, backup export and import: the system file picker, nothing is sent anywhere. */
@Composable
fun TransferSection(vm: AppViewModel) {
    val takeout = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.placesTransfer.importTakeout(it) }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.placesTransfer.importBackup(it) }
    val exportJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/geo+json")) { uri -> uri?.let { vm.placesTransfer.exportBackup(it, gpx = false) } }
    val exportGpx = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { uri -> uri?.let { vm.placesTransfer.exportBackup(it, gpx = true) } }

    Spacer(Modifier.height(6.dp))
    SectionLabel("Import and backup")
    ActionRow("Import from Google Takeout", "Pick the Takeout .zip, or its Saved Places.json and list .csv files. Each list file becomes a list.") {
        takeout.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/json", "application/geo+json", "text/csv", "text/comma-separated-values", "application/csv", "text/plain", "application/octet-stream"))
    }
    SavedHint("Read on this phone: nothing is sent. Places without a position are looked up in your downloaded regions; any that cannot be placed are listed.")
    ActionRow("Export saved places (GeoJSON)", "A backup with lists, colours and notes.") { exportJson.launch(PlacesExchange.FILE_BASE + ".geojson") }
    ActionRow("Export saved places (GPX)", "Waypoints other map apps read.") { exportGpx.launch(PlacesExchange.FILE_BASE + ".gpx") }
    ActionRow("Import a backup or GPX waypoints", "Places already saved at the same spot are not added twice.") {
        restore.launch(arrayOf("application/geo+json", "application/json", "application/gpx+xml", "application/xml", "text/xml", "application/octet-stream", "text/plain"))
    }
}

@Composable
private fun ActionRow(title: String, subtitle: String, onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    Column(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).minTouchHeight().padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Text(title, color = colors.accentInk, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(subtitle, color = colors.muted, fontSize = 13.sp)
    }
}

/** Progress of an import and, when a Takeout import is done, what it found and everything it could not place. */
@Composable
fun TransferDialogs(vm: AppViewModel) {
    val colors = LocalOrbitColors.current
    val ui by vm.placesTransfer.ui.collectAsStateWithLifecycle()
    when (val s = ui) {
        null -> Unit
        is TransferUi.Working -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Importing") },
            text = { Text(if (s.total > 0) "${s.label} ${s.done} of ${s.total}" else s.label) },
            confirmButton = {},
            containerColor = colors.panelSolid,
            titleContentColor = colors.text,
            textContentColor = colors.text,
        )
        is TransferUi.TakeoutDone -> {
            val r = s.report
            AlertDialog(
                onDismissRequest = vm.placesTransfer::dismiss,
                title = { Text("Takeout import done") },
                text = {
                    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                        val placed = r.total - r.unresolved.size
                        Text("$placed of ${r.total} places placed" + if (r.lists.isNotEmpty()) " in ${r.lists.size} list" + (if (r.lists.size == 1) "" else "s") + "." else ".", color = colors.text)
                        Text("${r.added} added" + if (r.merged > 0) ", ${r.merged} were already saved (given the list)." else ".", color = colors.muted, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
                        Text(
                            "Positions: ${r.fromFile} from the files, ${r.fromLink} from the links, ${r.fromSearch} found by name in your downloaded regions" + if (r.fromSearch > 0) " (worth a look)." else ".",
                            color = colors.muted, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp),
                        )
                        if (r.skippedFiles.isNotEmpty()) {
                            Text("${r.skippedFiles.size} other files were skipped.", color = colors.muted, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
                        }
                        if (r.unresolved.isNotEmpty()) {
                            Text("Could not place ${r.unresolved.size}:", color = colors.text, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                            Text("Download the region they are in and import again, or add them by hand.", color = colors.muted, fontSize = 13.sp)
                            for (u in r.unresolved) {
                                Text(
                                    (u.title.ifEmpty { u.url ?: "Unnamed" }) + " · " + u.list,
                                    color = colors.text, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = vm.placesTransfer::dismiss) { Text("Done", color = colors.accent) } },
                containerColor = colors.panelSolid,
                titleContentColor = colors.text,
                textContentColor = colors.text,
            )
        }
    }
}

// ---- Dialogs ---------------------------------------------------------------------------------

@Composable
private fun ListDialog(title: String, name: String, color: String?, onDismiss: () -> Unit, onSave: (String, String?) -> Unit) {
    val colors = LocalOrbitColors.current
    var text by remember { mutableStateOf(name) }
    var picked by remember { mutableStateOf(color) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                BasicTextField(
                    value = text,
                    onValueChange = { text = it.take(Places.MAX_LIST_NAME) },
                    singleLine = true,
                    textStyle = TextStyle(color = colors.text, fontSize = 17.sp),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.inset).padding(12.dp).semantics { contentDescription = "List name" },
                )
                Text("Colour", color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for ((id, _) in ListColors.PALETTE) {
                        val on = picked == id
                        Box(
                            Modifier.size(48.dp).selectable(selected = on, role = Role.RadioButton) { picked = id }.semantics { contentDescription = id },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(Modifier.size(32.dp).clip(CircleShape).background(listColor(id)).border(if (on) 3.dp else 0.dp, colors.text, CircleShape))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { if (text.isNotBlank()) onSave(text, picked) }, enabled = text.isNotBlank()) { Text("Save", color = colors.accent) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = colors.muted) } },
        containerColor = colors.panelSolid,
        titleContentColor = colors.text,
        textContentColor = colors.text,
    )
}

/** A text field in a dialog (a place's note). An empty text is allowed: it clears the note. */
@Composable
fun TextDialog(title: String, initial: String, max: Int, multiline: Boolean, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val colors = LocalOrbitColors.current
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            BasicTextField(
                value = text,
                onValueChange = { text = it.take(max) },
                singleLine = !multiline,
                minLines = if (multiline) 3 else 1,
                maxLines = if (multiline) 8 else 1,
                textStyle = TextStyle(color = colors.text, fontSize = 16.sp),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.inset).padding(12.dp).semantics { contentDescription = title },
            )
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text("Save", color = colors.accent) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = colors.muted) } },
        containerColor = colors.panelSolid,
        titleContentColor = colors.text,
        textContentColor = colors.text,
    )
}
