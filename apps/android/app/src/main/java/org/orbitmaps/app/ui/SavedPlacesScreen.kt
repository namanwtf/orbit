package org.orbitmaps.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import org.orbitmaps.app.Place
import org.orbitmaps.app.Screen
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.places.PlaceRole
import org.orbitmaps.app.places.PlaceShare
import org.orbitmaps.app.places.PlacesData
import org.orbitmaps.app.places.RecentPlace
import org.orbitmaps.app.places.SavedPlace
import org.orbitmaps.app.places.toPlace
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/** Recents shown in the search panel; the page lists all of them. */
private const val PANEL_RECENTS = 6

/**
 * What the search panel shows while the search box is focused and empty:
 * Home, Work, starred places and recent destinations, each one tap from the
 * route options. With nothing saved yet, a line says how to save a place.
 */
@Composable
fun PlacesPanel(vm: AppViewModel, data: PlacesData, units: Units, onPicked: () -> Unit) {
    val colors = LocalOrbitColors.current
    fun go(p: Place) {
        onPicked()
        vm.routeTo(p)
    }
    Panel {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
            val saved = listOfNotNull(data.home, data.work) + data.starred
            for (s in saved) {
                PlaceRow(s.role.glyph, s.name, subtitle(s.role, s.kind, vm.distanceTo(s.position), units), onClick = { go(s.toPlace()) })
            }
            if (data.home == null || data.work == null) {
                val missing = listOfNotNull("Home".takeIf { data.home == null }, "Work".takeIf { data.work == null }).joinToString(" and ")
                Text(
                    "Set $missing from a place's card: search for it or long-press the map, then Save.",
                    color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
            val recents = data.recents.filter { r -> saved.none { it.position == r.position } }
            if (recents.isNotEmpty()) {
                SectionHeader("Recent", action = "Clear", actionDescription = "Clear recent destinations", onAction = vm.savedPlaces::clearRecents)
                for (r in recents.take(PANEL_RECENTS)) {
                    PlaceRow(PlaceGlyph.RECENT, r.name, subtitle(null, r.kind, vm.distanceTo(r.position), units, r), onClick = { go(r.toPlace()) })
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { onPicked(); vm.savedPlaces.openPage() }
                    .minTouchHeight()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("All saved places and recents", color = colors.accentInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("On this phone only", color = colors.muted, fontSize = 12.sp)
            }
        }
    }
}

/**
 * Saved places page: Home, Work and starred places (route, rename, change,
 * remove), recent destinations (route, remove one, clear all) and the switch
 * that stops remembering them. Everything here lives in one file on the
 * phone; nothing is backed up or sent.
 */
@Composable
fun SavedPlacesScreen(vm: AppViewModel, units: Units) {
    val colors = LocalOrbitColors.current
    val data by vm.savedPlaces.data.collectAsStateWithLifecycle()
    var renaming by remember { mutableStateOf<SavedPlace?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }
    val screen by vm.screen.collectAsStateWithLifecycle()
    BackHandler(enabled = screen == Screen.MAP) { vm.savedPlaces.closePage() }

    Column(Modifier.fillMaxSize().pageRoot("Saved places").background(colors.panelSolid).systemBarsPadding().imePadding()) {
        TopBar("Saved places", onBack = vm.savedPlaces::closePage)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp)) {
            PageSection("Home and work")
            for (role in listOf(PlaceRole.HOME, PlaceRole.WORK)) {
                val p = if (role == PlaceRole.HOME) data.home else data.work
                if (p == null) {
                    PlaceRow(role.glyph, "${role.label}: not set", "Open a place's card and choose Save → ${role.label}", dim = true)
                } else {
                    SavedRow(vm, p, units, expanded == p.id, onExpand = { expanded = if (expanded == p.id) null else p.id }, onRename = { renaming = p })
                }
            }

            PageSection("Starred")
            if (data.starred.isEmpty()) {
                Hint("Places you star from their card appear here.")
            }
            for (p in data.starred) {
                SavedRow(vm, p, units, expanded == p.id, onExpand = { expanded = if (expanded == p.id) null else p.id }, onRename = { renaming = p })
            }

            PageSection("Recent destinations", action = if (data.recents.isNotEmpty()) "Clear" else null, onAction = vm.savedPlaces::clearRecents)
            // One switch for TalkBack: the row toggles, the Switch only shows the state.
            Row(
                Modifier.fillMaxWidth().toggleable(value = data.keepRecents, role = Role.Switch, onValueChange = vm.savedPlaces::setKeepRecents).padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Remember recent destinations", color = colors.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Switch(
                    checked = data.keepRecents,
                    onCheckedChange = null,
                    colors = SwitchDefaults.colors(checkedTrackColor = colors.accent),
                )
            }
            Hint(
                if (data.keepRecents) "The last ${PlacesData.MAX_RECENTS} places you asked directions to. Turning this off forgets them."
                else "Off: Orbit does not remember where you go.",
            )
            for (r in data.recents) {
                RecentRow(vm, r, units)
            }
            Spacer(Modifier.height(12.dp))
            Hint("Saved places and recents are stored only on this phone, in Orbit's private files. They are not backed up, synced or sent anywhere. Uninstalling Orbit deletes them.")
            Spacer(Modifier.height(24.dp))
        }
    }

    renaming?.let { p ->
        RenameDialog(p.name, onDismiss = { renaming = null }) { name ->
            vm.savedPlaces.rename(p.id, name)
            renaming = null
        }
    }
}

