package org.orbitmaps.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.BuildConfig
import org.orbitmaps.app.Screen
import org.orbitmaps.app.format.UnitsMode
import org.orbitmaps.app.routing.RoutingMode
import org.orbitmaps.app.routing.RoutingPrefs
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.settings.SpeedWarning
import org.orbitmaps.app.settings.ThemeMode
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import org.orbitmaps.app.update.UpdatePhase
import org.orbitmaps.app.update.UpdatePolicy
import org.orbitmaps.app.update.UpdateUi
import org.orbitmaps.app.update.Updates

/**
 * Local, in-memory filtering of the Settings list. Nothing typed here leaves
 * the phone: the query only hides and shows rows already on screen.
 */
object SettingsSearch {
    /** Every whitespace token of [query] must appear somewhere in [terms] (a row's label and caption words). */
    fun matches(query: String, terms: List<String>): Boolean {
        val tokens = query.lowercase().trim().split(WHITESPACE).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return true
        val hay = terms.joinToString(" ") { it.lowercase() }
        return tokens.all { hay.contains(it) }
    }

    private val WHITESPACE = Regex("\\s+")
}

/**
 * One searchable row (or small cluster of related controls) in Settings.
 * [terms] are the words the search field matches against — the row's label and
 * the keywords in its caption. [content] draws the row exactly as before; only
 * whether it is shown changes with the search.
 */
private class SettingsEntry(val terms: List<String>, val content: @Composable () -> Unit)

