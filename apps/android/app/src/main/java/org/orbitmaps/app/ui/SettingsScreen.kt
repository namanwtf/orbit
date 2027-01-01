package org.orbitmaps.app.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.BuildConfig
import org.orbitmaps.app.R
import org.orbitmaps.app.Screen
import org.orbitmaps.app.format.UnitsMode
import org.orbitmaps.app.map.MapCache
import org.orbitmaps.app.routing.RoutingMode
import org.orbitmaps.app.routing.RoutingPrefs
import org.orbitmaps.app.settings.BreakReminder
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.settings.SpeedWarning
import org.orbitmaps.app.settings.ThemeMode
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import org.orbitmaps.app.ui.theme.OrbitSprings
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
 * Which groups open when Settings is shown, and how a search overrides that.
 * Pure logic so it can be unit-tested without Compose or a device.
 */
object SettingsSections {
    /** Groups open the first time Settings is shown; the rest start as a header. */
    val DEFAULT_EXPANDED: Set<String> = setOf("Map")

    /**
     * Whether a group's body is drawn. A search forces every group that still
     * has a matching row open, ignoring the stored collapsed state; with no
     * search the stored/toggled [expanded] flag decides.
     */
    fun bodyVisible(searching: Boolean, hasMatches: Boolean, expanded: Boolean): Boolean =
        if (searching) hasMatches else expanded
}

/**
 * Remembers which Settings groups are expanded, on this phone only (same
 * SharedPreferences-plus-StateFlow shape as DownloadPrefs). The set holds the
 * titles the user has opened; an absent key falls back to [SettingsSections.DEFAULT_EXPANDED].
 */
private class SectionExpansion(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))

    private val _expanded = MutableStateFlow(load())
    val expanded: StateFlow<Set<String>> = _expanded.asStateFlow()

    fun toggle(title: String) {
        val cur = _expanded.value
        val next = if (title in cur) cur - title else cur + title
        prefs.edit().putStringSet(KEY, HashSet(next)).apply()
        _expanded.value = next
    }

    private fun load(): Set<String> =
        prefs.getStringSet(KEY, null)?.toSet() ?: SettingsSections.DEFAULT_EXPANDED

    private companion object {
        const val FILE = "orbit_settings_ui"
        const val KEY = "expanded_sections"
    }
}

/**
 * One searchable row (or small cluster of related controls) in Settings.
 * [terms] are the words the search field matches against — the row's label and
 * the keywords in its caption. [content] draws the row exactly as before; only
 * whether it is shown changes with the search.
 */
internal class SettingsEntry(val terms: List<String>, val content: @Composable () -> Unit)

/**
 * A one-level section with a header and its rows. No nested screens. [icon]
 * leads the header and [summary] says in a few words what is inside.
 */
