package org.orbitmaps.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.Screen
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.DownloadJob
import org.orbitmaps.app.packs.DownloadStatus
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.NetworkRule
import org.orbitmaps.app.packs.PackDownloads
import org.orbitmaps.app.packs.PackSizes
import org.orbitmaps.app.packs.BrowseModel
import org.orbitmaps.app.packs.BrowseRow
import org.orbitmaps.app.packs.RegionBrowse
import org.orbitmaps.app.packs.RegionCatalog
import org.orbitmaps.app.packs.RegionLocator
import org.orbitmaps.app.packs.RegionPack
import org.orbitmaps.app.packs.RegionSearch
import org.orbitmaps.app.packs.SpaceNeed
import org.orbitmaps.app.packs.Supersession
import org.orbitmaps.app.packs.SwitchPlan
import org.orbitmaps.app.packs.TownInRegion
import org.orbitmaps.app.packs.UpdateSummary
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.ui.regions.ContinentHeader
import org.orbitmaps.app.ui.regions.CountryHeader
import org.orbitmaps.app.ui.regions.OnPhoneHeader
import org.orbitmaps.app.ui.regions.TerrainRow
import org.orbitmaps.app.ui.regions.RegionBanner
import org.orbitmaps.app.ui.regions.RegionSearchField
import org.orbitmaps.app.ui.regions.RegionTowns
import org.orbitmaps.app.ui.regions.RemoveOldDialog
import org.orbitmaps.app.ui.regions.SwitchDialog
import org.orbitmaps.app.ui.regions.SwitchTexts
import org.orbitmaps.app.ui.regions.TOWNS_TITLE
import org.orbitmaps.app.ui.regions.TownLine
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** "26.7 MB" — sizes as the pack manifest states them. */
fun formatBytes(bytes: Long): String = PackDownloads.formatSize(bytes)

/**
 * The status line of Offline regions, which TalkBack reads as a polite live
 * region: what the list is doing, then what it holds once loaded.
 */
object RegionListStatus {
    const val LOADING = "Loading the region list…"

    /** Retry or Update all reads the region list again first (a few seconds at most). */
    const val CHECKING = "Checking the region list for the latest files…"

    /** On a failed download's row while Retry reads the region list again. */
    const val RETRY_CHECKING = "Checking the region list…"

    /** The note at the foot of the list: what a region gives you and the privacy promise, in two lines. */
    const val FOOTER = "Downloaded regions give you the map, search, alerts and directions with no network. " +
        "What you search for and where you are stay on this phone."

    /**
     * Where the regions come from, under the storage line: nothing for Orbit's own
     * server, a plain note when the user set another one (the address itself is in
     * Settings › Advanced › Pack server, not shown here).
     */
    fun source(packsUrl: String, defaultUrl: String = OrbitSettings.DEFAULT_PACKS_URL): String? =
        if (packsUrl.trim().trimEnd('/') == defaultUrl.trim().trimEnd('/')) null else "Regions from your own server (set in Settings › Advanced)"

    /**
     * [listed]: a region list was loaded. [available]: regions that can be
     * downloaded (not on the phone, not half-downloaded); [installed]: regions
     * on the phone. Null before the first load starts.
     */
    fun text(loading: Boolean, listed: Boolean, error: String?, available: Int, installed: Int, rereading: Boolean = false): String? = when {
        loading -> LOADING
        rereading -> CHECKING
        error != null -> error
        !listed -> null
        available == 0 && installed == 0 -> "No regions on this server yet"
        available == 0 -> "Every region is on this phone"
        else -> buildString {
            append(available).append(if (available == 1) " region available" else " regions available")
            if (installed > 0) append(" · ").append(installed).append(" on this phone")
        }
    }

    /**
     * What decides the screen's accessibility tree: the status, the rows (by
     * kind and region, with a marker for an update), the region on the map,
     * each download's state and the storage checks. A download's progress is
     * left out on purpose, so a running download does not send an event per
     * percent (TalkBack gets those from Compose itself).
     */
    /**
     * The quiet note under the status when the list on screen is not a fresh one: the built-in
     * list ([builtIn], none was ever loaded), or the list loaded at [loadedAt] (a time of day)
     * that could not be refreshed ([listOffline]). Never an error: the list still works.
     */
    fun offlineNote(builtIn: Boolean, listOffline: Boolean, loadedAt: String?): String? = when {
        builtIn -> "Offline — showing the built-in list, which may be out of date. Downloading needs a connection."
        listOffline && loadedAt != null -> "Offline — showing the list from $loadedAt."
        listOffline -> "Offline — showing the list loaded earlier."
        else -> null
    }

