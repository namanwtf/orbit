package org.orbitmaps.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.Place
import org.orbitmaps.app.places.MapNoteSender
import org.orbitmaps.app.places.MapNotes
import org.orbitmaps.app.places.NoteDraft
import org.orbitmaps.app.places.ProblemType
import org.orbitmaps.app.places.SendOutcome
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * "Report a problem" on a place card or a dropped pin: a small text button that opens [ReportProblemDialog].
 * The report is a public, anonymous OpenStreetMap note and nothing leaves the phone until Send is tapped.
 */
@Composable
fun ReportProblemButton(vm: AppViewModel, place: Place) {
    val colors = LocalOrbitColors.current
    var open by rememberSaveable(place.position.lat, place.position.lon) { mutableStateOf(false) }
    Spacer(Modifier.height(4.dp))
    Text(
        "Report a problem with the map here",
        color = colors.muted,
        fontSize = 13.sp,
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { open = true }.minTouchHeight().padding(vertical = 12.dp),
    )
    if (open) ReportProblemDialog(vm, place) { open = false }
}

@Composable
fun ReportProblemDialog(vm: AppViewModel, place: Place, onDismiss: () -> Unit) {
    val colors = LocalOrbitColors.current
    val app = LocalContext.current.applicationContext as OrbitApp
    val settings by vm.settings.collectAsStateWithLifecycle()
    val sender = remember { MapNoteSender.get(app) }
    val scope = rememberCoroutineScope()
    var type by rememberSaveable { mutableStateOf(ProblemType.MISSING_PLACE) }
    var details by rememberSaveable { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }
    var waiting by remember { mutableStateOf(sender.queued().size) }

    // A pin on an empty spot has no name; a place with one says which place the report is about.
    val named = place.name.takeIf { it.isNotBlank() && it != "Dropped pin" && it != "My location" }
    val draft = NoteDraft(type, details, place.position.lat, place.position.lon, named)
    val problem = MapNotes.problem(draft)
    val privateMode = settings.privateMode

    AlertDialog(
        onDismissRequest = { if (!sending) onDismiss() },
        title = { Text("Report a problem") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (privateMode) {
                    Text(MapNotes.PRIVATE_MODE_NOTICE, color = colors.muted, fontSize = 14.sp)
                    return@Column
                }
                if (done) {
                    Text(result ?: "", color = colors.text, fontSize = 15.sp)
                    return@Column
                }
                Column(Modifier.selectableGroup()) {
                    for (t in ProblemType.entries) {
                        Row(
                            Modifier.fillMaxWidth().minTouchHeight().selectable(selected = type == t, role = Role.RadioButton) { type = t },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = type == t, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = colors.accent))
                            Column(Modifier.padding(start = 10.dp)) {
                                Text(t.label, color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text(t.hint, color = colors.muted, fontSize = 12.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                BasicTextField(
                    value = details,
                    onValueChange = { details = it.take(MapNotes.MAX_DETAILS) },
                    minLines = 3,
                    maxLines = 6,
                    textStyle = TextStyle(color = colors.text, fontSize = 16.sp),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.inset).padding(12.dp).semantics { contentDescription = "What is wrong" },
                )
                Spacer(Modifier.height(10.dp))
                Text("What will be sent", color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                for ((k, v) in MapNotes.preview(draft)) {
                    Text("$k: $v", color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
                }
                Spacer(Modifier.height(8.dp))
                Text(MapNotes.PUBLIC_NOTICE, color = colors.muted, fontSize = 13.sp)
                result?.let { Text(it, color = colors.text, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp)) }
                if (waiting > 0) {
                    Spacer(Modifier.height(8.dp))
                    Text("$waiting report${if (waiting == 1) "" else "s"} waiting on this phone. Nothing is sent until you tap Send.", color = colors.muted, fontSize = 13.sp)
                    TextButton(
                        enabled = !sending,
                        onClick = {
                            sending = true
                            scope.launch {
                                val r = withContext(Dispatchers.IO) { sender.sendQueued() }
                                waiting = r.remaining
                                result = r.message ?: "Sent ${r.sent} waiting report${if (r.sent == 1) "" else "s"}."
                                sending = false
                            }
                        },
                    ) { Text("Send now", color = colors.accent) }
                }
            }
        },
        confirmButton = {
            if (!privateMode && !done) {
                TextButton(
                    enabled = problem == null && !sending,
                    onClick = {
                        sending = true
                        scope.launch {
                            val outcome = withContext(Dispatchers.IO) { sender.send(draft) }
                            sending = false
                            waiting = sender.queued().size
                            when (outcome) {
                                is SendOutcome.Sent -> {
                                    result = "Thank you. Your report is public on openstreetmap.org" +
                                        (outcome.noteId?.let { ": ${MapNotes.noteUrl(it)}" } ?: ".")
                                    done = true
                                }
                                SendOutcome.Saved -> {
                                    result = "No connection. The report is saved on this phone; tap Send now when you are online."
                                }
                                is SendOutcome.Rejected -> result = outcome.message
                            }
                        }
                    },
                ) { Text(if (sending) "Sending..." else "Send", color = if (problem == null) colors.accent else colors.muted) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !sending) { Text(if (done || privateMode) "Close" else "Cancel", color = colors.muted) } },
        containerColor = colors.panelSolid,
        titleContentColor = colors.text,
        textContentColor = colors.text,
    )
}