@Composable
private fun SavedRow(vm: AppViewModel, p: SavedPlace, units: Units, expanded: Boolean, onExpand: () -> Unit, onRename: () -> Unit) {
    val colors = LocalOrbitColors.current
    Column {
        PlaceRow(
            p.role.glyph, p.name, subtitle(p.role, p.kind, vm.distanceTo(p.position), units),
            onClick = { vm.routeTo(p.toPlace()) },
            trailing = {
                Box(
                    Modifier.size(MinTouch).clip(CircleShape).clickable(onClick = onExpand, role = Role.Button).semantics { contentDescription = "More for ${p.name}" },
                    contentAlignment = Alignment.Center,
                ) { PlaceGlyphIcon(PlaceGlyph.MORE, colors.muted, 22.dp) }
            },
        )
        if (expanded) {
            FlowRow(Modifier.fillMaxWidth().padding(start = 46.dp, end = 8.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallAction("Show") { vm.savedPlaces.closePage(); vm.showPlace(p.toPlace(), fly = true) }
                SmallAction("Rename", onClick = onRename)
                for (role in PlaceRole.entries.filter { it != p.role }) {
                    SmallAction(if (role == PlaceRole.STARRED) "Star" else role.label) { vm.savedPlaces.setRole(p.id, role) }
                }
                SmallAction("Remove", danger = true) { vm.savedPlaces.remove(p.id) }
            }
        }
    }
}

@Composable
private fun RecentRow(vm: AppViewModel, r: RecentPlace, units: Units) {
    val colors = LocalOrbitColors.current
    PlaceRow(
        PlaceGlyph.RECENT, r.name, subtitle(null, r.kind, vm.distanceTo(r.position), units, r),
        onClick = { vm.routeTo(r.toPlace()) },
        trailing = {
            Box(
                Modifier.size(MinTouch).clip(CircleShape).clickable(role = Role.Button) { vm.savedPlaces.forget(r) }.semantics { contentDescription = "Remove ${r.name} from recents" },
                contentAlignment = Alignment.Center,
            ) { PlaceGlyphIcon(PlaceGlyph.REMOVE, colors.muted, 18.dp) }
        },
    )
}

/** "Home · Cafe · 2.4 km", or the coordinates for an unnamed pin. */
private fun subtitle(role: PlaceRole?, kind: String?, distanceM: Double?, units: Units, recent: RecentPlace? = null): String {
    val parts = listOfNotNull(
        role?.takeIf { it != PlaceRole.STARRED }?.label,
        kindLabel(kind),
        distanceM?.let { units.distance(it).toString() },
    )
    if (parts.isNotEmpty()) return parts.joinToString(" · ")
    return recent?.let { PlaceShare.coordinates(it.lat, it.lon) }.orEmpty()
}

@Composable
private fun PlaceRow(
    glyph: PlaceGlyph,
    title: String,
    subtitle: String,
    dim: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = LocalOrbitColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .let { if (onClick != null) it.clickable(onClick = onClick, role = Role.Button) else it }
            .minTouchHeight()
            .padding(start = 14.dp, end = if (trailing != null) 4.dp else 14.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(colors.inset), contentAlignment = Alignment.Center) {
            PlaceGlyphIcon(glyph, if (dim) colors.muted else colors.accentInk, 18.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = if (dim) colors.muted else colors.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) Text(subtitle, color = colors.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
    }
}

@Composable
private fun SectionHeader(title: String, action: String? = null, actionDescription: String? = null, onAction: () -> Unit = {}) {
    val colors = LocalOrbitColors.current
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title.uppercase(), color = colors.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.weight(1f).semantics { heading() })
        if (action != null) {
            Box(
                Modifier
                    .minTouchSize()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onAction, role = Role.Button)
                    .semantics { contentDescription = actionDescription ?: action },
                contentAlignment = Alignment.Center,
            ) {
                Text(action, color = colors.accentInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
            }
        }
    }
}

@Composable
private fun PageSection(title: String, action: String? = null, onAction: () -> Unit = {}) {
    val colors = LocalOrbitColors.current
    Spacer(Modifier.height(14.dp))
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title.uppercase(), color = colors.accentInk, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.weight(1f).semantics { heading() })
        if (action != null) {
            Box(
                Modifier.minTouchSize().clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "$action ${title.lowercase()}", role = Role.Button, onClick = onAction),
                contentAlignment = Alignment.Center,
            ) {
                Text(action, color = colors.accentInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
            }
        }
    }
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun Hint(text: String) {
    val colors = LocalOrbitColors.current
    Text(text, color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
}

@Composable
private fun SmallAction(text: String, danger: Boolean = false, onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    // Drawn as a small chip, touched and outlined by TalkBack as 48 dp.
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
private fun RenameDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val colors = LocalOrbitColors.current
    val focus = LocalFocusManager.current
    var text by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename place") },
        text = {
            BasicTextField(
                value = text,
                onValueChange = { text = it.take(org.orbitmaps.app.places.Places.MAX_NAME) },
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
                    .semantics { contentDescription = "Place name" },
            )
        },
        confirmButton = { TextButton(onClick = { if (text.isNotBlank()) onSave(text) }, enabled = text.isNotBlank()) { Text("Save", color = colors.accent) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = colors.muted) } },
        containerColor = colors.panelSolid,
        titleContentColor = colors.text,
        textContentColor = colors.text,
    )
}