    fun treeKey(
        status: String?,
        rows: List<String>,
        active: String?,
        jobs: Map<String, DownloadStatus>,
        checking: Set<String>,
        freeKnown: Boolean,
    ): List<Any?> = listOf(status, rows, active, jobs.toSortedMap(), checking.toSortedSet(), freeKnown)
}

/**
 * Offline regions, a downloader for hundreds of regions worldwide: a search
 * over countries and regions (accent-insensitive, run on the phone); the
 * regions around you first (the position is compared with the region list on
 * the phone, never sent); what is on the phone with "Update all"; downloads
 * that did not finish; then every region by continent and country, each with
 * its download size and size on the phone. The list is built off the main
 * thread (packs/RegionCatalog) and only holds the rows of open groups.
 * Downloads run in a foreground service and survive leaving the app;
 * progress, Wi-Fi waits, retries and failures show here and in the
 * notification.
 */
@Composable
fun PacksScreen(vm: AppViewModel) {
    val colors = LocalOrbitColors.current
    val context = LocalContext.current
    val ui by vm.packs.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val active by vm.activeRegion.collectAsStateWithLifecycle()
    val jobs by vm.downloads.engine.jobs.collectAsStateWithLifecycle()
    val prompt by vm.downloads.prompt.collectAsStateWithLifecycle()
    val wifiOnly by vm.downloads.prefs.wifiOnly.collectAsStateWithLifecycle()
    val location by vm.location.collectAsStateWithLifecycle()
    val hasPermission by vm.hasPermission.collectAsStateWithLifecycle()

    // "Map updates available" and "Download paused" both lead here: seen, they have done their job.
    LaunchedEffect(Unit) {
        org.orbitmaps.app.packs.MapUpdateNotice.cancel(context)
        org.orbitmaps.app.service.DownloadService.clearPaused(context)
    }

    // The position only decides the order of the list, so ~1 km steps are plenty (and keep recomposition rare).
    val position = location?.let { LngLat((it.longitude * 100).roundToInt() / 100.0, (it.latitude * 100).roundToInt() / 100.0) }
    // The live manifest when loaded, else the bundled offline index so the whole catalogue works with no network.
    val regionList by vm.regionList.collectAsStateWithLifecycle()
    val remote = regionList.regions
    val checking by vm.downloads.checking.collectAsStateWithLifecycle()
    val installedById = remember(ui.installed) { ui.installed.associateBy { it.pack.id } }
    val remoteById = remember(remote) { remote.associateBy { it.id } }
    // Regions with their own section (on the phone, or a first download that stopped): left out of the browser.
    val hidden = remember(ui.installed, ui.incomplete) { (ui.installed + ui.incomplete).map { it.pack.id }.toSet() }
    // Superseded regions (split into smaller ones) are never offered, so they do not count either.
    val available = remember(remote, hidden) { remote.count { it.id !in hidden && !it.superseded } }

    var query by rememberSaveable { mutableStateOf("") }
    var toggled by rememberSaveable(stateSaver = ToggledSaver) { mutableStateOf(emptySet<String>()) }
    // Countries, continents and search words for every region: once per manifest, off the main thread.
    val catalog by produceState(RegionCatalog.EMPTY, remote) {
        value = withContext(Dispatchers.Default) { RegionCatalog.of(remote) }
    }
    // Near you, the open groups or the search results: recomputed off the main thread as the user types or taps.
    // Region borders (bundled), so "You are here" follows real borders, not overlapping boxes.
    val borders by vm.regionBorders().collectAsStateWithLifecycle()
    val browse by produceState(BrowseModel.EMPTY, catalog, hidden, query, position, toggled, borders) {
        value = withContext(Dispatchers.Default) { RegionBrowse.build(catalog, hidden, query, position, toggled, borders) }
    }
    val searching = query.isNotBlank()
    // "<Town> is in <Region>" from the offline place search (ui/regions/RegionTowns), on the phone only.
    val onPhoneIds = remember(ui.installed) { ui.installed.map { it.pack.id }.toSet() }
    val towns by produceState(emptyList<TownInRegion>(), catalog, query, onPhoneIds) {
        value = RegionTowns.find(vm, query, catalog, onPhoneIds)
    }
    val installedShown = remember(ui.installed, catalog, query) {
        val q = RegionSearch.Query(query)
        ui.installed.map { catalog[it.pack.id] ?: RegionCatalog.entry(it.pack) }.filter { q.isBlank || q.matches(it) }
    }
    val incompleteShown = remember(ui.incomplete, catalog, query) {
        val q = RegionSearch.Query(query)
        ui.incomplete.filter { q.isBlank || q.matches(catalog[it.pack.id] ?: RegionCatalog.entry(it.pack)) }
    }
    // Sizes of what each row would download (only changed files for an update), free storage and
    // what each region takes: read from the disk off the main thread once per change.
    val sizes by produceState(PackSizes.UNKNOWN, remote, ui.installed, ui.incomplete, jobs.keys) {
        value = vm.downloads.sizes(remote, ui.installed + ui.incomplete)
    }
    val needs = sizes.needs
    // Updates of regions on the phone: none while the list is the built-in one (offline), whose
    // stand-in entries have no version or real files to compare with.
    val updateNeeds = remember(needs, regionList.offline) { UpdateSummary.updateNeeds(needs, regionList.offline) }
    val updates = remember(ui.installed, remoteById, updateNeeds, jobs.keys, checking, ui.rereading) {
        UpdateSummary.of(ui.installed, remoteById, updateNeeds, jobs.keys + checking + ui.rereading)
    }
    // Switch for each installed region the manifest marks superseded: its parts, those holding the
    // position or a saved or recent place ticked (all on the phone; nothing is sent).
    val places by vm.savedPlaces.data.collectAsStateWithLifecycle()
    val busyIds = remember(jobs, checking, ui.incomplete) { RegionBanner.busy(jobs.values, checking, ui.incomplete.map { it.pack.id }) }
    val switchPlans = remember(ui.installed, remoteById, onPhoneIds, busyIds, position, places, borders) {
        val placePoints = places.saved.map { it.position } + places.recents.map { it.position }
        val locator = RegionLocator(emptyList(), borders)
        ui.installed.mapNotNull { i ->
            val marked = remoteById[i.pack.id]?.takeIf { it.superseded } ?: return@mapNotNull null
            i.pack.id to Supersession.plan(i.pack, marked, remoteById, onPhoneIds, busyIds, position, placePoints, locator::holds)
        }.toMap()
    }
    val showLocate = !searching && browse.near.isEmpty() && !hasPermission && remote.isNotEmpty() && ui.installed.isEmpty()
    // Offline fallback: no live manifest, but the bundled index gives the catalogue. A failed fetch
    // then shows a quiet note (below) with Retry instead of a red error — the list still works.
    val offlineFallback = regionList.offline
    val status = RegionListStatus.text(
        loading = ui.loading,
        listed = ui.manifest != null || remote.isNotEmpty(),
        error = if (offlineFallback) null else ui.error,
        available = available,
        installed = ui.installed.size,
        rereading = ui.rereading.isNotEmpty(),
    )
    // A list loaded earlier that could not be refreshed: when it was loaded, as a time of day.
    val loadedAt = if (ui.listOffline && ui.manifestAtMs > 0) {
        val wall = System.currentTimeMillis() - (android.os.SystemClock.elapsedRealtime() - ui.manifestAtMs)
        java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(wall))
    } else {
        null
    }
    val offlineNote = if (ui.loading) null else RegionListStatus.offlineNote(offlineFallback, ui.listOffline, loadedAt)
    // UiAutomator and other UiAutomation clients get no events from Compose (see ReportContentChange):
    // tell them when the list itself changes, so their tree never stays on "Loading…".
    ReportContentChange(
        RegionListStatus.treeKey(
            status = status,
            rows = buildList {
                installedShown.forEach {
                    val plan = switchPlans[it.region.id]
                    add(
                        "i-" + it.region.id + when {
                            plan != null -> "~" + plan.onPhone.size + (if (plan.busy) "b" else "") + (if (plan.canRemoveOld) "r" else "")
                            updateNeeds[it.region.id]?.isEmpty == false && it.region.id in remoteById -> "+"
                            else -> ""
                        },
                    )
                }
                incompleteShown.forEach { add("p-" + it.pack.id) }
                addAll(browse.visibleKeys())
                if (searching) towns.forEach { add("t:" + it.key) }
                if (showLocate) add("locate")
                if (updates.regions.isNotEmpty()) add("update-all")
                if (updates.replaced.isNotEmpty()) add("replaced-" + updates.replaced.size)
            },
            active = active?.pack?.id,
            jobs = jobs.mapValues { it.value.status },
            checking = checking + ui.rereading,
            freeKnown = sizes.freeBytes != null,
        ),
    )

    var confirmDelete by remember { mutableStateOf<InstalledRegion?>(null) }
    var pendingDownload by remember { mutableStateOf<RegionPack?>(null) }
    // Switch (by the old region's id): the list of parts, then "Remove <old region>?".
    var switching by remember { mutableStateOf<String?>(null) }
    var confirmRemoveOld by remember { mutableStateOf<String?>(null) }

    // Android 13+: ask once for the notification that shows download progress; the download starts either way.
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        pendingDownload?.let(vm::download)
        pendingDownload = null
    }
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        vm.onPermissionResult(r[Manifest.permission.ACCESS_FINE_LOCATION] == true)
    }
    val askNotifications: () -> Boolean = {
        val prefs = vm.downloads.prefs
        val needsAsk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !prefs.notificationsAsked
        if (needsAsk) prefs.markNotificationsAsked()
        needsAsk
    }
    val startDownload: (RegionPack) -> Unit = { region ->
        if (askNotifications()) {
            pendingDownload = region
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            vm.download(region)
        }
    }
    // Several regions at once (Switch): one region gets the full checks with the mobile-data question;
    // more queue one after the other, large ones on mobile data waiting for Wi-Fi (as Update all).
    val startMany: (List<RegionPack>) -> Unit = { regions ->
        when (regions.size) {
            0 -> Unit
            1 -> startDownload(regions[0])
            else -> {
                if (askNotifications()) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                vm.updateAll(regions)
            }
        }
    }
    val row: @Composable (RegionPack, String?, String?) -> Unit = { pack, place, badge ->
        AvailableRow(pack, place, badge, needs[pack.id], jobs[pack.id], pack.id in checking, onDownload = { startDownload(pack) }, vm = vm)
    }

    // A pane over the whole screen: the map screen under it stays out of TalkBack's reach.
    Column(Modifier.fillMaxSize().pageRoot("Offline regions").background(colors.panelSolid).systemBarsPadding()) {
        TopBar("Offline regions", onBack = { vm.show(Screen.MAP) }) {
            Box(
                Modifier.minTouchSize().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Refresh the region list", role = Role.Button) { vm.refreshManifest() }.padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Refresh", color = colors.accentInk, fontWeight = FontWeight.SemiBold)
            }
        }
        if (remote.isNotEmpty() || searching) {
            RegionSearchField(query, onQuery = { query = it }, modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 4.dp))
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = "header") {
                Column {
                    val used = sizes.onDisk.values.sum()
                    val free = sizes.freeBytes
                    Text(
                        (if (free != null) "Free on this phone: ${formatBytes(free)}" else "Checking free storage…") +
                            if (used > 0) " · Regions use ${formatBytes(used)}" else "",
                        color = colors.text, fontSize = 14.sp,
                    )
                    RegionListStatus.source(settings.packsBaseUrl)?.let { Text(it, color = colors.muted, fontSize = 13.sp) }
                    // One status line that stays in place from "Loading…" to "2 regions available" (or the
                    // error): a polite live region, so TalkBack says the outcome once when it changes.
                    if (status != null) {
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (ui.loading || ui.rereading.isNotEmpty()) {
                                CircularProgressIndicator(Modifier.padding(end = 10.dp).width(20.dp).height(20.dp), strokeWidth = 2.dp, color = colors.accent)
                            }
                            Text(
                                status,
                                color = if (!offlineFallback && ui.error != null) colors.dangerInk else colors.muted,
                                fontSize = 14.sp,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    }
                    if (offlineNote != null) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                offlineNote,
                                color = colors.muted,
                                fontSize = 13.sp,
                                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Retry",
                                color = colors.accentInk,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(onClickLabel = "Retry loading the region list", role = Role.Button) { vm.refreshManifest() }
                                    .minTouchHeight()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
            // Near you first: where the user most likely wants a map (checked on the phone, never sent).
            if (browse.near.isNotEmpty()) {
                item(key = "h-near") { SectionLabel("Near you") }
                items(browse.near, key = { "n:" + it.entry.region.id }) { n ->
                    row(n.entry.region, n.entry.where.ifEmpty { null }, if (n.here) "You are here" else "Nearby")
                }
            } else if (showLocate) {
                item(key = "locate") {
                    LocateHint {
                        locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    }
                }
            }
            if (installedShown.isNotEmpty()) {
                item(key = "h-installed") {
                    OnPhoneHeader(
                        regions = ui.installed.size,
                        usedBytes = ui.installed.mapNotNull { sizes.onDisk[it.pack.id] }.takeIf { it.isNotEmpty() }?.sum(),
                        updates = updates.regions.size,
                        updateBytes = updates.downloadBytes,
                        replaced = SwitchTexts.replacedLine(updates.replaced),
                        formatBytes = ::formatBytes,
                        onUpdateAll = {
                            // The notification question, once, as for a single download; the updates queue either way.
                            if (askNotifications()) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            vm.updateAll(updates.regions)
                        },
                    )
                }
                items(installedShown, key = { "i-" + it.region.id }) { e ->
                    val installed = installedById[e.region.id] ?: return@items
                    val r = remoteById[e.region.id]
                    val plan = switchPlans[e.region.id]
                    InstalledRow(
                        place = e.where.ifEmpty { null },
                        installed = installed,
                        onDisk = sizes.onDisk[e.region.id],
                        remote = r,
                        // A superseded region is never updated: it is replaced (Switch).
                        update = r?.takeIf { plan == null }?.let { updateNeeds[it.id] }?.takeIf { !it.isEmpty },
                        job = jobs[e.region.id],
                        isActive = active?.pack?.id == e.region.id,
                        onUpdate = { r?.let(startDownload) },
                        onDelete = { confirmDelete = installed },
                        onUse = { vm.activate(e.region.id) },
                        vm = vm,
                        switch = plan,
                        onSwitch = { switching = e.region.id },
                        onRemoveOld = { confirmRemoveOld = e.region.id },
                    )
                }
            }
            if (incompleteShown.isNotEmpty()) {
                // Stopped first downloads: not installed, not on the map; continue where they stopped or remove them.
                item(key = "h-incomplete") { SectionLabel("Not finished") }
                items(incompleteShown, key = { "p-" + it.pack.id }) { partial ->
                    val r = remoteById[partial.pack.id]
                    IncompleteRow(
                        partial = partial,
                        onDisk = sizes.onDisk[partial.pack.id],
                        need = r?.let { needs[it.id] },
                        job = jobs[partial.pack.id],
                        checking = partial.pack.id in checking,
                        // Continues with the manifest's current version (the one it started with may be gone);
                        // a region split since then is not continued (its smaller regions are in the list).
                        onContinue = r?.takeIf { !it.superseded }?.let { { startDownload(it) } },
                        replaced = r?.superseded == true,
                        onRemove = { vm.delete(partial.pack.id) },
                        vm = vm,
                    )
                }
            }
            if (searching) {
                item(key = "h-results") {
                    if (browse.results.isNotEmpty()) {
                        SectionLabel(if (browse.results.size == 1) "1 region found" else "${browse.results.size} regions found")
                    } else {
                        SectionTitle(
                            if (installedShown.isEmpty() && incompleteShown.isEmpty()) "No region matches “${query.trim()}”" else "No other region matches",
                        )
                    }
                }
                items(browse.results, key = { "q:" + it.region.id }) { e -> row(e.region, e.where.ifEmpty { null }, null) }
                if (towns.isNotEmpty()) {
                    item(key = "h-towns") { SectionLabel(TOWNS_TITLE) }
                    items(towns, key = { "t:" + it.key }) { t ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            TownLine(t)
                            if (!t.onPhone) row(t.entry.region, t.entry.where.ifEmpty { null }, null)
                        }
                    }
                }
            } else if (browse.rows.isNotEmpty()) {
                item(key = "h-all") { SectionLabel("All regions") }
                items(browse.rows, key = { it.key }, contentType = { it::class.simpleName }) { r ->
                    when (r) {
                        is BrowseRow.Continent -> ContinentHeader(r) { toggled = RegionBrowse.toggle(toggled, r.key) }
                        is BrowseRow.Country -> CountryHeader(r) { toggled = RegionBrowse.toggle(toggled, r.key) }
                        is BrowseRow.Region -> Box(Modifier.padding(start = if (r.nested) 24.dp else 0.dp)) {
                            // In a country group the row names only the levels below the country; alone, its country.
                            row(r.entry.region, (if (r.nested) r.entry.within else r.entry.where).ifEmpty { null }, null)
                        }
                    }
                }
            }
            item(key = "wifi") {
                WifiOnlyToggle(wifiOnly) { vm.downloads.prefs.setWifiOnly(it) }
            }
            item(key = "footer") {
                Text(RegionListStatus.FOOTER, color = colors.muted, fontSize = 13.sp)
            }
        }
    }

    // The same dialog the main screen hosts while this screen is closed (ui/FirstRun.kt).
    prompt?.let { DownloadPromptDialog(it, vm.downloads) }
    switching?.let { id ->
        val plan = switchPlans[id]
        if (plan == null) {
            // Gone from the phone or no longer marked: nothing to switch.
            LaunchedEffect(id) { switching = null }
        } else {
            SwitchDialog(
                plan = plan,
                freeBytes = sizes.freeBytes,
                wifiOnly = wifiOnly,
                onDownload = { regions ->
                    switching = null
                    startMany(regions)
                },
                onDismiss = { switching = null },
            )
        }
    }
    confirmRemoveOld?.let { id ->
        val plan = switchPlans[id]
        if (plan == null || !plan.canRemoveOld) {
            LaunchedEffect(id) { confirmRemoveOld = null }
        } else {
            RemoveOldDialog(
                plan = plan,
                frees = sizes.onDisk[id],
                onRemove = {
                    confirmRemoveOld = null
                    vm.delete(id)
                },
                onKeep = { confirmRemoveOld = null },
            )
        }
    }
    confirmDelete?.let { r ->
        OrbitDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete ${r.pack.name}?") },
            text = {
                val frees = sizes.onDisk[r.pack.id]?.let { "Frees ${formatBytes(it)}. " }.orEmpty()
                Text("${frees}The map, search and directions there stop working offline until you download it again.")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    vm.delete(r.pack.id)
                }) { Text("Delete", color = colors.dangerInk) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Keep", color = colors.text) } },
        )
    }
}