/** A one-level section with a header and its rows. No nested screens. */
private class SettingsGroup(val title: String, val entries: List<SettingsEntry>)

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val colors = LocalOrbitColors.current
    val s by vm.settings.collectAsStateWithLifecycle()
    val saverEffective by vm.batterySaver.collectAsStateWithLifecycle()
    val routingMode by vm.routingMode.collectAsStateWithLifecycle()
    var about by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    if (about) {
        AboutScreen(vm, onBack = { about = false })
        return
    }

    // Updates live state (test builds only; BuildConfig.UPDATER is a compile-time constant, so this branch is stable).
    var updates: Updates? = null
    var updatesUi: UpdateUi? = null
    if (BuildConfig.UPDATER) {
        val context = LocalContext.current
        val u = remember(context) { Updates.get(context) }
        val ui by u.ui.collectAsStateWithLifecycle()
        updates = u
        updatesUi = ui
    }

    val groups = buildGroups(s, saverEffective, routingMode, vm, updates, updatesUi, onAbout = { about = true })
    val searching = query.lowercase().trim().isNotEmpty()

    if (confirmReset) {
        ResetDialog(
            onConfirm = {
                resetToDefaults(vm)
                query = ""
                confirmReset = false
            },
            onDismiss = { confirmReset = false },
        )
    }

    Column(Modifier.fillMaxSize().pageRoot("Settings").background(colors.panelSolid).systemBarsPadding().imePadding()) {
        TopBar("Settings", onBack = { vm.show(Screen.MAP) })
        SearchField(query) { query = it }
        // TalkBack and the e2e client re-read the list when the filter changes what is shown.
        ReportContentChange(query + s.privateMode + BuildConfig.UPDATER)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
            var anyShown = false
            for (group in groups) {
                val shown = group.entries.filter { SettingsSearch.matches(query, it.terms) }
                if (shown.isEmpty()) continue
                anyShown = true
                Section(group.title) {
                    for (entry in shown) key(entry.terms.first()) { entry.content() }
                }
            }
            if (searching && !anyShown) {
                Spacer(Modifier.height(28.dp))
                Text(
                    "No settings match “${query.trim()}”.",
                    color = colors.muted,
                    fontSize = 15.sp,
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    textAlign = TextAlign.Center,
                )
            }
            // Reset is an action, not a setting: keep it out of search results.
            if (!searching) {
                Spacer(Modifier.height(26.dp))
                ResetRow { confirmReset = true }
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

/**
 * The Settings information architecture: one level deep, grouped by what each
 * setting is for. Map · Navigation · Voice & sound · Offline maps · Privacy ·
 * (Updates, test builds only) · About. Only the grouping and the search live
 * here — every control keeps its exact state, keys, wiring and effect.
 */
private fun buildGroups(
    s: OrbitSettings,
    saverEffective: Boolean,
    routingMode: RoutingMode,
    vm: AppViewModel,
    updates: Updates?,
    updatesUi: UpdateUi?,
    onAbout: () -> Unit,
): List<SettingsGroup> {
    val groups = ArrayList<SettingsGroup>()

    groups += SettingsGroup(
        "Map",
        listOf(
            SettingsEntry(listOf("Theme", "appearance", "day", "night", "auto", "dark", "light", "colour", "color", "palette")) {
                Label("Theme")
                Segmented(
                    listOf(ThemeMode.AUTO to "Auto", ThemeMode.DAY to "Day", ThemeMode.NIGHT to "Night"),
                    s.theme,
                ) { t -> vm.updateSettings { it.copy(theme = t) } }
                Hint("Auto: dark from sunset to sunrise where you are, and whenever the phone is in dark mode. Day or Night keeps one palette.")
            },
            SettingsEntry(listOf("Units", "km", "kilometres", "miles", "metric", "imperial", "distance")) {
                Label("Units")
                Segmented(listOf(UnitsMode.AUTO to "Auto", UnitsMode.METRIC to "km", UnitsMode.IMPERIAL to "miles"), s.units) { u ->
                    vm.updateSettings { it.copy(units = u) }
                }
                Hint("Auto uses miles in the US, the UK, Liberia and Myanmar, kilometres elsewhere.")
            },
            SettingsEntry(listOf("3D car while navigating", "car", "sprite", "vehicle", "puck")) {
                Toggle("3D car while navigating", s.car3d) { v -> vm.updateSettings { it.copy(car3d = v) } }
            },
            SettingsEntry(listOf("3D buildings", "buildings", "blocks", "flat", "footprints")) {
                Toggle("3D buildings", s.buildings3d) { v -> vm.updateSettings { it.copy(buildings3d = v) } }
                Hint(
                    "Buildings rise as pale blocks from street level zoom; off, they are flat outlines, which costs the " +
                        "phone less while the map moves." +
                        if (s.buildings3d && saverEffective) " Flat now because battery saver is on." else "",
                )
            },
            SettingsEntry(listOf("Battery saver", "power", "frame rate", "fps", "performance", "gps", "economy")) {
                Toggle("Battery saver", s.batterySaver) { v -> vm.updateSettings { it.copy(batterySaver = v) } }
                Hint(
                    "Lower frame cap (20 fps navigating, 30 browsing), flat buildings and GPS every 10 s while browsing." +
                        if (saverEffective && !s.batterySaver) " On now because the phone is in power-save mode." else "",
                )
            },
        ),
    )

    groups += SettingsGroup(
        "Navigation",
        buildList {
            add(
                SettingsEntry(listOf("Line to destination", "straight line", "crow flies", "destination")) {
                    Toggle("Line to destination", s.lineToDestination) { v -> vm.updateSettings { it.copy(lineToDestination = v) } }
                    Hint("A thin straight line from your position to the destination while navigating.")
                },
            )
            add(
                SettingsEntry(listOf("Routing", "route", "reroute", "on device", "online", "valhalla", "server", "offline")) {
                    Label("Routing")
                    if (s.privateMode) {
                        Hint(
                            "Private mode: routes and reroutes are computed on this phone from the downloaded regions' routing " +
                                "data. No network is used and nothing leaves the phone.",
                        )
                    } else {
                        Segmented(
                            listOf(RoutingMode.ON_DEVICE to "On device first", RoutingMode.ONLINE to "Always online"),
                            routingMode,
                        ) { m -> vm.setRoutingMode(m) }
                        Hint(
                            if (routingMode == RoutingMode.ON_DEVICE) {
                                "Routes and reroutes inside your downloaded regions are computed on this phone, with no network. " +
                                    "A route no downloaded region covers is asked of the online server below (shown as Online route), " +
                                    "which receives its start (your position, on a reroute) and destination."
                            } else {
                                "Every route and reroute is requested from the server below, which receives your start " +
                                    "(your position, on a reroute) and destination, also inside downloaded regions."
                            },
                        )
                        UrlField("Online routing server (Valhalla)", s.valhallaUrl, placeholder = "None: on-device routing only") { url ->
                            vm.updateSettings { it.copy(valhallaUrl = url) }
                        }
                        Hint(
                            "The default is the FOSSGIS public server (valhalla1.openstreetmap.de), meant for light use only. " +
                                "Your start and destination are sent to it; nothing else is.",
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Chip("Public default") { vm.updateSettings { it.copy(valhallaUrl = OrbitSettings.DEFAULT_VALHALLA_URL) } }
                            Chip("Local dev (10.0.2.2:8002)") { vm.updateSettings { it.copy(valhallaUrl = OrbitSettings.EMULATOR_VALHALLA_URL) } }
                        }
                    }
                },
            )
            add(
                SettingsEntry(listOf("Simulate drives", "simulation", "demo", "desk", "test", "gps")) {
                    Toggle("Simulate drives", s.simulate) { v -> vm.updateSettings { it.copy(simulate = v) } }
                    Hint("Simulation drives the chosen route without GPS, for trying Orbit at your desk.")
                },
            )
        },
    )

    groups += SettingsGroup(
        "Voice & sound",
        listOf(
            SettingsEntry(listOf("Voice guidance", "spoken", "directions", "audio", "sound", "mute", "speak")) {
                Toggle("Voice guidance", s.voice) { v -> vm.updateSettings { it.copy(voice = v) } }
                Hint("Spoken turn-by-turn directions while navigating.")
            },
            SettingsEntry(listOf("Speed warning", "speeding", "over the limit", "chime", "tone", "alert", "sound")) {
                Label("Speed warning")
                Segmented(SpeedWarning.entries.map { it to it.label }, s.speedWarning) { w -> vm.updateSettings { it.copy(speedWarning = w) } }
                Hint(
                    "When your speed is over the limit by more than this, the speed turns red, the screen edges glow red and " +
                        "one short tone plays (not when the voice is muted). Estimated limits count too.",
                )
            },
        ),
    )

    groups += SettingsGroup(
        "Offline maps",
        listOf(
            SettingsEntry(listOf("Pack server", "region", "packs", "download", "offline", "maps", "source")) {
                UrlField("Pack server", s.packsBaseUrl) { url -> vm.updateSettings { it.copy(packsBaseUrl = url) } }
                Hint("Where packs.json and the region files are downloaded from. Default: the Orbit project's GitHub release.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Default") { vm.updateSettings { it.copy(packsBaseUrl = OrbitSettings.DEFAULT_PACKS_URL) } }
                    Chip("Local dev (10.0.2.2:8080)") { vm.updateSettings { it.copy(packsBaseUrl = OrbitSettings.EMULATOR_PACKS_URL) } }
                }
            },
            SettingsEntry(listOf("Label glyphs", "fonts", "scripts", "glyphs", "advanced", "text")) {
                UrlField("Label glyphs (advanced)", s.glyphsUrl, placeholder = "Bundled Noto Sans (Latin, Greek, Cyrillic)") { url ->
                    vm.updateSettings { it.copy(glyphsUrl = url) }
                }
                Hint(
                    "Optional glyph URL with {fontstack} and {range} for scripts beyond the bundled set. Empty: the bundled " +
                        "glyphs over downloaded regions (no network); on OpenFreeMap's online map, its glyph server for the " +
                        "scripts the app does not carry.",
                )
            },
        ),
    )

    groups += SettingsGroup(
        "Privacy",
        buildList {
            add(
                SettingsEntry(listOf("Private mode", "offline", "privacy", "online", "tracking", "no network", "account", "analytics")) {
                    Toggle("Private mode", s.privateMode) { v -> vm.setPrivateMode(v) }
                    Hint(
                        if (s.privateMode) {
                            "On: Orbit uses only your downloaded regions. No online map, no online search, no online routes: " +
                                "apart from region downloads you start, nothing goes online."
                        } else {
                            "Off: where you have no downloaded region, the map, search and directions come from the open servers " +
                                "below. Inside a downloaded region the map, search and routes run on the phone: a search there goes " +
                                "online only when you tap Search online, a route only with Routing set to Always online, and zoomed " +
                                "out to a continent the world map takes over. " +
                                "Turn Private mode on to keep everything on the phone."
                        },
                    )
                    Hint(
                        "No account, no analytics, no ads, no Google Play Services. Location comes from GPS only. Online, the map " +
                            "server sees which map area you look at, the search server what you type and the map centre (to about " +
                            "1 km), the routing server the start and end of a route; none of them gets an id for you.",
                    )
                },
            )
            if (!s.privateMode) {
                add(
                    SettingsEntry(listOf("Online map", "tiles", "tilejson", "openfreemap", "basemap", "map server")) {
                        UrlField("Online map (TileJSON)", s.tilesUrl, placeholder = "None: only downloaded regions") { url ->
                            vm.updateSettings { it.copy(tilesUrl = url) }
                        }
                        Hint("Default: OpenFreeMap (tiles.openfreemap.org), open source, no key, no tracking. Empty: no online map.")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Chip("OpenFreeMap") { vm.updateSettings { it.copy(tilesUrl = OrbitSettings.DEFAULT_TILES_URL) } }
                            Chip("None") { vm.updateSettings { it.copy(tilesUrl = "") } }
                        }
                    },
                )
                add(
                    SettingsEntry(listOf("Online search", "photon", "geocoder", "find places", "search server")) {
                        UrlField("Online search (Photon)", s.searchUrl, placeholder = "None: offline search only") { url ->
                            vm.updateSettings { it.copy(searchUrl = url) }
                        }
                        Hint(
                            "Outside your downloaded regions: asked after the offline search, 0.4 s after you stop typing, one " +
                                "request at a time. Inside one: only when you tap Search online. " +
                                "Default: photon.komoot.io (open source, OpenStreetMap data). Empty: offline search only.",
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Chip("Photon") { vm.updateSettings { it.copy(searchUrl = OrbitSettings.DEFAULT_SEARCH_URL) } }
                            Chip("None") { vm.updateSettings { it.copy(searchUrl = "") } }
                        }
                    },
                )
            }
        },
    )

    // Test builds only (BuildConfig.UPDATER); a store or F-Droid build is updated by its store.
    if (BuildConfig.UPDATER && updates != null && updatesUi != null) {
        groups += SettingsGroup("Updates", updatesEntries(s, updates, updatesUi, vm))
    }

    groups += SettingsGroup(
        "About",
        listOf(
            SettingsEntry(listOf("About Orbit and licences", "version", "privacy", "data sources", "open source", "licences", "licenses", "credits")) {
                AboutRow(onAbout)
                Hint(
                    "Orbit ${BuildConfig.VERSION_NAME} · Apache-2.0. Map data © OpenStreetMap contributors (ODbL), " +
                        "OpenMapTiles schema.",
                )
            },
        ),
    )

    return groups
}

