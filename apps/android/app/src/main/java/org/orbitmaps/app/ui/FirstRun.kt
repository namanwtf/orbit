package org.orbitmaps.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.Screen
import org.orbitmaps.app.packs.DownloadPrompt
import org.orbitmaps.app.packs.DownloadStatus
import org.orbitmaps.app.packs.RegionDownloads
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The card on the map while no region is installed. On the very first start
 * it is a short welcome (the world map from the first start, offline regions,
 * private, no account) with the Private mode switch, skipped with "Not now".
 * Afterwards nothing while the online world map is on screen; in Private mode
 * (nothing to show without a region) a compact "Download a region to start".
 * Both lead to Offline regions with "Choose a region", where the region you
 * are in comes first. While the first download runs, it shows its progress;
 * when it failed or stopped half-way, the region is not installed and the
 * card says so, with Retry (it continues where it stopped). Retry runs the
 * storage and Wi-Fi checks again; their question or refusal is shown by
 * [DownloadPromptHost], which the main screen hosts.
 */
@Composable
fun FirstStartCard(vm: AppViewModel) {
    val colors = LocalOrbitColors.current
    val jobs by vm.downloads.engine.jobs.collectAsStateWithLifecycle()
    val packs by vm.packs.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val job = jobs.values.firstOrNull { it.pending }
    val failed = jobs.values.firstOrNull { it.status == DownloadStatus.FAILED }
    // Stopped before every file was verified (e.g. the app was closed): not installed, continues on request.
    val partial = packs.incomplete.firstOrNull()
    val choose = {
        vm.downloads.prefs.finishWelcome()
        vm.show(Screen.PACKS)
    }
    val mode = firstStartMode(vm)
    // The card turns into another card on the same spot; UiAutomation clients get no Compose event for
    // that (see ReportContentChange). Keyed on what it says, not on the download's progress.
    ReportContentChange(listOf(mode, job?.id, job?.status, failed?.id, partial?.pack?.id, failed?.id in packs.rereading))
    if (mode == FirstStartMode.NONE) return
    Panel {
        Column(Modifier.padding(16.dp)) {
            when (mode) {
                FirstStartMode.DOWNLOADING -> {
                    job ?: return@Column
                    Text("Getting ${job.region.name} ready", color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    if (job.status == DownloadStatus.RUNNING) {
                        LinearProgressIndicator(progress = { job.fraction }, modifier = Modifier.fillMaxWidth(), color = colors.accent, trackColor = colors.line)
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = colors.accent, trackColor = colors.line)
                    }
                    Spacer(Modifier.height(6.dp))
                    val text = when (job.status) {
                        DownloadStatus.RUNNING -> "${(job.fraction * 100).toInt()} % of ${formatBytes(job.downloadBytes)} · goes on if you leave the app"
                        DownloadStatus.WAITING_FOR_WIFI -> "Waiting for Wi-Fi"
                        DownloadStatus.WAITING_FOR_NETWORK -> "Waiting for a connection"
                        DownloadStatus.RETRYING -> "Connection problem · trying again"
                        else -> "Starting…"
                    }
                    Text(text, color = colors.muted, fontSize = 14.sp)
                    Spacer(Modifier.height(10.dp))
                    SecondaryButton("Offline regions") { vm.show(Screen.PACKS) }
                }
                FirstStartMode.FAILED -> {
                    failed ?: return@Column
                    Text("${failed.region.name} is not ready yet", color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(failedDownloadText(failed.message), color = colors.muted, fontSize = 14.sp)
                    Spacer(Modifier.height(10.dp))
                    if (failed.id in packs.rereading) {
                        // Retry reads the region list again first (a few seconds at most): say so meanwhile.
                        CheckingLine(RegionListStatus.RETRY_CHECKING)
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PrimaryButton("Retry") { vm.retryDownload(failed.id) }
                            SecondaryButton("Offline regions") { vm.show(Screen.PACKS) }
                        }
                    }
                }
                FirstStartMode.NOT_FINISHED -> {
                    partial ?: return@Column
                    Text("${partial.pack.name} is not finished", color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Its download stopped before every file was in. Continue it (only what is missing is fetched) or remove it in Offline regions.",
                        color = colors.muted, fontSize = 14.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    PrimaryButton("Offline regions", onClick = choose)
                }
                FirstStartMode.WELCOME -> {
                    Text("Welcome to Orbit", color = colors.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
                    Spacer(Modifier.height(10.dp))
                    Point(
                        Glyph.ROUTE,
                        "The whole world",
                        "Map, search and directions everywhere, from open OpenStreetMap servers. No account, no ads, no tracking.",
                    )
                    Point(Glyph.PACKS, "Works offline", "Download a region once: its map, search and directions then run on your phone, with no network.")
                    Point(Glyph.LOCATE, "Private mode", "Turn it on and nothing goes online: only downloaded regions are used. You can change it any time in Settings.")
                    Spacer(Modifier.height(4.dp))
                    PrivateModeSwitch(settings.privateMode) { vm.setPrivateMode(it) }
                    Spacer(Modifier.height(8.dp))
                    FlowRow(itemVerticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton("Choose a region", onClick = choose)
                        Text(
                            "Not now",
                            color = colors.muted,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button) { vm.downloads.prefs.finishWelcome() }
                                .minTouchHeight()
                                .wrapContentHeight()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                        )
                    }
                }
                FirstStartMode.START -> {
                    Text("Download a region to start", color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (settings.privateMode) {
                            "Private mode is on, so Orbit uses no online map: the map, search, road alerts and directions " +
                                "of a downloaded region are stored on your phone."
                        } else {
                            "Orbit works offline: the map, search, road alerts and directions of a region are stored on your phone."
                        },
                        color = colors.muted, fontSize = 14.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    PrimaryButton("Choose a region", onClick = choose)
                }
                FirstStartMode.NONE -> Unit
            }
        }
    }
}

/**
 * The line under "… is not ready yet": why the download stopped, then what happens next. The reason
 * may be a whole sentence of its own ("Not enough storage … and try again."), so no second full stop.
 */
internal fun failedDownloadText(reason: String?): String =
    "${reason?.trim()?.trimEnd('.')?.ifBlank { null } ?: "The download stopped"}. " +
        "Nothing of it is used until every file is in and checked; Retry continues where it stopped."

/** Which card [FirstStartCard] shows now (also asked by the map's region banner, which waits while one shows). */
@Composable
fun firstStartMode(vm: AppViewModel): FirstStartMode {
    val welcomeDone by vm.downloads.prefs.welcomeDone.collectAsStateWithLifecycle()
    val jobs by vm.downloads.engine.jobs.collectAsStateWithLifecycle()
    val packs by vm.packs.collectAsStateWithLifecycle()
    // Real render state: is the online world map actually drawing on screen now (MapController via
    // the view model), not merely configured? An offline user whose tiles never draw still gets the nudge.
    val mapDrawing by vm.mapOnlineDrawing.collectAsStateWithLifecycle()
    return FirstStartMode.of(
        downloading = jobs.values.any { it.pending },
        failed = jobs.values.any { it.status == DownloadStatus.FAILED },
        notFinished = packs.incomplete.isNotEmpty(),
        welcomeDone = welcomeDone,
        worldMap = mapDrawing,
    )
}

/**
 * Which first-start card shows, first match wins: a download running, one
 * that failed, one that stopped half-way, the welcome, then the short start
 * card, or none ([NONE]) when the online world map ([worldMap]) is actually
 * drawing on screen and so already fills it. [worldMap] is the real render
 * state (an online source applied and tiles settled), not merely "a tile
 * server is configured": an offline user whose online tiles never draw keeps
 * the "Download a region to start" nudge.
 *
 * TODO: distinguish online tiles that FAILED (blank) from tiles that drew
 * fine needs a per-source tile-failure signal from MapLibre, which 13.x does
 * not expose cleanly (onDidBecomeIdle fires for loaded-or-failed alike); so an
 * offline user over the bundled world base (which does draw) is counted as
 * "map drawing" and relies on the "Download this region?" banner instead. That
 * reality-gating is deferred with the degrade/rescue work (HANDOVER D2).
 */
enum class FirstStartMode {
    DOWNLOADING, FAILED, NOT_FINISHED, WELCOME, START, NONE;

    companion object {
        fun of(downloading: Boolean, failed: Boolean, notFinished: Boolean, welcomeDone: Boolean, worldMap: Boolean = false): FirstStartMode = when {
            downloading -> DOWNLOADING
            failed -> FAILED
            notFinished -> NOT_FINISHED
            !welcomeDone -> WELCOME
            worldMap -> NONE
            else -> START
        }
    }
}

/** The Private mode switch of the welcome card and the first-run onboarding (the same setting as in Settings). */
@Composable
internal fun PrivateModeSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    val colors = LocalOrbitColors.current
    Row(
        Modifier.fillMaxWidth().toggleable(value = on, role = Role.Switch, onValueChange = onChange).minTouchHeight().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Private mode", color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(
                if (on) "On: only downloaded regions, nothing online" else "Off: online map, search and directions where you have no region",
                color = colors.muted, fontSize = 13.sp,
            )
        }
        Switch(checked = on, onCheckedChange = null, colors = orbitSwitchColors())
    }
}