internal class SettingsGroup(val title: String, val entries: List<SettingsEntry>, val icon: Glyph = Glyph.SETTINGS, val summary: String = "")

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val colors = LocalOrbitColors.current
    val context = LocalContext.current
    val s by vm.settings.collectAsStateWithLifecycle()
    val saverEffective by vm.batterySaver.collectAsStateWithLifecycle()
    val routingMode by vm.routingMode.collectAsStateWithLifecycle()
    val expansion = remember(context) { SectionExpansion(context) }
    val expandedSet by expansion.expanded.collectAsStateWithLifecycle()
    var about by rememberSaveable { mutableStateOf(false) }
    var wentOnline by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    if (about) {
        AboutScreen(vm, onBack = { about = false })
        return
    }
    if (wentOnline) {
        WentOnlineScreen(vm, onBack = { wentOnline = false })
        return
    }
    var mapStyle by rememberSaveable { mutableStateOf(false) }
    if (mapStyle) {
        MapStyleScreen(vm, onBack = { mapStyle = false })
        return
    }
    var helpMap by rememberSaveable { mutableStateOf(false) }
    if (helpMap) {
        HelpImproveMapScreen(vm, onBack = { helpMap = false })
        return
    }

    // Updates live state (release builds only; BuildConfig.UPDATER is a compile-time constant, so this branch is stable).
    var updates: Updates? = null
    var updatesUi: UpdateUi? = null
    if (BuildConfig.UPDATER) {
        val u = remember(context) { Updates.get(context) }
        val ui by u.ui.collectAsStateWithLifecycle()
        updates = u
        updatesUi = ui
    }

    val groups = buildGroups(s, saverEffective, routingMode, vm, updates, updatesUi, onAbout = { about = true }, onWentOnline = { wentOnline = true }, onMapStyle = { mapStyle = true }, onHelpMap = { helpMap = true })
    val searching = query.lowercase().trim().isNotEmpty()

    if (confirmReset) {
        ResetDialog(
            onConfirm = {
                resetToDefaults(vm, context)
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
                // A matching group is forced open while searching; otherwise its stored state decides.
                val open = SettingsSections.bodyVisible(searching, hasMatches = true, expanded = group.title in expandedSet)
                Section(group.title, group.icon, group.summary, expanded = open, onToggle = { expansion.toggle(group.title) }) {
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
 * The Settings information architecture: one level deep, collapsible groups by
 * what each setting is for. Map · Navigation · Voice & sound · Privacy ·
 * (Updates, release builds only) · About · Advanced. Everyday toggles sit in the
 * first groups; every raw server URL lives in Advanced, collapsed at the foot.
 * Only the grouping, the collapse state and the search live here — every
 * control keeps its exact state, keys, wiring and effect.
 */
private fun buildGroups(
    s: OrbitSettings,
    saverEffective: Boolean,
    routingMode: RoutingMode,
    vm: AppViewModel,
    updates: Updates?,
    updatesUi: UpdateUi?,
    onAbout: () -> Unit,
    onWentOnline: () -> Unit = {},
    onMapStyle: () -> Unit = {},
    onHelpMap: () -> Unit = {},
): List<SettingsGroup> {
    val groups = ArrayList<SettingsGroup>()

    groups += SettingsGroup(
        "Map",
        listOf(
            SettingsEntry(listOf("Map style", "style", "look", "gallery", "colours", "ink", "paper", "blueprint", "high contrast", "oled")) {
                MapStyleRow(org.orbitmaps.app.map.MapLooks.byId(s.mapLook), onMapStyle)
            },
            SettingsEntry(listOf("Theme", "appearance", "day", "night", "auto", "dark", "light", "colour", "color", "palette")) {
                Label("Theme")
                Segmented(
                    listOf(ThemeMode.AUTO to "Auto", ThemeMode.DAY to "Day", ThemeMode.NIGHT to "Night"),
                    s.theme,
                ) { t -> vm.updateSettings { it.copy(theme = t) } }
                Hint(
                    mapStyleThemeHint(s.mapLook) ?: "Auto follows sunset and the phone's dark mode.",
                    more = if (mapStyleThemeHint(s.mapLook) != null) MAP_STYLE_THEME_MORE else "Day or Night stays fixed whatever the time.",
                )
            },
            SettingsEntry(listOf("Units", "km", "kilometres", "miles", "metric", "imperial", "distance")) {
                Label("Units")
                Segmented(listOf(UnitsMode.AUTO to "Auto", UnitsMode.METRIC to "km", UnitsMode.IMPERIAL to "miles"), s.units) { u ->
                    vm.updateSettings { it.copy(units = u) }
                }
                Hint("Auto: miles in the US, UK, Liberia and Myanmar.", more = "Kilometres everywhere else.")
            },
            SettingsEntry(
                listOf(
                    "Language", "language", "locale", "translation", "translate",
                    "idioma", "langue", "Sprache", "语言", "言語", "язык", "bahasa", "भाषा", "لغة",
                ),
            ) {
                LanguagePicker(s.uiLanguage, vm)
            },
            bordersSettingsEntry(),
            SettingsEntry(listOf("3D car while navigating", "car", "sprite", "vehicle", "puck")) {
                Toggle("3D car while navigating", s.car3d) { v -> vm.updateSettings { it.copy(car3d = v) } }
                if (s.car3d && saverEffective) Hint("Flat now: battery saver is on.")
            },
            SettingsEntry(listOf("3D map", "2D", "tilt", "perspective", "buildings", "flat")) {
                Toggle("3D map", s.map3d) { v -> vm.updateSettings { it.copy(map3d = v) } }
                Hint(map3dHint(s.map3d, saverEffective, short = false) ?: "", more = "Off keeps the map flat and lighter on the phone. Also in the map's More menu.")
            },
            SettingsEntry(listOf("3D buildings while driving", "3D buildings", "buildings", "blocks", "flat", "footprints")) {
                Toggle("3D buildings while driving", s.buildings3d) { v -> vm.updateSettings { it.copy(buildings3d = v) } }
                Hint(
                    if (s.buildings3d && saverEffective) "Flat now: battery saver is on." else "Off keeps them flat and lighter on the phone.",
                    more = "Blocks rise along the way while navigating or driving.",
                )
            },
            SettingsEntry(listOf("Battery saver", "power", "power saving", "frame rate", "fps", "performance", "gps", "economy", "2D", "flat", "tilt", "car")) {
                Toggle("Battery saver", s.batterySaver) { v -> vm.updateSettings { it.copy(batterySaver = v) } }
                Hint(
                    if (saverEffective && !s.batterySaver) "On now: the phone is in power-save mode." else "Lower frame rate, flat 2D map and car, gentler GPS.",
                    more = "Caps the frame rate, lays the map flat with flat buildings and a flat car, and eases GPS while browsing. Navigation stays fully guided.",
                )
            },
        ),
        Glyph.MAP,
        "Map style, theme, units, borders, 3D, battery saver",
    )

    groups += SettingsGroup(
        "Navigation",
        buildList {
            add(
                SettingsEntry(listOf("Line to destination", "straight line", "crow flies", "destination")) {
                    Toggle("Line to destination", s.lineToDestination) { v -> vm.updateSettings { it.copy(lineToDestination = v) } }
                    Hint("A straight line to the destination while navigating and in the route preview.")
                },
            )
            add(
                // The on-device/online choice itself stays here; the server URL lives in Advanced.
                SettingsEntry(listOf("Routing", "route", "reroute", "on device", "online", "offline")) {
                    Label("Routing")
                    if (s.privateMode) {
                        Hint("Private mode: routes are made on this phone.", more = "Nothing goes online.")
                    } else {
                        Segmented(
                            listOf(RoutingMode.ON_DEVICE to "On device first", RoutingMode.ONLINE to "Always online"),
                            routingMode,
                        ) { m -> vm.setRoutingMode(m) }
                        if (routingMode == RoutingMode.ON_DEVICE) {
                            Hint(
                                "On your phone; online only when you ask.",
                                more = "Where no offline route is possible, the route sheet offers the maps to download, and Get this route online sends your start and destination to the online server (in Advanced). Privacy › Use online routing automatically does that by itself.",
                            )
                        } else {
                            Hint(
                                "Every route uses the online server.",
                                more = "The online server (in Advanced) gets your start and destination.",
                            )
                        }
                    }
                },
            )
            add(
                SettingsEntry(listOf("Remember where I parked", "parking", "car", "park", "where is my car")) {
                    Toggle("Remember where I parked when a drive ends", s.autoSaveParking && !s.privateMode) { v -> vm.updateSettings { it.copy(autoSaveParking = v) } }
                    if (s.privateMode) {
                        Hint("Off in Private mode.", more = "The spot is kept on this phone only.")
                    } else {
                        Hint(
                            "Off by default: Orbit can't tell your car from a taxi.",
                            more = "When on, the end of a drive keeps the car's last position on this phone only, so you can walk back to it. " +
                                "Parked here, on My location or a dropped pin, works either way.",
                        )
                    }
                },
            )
            add(
                SettingsEntry(listOf("Break reminder", "tired", "rest", "break", "driving long", "fatigue")) {
                    Label("Break reminder")
                    Segmented(BreakReminder.entries.map { it to it.label }, s.breakReminder) { b -> vm.updateSettings { it.copy(breakReminder = b) } }
                    Hint("One gentle prompt after this long without a stop.", more = "A gentle prompt, once, after this long driving without a 15 minute stop.")
                },
            )
            add(
                SettingsEntry(listOf("Simulate drives", "simulation", "demo", "desk", "test", "gps")) {
                    Toggle("Simulate drives", s.simulate) { v -> vm.updateSettings { it.copy(simulate = v) } }
                    Hint("Drives the route without GPS, for trying Orbit at your desk.")
                },
            )
        },
        Glyph.ROUTE,
        "Routing, parking, breaks, simulation",
    )

    groups += SettingsGroup("Offline maps", mapsSettingsEntries(s, vm, onHelpMap), Glyph.PACKS, "Terrain, map updates, storage, reports")

    groups += SettingsGroup(
        "Vehicle and trips",
        listOf(
            SettingsEntry(listOf("Vehicle", "fuel", "fuel cost", "petrol", "diesel", "CNG", "electric", "consumption", "mileage", "price", "trip diary", "trips", "expenses", "currency", "currency symbol", "money", "cost")) { VehicleSettingsContent(vm) },
            SettingsEntry(listOf("Electric car", "EV", "range", "charge", "battery", "charging", "charger")) { EvSettingsContent(vm) },
        ),
        Glyph.DRIVE,
        "Fuel, consumption, trip diary, electric car",
    )

    groups += SettingsGroup(
        "Voice & sound",
        listOf(
            SettingsEntry(listOf("Voice guidance", "spoken", "directions", "audio", "sound", "mute", "speak", "alerts only", "speed camera", "tone")) {
                Label("Voice guidance")
                Segmented(org.orbitmaps.app.nav.SoundMode.entries.map { it to it.label }, s.sound) { m -> vm.updateSettings { it.copy(sound = m) } }
                Hint(
                    "Spoken turn-by-turn directions while navigating, alerts only, or muted.",
                    more = "Alerts only: no turns are spoken, but speed cameras, average-speed checks, railway crossings, speed breakers and the speeding tone still sound. " +
                        "The speaker button on the drive screen switches between the three and is remembered for the next trip.",
                )
            },
            SettingsEntry(listOf("Landmarks in directions", "landmark", "after the bank", "temple", "metro station", "directions", "turn")) {
                Toggle("Landmarks in directions", s.landmarks) { v -> vm.updateSettings { it.copy(landmarks = v) } }
                Hint(
                    "Name a bank, temple or shop near the turn.",
                    more = "Like \"turn left after the HDFC Bank\". Needs a region downloaded with landmarks; applies from the next route.",
                )
            },
            SettingsEntry(listOf("Speed breaker warnings", "speed breaker", "speed bump", "hump", "rumble strip", "alert")) {
                Toggle("Speed breaker warnings", s.speedBreakers) { v -> vm.updateSettings { it.copy(speedBreakers = v) } }
                Hint("A sign and an alert before speed breakers on your route.", more = "Only speed breakers marked on the map, with an updated region map. Turn off if they are too frequent where you drive.")
            },
            SettingsEntry(listOf("Speed warning", "speeding", "over the limit", "chime", "tone", "alert", "sound")) {
                Label("Speed warning")
                Segmented(SpeedWarning.entries.map { it to it.label }, s.speedWarning) { w -> vm.updateSettings { it.copy(speedWarning = w) } }
                Hint(
                    "How far over the limit before Orbit warns you.",
                    more = "Over the limit by this much: the speed turns red. Over a posted limit the edges glow red and a tone plays (unless muted); " +
                        "where the limit is only estimated, the edges glow amber once you are 10 km/h (6 mph) further over, with no tone.",
                )
            },
        ),
        Glyph.VOLUME,
        "Voice, landmarks, speed warning",
    )

    groups += SettingsGroup(
        "Privacy",
        buildList {
            add(
                SettingsEntry(listOf("Private mode", "offline", "privacy", "online", "tracking", "no network", "account", "analytics")) {
                    Toggle("Private mode", s.privateMode) { v -> vm.setPrivateMode(v) }
                    val never = "No account, ads or tracking; location is GPS only. Online, each server sees only what it needs, never an id for you."
                    if (s.privateMode) {
                        Hint("On: only your downloaded regions, nothing online.", more = "Apart from downloads you start, nothing goes online. $never")
                    } else {
                        Hint("Off: online only when you tap something that says so, or turn on a switch below.", more = "Search online and Get this route online ask each time; the switches below let the map, search and routes go online by themselves outside your regions, to the open servers in Advanced. $never")
                    }
                },
            )
            // The offline-first switches, all off by default (ui/OnlineSettings, privacy/OnlinePolicy).
            addAll(onlineSwitchEntries(s, vm))
            // The phone's network location while GPS has no fix (the "No GPS yet" bar's Always; ui/NoGpsBar).
            add(networkWhenNoGpsEntry(s, vm))
            add(
                SettingsEntry(listOf("Went online", "network", "requests", "servers", "log", "online", "privacy", "data")) {
                    WentOnlineRow(onWentOnline)
                },
            )
            add(
                SettingsEntry(listOf("Short links", "always open short links", "map link", "maps.app.goo.gl", "Google Maps link", "share")) {
                    Toggle("Always open short links", s.alwaysOpenShortLinks) { v -> vm.updateSettings { it.copy(alwaysOpenShortLinks = v) } }
                    if (s.privateMode) {
                        Hint("Private mode is on: Orbit never opens short links.")
                    } else {
                        Hint(
                            "Off: Orbit asks before it looks up a short link.",
                            more = "A short map link (maps.app.goo.gl) hides its place. Off: Orbit asks first, then makes one online request to the link service to see where it points; only the link is sent. On: it does that without asking.",
                        )
                    }
                },
            )
            add(
                SettingsEntry(listOf("Clear map cache", "map cache", "cache", "online map", "tiles", "storage", "free space", "history")) {
                    ClearMapCache()
                },
            )
        },
        Glyph.LOCK,
        "Private mode, online switches, network location, went online, map cache",
    )

    // Every release build has the updater (BuildConfig.UPDATER: official and test channel); debug builds do not.
    if (BuildConfig.UPDATER && updates != null && updatesUi != null) {
        groups += SettingsGroup("Updates", updatesEntries(s, updates, updatesUi, vm), Glyph.UPDATE, "Daily check, check now")
    }

    groups += SettingsGroup(
        "About",
        listOf(
            SettingsEntry(listOf("About Orbit and licences", "version", "privacy", "data sources", "open source", "licences", "licenses", "credits")) {
                AboutRow(onAbout)
                Hint("Orbit ${BuildConfig.VERSION_NAME} · Apache-2.0", more = "Map data © OpenStreetMap contributors (ODbL), OpenMapTiles schema.")
            },
        ),
        Glyph.INFO,
        "Version, privacy, licences",
    )

    // Advanced sits last and starts collapsed: every raw server URL in one place,
    // out of the way until someone opens it. Online endpoints appear only when
    // Private mode is off (they are unused in Private mode), exactly as before.
    groups += SettingsGroup("Advanced", advancedEntries(s, vm, updates != null), Glyph.TUNE, "Servers and label glyphs")

    return groups
}

/**
 * Settings › Advanced: the server endpoints and developer options. These used to
 * sit inline under Navigation, Offline maps, Privacy and Updates; the controls,
 * their state, keys and wiring are unchanged — only the home moved, and the
 * search [terms] carry over so "valhalla", "pack server" or "glyphs" still find
 * them here.
 */
private fun advancedEntries(s: OrbitSettings, vm: AppViewModel, updater: Boolean): List<SettingsEntry> = buildList {
    if (!s.privateMode) {
        add(
            SettingsEntry(listOf("Online routing server", "valhalla", "server", "routing", "route")) {
                UrlField("Online routing server (Valhalla)", s.valhallaUrl, placeholder = "None: on-device routing only") { url ->
                    vm.updateSettings { it.copy(valhallaUrl = url) }
                }
                Hint("Gets your start and destination, nothing else.", more = "Default: the FOSSGIS public server (valhalla1.openstreetmap.de), light use only.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Public default") { vm.updateSettings { it.copy(valhallaUrl = OrbitSettings.DEFAULT_VALHALLA_URL) } }
                    if (BuildConfig.DEBUG) Chip("Local dev (10.0.2.2:8002)") { vm.updateSettings { it.copy(valhallaUrl = OrbitSettings.EMULATOR_VALHALLA_URL) } }
                }
            },
        )
    }
    add(
        SettingsEntry(listOf("Pack server", "region", "packs", "download", "offline", "maps", "source")) {
            UrlField("Pack server", s.packsBaseUrl) { url -> vm.updateSettings { it.copy(packsBaseUrl = url) } }
            Hint("Where the regions download from.", more = "Where packs.json and the region files download from. Default: the Orbit project's GitHub release.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Default") { vm.updateSettings { it.copy(packsBaseUrl = OrbitSettings.DEFAULT_PACKS_URL) } }
                if (BuildConfig.DEBUG) Chip("Local dev (10.0.2.2:8080)") { vm.updateSettings { it.copy(packsBaseUrl = OrbitSettings.EMULATOR_PACKS_URL) } }
            }
        },
    )
    if (!s.privateMode) {
        add(
            SettingsEntry(listOf("Online map", "tiles", "tilejson", "openfreemap", "basemap", "map server")) {
                UrlField("Online map (TileJSON)", s.tilesUrl, placeholder = "None: only downloaded regions") { url ->
                    vm.updateSettings { it.copy(tilesUrl = url) }
                }
                Hint("Default: OpenFreeMap. Empty: no online map.", more = "OpenFreeMap (tiles.openfreemap.org) is open source, with no key and no tracking. Used only with Privacy › Online map outside downloaded regions on.")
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
                Hint("Gets what you type and the map centre.", more = "Default: photon.komoot.io (open source, OpenStreetMap data). Empty: offline search only. Asked when you tap Search online, or as you type with Privacy › Also search online as you type on.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Photon") { vm.updateSettings { it.copy(searchUrl = OrbitSettings.DEFAULT_SEARCH_URL) } }
                    Chip("None") { vm.updateSettings { it.copy(searchUrl = "") } }
                }
            },
        )
        add(
            SettingsEntry(listOf("Live transit times", "transit", "departures", "delays", "realtime", "real-time", "MOTIS", "Transitous", "timetables server")) {
                UrlField("Live transit times (MOTIS)", s.transitUrl, placeholder = "None: offline schedules only") { url ->
                    vm.updateSettings { it.copy(transitUrl = url) }
                }
                Hint("Gets the trip's stops and time only.", more = "Default: api.transitous.org (community MOTIS instance, open source). Empty: offline schedules only. Asked once each time you tap Check live times on a journey; never in the background, never on a timer.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Transitous") { vm.updateSettings { it.copy(transitUrl = OrbitSettings.DEFAULT_TRANSIT_URL) } }
                    Chip("None") { vm.updateSettings { it.copy(transitUrl = "") } }
                }
            },
        )
    }
    // A glyph server is online too: unused in Private mode (OnlineAccess.userGlyphs), so hidden then.
    if (!s.privateMode) {
        add(
            SettingsEntry(listOf("Label glyphs", "fonts", "scripts", "glyphs", "advanced", "text")) {
                UrlField("Label glyphs", s.glyphsUrl, placeholder = "Bundled Noto Sans (Latin, Greek, Cyrillic)") { url ->
                    vm.updateSettings { it.copy(glyphsUrl = url) }
                }
                Hint("Optional, for scripts beyond the bundled set.", more = "A {fontstack}/{range} URL. Empty: the bundled glyphs, plus the online map's server. Used only with Privacy › Online map outside downloaded regions on.")
            },
        )
    }
    // Update server: test channel builds only (the official build always reads the official feed,
    // OrbitSettings.effectiveUpdatesUrl; "Check for updates" is its off switch), and only when online.
    if (updater && BuildConfig.ORBIT_CHANNEL.isNotBlank() && !s.privateMode) {
        add(
            SettingsEntry(listOf("Update server", "update.json", "release", "channel", "server")) {
                UrlField("Update server", s.updatesUrl, placeholder = "None: no update checks") { url -> vm.updateSettings { it.copy(updatesUrl = url) } }
                Hint("Default: this build's channel. Empty: no checks.", more = "The update.json for this build's channel.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Default") { vm.updateSettings { it.copy(updatesUrl = OrbitSettings.DEFAULT_UPDATES_URL) } }
                    Chip("None") { vm.updateSettings { it.copy(updatesUrl = "") } }
                }
            },
        )
    }
}