/**
 * Settings › Updates (test builds): the daily check, Check now, the row of an
 * update that is out, and the update server (update/Updates). Same behaviour as
 * before; only the grouping moved.
 */
private fun updatesEntries(s: OrbitSettings, updates: Updates, ui: UpdateUi, vm: AppViewModel): List<SettingsEntry> = buildList {
    val offer = ui.offer
    if (offer != null) {
        add(
            SettingsEntry(listOf("Update available", "update", "new version", "upgrade")) {
                val colors = LocalOrbitColors.current
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { updates.openDialog() }
                        .minTouchHeight()
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Update available", color = colors.accentInk, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Orbit ${offer.manifest.versionName} (build ${offer.manifest.versionCode})" +
                                (offer.apk?.let { " · ${UpdatePolicy.megabytes(it.bytes)}" } ?: ""),
                            color = colors.muted,
                            fontSize = 13.sp,
                        )
                    }
                    Text("›", color = colors.muted, fontSize = 22.sp)
                }
            },
        )
    }
    add(
        SettingsEntry(listOf("Check for updates", "update", "version", "upgrade", "daily", "automatic")) {
            val colors = LocalOrbitColors.current
            Toggle("Check for updates", s.checkUpdates) { v -> vm.updateSettings { it.copy(checkUpdates = v) } }
            Hint(
                if (s.privateMode) {
                    "Private mode is on: Orbit does not check for updates."
                } else {
                    "Once a day at most, when you open Orbit: a plain request for update.json on the release page, the same file " +
                        "for everyone. Nothing about you or this phone is sent; the version is compared here. Updates are never " +
                        "installed without your OK."
                },
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Chip(if (ui.phase == UpdatePhase.CHECKING) "Checking…" else "Check now") { updates.checkNow() }
                Spacer(Modifier.width(8.dp))
                val last = ui.lastCheckMs
                if (last > 0) {
                    Text(
                        "Last checked " + android.text.format.DateUtils.getRelativeTimeSpanString(last, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS),
                        color = colors.muted,
                        fontSize = 13.sp,
                    )
                }
            }
            ui.status?.let { Hint(it) }
            Hint("This test build is ${BuildConfig.VERSION_NAME}, build ${BuildConfig.VERSION_CODE}.")
        },
    )
    if (!s.privateMode) {
        add(
            SettingsEntry(listOf("Update server", "update.json", "release", "channel", "server")) {
                UrlField("Update server", s.updatesUrl, placeholder = "None: no update checks") { url -> vm.updateSettings { it.copy(updatesUrl = url) } }
                Hint("Default: update.json of the android-test-latest pre-release on GitHub. Empty: no update checks.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Default") { vm.updateSettings { it.copy(updatesUrl = OrbitSettings.DEFAULT_UPDATES_URL) } }
                    Chip("None") { vm.updateSettings { it.copy(updatesUrl = "") } }
                }
            },
        )
    }
}