/** Opened and closed groups survive rotation and process death (a list of keys). */
private val ToggledSaver = listSaver<Set<String>, String>(
    save = { it.toList() },
    restore = { it.toSet() },
)

@Composable
private fun SectionTitle(text: String) {
    val colors = LocalOrbitColors.current
    Text(text, color = colors.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp, start = 4.dp))
}

/**
 * "Netherlands · 34.1 MB download · 66.0 MB on your phone". Before the storage check has sized
 * [need], the region's own sizes are used, the same download size the welcome card and the map's
 * download banner show (gzip copies make the download smaller than what is kept on the phone).
 */
internal fun sizeLine(place: String?, need: SpaceNeed?, pack: RegionPack): String {
    val sized = need?.takeIf { !it.isEmpty }
    val download = sized?.downloadBytes ?: pack.downloadBytesFor(org.orbitmaps.app.packs.PackKind.DEFAULT)
    val installed = sized?.installedBytes ?: pack.bytesFor(org.orbitmaps.app.packs.PackKind.DEFAULT)
    val parts = mutableListOf<String>()
    place?.let(parts::add)
    if (download in 1 until installed) {
        parts += "${formatBytes(download)} download"
        parts += "${formatBytes(installed)} on your phone"
    } else if (installed > 0) {
        parts += formatBytes(installed)
    }
    return parts.joinToString(" · ")
}