/**
 * Settings › Updates (release builds): the daily check, Check now and the row of an
 * update that is out. Same behaviour as before; the update-server URL now lives
 * in Advanced so this group stays short.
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
            Toggle(OnlineSwitchText.UPDATES, s.checkUpdates) { v -> vm.updateSettings { it.copy(checkUpdates = v) } }
            Hint(
                if (s.privateMode) {
                    "Private mode is on: Orbit does not check for updates."
                } else {
                    "Off by default; Check now works either way."
                },
                more = if (s.privateMode) null else OnlineSwitchText.updatesHint(s),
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
            Hint("This is Orbit ${BuildConfig.VERSION_NAME}, build ${BuildConfig.BASE_VERSION_CODE}.")
        },
    )
}

/**
 * Restores the shipped defaults for every setting on this screen, leaving the
 * chosen region alone. Private mode goes off and routing returns to on-device:
 * each through its normal path, so nothing online is reopened without the user.
 */
private fun resetToDefaults(vm: AppViewModel, context: Context) {
    val defaults = OrbitSettings()
    vm.updateSettings { current -> defaults.copy(activeRegion = current.activeRegion) }
    vm.setRoutingMode(RoutingPrefs.DEFAULT)
    // The rows kept in their own files: the vehicle and trip diary, Terrain, Check for map updates (settings/SettingsReset).
    org.orbitmaps.app.settings.SettingsReset.others(
        setVehicle = vm::setVehicle,
        setDiary = vm::setDiaryPrefs,
        setTerrain = { org.orbitmaps.app.map.TerrainPrefs.get(context).setEnabled(it) },
        resetBorders = { org.orbitmaps.app.map.BorderPrefs.get(context).reset() },
        setEv = vm::setEvCar,
        setMapUpdates = {
            org.orbitmaps.app.packs.MapUpdatePrefs(context).setEnabled(it)
            org.orbitmaps.app.packs.MapUpdateScheduler.sync(context, it)
        },
    )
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
    OrbitDialog(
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
    )
}