/**
 * Restores the shipped defaults for every setting on this screen, leaving the
 * chosen region alone. Private mode goes off and routing returns to on-device:
 * each through its normal path, so nothing online is reopened without the user.
 */
private fun resetToDefaults(vm: AppViewModel) {
    val defaults = OrbitSettings()
    vm.updateSettings { current -> defaults.copy(activeRegion = current.activeRegion) }
    vm.setRoutingMode(RoutingPrefs.DEFAULT)
}

@Composable
private fun AboutRow(onAbout: () -> Unit) {
    val colors = LocalOrbitColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button) { onAbout() }
            .minTouchHeight()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("About Orbit and licences", color = colors.text, fontSize = 16.sp)
            Text("Version, privacy, data sources, open-source licences", color = colors.muted, fontSize = 13.sp)
        }
        Text("›", color = colors.muted, fontSize = 22.sp)
    }
}

/** The search field pinned under the title: a live, local filter of the rows below. */
@Composable
private fun SearchField(query: String, onChange: (String) -> Unit) {
    val colors = LocalOrbitColors.current
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(shape)
            .background(colors.inset)
            .border(1.dp, colors.glassEdge, shape)
            .padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(Glyph.SEARCH, colors.muted, size = 20.dp)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
            if (query.isEmpty()) Text("Search settings", color = colors.muted, fontSize = 15.sp)
            BasicTextField(
                value = query,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = colors.text, fontSize = 15.sp),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Search settings" },
            )
        }
        if (query.isNotEmpty()) {
            Box(
                Modifier
                    .minTouchSize()
                    .clip(RoundedCornerShape(22.dp))
                    .clickable(onClick = { onChange("") }, role = Role.Button)
                    .semantics { contentDescription = "Clear search" },
                contentAlignment = Alignment.Center,
            ) { GlyphIcon(Glyph.CLOSE, colors.muted, size = 18.dp) }
        }
    }
}

