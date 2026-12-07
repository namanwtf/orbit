package org.orbitmaps.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.Screen
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.tracks.RecordState
import org.orbitmaps.app.tracks.Track
import org.orbitmaps.app.tracks.TrackEdits
import org.orbitmaps.app.tracks.TrackSharing
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import java.text.DateFormat
import java.util.Date

/**
 * Tracks page: record a drive (Start → Stop → Save / Discard), and the list of
 * recorded and imported tracks — each with its length and date, one tap to show
 * it on the map, and Rename, Export (GPX via the share sheet) and Remove.
 * Mirrors the saved-places page (SavedPlacesScreen) and lives in one file on
 * the phone; nothing is backed up or sent.
 */
@Composable
fun TracksScreen(vm: AppViewModel, units: Units) {
    val colors = LocalOrbitColors.current
    val data by vm.tracks.data.collectAsStateWithLifecycle()
    val recording by vm.tracks.recording.collectAsStateWithLifecycle()
    val shownId by vm.tracks.shownId.collectAsStateWithLifecycle()
    val hasPermission by vm.hasPermission.collectAsStateWithLifecycle()
    var renaming by remember { mutableStateOf<Track?>(null) }
    var saving by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var tripsOpen by remember { mutableStateOf(false) }
    val tripCount by vm.tripDiary.trips.collectAsStateWithLifecycle()
    val screen by vm.screen.collectAsStateWithLifecycle()
    BackHandler(enabled = screen == Screen.MAP) { vm.tracks.closePage() }

    Column(Modifier.fillMaxSize().pageRoot("Tracks").background(colors.panelSolid).systemBarsPadding().imePadding()) {
        TopBar("Tracks", onBack = vm.tracks::closePage)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp)) {
            Spacer(Modifier.height(6.dp))
            SectionLabel("Record")
            RecordingCard(vm, units, recording?.state, recording?.pointCount ?: 0, recording?.lengthM ?: 0.0, hasPermission, onSave = { saving = true }, restored = recording?.restored == true)

            Spacer(Modifier.height(6.dp))
            SectionLabel("Trip diary")
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { tripsOpen = true }.minTouchHeight().padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Trips", color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(if (tripCount.isEmpty()) "None yet" else "${tripCount.size}", color = colors.muted, fontSize = 13.sp)
            }

            Spacer(Modifier.height(6.dp))
            SectionLabel("Your tracks")
            if (data.tracks.isEmpty()) {
                TracksHint("Record a drive, or open a GPX or KML file shared with Orbit — it appears here and on the map.")
            }
            for (t in data.tracks) {
                TrackRow(
                    vm, t, units, shown = shownId == t.id, expanded = expanded == t.id,
                    onExpand = { expanded = if (expanded == t.id) null else t.id },
                    onRename = { renaming = t },
                )
            }
            Spacer(Modifier.height(12.dp))
            TracksHint("Tracks are stored only on this phone, in Orbit's private files. They are not backed up, synced or sent anywhere. Uninstalling Orbit deletes them.")
            Spacer(Modifier.height(24.dp))
        }
    }

    if (tripsOpen) TripsScreen(vm, units, onClose = { tripsOpen = false })

    renaming?.let { t ->
        TrackTextDialog("Rename track", t.name, onDismiss = { renaming = null }) { name ->
            vm.tracks.rename(t.id, name)
            renaming = null
        }
    }
    if (saving) {
        val default = "Track ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(recording?.startedAt ?: System.currentTimeMillis()))}"
        TrackTextDialog("Save track", default, onDismiss = { saving = false }) { name ->
            vm.tracks.saveRecording(name)
            saving = false
        }
    }
}