/**
 * A region that can be downloaded: its name, [place] (where it lies: its
 * country, or the levels below the country inside a country group), sizes,
 * and Download, the progress of its download or the storage check.
 */
@Composable
private fun AvailableRow(
    pack: RegionPack,
    place: String?,
    badge: String?,
    need: SpaceNeed?,
    job: DownloadJob?,
    checking: Boolean,
    onDownload: () -> Unit,
    vm: AppViewModel,
) {
    val colors = LocalOrbitColors.current
    Panel {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(pack.name, color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
                if (badge != null) {
                    Spacer(Modifier.width(8.dp))
                    Badge(badge, colors.accentInk)
                }
            }
            Text(sizeLine(place, need, pack), color = colors.muted, fontSize = 13.sp)
            if (job != null) {
                JobPanel(job, vm)
            } else if (checking) {
                CheckingLine()
            } else {
                Spacer(Modifier.height(10.dp))
                PrimaryButton("Download", onClick = onDownload)
            }
        }
    }
}

/** Between the tap and the queue: the storage and network checks run off the main thread. */
@Composable
internal fun CheckingLine(text: String = "Checking storage…") {
    val colors = LocalOrbitColors.current
    Spacer(Modifier.height(10.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.padding(end = 10.dp).width(18.dp).height(18.dp), strokeWidth = 2.dp, color = colors.accent)
        Text(text, color = colors.muted, fontSize = 13.sp)
    }
}