/** The Reset to defaults action at the foot of the list. */
@Composable
private fun ResetRow(onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, colors.glassEdge, shape)
            .clickable(onClick = onClick, role = Role.Button)
            .minTouchHeight()
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text("Reset to defaults", color = colors.dangerInk, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ResetDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val colors = LocalOrbitColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Reset settings?") },
        text = {
            Text(
                "Every setting on this screen goes back to its default — theme, units, voice, privacy, servers and the rest. " +
                    "Your downloaded regions and saved places are kept.",
                color = colors.text,
                fontSize = 15.sp,
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Reset", color = colors.dangerInk) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = colors.muted) } },
        containerColor = colors.panelSolid,
        titleContentColor = colors.text,
        textContentColor = colors.text,
    )
}

/**
 * A titled settings group: an uppercase accent header, then the rows set in a
 * rounded card so related controls read as one block (the web app's grouped
 * panels). Only the layout is grouped here: the controls, their text and their
 * behaviour are unchanged.
 */
@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalOrbitColors.current
    Spacer(Modifier.height(22.dp))
    Text(
        title.uppercase(),
        color = colors.accentInk,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.sp,
        modifier = Modifier.padding(start = 14.dp, bottom = 8.dp).semantics { heading() },
    )
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.inset)
            .border(1.dp, colors.glassEdge, shape)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        content = content,
    )
}

