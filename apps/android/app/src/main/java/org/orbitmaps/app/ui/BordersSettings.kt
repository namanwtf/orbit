package org.orbitmaps.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.map.BorderPrefs
import org.orbitmaps.app.map.BorderView
import org.orbitmaps.app.map.MapController
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/** The line under the Borders choice: what the chosen view draws, and where its lines come from. */
internal fun bordersNote(view: BorderView): String = when (view) {
    BorderView.INDIA -> "${view.detail} Lines from Natural Earth's India point of view."
    BorderView.NEUTRAL -> "${view.detail} Lines from Natural Earth."
    BorderView.LOCAL -> view.detail
}

/**
 * Settings › Map › Borders: which country borders the map draws ([BorderView]). The default follows
 * the phone (India view in India), until a view is picked here. Its own preferences file (map/BorderPrefs).
 */
internal fun bordersSettingsEntry(): SettingsEntry =
    SettingsEntry(listOf("Borders", "border", "boundaries", "country", "countries", "India", "disputed", "claim", "neutral", "local")) {
        val context = LocalContext.current
        val prefs = remember { BorderPrefs.get(context) }
        val view by prefs.view.collectAsState()
        val colors = LocalOrbitColors.current
        Label("Borders")
        Segmented(BorderView.entries.map { it to it.label }, view) { prefs.set(it) }
        Text(bordersNote(view), color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
    }

/** Hands the map the Borders setting ([MapController.setBorders]): a visibility flip, never a reload. */
@Composable
fun BordersEffect(controller: MapController?) {
    val context = LocalContext.current
    val view by BorderPrefs.get(context).view.collectAsState()
    LaunchedEffect(controller, view) { controller?.setBorders(view) }
}