/**
 * A collapsible settings group: a tappable header (a leading icon on the
 * tinted disc, the title, a one-line summary and a chevron that turns as it
 * opens) over the rows, which open and close with the theme's spring. The
 * header is a heading and a button for TalkBack, which reads it as "Map,
 * collapsed" / "Map, expanded" and announces Expand or Collapse on tap. Only
 * the layout and the open/closed state live here: the controls, their state
 * and their behaviour are unchanged.
 */
@Composable
private fun Section(title: String, icon: Glyph, summary: String, expanded: Boolean, onToggle: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalOrbitColors.current
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, OrbitSprings.spatial(), label = "section-chevron")
    Spacer(Modifier.height(10.dp))
    val shape = RoundedCornerShape(OrbitRadii.panel)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.inset)
            .border(1.dp, colors.glassEdge, shape),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClickLabel = if (expanded) "Collapse" else "Expand", onClick = onToggle)
                .minTouchHeight()
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .semantics {
                    heading()
                    contentDescription = "$title, ${if (expanded) "expanded" else "collapsed"}"
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LeadingDisc(size = 36.dp) { GlyphIcon(icon, colors.accentInk, 20.dp) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (summary.isNotEmpty()) {
                    Text(summary, color = colors.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            GlyphIcon(Glyph.CHEVRON_DOWN, colors.muted, 20.dp, Modifier.graphicsLayer { rotationZ = rotation })
        }
        MotionVisibility(
            visible = expanded,
            enter = expandVertically(OrbitSprings.spatial()) + fadeIn(OrbitSprings.effects()),
            exit = shrinkVertically(OrbitSprings.spatial()) + fadeOut(OrbitSprings.fastEffects()),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 10.dp),
                content = content,
            )
        }
    }
}