@Composable
private fun Label(text: String) {
    val colors = LocalOrbitColors.current
    Spacer(Modifier.height(6.dp))
    Text(text, color = colors.text, fontSize = 16.sp)
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun Hint(text: String) {
    val colors = LocalOrbitColors.current
    Text(text, color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
}

@Composable
private fun Toggle(text: String, value: Boolean, onChange: (Boolean) -> Unit) {
    val colors = LocalOrbitColors.current
    // One switch for TalkBack ("Voice guidance, switch, on"): the row toggles, the Switch only shows it.
    Row(
        Modifier.fillMaxWidth().toggleable(value = value, role = Role.Switch, onValueChange = onChange).minTouchHeight().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = colors.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = value,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(checkedTrackColor = colors.accent),
        )
    }
}

@Composable
private fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    val colors = LocalOrbitColors.current
    // A radio group: TalkBack says "Auto, selected, 1 of 3".
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.line).padding(3.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for ((value, label) in options) {
            val on = value == selected
            Box(
                Modifier
                    .weight(1f)
                    .minTouchHeight()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (on) colors.accentFill else Color.Transparent)
                    .selectable(selected = on, role = Role.RadioButton) { onSelect(value) }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, color = if (on) Color.White else colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
        }
    }
}

@Composable
private fun Chip(text: String, onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    // Drawn as a small chip, touched and outlined by TalkBack as 48 dp.
    Box(Modifier.minTouchHeight().clickable(onClick = onClick, role = Role.Button), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .clip(RoundedCornerShape(16.dp))
                .border(1.dp, colors.line, RoundedCornerShape(16.dp))
                .padding(horizontal = 12.dp, vertical = 7.dp),
        ) { Text(text, color = colors.text, fontSize = 13.sp) }
    }
}

/** A URL setting, saved when the keyboard's Done is pressed or the field loses focus. */
@Composable
private fun UrlField(label: String, value: String, placeholder: String = "", onCommit: (String) -> Unit) {
    val colors = LocalOrbitColors.current
    val focus = LocalFocusManager.current
    var text by remember { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(value) { if (!focused) text = value }
    Label(label)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.line)
            .padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
        if (text.isEmpty() && placeholder.isNotEmpty()) Text(placeholder, color = colors.muted, fontSize = 15.sp)
        BasicTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            textStyle = TextStyle(color = colors.text, fontSize = 15.sp),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                onCommit(text.trim())
                focus.clearFocus()
            }),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged {
                    if (focused && !it.isFocused && text.trim() != value) onCommit(text.trim())
                    focused = it.isFocused
                }
                .semantics { contentDescription = label },
        )
    }
    Spacer(Modifier.width(0.dp))
}
