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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import org.orbitmaps.app.packs.RegionEntry
import org.orbitmaps.app.packs.RegionPack
import org.orbitmaps.app.packs.RegionSuggest
import org.orbitmaps.app.packs.SpaceNeed
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import kotlin.math.roundToInt

/** "26.7 MB" — sizes as the pack manifest states them. */
fun formatBytes(bytes: Long): String = PackDownloads.formatSize(bytes)

/**
 * The status line of Offline regions, which TalkBack reads as a polite live
 * region: what the list is doing, then what it holds once loaded.
 */
object RegionListStatus {
    const val LOADING = "Loading the region list…"

    /**
     * [listed]: a region list was loaded. [available]: regions that can be
     * downloaded (not on the phone, not half-downloaded); [installed]: regions
     * on the phone. Null before the first load starts.
     */
    fun text(loading: Boolean, listed: Boolean, error: String?, available: Int, installed: Int): String? = when {
        loading -> LOADING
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
 * Offline regions: what is on the phone (with updates), the regions around
 * you first (checked on the phone against the downloaded region list), then
 * every region by name with its country, each with its download size and
 * size on the phone. Downloads run in a foreground service and survive
 * leaving the app; progress, Wi-Fi waits, retries and failures show here and
 * in the notification.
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

    // The position only decides the order of the list, so ~1 km steps are plenty (and keep recomposition rare).
    val position = location?.let { LngLat((it.longitude * 100).roundToInt() / 100.0, (it.latitude * 100).roundToInt() / 100.0) }
    val remote = ui.manifest?.regions.orEmpty()
    val checking by vm.downloads.checking.collectAsStateWithLifecycle()
    val installedById = ui.installed.associateBy { it.pack.id }
    val incompleteById = ui.incomplete.associateBy { it.pack.id }
    val remoteById = remote.associateBy { it.id }
    val choices = remember(remote, ui.installed, ui.incomplete, position) {
        RegionSuggest.choices(remote.filter { it.id !in installedById && it.id !in incompleteById }, position)
    }
    val installedEntries = remember(ui.installed) { ui.installed.map { RegionSuggest.entry(it.pack, null) } }
    // Sizes of what each row would download (only changed files for an update), free storage and
    // what each region takes: read from the disk off the main thread once per change.
    val sizes by produceState(PackSizes.UNKNOWN, remote, ui.installed, ui.incomplete, jobs.keys) {
        value = vm.downloads.sizes(remote, ui.installed + ui.incomplete)
    }
    val needs = sizes.needs
    val showLocate = choices.suggested.isEmpty() && !hasPermission && remote.isNotEmpty() && ui.installed.isEmpty()
    val status = RegionListStatus.text(
        loading = ui.loading,
        listed = ui.manifest != null,
        error = ui.error,
        available = choices.suggested.size + choices.others.size,
        installed = ui.installed.size,
    )
    // UiAutomator and other UiAutomation clients get no events from Compose (see ReportContentChange):
    // tell them when the list itself changes, so their tree never stays on "Loading…".
    ReportContentChange(
        RegionListStatus.treeKey(
            status = status,
            rows = buildList {
                ui.installed.forEach { add("i-" + it.pack.id + if (remoteById[it.pack.id]?.let { r -> needs[r.id] }?.isEmpty == false) "+" else "") }
                ui.incomplete.forEach { add("p-" + it.pack.id) }
                choices.suggested.forEach { add("s-" + it.region.id) }
                choices.others.forEach { add("o-" + it.region.id) }
                if (showLocate) add("locate")
            },
            active = active?.pack?.id,
            jobs = jobs.mapValues { it.value.status },
            checking = checking,
            freeKnown = sizes.freeBytes != null,
        ),
    )

    var confirmDelete by remember { mutableStateOf<InstalledRegion?>(null) }
    var pendingDownload by remember { mutableStateOf<RegionPack?>(null) }

    // Android 13+: ask once for the notification that shows download progress; the download starts either way.
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        pendingDownload?.let(vm::download)
        pendingDownload = null
    }
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        vm.onPermissionResult(r[Manifest.permission.ACCESS_FINE_LOCATION] == true)
    }
    val startDownload: (RegionPack) -> Unit = { region ->
        val prefs = vm.downloads.prefs
        val needsAsk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !prefs.notificationsAsked
        if (needsAsk) {
            prefs.markNotificationsAsked()
            pendingDownload = region
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            vm.download(region)
        }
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
                    Text("From ${settings.packsBaseUrl}", color = colors.muted, fontSize = 12.sp)
                    // One status line that stays in place from "Loading…" to "2 regions available" (or the
                    // error): a polite live region, so TalkBack says the outcome once when it changes.
                    if (status != null) {
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (ui.loading) {
                                CircularProgressIndicator(Modifier.padding(end = 10.dp).width(20.dp).height(20.dp), strokeWidth = 2.dp, color = colors.accent)
                            }
                            Text(
                                status,
                                color = if (ui.error != null) colors.dangerInk else colors.muted,
                                fontSize = 14.sp,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    }
                }
            }
            if (installedEntries.isNotEmpty()) {
                item(key = "h-installed") { SectionTitle("On this phone") }
                items(installedEntries, key = { "i-" + it.region.id }) { e ->
                    val installed = installedById.getValue(e.region.id)
                    val r = remoteById[e.region.id]
                    InstalledRow(
                        entry = e,
                        installed = installed,
                        onDisk = sizes.onDisk[e.region.id],
                        remote = r,
                        update = r?.let { needs[it.id] }?.takeIf { !it.isEmpty },
                        job = jobs[e.region.id],
                        isActive = active?.pack?.id == e.region.id,
                        onUpdate = { r?.let(startDownload) },
                        onDelete = { confirmDelete = installed },
                        onUse = { vm.activate(e.region.id) },
                        vm = vm,
                    )
                }
            }
            if (ui.incomplete.isNotEmpty()) {
                // Stopped first downloads: not installed, not on the map; continue where they stopped or remove them.
                item(key = "h-incomplete") { SectionTitle("Not finished") }
                items(ui.incomplete, key = { "p-" + it.pack.id }) { partial ->
                    val r = remoteById[partial.pack.id]
                    IncompleteRow(
                        partial = partial,
                        onDisk = sizes.onDisk[partial.pack.id],
                        need = r?.let { needs[it.id] },
                        job = jobs[partial.pack.id],
                        checking = partial.pack.id in checking,
                        // Continues with the manifest's current version (the one it started with may be gone).
                        onContinue = r?.let { { startDownload(it) } },
                        onRemove = { vm.delete(partial.pack.id) },
                        vm = vm,
                    )
                }
            }
            if (choices.suggested.isNotEmpty()) {
                item(key = "h-near") { SectionTitle(if (ui.installed.isEmpty()) "Where you are" else "Near you") }
                items(choices.suggested, key = { "s-" + it.region.id }) { e ->
                    AvailableRow(e, needs[e.region.id], jobs[e.region.id], e.region.id in checking, suggested = true, onDownload = { startDownload(e.region) }, vm = vm)
                }
            } else if (showLocate) {
                item(key = "locate") {
                    LocateHint {
                        locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    }
                }
            }
            if (choices.others.isNotEmpty()) {
                item(key = "h-all") { SectionTitle(if (choices.suggested.isEmpty() && ui.installed.isEmpty()) "All regions" else "More regions") }
                items(choices.others, key = { "o-" + it.region.id }) { e ->
                    AvailableRow(e, needs[e.region.id], jobs[e.region.id], e.region.id in checking, suggested = false, onDownload = { startDownload(e.region) }, vm = vm)
                }
            }
            item(key = "wifi") {
                WifiOnlyToggle(wifiOnly) { vm.downloads.prefs.setWifiOnly(it) }
            }
            item(key = "footer") {
                Text(
                    "Each region has its map, place search, road alerts (speed cameras, tolls, services) and routing. Every file is checked " +
                        "against the SHA-256 in the manifest before use. Once downloaded, the map, search and directions need no network. " +
                        "Downloads go on when you leave the app and resume after a lost connection. A region is used only once " +
                        "every file is in; a download that stopped continues where it left off.",
                    color = colors.muted, fontSize = 13.sp,
                )
            }
        }
    }

    // The same dialog the main screen hosts while this screen is closed (ui/FirstRun.kt).
    prompt?.let { DownloadPromptDialog(it, vm.downloads) }
    confirmDelete?.let { r ->
        AlertDialog(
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
            containerColor = colors.panelSolid,
            titleContentColor = colors.text,
            textContentColor = colors.text,
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    val colors = LocalOrbitColors.current
    Text(text, color = colors.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp, start = 4.dp))
}