@Composable
internal fun Label(text: String) {
    val colors = LocalOrbitColors.current
    Spacer(Modifier.height(6.dp))
    Text(text, color = colors.text, fontSize = 16.sp)
    Spacer(Modifier.height(6.dp))
}

/**
 * The short line under a setting (at most about 60 characters). With [more],
 * the line ends in an info mark and a tap opens the full explanation under it.
 */
@Composable
internal fun Hint(text: String, more: String? = null) {
    val colors = LocalOrbitColors.current
    if (more == null) {
        Text(text, color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
        return
    }
    var open by rememberSaveable(more) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClickLabel = if (open) "Show less" else "Show more") { open = !open }
                .minTouchHeight(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, color = colors.muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            GlyphIcon(Glyph.INFO, if (open) colors.accentInk else colors.muted, 18.dp)
        }
        MotionVisibility(
            visible = open,
            enter = expandVertically(OrbitSprings.spatial()) + fadeIn(OrbitSprings.effects()),
            exit = shrinkVertically(OrbitSprings.spatial()) + fadeOut(OrbitSprings.fastEffects()),
        ) {
            Text(more, color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
        }
    }
}

/**
 * Settings › Privacy › Clear map cache: removes the online map pieces (and label fonts loaded online) kept on
 * the phone (map/MapCache), then says how much space that gave back.
 */