/**
 * A first download that stopped before every file was verified. It is not
 * installed (not on the map, not searched): Continue fetches only what is
 * missing, Remove deletes every byte of it.
 */
@Composable
private fun IncompleteRow(
    partial: InstalledRegion,
    onDisk: Long?,
    need: SpaceNeed?,
    job: DownloadJob?,
    checking: Boolean,
    onContinue: (() -> Unit)?,
    onRemove: () -> Unit,
    vm: AppViewModel,
    replaced: Boolean = false,
) {
    val colors = LocalOrbitColors.current
    val pack = partial.pack
    Panel {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(pack.name, color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(8.dp))
                Badge("Not installed", colors.warning)
            }
            val status = buildList {
                add("Download not finished")
                onDisk?.let { add("${formatBytes(it)} so far") }
                need?.takeIf { !it.isEmpty }?.let { add("${formatBytes(it.downloadBytes)} to go") }
            }.joinToString(" · ")
            Text(status, color = colors.muted, fontSize = 13.sp)
            if (replaced) Text("${SwitchTexts.NOTE}: download those instead", color = colors.warningInk, fontSize = 13.sp)
            if (job != null) {
                JobPanel(job, vm)
            } else if (checking) {
                CheckingLine()
            } else {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (onContinue != null) PrimaryButton("Continue", onClick = onContinue)
                    SecondaryButton("Remove", onClick = onRemove)
                }
            }
        }
    }
}