/** "Netherlands · 34.1 MB download · 66.0 MB on your phone" */
private fun sizeLine(country: String?, need: SpaceNeed?, fallbackInstalled: Long): String {
    val parts = mutableListOf<String>()
    country?.let(parts::add)
    if (need != null && !need.isEmpty) {
        if (need.downloadBytes < need.installedBytes) {
            parts += "${formatBytes(need.downloadBytes)} download"
            parts += "${formatBytes(need.installedBytes)} on your phone"
        } else {
            parts += formatBytes(need.installedBytes)
        }
    } else if (fallbackInstalled > 0) {
        parts += formatBytes(fallbackInstalled)
    }
    return parts.joinToString(" · ")
}

@Composable
private fun AvailableRow(
    entry: RegionEntry,
    need: SpaceNeed?,
    job: DownloadJob?,
    checking: Boolean,
    suggested: Boolean,
    onDownload: () -> Unit,
    vm: AppViewModel,
) {
    val colors = LocalOrbitColors.current
    val pack = entry.region
    Panel {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(pack.name, color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
                if (suggested) {
                    Spacer(Modifier.width(8.dp))
                    Badge(if ((entry.distanceM ?: 1.0) == 0.0) "You are here" else "Nearby", colors.accentInk)
                }
            }
            Text(sizeLine(entry.countryName, need, pack.bytesFor(org.orbitmaps.app.packs.PackKind.DEFAULT)), color = colors.muted, fontSize = 13.sp)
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
private fun CheckingLine() {
    val colors = LocalOrbitColors.current
    Spacer(Modifier.height(10.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.padding(end = 10.dp).width(18.dp).height(18.dp), strokeWidth = 2.dp, color = colors.accent)
        Text("Checking storage…", color = colors.muted, fontSize = 13.sp)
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
    entry: RegionEntry,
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
                    val status = buildList {
                        entry.countryName?.let(::add)
                        onDisk?.let { add(formatBytes(it)) }
                        add("Installed ${pack.version}" + if (isActive) " · on the map" else "")
                    }.joinToString(" · ")
                    Text(status, color = colors.muted, fontSize = 13.sp)
                    if (update != null && job == null) {
                        Text(
                            "Version ${remote?.version}: ${formatBytes(update.downloadBytes)} to download",
                            color = colors.warningInk, fontSize = 13.sp,
                        )
                    }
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
                PrimaryButton("Retry") { d.retry(job.id) }
                SecondaryButton("Cancel") { d.cancel(job.id) }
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
                colors = SwitchDefaults.colors(checkedTrackColor = colors.accent),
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