@Composable
private fun ClearMapCache() {
    val colors = LocalOrbitColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var clearing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    Label("Map cache")
    Hint(
        "Online map areas and label fonts you looked at, kept to load faster.",
        more = "Clearing removes them from this phone; they load again from the map server when you look there. Downloaded regions, saved places and tracks are not touched.",
    )
    result?.let { Text(it, color = colors.text, fontSize = 14.sp, modifier = Modifier.padding(vertical = 4.dp)) }
    SecondaryButton(if (clearing) "Clearing…" else "Clear map cache") {
        if (clearing) return@SecondaryButton
        clearing = true
        scope.launch {
            result = runCatching { MapCache.clear(context) }.getOrDefault(MapCache.FAILED)
            clearing = false
        }
    }
}

@Composable
internal fun Toggle(text: String, value: Boolean, onChange: (Boolean) -> Unit) {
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
            colors = orbitSwitchColors(),
        )
    }
}

@Composable
internal fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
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

/**
 * The app-language picker: "Follow system" (the default, English-backed) plus
 * every shipped language, shown in its own script. Choosing one stores it,
 * applies it to the voice and guidance phrasing (ui/AppLocale) and recreates the
 * activity so the UI redraws in the new language. Languages with no translation
 * yet fall back to English string by string, so nothing is ever blank.
 */
@Composable
private fun LanguagePicker(current: String, vm: AppViewModel) {
    val context = LocalContext.current
    val onSelect: (String) -> Unit = { tag ->
        vm.updateSettings { it.copy(uiLanguage = tag) }
        AppLocale.applyDefault(tag)
        (context as? android.app.Activity)?.recreate()
    }
    Label(stringResource(R.string.settings_language))
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        LanguageRow(stringResource(R.string.settings_language_follow_system), current.isBlank()) { onSelect(AppLocale.SYSTEM) }
        for (tag in AppLocale.supported) {
            LanguageRow(AppLocale.autonym(tag), current == tag) { onSelect(tag) }
        }
    }
    Hint(stringResource(R.string.settings_language_hint))
}

@Composable
private fun LanguageRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    Row(
        Modifier.fillMaxWidth().minTouchHeight().selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = colors.text,
            fontSize = 16.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        if (selected) Text("✓", color = colors.accentFill, fontSize = 16.sp, fontWeight = FontWeight.Bold)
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