@Composable
private fun Point(glyph: Glyph, title: String, text: String) {
    val colors = LocalOrbitColors.current
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
        GlyphIcon(glyph, colors.accentInk, size = 22.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(text, color = colors.muted, fontSize = 14.sp)
        }
    }
}

/**
 * Whether the main screen hosts the download question ([DownloadPrompt]) for
 * [screen]: everywhere but Offline regions, which shows the same dialog
 * itself, so there is one dialog on screen at a time. A prompt can come from
 * outside that screen: Retry on the first-start card above re-runs the
 * storage and Wi-Fi checks.
 */
fun mainHostsDownloadPrompt(screen: Screen): Boolean = screen != Screen.PACKS

/** The download question or refusal while Offline regions is closed (see [mainHostsDownloadPrompt]). */
@Composable
fun DownloadPromptHost(vm: AppViewModel) {
    val prompt by vm.downloads.prompt.collectAsStateWithLifecycle()
    val screen by vm.screen.collectAsStateWithLifecycle()
    if (mainHostsDownloadPrompt(screen)) prompt?.let { DownloadPromptDialog(it, vm.downloads) }
}

/** "Download on mobile data?" or "Not enough storage", as the Offline regions screen asks it. */
@Composable
fun DownloadPromptDialog(prompt: DownloadPrompt, downloads: RegionDownloads) {
    val colors = LocalOrbitColors.current
    when (prompt) {
        is DownloadPrompt.MobileData -> OrbitDialog(
            onDismissRequest = { downloads.dismissPrompt() },
            title = { Text("Download on mobile data?") },
            text = {
                Text(
                    "${prompt.region.name} is a ${formatBytes(prompt.downloadBytes)} download and you are not on Wi-Fi. " +
                        "Mobile data may cost you. Orbit can wait and start it on Wi-Fi.",
                )
            },
            confirmButton = { TextButton(onClick = { downloads.answerMobileData(true) }) { Text("Use mobile data", color = colors.accentInk) } },
            dismissButton = { TextButton(onClick = { downloads.answerMobileData(false) }) { Text("Wait for Wi-Fi", color = colors.text) } },
        )
        is DownloadPrompt.NoSpace -> OrbitDialog(
            onDismissRequest = { downloads.dismissPrompt() },
            title = { Text("Not enough storage") },
            text = { Text(prompt.message) },
            confirmButton = { TextButton(onClick = { downloads.dismissPrompt() }) { Text("OK", color = colors.accentInk) } },
        )
    }
}