@Composable
private fun InstalledRow(
    place: String?,
    installed: InstalledRegion,
    onDisk: Long?,
    remote: RegionPack?,
    update: SpaceNeed?,
    job: DownloadJob?,
    isActive: Boolean,
    onUpdate: () -> Unit,
    onDelete: () -> Unit,
    onUse: () -> Unit,
    vm: AppViewModel,
    /** Set for a region the manifest marks superseded: it keeps working, Switch offers its parts. */
    switch: SwitchPlan? = null,
    onSwitch: () -> Unit = {},
    onRemoveOld: () -> Unit = {},
) {
    val colors = LocalOrbitColors.current
    val pack = installed.pack
    Panel {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(pack.name, color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
                        if (update != null && job == null) {
                            Spacer(Modifier.width(8.dp))
                            Badge("Update available", colors.warningInk)
                        }
                    }
                    if (switch != null) {
                        Text(SwitchTexts.NOTE, color = colors.warningInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        SwitchTexts.progress(switch)?.let { Text(it, color = colors.muted, fontSize = 13.sp) }
                    }
                    val status = buildList {
                        place?.let(::add)
                        onDisk?.let { add(formatBytes(it)) }
                        add(org.orbitmaps.app.packs.PackDate.line(pack.version) + if (isActive) " · on the map" else "")
                    }.joinToString(" · ")
                    Text(status, color = colors.muted, fontSize = 13.sp)
                    if (update != null && job == null) {
                        // "Newer data (date)" for a later data date; what changed (and when it was built) for a
                        // region republished from the same data, which would otherwise show the installed date.
                        val what = remote?.let { org.orbitmaps.app.packs.UpdateNote.line(pack, it, update.files.keys) } ?: "Newer data"
                        Text(
                            "$what: ${formatBytes(update.downloadBytes)} to download",
                            color = colors.warningInk, fontSize = 13.sp,
                        )
                    }
                    TerrainRow(vm, installed, remote, job)
                }
                if (job == null) {
                    Box(
                        Modifier
                            .minTouchSize()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onDelete, role = Role.Button)
                            .padding(8.dp)
                            .semantics { contentDescription = "Delete ${pack.name}" },
                        contentAlignment = Alignment.Center,
                    ) { GlyphIcon(Glyph.TRASH, colors.muted) }
                }
            }
            if (job != null) {
                JobPanel(job, vm)
            } else if (switch != null) {
                // Replaced: download the smaller regions, then (once they are in) remove this one. Never automatic.
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (switch.canRemoveOld) {
                        PrimaryButton(SwitchTexts.removeLabel(switch), onClick = onRemoveOld)
                        if (!switch.complete) SecondaryButton(SwitchTexts.SWITCH, onClick = onSwitch)
                    } else if (!switch.complete) {
                        PrimaryButton(SwitchTexts.SWITCH, onClick = onSwitch)
                    }
                    if (!isActive) SecondaryButton("Show on map", onClick = onUse)
                }
            } else if (update != null || !isActive) {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (update != null) PrimaryButton("Update", onClick = onUpdate)
                    if (!isActive) SecondaryButton("Show on map", onClick = onUse)
                }
            }
        }
    }
}

