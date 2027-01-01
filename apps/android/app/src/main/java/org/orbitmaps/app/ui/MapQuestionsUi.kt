package org.orbitmaps.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import org.orbitmaps.app.places.MapAnswer
import org.orbitmaps.app.places.MapAnswerSender
import org.orbitmaps.app.places.MapAnswers
import org.orbitmaps.app.places.MapQuestions
import org.orbitmaps.app.places.OsmChange
import org.orbitmaps.app.places.OsmChangeExport
import org.orbitmaps.app.places.PlaceQuestions
import org.orbitmaps.app.places.QuestionType
import org.orbitmaps.app.places.QueuedAnswer
import org.orbitmaps.app.places.WheelchairAccess
import org.orbitmaps.app.search.categories.PlaceKindIcon
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/** Where the waiting answers are sent from, as the place card and the answer dialog say it. */
private const val SEND_FROM = "Settings › Offline maps › Help improve the map"

/**
 * The place card's quiet question line ("Know the opening hours? Help improve the map") for a place of an
 * installed region whose map data lacks a detail. Only regions already in memory are asked (nothing is read
 * for it), and nothing shows for a dropped pin, an online result or a question already answered or dismissed.
 */
@Composable
fun MapQuestionLine(vm: AppViewModel, place: Place) {
    val colors = LocalOrbitColors.current
    val app = LocalContext.current.applicationContext as OrbitApp
    val sender = remember { MapAnswers.get(app) }
    val key = Triple(place.name, place.position.lat, place.position.lon)
    var found by remember(key) { mutableStateOf<PlaceQuestions?>(null) }
    var asking by remember(key) { mutableStateOf<QuestionType?>(null) }
    var thanks by remember(key) { mutableStateOf<String?>(null) }
    LaunchedEffect(key) {
        found = runCatching {
            val indexes = vm.mapQuestionIndexes(place.position, loadedOnly = true)
            withContext(Dispatchers.Default) {
                MapQuestions.forPlace(indexes, place.name, place.kind, place.position.lon, place.position.lat, sender.asked())
            }
        }.getOrNull()
    }
    thanks?.let {
        Text(it, color = colors.muted, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
        return
    }
    val q = found ?: return
    val type = q.types.firstOrNull() ?: return
    Text(
        "${type.cardLine} Help improve the map",
        color = colors.muted,
        fontSize = 13.sp,
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { asking = type }.minTouchHeight().padding(vertical = 12.dp),
    )
    asking?.let { t ->
        AnswerDialog(
            sender,
            q,
            t,
            onDone = { saved ->
                asking = null
                val left = q.types - t
                if (saved) {
                    thanks = "Thank you. Your answer waits on this phone until you send it from $SEND_FROM."
                    found = null
                } else {
                    found = if (left.isEmpty()) null else q.copy(types = left)
                }
            },
            onCancel = { asking = null },
        )
    }
}

/**
 * One question about one place, answered on the phone. "Save answer" keeps it on the phone to send later
 * (nothing goes online here); "Don't ask again" drops the question; Back or a tap outside closes it unanswered.
 */
@Composable
fun AnswerDialog(sender: MapAnswerSender, q: PlaceQuestions, type: QuestionType, onDone: (saved: Boolean) -> Unit, onCancel: () -> Unit) {
    val colors = LocalOrbitColors.current
    var answer by remember(q.place, type) { mutableStateOf<MapAnswer?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    // No answer yet counts as a problem too: Save stays off until something is picked or written.
    val problem = answer.let { if (it == null) "" else MapQuestions.problem(it) }

    OrbitDialog(
        onDismissRequest = onCancel,
        title = { Text(type.ask) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(q.place.name, color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                kindLabel(q.place.kind)?.let { Text(it, color = colors.muted, fontSize = 13.sp) }
                Spacer(Modifier.height(10.dp))
                when (type) {
                    QuestionType.OPENING_HOURS -> HoursAnswer { answer = it }
                    QuestionType.WHEELCHAIR -> WheelchairAnswer { answer = it }
                    QuestionType.CUISINE -> CuisineAnswer { answer = it }
                    QuestionType.ADDRESS -> AddressAnswer { answer = it }
                }
                val a = answer
                if (a != null && MapQuestions.problem(a) == null) {
                    Spacer(Modifier.height(10.dp))
                    Text("What will be sent when you tap Send", color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    for ((k, v) in MapQuestions.preview(q.place, a)) {
                        Text("$k: $v", color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Save answer keeps it on this phone. Nothing goes online until you tap Send in $SEND_FROM.", color = colors.muted, fontSize = 13.sp)
                error?.let { Text(it, color = colors.warningInk, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = problem == null,
                colors = dialogButtonColors(),
                onClick = {
                    val a = answer ?: return@TextButton
                    scope.launch {
                        val why = withContext(Dispatchers.IO) { sender.save(q.place, a) }
                        if (why == null) onDone(true) else error = why
                    }
                },
            ) { Text("Save answer") }
        },
        dismissButton = {
            TextButton(
                colors = dialogButtonColors(colors.muted),
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { sender.dismiss(q.place, type) }
                        onDone(false)
                    }
                },
            ) { Text("Don't ask again") }
        },
    )
}

@Composable
private fun HoursAnswer(onAnswer: (MapAnswer) -> Unit) {
    val colors = LocalOrbitColors.current
    var written by rememberSaveable { mutableStateOf(false) }
    var days by remember { mutableStateOf(listOf(0, 1, 2, 3, 4, 5)) }
    var open by rememberSaveable { mutableIntStateOf(9 * 60) }
    var close by rememberSaveable { mutableIntStateOf(21 * 60) }
    var allDay by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(written, days, open, close, allDay, text) {
        onAnswer(if (written) MapAnswer.HoursText(text) else MapAnswer.Hours(days.toSet(), open, close, allDay))
    }
    Segmented(listOf(false to "Pick times", true to "Write them"), written) { written = it }
    Spacer(Modifier.height(8.dp))
    if (written) {
        AnswerField(text, "Opening hours, for example Mon–Sat 10 to 8, closed Sunday") { text = it }
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (d in 0..6) {
            val on = d in days
            PickChip(MapQuestions.DAY_SHORT[d], on, MapQuestions.DAY_NAMES[d]) { days = if (on) days - d else (days + d).sorted() }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PickChip("Mon–Fri", days == listOf(0, 1, 2, 3, 4)) { days = listOf(0, 1, 2, 3, 4) }
        PickChip("Mon–Sat", days == listOf(0, 1, 2, 3, 4, 5)) { days = listOf(0, 1, 2, 3, 4, 5) }
        PickChip("Every day", days == (0..6).toList()) { days = (0..6).toList() }
    }
    Toggle("Open 24 hours", allDay) { allDay = it }
    if (!allDay) {
        TimeStepper("Opens", open) { open = it }
        TimeStepper("Closes", close) { close = it }
    }
    Text(MapQuestions.said(MapAnswer.Hours(days.toSet(), open, close, allDay)), color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
}

/** A time of day in half hours, with − and + buttons; wraps around midnight. */
@Composable
private fun TimeStepper(label: String, minutes: Int, onChange: (Int) -> Unit) {
    val colors = LocalOrbitColors.current
    val step = 30
    val day = 24 * 60
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = colors.text, fontSize = 15.sp, modifier = Modifier.weight(1f))
        StepButton("−", "$label earlier") { onChange((minutes - step + day) % day) }
        Text(
            MapQuestions.hhmm(minutes),
            color = colors.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.width(64.dp).semantics { contentDescription = "$label at ${MapQuestions.hhmm(minutes)}" },
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        StepButton("+", "$label later") { onChange((minutes + step) % day) }
    }
}

@Composable
private fun StepButton(text: String, description: String, onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    Box(
        Modifier.minTouchSize().clip(RoundedCornerShape(OrbitRadii.control)).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.clip(RoundedCornerShape(OrbitRadii.control)).background(colors.inset).padding(horizontal = 14.dp, vertical = 6.dp)) {
            Text(text, color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun WheelchairAnswer(onAnswer: (MapAnswer) -> Unit) {
    val colors = LocalOrbitColors.current
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(picked) { WheelchairAccess.ofTag(picked)?.let { onAnswer(MapAnswer.Wheelchair(it)) } }
    Column(Modifier.selectableGroup()) {
        for (a in WheelchairAccess.entries) {
            Row(
                Modifier.fillMaxWidth().minTouchHeight().selectable(selected = picked == a.tag, role = Role.RadioButton) { picked = a.tag },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = picked == a.tag, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = colors.accent))
                Column(Modifier.padding(start = 10.dp)) {
                    Text(a.label, color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(a.hint, color = colors.muted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun CuisineAnswer(onAnswer: (MapAnswer) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(text) { onAnswer(MapAnswer.Cuisine(text)) }
    AnswerField(text, "For example Indian, Chinese") { text = it }
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (pick in MapQuestions.CUISINE_PICKS) {
            val parts = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val on = parts.any { it.equals(pick, ignoreCase = true) }
            PickChip(pick, on) {
                text = (if (on) parts.filterNot { it.equals(pick, ignoreCase = true) } else parts + pick).joinToString(", ")
            }
        }
    }
}

@Composable
private fun AddressAnswer(onAnswer: (MapAnswer) -> Unit) {
    val colors = LocalOrbitColors.current
    var house by rememberSaveable { mutableStateOf("") }
    var street by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(house, street) { onAnswer(MapAnswer.Address(house, street)) }
    Text("House or shop number", color = colors.text, fontSize = 14.sp)
    AnswerField(house, "For example 12 or H-34", singleLine = true) { house = it }
    Spacer(Modifier.height(8.dp))
    Text("Street", color = colors.text, fontSize = 14.sp)
    AnswerField(street, "For example MG Road", singleLine = true) { street = it }
    Text("As written on the building or a sign at the place.", color = colors.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun AnswerField(value: String, hint: String, singleLine: Boolean = false, onChange: (String) -> Unit) {
    val colors = LocalOrbitColors.current
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.inset).padding(12.dp)) {
        if (value.isEmpty()) Text(hint, color = colors.muted, fontSize = 15.sp)
        BasicTextField(
            value = value,
            onValueChange = { onChange(it.take(MapQuestions.MAX_TEXT)) },
            singleLine = singleLine,
            minLines = if (singleLine) 1 else 2,
            maxLines = if (singleLine) 1 else 4,
            textStyle = TextStyle(color = colors.text, fontSize = 16.sp),
            cursorBrush = SolidColor(colors.accent),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
        )
    }
}

/** A small choice chip: accent-filled when picked, outlined otherwise; a 48 dp target. */
@Composable
private fun PickChip(text: String, selected: Boolean, description: String = text, onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    val shape = RoundedCornerShape(OrbitRadii.pill)
    Box(
        Modifier.minTouchSize().toggleable(value = selected, role = Role.Checkbox, onValueChange = { onClick() }).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .clip(shape)
                .background(if (selected) colors.accentFill else Color.Transparent)
                .border(1.dp, if (selected) colors.accentFill else colors.line, shape)
                .padding(horizontal = 12.dp, vertical = 7.dp),
        ) { Text(text, color = if (selected) Color.White else colors.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
    }
}

/** Settings › Offline maps: the row that opens [HelpImproveMapScreen], with how many answers wait. */
@Composable
internal fun HelpImproveMapRow(onOpen: () -> Unit) {
    val colors = LocalOrbitColors.current
    val app = LocalContext.current.applicationContext as OrbitApp
    val sender = remember { MapAnswers.get(app) }
    var waiting by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { waiting = withContext(Dispatchers.IO) { sender.queued().size } }
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen() }.minTouchHeight().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Help improve the map", color = colors.text, fontSize = 16.sp)
            Text(
                if (waiting > 0) "$waiting answer${if (waiting == 1) "" else "s"} waiting to send" else "Small questions about places near you",
                color = colors.muted,
                fontSize = 13.sp,
            )
        }
        Text("›", color = colors.muted, fontSize = 22.sp)
    }
}

/**
 * Help improve the map: the answers waiting on the phone (each can be read and deleted, and all are sent
 * with one tap that says it goes online), then the open questions about places near the user, read from
 * the installed regions when the page opens or on "Look again" (no background work).
 */
@Composable
fun HelpImproveMapScreen(vm: AppViewModel, onBack: () -> Unit) {
    val colors = LocalOrbitColors.current
    val context = LocalContext.current
    val app = context.applicationContext as OrbitApp
    val sender = remember { MapAnswers.get(app) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val units by vm.units.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var queue by remember { mutableStateOf<List<QueuedAnswer>>(emptyList()) }
    var nearby by remember { mutableStateOf<List<PlaceQuestions>?>(null) }
    var located by remember { mutableStateOf(true) }
    var noRegion by remember { mutableStateOf(false) }
    var looks by remember { mutableIntStateOf(0) }
    var sending by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf<Pair<PlaceQuestions, QuestionType>?>(null) }
    var confirmDeleteAll by remember { mutableStateOf(false) }
    BackHandler(onBack = onBack)

    suspend fun reloadQueue() {
        queue = withContext(Dispatchers.IO) { sender.queued() }
    }
    LaunchedEffect(Unit) { reloadQueue() }
    LaunchedEffect(looks) {
        nearby = null
        val origin = vm.mapQuestionsOrigin()
        if (origin == null) {
            noRegion = true
            nearby = emptyList()
            return@LaunchedEffect
        }
        located = origin.second
        nearby = runCatching {
            val indexes = vm.mapQuestionIndexes(origin.first, loadedOnly = false)
            noRegion = indexes.isEmpty()
            withContext(Dispatchers.Default) { MapQuestions.nearby(indexes, origin.first, sender.asked()) }
        }.getOrDefault(emptyList())
    }

    Column(Modifier.fillMaxSize().pageRoot("Help improve the map").background(colors.panelSolid).systemBarsPadding().imePadding()) {
        TopBar("Help improve the map", onBack = onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text(
                "Small questions about places near you whose map data lacks a detail. Answers stay on this phone until you tap Send; " +
                    "each then goes to OpenStreetMap as a public note for the mappers who look after the area.",
                color = colors.muted,
                fontSize = 14.sp,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
            )

            if (queue.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                SectionLabel(
                    "Waiting to send",
                    trailing = "${queue.size}",
                    action = "Delete all",
                    actionDescription = "Delete all waiting answers",
                    onAction = { confirmDeleteAll = true },
                )
                for (q in queue) {
                    QueuedRow(q) {
                        scope.launch {
                            withContext(Dispatchers.IO) { sender.discard(q.id) }
                            reloadQueue()
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (settings.privateMode) {
                    Text(MapQuestions.PRIVATE_MODE_WAITING, color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp))
                } else {
                    PrimaryButton(
                        if (sending) "Sending..." else "Send ${queue.size} to OpenStreetMap (goes online)",
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (sending) return@PrimaryButton
                        sending = true
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { sender.sendAll() }
                            reloadQueue()
                            message = r.message ?: "Sent ${r.sent}. Thank you: the notes are public on openstreetmap.org."
                            sending = false
                        }
                    }
                    Text(MapQuestions.PUBLIC_NOTICE, color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp))
                }

                // Export for review: a local osmChange file, no network — offered even in Private mode.
                val exportable = OsmChange.exportableCount(queue)
                if (exportable > 0) {
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(
                        "Export $exportable for review (.osc file)",
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OsmChangeExport.shareIntent(context, queue)?.let { intent ->
                            runCatching { context.startActivity(intent) }
                                .onFailure { message = "No app to share the change file with." }
                        }
                    }
                    Text(OsmChange.EXPORT_NOTICE, color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp))
                }
            }
            message?.let { Text(it, color = colors.text, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) }

            Spacer(Modifier.height(6.dp))
            SectionLabel(
                if (located) "Places near you" else "Places near the map's centre",
                action = "Look again",
                actionDescription = "Look again for questions nearby",
                onAction = { looks++ },
            )
            val list = nearby
            when {
                list == null -> Hint("Looking at the places around…")
                noRegion -> Hint("No downloaded region here. Download one in Offline regions to see questions about places near you.")
                list.isEmpty() -> Hint("No open questions within 1 km. Thank you!")
                else -> for (pq in list) {
                    NearbyRow(pq, pq.distanceM.takeUnless { it.isNaN() }?.let { units.distance(it).toString() }) { asking = pq to pq.types.first() }
                }
            }
            Spacer(Modifier.height(32.dp))
        }
    }

    asking?.let { (pq, type) ->
        AnswerDialog(
            sender,
            pq,
            type,
            onDone = { _ ->
                asking = null
                val left = pq.types - type
                nearby = nearby?.mapNotNull { if (it.place.key != pq.place.key) it else if (left.isEmpty()) null else it.copy(types = left) }
                scope.launch { reloadQueue() }
            },
            onCancel = { asking = null },
        )
    }

    if (confirmDeleteAll) {
        OrbitDialog(
            onDismissRequest = { confirmDeleteAll = false },
            title = { Text("Delete the waiting answers?") },
            text = { Text("They are removed from this phone without being sent.", color = colors.text, fontSize = 15.sp) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteAll = false
                    scope.launch {
                        withContext(Dispatchers.IO) { sender.discardAll() }
                        reloadQueue()
                    }
                }) { Text("Delete", color = colors.dangerInk) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteAll = false }) { Text("Cancel", color = colors.muted) } },
        )
    }
}

@Composable
private fun Hint(text: String) {
    val colors = LocalOrbitColors.current
    Text(text, color = colors.muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
}

/** A waiting answer: what it says; a tap shows the exact note text; Delete removes it unsent. */
@Composable
private fun QueuedRow(q: QueuedAnswer, onDelete: () -> Unit) {
    val colors = LocalOrbitColors.current
    var open by rememberSaveable(q.id) { mutableStateOf(false) }
    val shape = RoundedCornerShape(OrbitRadii.control)
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(shape).background(colors.inset).border(1.dp, colors.glassEdge, shape)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = if (open) "Hide the note text" else "Show the note text") { open = !open }.padding(12.dp),
            ) {
                Text("${q.answer.type.title} · ${q.place.name}", color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(MapQuestions.said(q.answer), color = colors.muted, fontSize = 13.sp)
            }
            Box(
                Modifier.minTouchSize().clickable(role = Role.Button, onClick = onDelete).semantics { contentDescription = "Delete this answer" },
                contentAlignment = Alignment.Center,
            ) { GlyphIcon(Glyph.TRASH, colors.muted, 20.dp) }
        }
        if (open) {
            Text(
                MapQuestions.noteText(q.place, q.answer),
                color = colors.muted,
                fontSize = 12.sp,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            )
        }
    }
}

@Composable
private fun NearbyRow(pq: PlaceQuestions, distance: String?, onAsk: () -> Unit) {
    val colors = LocalOrbitColors.current
    val type = pq.types.first()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(OrbitRadii.control)).clickable(role = Role.Button, onClickLabel = "Answer") { onAsk() }.minTouchHeight().padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LeadingDisc {
            val category = PlaceKindIcon.categoryOf(pq.place.kind)
            if (category != null) CategoryIcon(category, colors.accentInk, 20.dp) else PlaceGlyphIcon(PlaceGlyph.PIN, colors.accentInk, 20.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(pq.place.name, color = colors.text, fontSize = 16.sp, maxLines = 1)
            Text(listOfNotNull(kindLabel(pq.place.kind), distance).joinToString(" · "), color = colors.muted, fontSize = 13.sp)
            Text(
                type.cardLine + if (pq.types.size > 1) " (+${pq.types.size - 1} more)" else "",
                color = colors.accentInk,
                fontSize = 13.sp,
            )
        }
        Text("›", color = colors.muted, fontSize = 22.sp)
    }
}