@Composable
private fun RecordingCard(
    vm: AppViewModel,
    units: Units,
    state: RecordState?,
    points: Int,
    lengthM: Double,
    hasPermission: Boolean,
    onSave: () -> Unit,
    restored: Boolean = false,
) {
    val colors = LocalOrbitColors.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
        when (state) {
            null -> {
                PrimaryButton("Record a track", Modifier.fillMaxWidth()) { vm.tracks.startRecording() }
                TracksHint(
                    if (hasPermission) "A track keeps recording with the screen off, with a \"Recording a track\" notification to stop it. Kept only on this phone."
                    else "Allow location to record a track.",
                )
            }
            RecordState.RECORDING -> {
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(colors.danger))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Recording · $points points · ${units.distance(lengthM)}",
                        color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                    )
                }
                SecondaryButton("Stop", Modifier.fillMaxWidth()) { vm.tracks.stopRecording() }
            }
            RecordState.STOPPED -> {
                Text(
                    "Recorded $points points · ${units.distance(lengthM)}",
                    color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 6.dp),
                )
                if (restored) TracksHint("Orbit closed during this recording. Continue it (the time in between is left out) or save what was recorded.")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (points >= 2) PrimaryButton("Save", Modifier.weight(1f), onClick = onSave)
                    SecondaryButton("Continue", Modifier.weight(1f)) { vm.tracks.resumeRecording() }
                    SecondaryButton("Discard", Modifier.weight(1f)) { vm.tracks.discardRecording() }
                }
                if (points < 2) TracksHint("Too few points to save — continue recording, or discard it.")
            }
        }
    }
}

@Composable
private fun TrackRow(
    vm: AppViewModel,
    t: Track,
    units: Units,
    shown: Boolean,
    expanded: Boolean,
    onExpand: () -> Unit,
    onRename: () -> Unit,
) {
    val colors = LocalOrbitColors.current
    val context = LocalContext.current
    val date = remember(t.createdAt) { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(t.createdAt)) }
    val subtitle = "${units.distance(t.lengthM)} · $date"
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button) { vm.tracks.show(t.id); vm.tracks.closePage() }
                .minTouchHeight()
                .padding(start = 14.dp, end = 4.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The shared tinted disc; a stronger tint marks the track currently shown on the map.
            LeadingDisc(tint = colors.accent.copy(alpha = if (shown) 0.22f else 0.16f)) {
                GlyphIcon(Glyph.TRACK, colors.accentInk, 18.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(t.name, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = colors.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier.size(MinTouch).clip(CircleShape).clickable(onClick = onExpand, role = Role.Button).semantics { contentDescription = "More for ${t.name}" },
                contentAlignment = Alignment.Center,
            ) { GlyphIcon(Glyph.OVERVIEW, colors.muted, 22.dp) }
        }
        if (expanded) {
            FlowRow(Modifier.fillMaxWidth().padding(start = 46.dp, end = 8.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TrackAction("Show on map") { vm.tracks.show(t.id); vm.tracks.closePage() }
                TrackAction("Rename", onClick = onRename)
                TrackAction("Export") {
                    TrackSharing.shareIntent(context, t)?.let { runCatching { context.startActivity(it) } }
                }
                TrackAction("Remove", danger = true) { vm.tracks.remove(t.id) }
            }
        }
    }
}

@Composable
private fun TracksHint(text: String) {
    val colors = LocalOrbitColors.current
    Text(text, color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
}

@Composable
private fun TrackAction(text: String, danger: Boolean = false, onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    Box(Modifier.minTouchHeight().clickable(onClick = onClick, role = Role.Button), contentAlignment = Alignment.Center) {
        Text(
            text,
            color = if (danger) colors.dangerInk else colors.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(colors.inset)
                .padding(horizontal = 10.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun TrackTextDialog(title: String, current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val colors = LocalOrbitColors.current
    val focus = LocalFocusManager.current
    var text by remember { mutableStateOf(current) }
    OrbitDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            BasicTextField(
                value = text,
                onValueChange = { text = it.take(TrackEdits.MAX_NAME) },
                singleLine = true,
                textStyle = TextStyle(color = colors.text, fontSize = 17.sp),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus(); if (text.isNotBlank()) onSave(text) }),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.inset)
                    .padding(12.dp)
                    .semantics { contentDescription = "Track name" },
            )
        },
        confirmButton = { TextButton(onClick = { if (text.isNotBlank()) onSave(text) }, enabled = text.isNotBlank(), colors = dialogButtonColors()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = colors.muted) } },
    )
}