/** A download in the queue: progress or why it waits, with what the user can do about it. */
@Composable
private fun JobPanel(job: DownloadJob, vm: AppViewModel) {
    val colors = LocalOrbitColors.current
    val d = vm.downloads
    val packs by vm.packs.collectAsStateWithLifecycle()
    Spacer(Modifier.height(8.dp))
    val verb = if (job.update) "Updating" else "Downloading"
    val (text, tint) = when (job.status) {
        DownloadStatus.QUEUED -> "Queued" to colors.muted
        DownloadStatus.RUNNING -> "$verb… ${(job.fraction * 100).toInt()} % · ${formatBytes(job.doneBytes)} of ${formatBytes(job.downloadBytes)}" to colors.muted
        DownloadStatus.WAITING_FOR_WIFI -> "Waiting for Wi-Fi · ${formatBytes(job.downloadBytes - job.doneBytes)} to go" to colors.warningInk
        DownloadStatus.WAITING_FOR_NETWORK -> "Waiting for a connection · continues by itself" to colors.warningInk
        DownloadStatus.RETRYING -> "${job.message ?: "Connection problem"} · trying again (${job.attempt})" to colors.warningInk
        // A first download that failed is not installed: say so, next to why.
        DownloadStatus.FAILED -> ((if (job.update) "" else "Not installed · ") + (job.message ?: "Download failed")) to colors.dangerInk
    }
    if (job.status == DownloadStatus.RUNNING || job.doneBytes > 0) {
        LinearProgressIndicator(progress = { job.fraction }, modifier = Modifier.fillMaxWidth(), color = colors.accent, trackColor = colors.line)
        Spacer(Modifier.height(6.dp))
    } else if (job.status == DownloadStatus.QUEUED) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = colors.accent, trackColor = colors.line)
        Spacer(Modifier.height(6.dp))
    }
    Text(text, color = tint, fontSize = 13.sp)
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        when (job.status) {
            // Retry continues where it stopped (verified files are kept). Cancel deletes what it left:
            // all of a new region, only the unfinished files of an update (the installed version stays).
            DownloadStatus.FAILED -> {
                // With the region as the list has it now, not as it was when queued (it may have been republished):
                // while that list is read again, say so instead of a Retry that seems to do nothing.
                if (job.id in packs.rereading) {
                    CheckingLine(RegionListStatus.RETRY_CHECKING)
                } else {
                    PrimaryButton("Retry") { vm.retryDownload(job.id) }
                    SecondaryButton("Cancel") { d.cancel(job.id) }
                }
            }
            DownloadStatus.WAITING_FOR_WIFI -> {
                SecondaryButton("Use mobile data") { d.useMobileData(job.id) }
                SecondaryButton("Cancel") { d.cancel(job.id) }
            }
            else -> SecondaryButton("Cancel") { d.cancel(job.id) }
        }
    }
}

@Composable
private fun Badge(text: String, tint: Color) {
    Text(
        text,
        color = tint,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(tint.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun LocateHint(onAllow: () -> Unit) {
    val colors = LocalOrbitColors.current
    Panel {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(Glyph.LOCATE, colors.accentInk, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Find the region you are in", color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Your position is compared with the region list on this phone. It is never sent anywhere.",
                    color = colors.muted, fontSize = 13.sp,
                )
            }
            Spacer(Modifier.width(8.dp))
            SecondaryButton("Allow", onClick = onAllow)
        }
    }
}

@Composable
private fun WifiOnlyToggle(on: Boolean, onChange: (Boolean) -> Unit) {
    val colors = LocalOrbitColors.current
    Panel {
        // One switch for TalkBack: the row toggles, the Switch only shows the state.
        Row(
            Modifier.fillMaxWidth().toggleable(value = on, role = Role.Switch, onValueChange = onChange).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Large downloads on Wi-Fi only", color = colors.text, fontSize = 16.sp)
                Text(
                    "Regions over ${formatBytes(NetworkRule.LARGE_DOWNLOAD_BYTES)} wait for Wi-Fi unless you choose mobile data for that download.",
                    color = colors.muted, fontSize = 13.sp,
                )
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = on,
                onCheckedChange = null,
                colors = orbitSwitchColors(),
            )
        }
    }
}

@Composable
fun TopBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    val colors = LocalOrbitColors.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .minTouchSize()
                .clip(RoundedCornerShape(24.dp))
                .clickable(onClick = onBack, role = Role.Button)
                .padding(12.dp)
                .semantics { contentDescription = "Back" },
            contentAlignment = Alignment.Center,
        ) { GlyphIcon(Glyph.BACK, colors.text) }
        Text(title, color = colors.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).semantics { heading() })
        actions()
    }
}
