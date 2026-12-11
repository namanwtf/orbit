package org.orbitmaps.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.Screen
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.DownloadStatus
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.RegionLocator
import org.orbitmaps.app.ui.regions.BannerOffer
import org.orbitmaps.app.ui.regions.RegionBanner
import org.orbitmaps.app.ui.regions.rememberRegionDownloadStarter
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The first-run flow: a short welcome (Orbit works worldwide, offline, with
 * the overview map already built into the app), then the region the phone is
 * in, offered for a one-tap download so search and directions work in full
 * detail where the user is. Shown once on a fresh install and never again.
 *
 * The decisions are a plain state machine ([Onboarding]) worked out on the
 * phone from the bundled region index and the GPS fix — nothing is sent, and
 * no network is touched except the region download the user taps. The region
 * is resolved by the same point -> region lookup the browse banner and the
 * in-drive coverage card use ([RegionBanner.offerAt]), and the download runs
 * through the normal queue ([rememberRegionDownloadStarter]), so there is one
 * download path for the whole app.
 */
object Onboarding {
    /** The first-run onboarding is shown until it has been finished or skipped once. */
    fun shouldShow(seen: Boolean): Boolean = !seen

    /** The step the onboarding's action area is on (the welcome header is always there). */
    enum class Step {
        /** Location is allowed but no fix has arrived yet: detecting the region. */
        DETECTING,

        /** A region was detected for the current position: name, size and one-tap Download. */
        OFFER,

        /** Location is not allowed yet: offer to allow it, or to pick an area by hand. */
        NEED_LOCATION,

        /** A fix arrived but no region of the index covers it (open sea): pick an area by hand. */
        CHOOSE_AREA,

        /** The offered region is downloading (queued, checked or running): its progress. */
        DOWNLOADING,

        /** The download the user started failed: why, with Retry (and another area under the card). */
        FAILED,

        /** A first download stopped half-way (the app was closed during it): Continue it. */
        CONTINUE,

        /** The offered region finished downloading: the onboarding is done. */
        DONE,
    }

    /**
     * How long "Finding your area" may spin before the onboarding stops
     * waiting for a fix and lets the user pick an area by hand ([step] with
     * [detectTimedOut]). Long enough for a warm GPS fix indoors, short enough
     * that the screen never feels stuck.
     */
    const val DETECT_TIMEOUT_MS = 13_000L

    /**
     * Which step shows, first match wins:
     * - [DONE] once the region the user chose to download is on the phone,
     * - [FAILED] when that region's download failed ([failed]): the reason and
     *   Retry, never a "Starting…" that waits for nothing,
     * - [DOWNLOADING] while that region is being fetched (or queued/checked),
     * - [CONTINUE] when a first download stopped half-way is on the phone
     *   ([resumable], e.g. the app was closed during it): Continue it, rather
     *   than saying the region could not be told (the half-done region hides
     *   the offer for the position),
     * - [OFFER] when a region was detected for the position and nothing is
     *   downloading yet,
     * - [NEED_LOCATION] when location is not allowed (so no fix can arrive),
     * - [DETECTING] while location is allowed, no fix has arrived yet, and the
     *   detect window is still open,
     * - [CHOOSE_AREA] when a fix arrived but no region covers it, or the detect
     *   window closed with no fix ([detectTimedOut]) so the screen never hangs.
     *
     * [installedHere], [failed] and [downloading] are about the region the user
     * tapped Download on (the onboarding remembers its id); [downloading] counts
     * only queued, running or checked downloads, not one stopped half-way. [offer] is whether the
     * current position resolves to a downloadable region at all. A late fix
     * still wins: [offer] is checked before [detectTimedOut].
     */
    fun step(
        hasPermission: Boolean,
        haveFix: Boolean,
        offer: Boolean,
        downloading: Boolean,
        installedHere: Boolean,
        detectTimedOut: Boolean = false,
        failed: Boolean = false,
        resumable: Boolean = false,
    ): Step = when {
        installedHere -> Step.DONE
        failed -> Step.FAILED
        downloading -> Step.DOWNLOADING
        resumable -> Step.CONTINUE
        offer -> Step.OFFER
        !hasPermission -> Step.NEED_LOCATION
        !haveFix && !detectTimedOut -> Step.DETECTING
        else -> Step.CHOOSE_AREA
    }

    /**
     * Whether the button under the card opens the region list (after closing
     * the onboarding) rather than skipping into the map: where no region is
     * offered, or the one started failed or stopped half-way.
     */
    fun opensRegionList(step: Step): Boolean =
        step == Step.NEED_LOCATION || step == Step.CHOOSE_AREA || step == Step.FAILED || step == Step.CONTINUE

    /**
     * The half-done first download to offer for [Step.CONTINUE]: the one the
     * user started here ([targetId]) when it is among [incomplete], else the
     * first; null when none stopped half-way.
     */
    fun resumeTarget(incomplete: List<String>, targetId: String?): String? =
        targetId?.takeIf { it in incomplete } ?: incomplete.firstOrNull()

    /**
     * The online map tiles the map may use while the onboarding is open: none
     * until it was finished or skipped ([onboardingSeen]), so nothing goes
     * online before the user has seen the Private mode switch on it. The
     * screen covers the map, which draws the bundled world map meanwhile.
     */
    fun mapTiles(tiles: String?, onboardingSeen: Boolean): String? = tiles?.takeIf { onboardingSeen }

    /** The onboarding's one line on offline first (an upgrade gets the one-time card instead, ui/OfflineFirstCard). */
    const val OFFLINE_FIRST_LINE =
        "Orbit stays offline unless you tap something that says it goes online. The online map, search and routes can be turned on in Settings › Privacy."
}

/**
 * The first-run screen, mounted over everything on a fresh install
 * ([Onboarding.shouldShow]) and dismissed through [finish] when the user
 * downloads their region, skips, or picks an area by hand. [onRequestLocation]
 * asks for the location permission (the same request the map uses).
 */
@Composable
fun OnboardingScreen(vm: AppViewModel, onRequestLocation: () -> Unit, finish: () -> Unit) {
    val colors = LocalOrbitColors.current
    val hasPermission by vm.hasPermission.collectAsStateWithLifecycle()
    val location by vm.location.collectAsStateWithLifecycle()
    val packs by vm.packs.collectAsStateWithLifecycle()
    val jobs by vm.downloads.engine.jobs.collectAsStateWithLifecycle()
    val checking by vm.downloads.checking.collectAsStateWithLifecycle()
    val regionList by vm.regionList.collectAsStateWithLifecycle()
    val borders by vm.regionBorders().collectAsStateWithLifecycle()

    // The bundled region index resolves the region with no network; the download fetches the live
    // manifest for the real files. Read once (idempotent, no network).
    LaunchedEffect(Unit) { vm.loadBundledRegions() }

    val starter = rememberRegionDownloadStarter(vm)
    // The region the user tapped Download on: its progress is shown, and the screen closes once it
    // is on the phone. Remembered because the offer itself disappears while a region is downloading.
    var targetId by remember { mutableStateOf<String?>(null) }

    val fix = location?.let { LngLat(it.longitude, it.latitude) }
    val regions = remember(regionList.regions) { regionList.regions.takeIf { it.isNotEmpty() } }
    val installed = remember(packs.installed) { packs.installed.filter { it.file(PackKind.MAP) != null }.map { it.pack } }
    val installedIds = remember(installed) { installed.map { it.id }.toSet() }
    val incompleteIds = remember(packs.incomplete) { packs.incomplete.map { it.pack.id } }
    val busy = remember(jobs, checking, incompleteIds) { RegionBanner.busy(jobs.values, checking, incompleteIds) }
    // Queued, running or being checked: a download stopped half-way (or failed) is not "downloading".
    val running = remember(jobs, checking) { RegionBanner.busy(jobs.values, checking, emptyList()) }
    val locator = remember(regions, borders) { regions?.let { RegionLocator(it, borders) } ?: RegionLocator.EMPTY }

    // Resolve the position to a region off the main thread, only when the inputs change.
    val offer by produceState<BannerOffer?>(null, fix, locator, installed, busy) {
        val here = fix
        value = if (here == null) null else withContext(Dispatchers.Default) {
            RegionBanner.offerAt(here, locator, installed, busy, emptySet())
        }
    }

    val installedHere = targetId != null && targetId in installedIds
    val downloading = targetId != null && targetId in running
    val targetJob = targetId?.let { jobs[it] }
    val failed = targetJob?.status == DownloadStatus.FAILED
    // A first download stopped half-way (the app was closed during it): offered again as "Continue".
    val resumeId = Onboarding.resumeTarget(incompleteIds, targetId)
    val partial = resumeId?.let { id -> packs.incomplete.firstOrNull { it.pack.id == id } }

    // The detecting spinner is only for a short window. If location is allowed but no fix has
    // arrived after the timeout, stop waiting and let the user pick an area by hand, so the screen
    // can never sit on "Finding your area" forever (a cold or indoor GPS fix may never come). A
    // fix arriving relaunches this effect (keyed on fix != null) and cancels the wait; the retry
    // button bumps retryTick to give the window another go.
    var retryTick by remember { mutableStateOf(0) }
    var detectTimedOut by remember { mutableStateOf(false) }
    LaunchedEffect(hasPermission, fix != null, retryTick) {
        detectTimedOut = false
        if (hasPermission && fix == null) {
            delay(Onboarding.DETECT_TIMEOUT_MS)
            detectTimedOut = true
        }
    }

    val step = Onboarding.step(
        hasPermission = hasPermission,
        haveFix = fix != null,
        offer = offer != null,
        downloading = downloading,
        installedHere = installedHere,
        detectTimedOut = detectTimedOut,
        failed = failed,
        resumable = partial != null,
    )

    // The region finished downloading: into the map (its tiles, search and directions are now local).
    LaunchedEffect(step) { if (step == Onboarding.Step.DONE) finish() }

    // The screen's content swaps without a tap once a fix arrives or a download lands; UiAutomation
    // clients get no Compose event for that, so tell them (ReportContentChange).
    ReportContentChange(listOf(step, offer?.region?.id, targetId, detectTimedOut, resumeId, targetId in packs.rereading))

    val progress = targetId?.let { id -> jobs.values.firstOrNull { it.region.id == id } }

    // The words and actions sit at the bottom, within thumb reach; the free space above them holds
    // the world with Orbit's ring, centred, instead of an empty page. On a short screen (or with
    // large text) the picture is left out and the page scrolls, so Skip is always reachable.
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .pageRoot("Welcome to Orbit")
            .background(colors.panelSolid)
            .systemBarsPadding(),
    ) {
        val viewport = maxHeight
        val globe = when {
            viewport >= 760.dp -> 200.dp
            viewport >= 600.dp -> 150.dp
            else -> null
        }
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = viewport)
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            if (globe != null) {
                WelcomeGlobe(Modifier.size(globe))
                Spacer(Modifier.weight(1f))
            }
            Box(Modifier.widthIn(max = 460.dp)) {
                Column(Modifier.fillMaxWidth()) {
                    Text(
                        "Welcome to Orbit",
                        color = colors.text,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { heading() },
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Orbit works worldwide, offline — the overview map is already built in, so you " +
                            "are never looking at a blank screen. No account, no ads, no tracking.",
                        color = colors.muted,
                        fontSize = 16.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Download the area you are in for full streets, search and directions, all stored " +
                            "on your phone.",
                        color = colors.muted,
                        fontSize = 16.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(Onboarding.OFFLINE_FIRST_LINE, color = colors.muted, fontSize = 14.sp)
                    Spacer(Modifier.height(24.dp))
                    Panel {
                        Column(Modifier.padding(18.dp)) {
                            when (step) {
                                Onboarding.Step.DETECTING -> Detecting(colors)
                                Onboarding.Step.OFFER -> {
                                    val o = offer ?: return@Column
                                    OfferContent(o) {
                                        targetId = o.region.id
                                        starter.one(o.region)
                                    }
                                }
                                Onboarding.Step.DOWNLOADING -> Downloading(colors, progress?.region?.name, progress?.fraction, progress?.status, progress?.downloadBytes)
                                Onboarding.Step.FAILED -> {
                                    val job = targetJob ?: return@Column
                                    Failed(colors, job.region.name, job.message, rechecking = job.id in packs.rereading) {
                                        vm.retryDownload(job.id)
                                    }
                                }
                                Onboarding.Step.CONTINUE -> {
                                    val stopped = partial ?: return@Column
                                    ContinueContent(colors, stopped.pack.name) {
                                        targetId = stopped.pack.id
                                        // The region list's entry when there is one (a download re-reads the list
                                        // for the files published now); else the region as it was saved.
                                        starter.one(regions?.firstOrNull { it.id == stopped.pack.id && !it.superseded } ?: stopped.pack)
                                    }
                                }
                                Onboarding.Step.NEED_LOCATION -> NeedLocation(colors, onAllow = onRequestLocation)
                                // No fix within the detect window (timedOut) reads differently from a fix
                                // that landed over open sea: honest copy for each, and a retry when a fix
                                // simply has not come yet.
                                Onboarding.Step.CHOOSE_AREA -> ChooseArea(
                                    colors,
                                    timedOut = fix == null,
                                    onRetry = { retryTick++; vm.retryLocation() },
                                )
                                Onboarding.Step.DONE -> Detecting(colors)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    // Private mode can be chosen here, before anything goes online: the map under this
                    // screen uses no online tiles until the onboarding is closed (Onboarding.mapTiles).
                    val settings by vm.settings.collectAsStateWithLifecycle()
                    Panel {
                        Column(Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
                            PrivateModeSwitch(settings.privateMode) { vm.setPrivateMode(it) }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    // Skip is always there: no one is held on this screen, and a download already started
                    // goes on in the background (its own service) once the map is open.
                    SkipRow(colors, step) {
                        if (Onboarding.opensRegionList(step)) {
                            finish()
                            vm.show(Screen.PACKS)
                        } else {
                            finish()
                        }
                    }
                }
            }
        }
        // The app's short messages ("Location is off for Orbit…" after Allow location, "Connect to the
        // internet to download …" after Download) show on this page too: the map's message line is
        // under it, so without this those taps would seem to do nothing. At the top, clear of the buttons.
        val message by vm.message.collectAsStateWithLifecycle()
        message?.let { AlertChip(it, Modifier.align(Alignment.TopCenter).padding(start = 16.dp, end = 16.dp, top = 16.dp)) }
    }
}

@Composable
private fun OfferContent(offer: BannerOffer, onDownload: () -> Unit) {
    val colors = LocalOrbitColors.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        GlyphIcon(Glyph.PACKS, colors.accentInk, 24.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Your area", color = colors.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(offer.region.name, color = colors.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${formatBytes(offer.downloadBytes)} download · map, search and directions offline", color = colors.muted, fontSize = 13.sp)
        }
    }
    Spacer(Modifier.height(16.dp))
    PrimaryButton("Download ${offer.region.name}", Modifier.fillMaxWidth(), onClick = onDownload)
}

@Composable
private fun Downloading(colors: org.orbitmaps.app.ui.theme.OrbitColors, name: String?, fraction: Float?, status: DownloadStatus?, bytes: Long?) {
    Text(
        "Getting ${name ?: "your area"} ready",
        color = colors.text,
        fontSize = 18.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    Spacer(Modifier.height(12.dp))
    if (status == DownloadStatus.RUNNING && fraction != null) {
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth(), color = colors.accent, trackColor = colors.line)
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = colors.accent, trackColor = colors.line)
    }
    Spacer(Modifier.height(8.dp))
    val line = when (status) {
        DownloadStatus.RUNNING -> "${((fraction ?: 0f) * 100).toInt()} % of ${formatBytes(bytes ?: 0L)} · goes on if you leave this screen"
        DownloadStatus.WAITING_FOR_WIFI -> "Waiting for Wi-Fi"
        DownloadStatus.WAITING_FOR_NETWORK -> "Waiting for a connection"
        DownloadStatus.RETRYING -> "Connection problem · trying again"
        else -> "Starting…"
    }
    Text(line, color = colors.muted, fontSize = 14.sp)
}

@Composable
private fun Failed(colors: org.orbitmaps.app.ui.theme.OrbitColors, name: String, reason: String?, rechecking: Boolean, onRetry: () -> Unit) {
    Text(
        "$name is not ready yet",
        color = colors.text,
        fontSize = 18.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    Spacer(Modifier.height(6.dp))
    Text(failedDownloadText(reason), color = colors.muted, fontSize = 14.sp)
    Spacer(Modifier.height(16.dp))
    // Retry reads the region list again first (a few seconds at most): say so meanwhile.
    if (rechecking) CheckingLine(RegionListStatus.RETRY_CHECKING) else PrimaryButton("Retry", Modifier.fillMaxWidth(), onClick = onRetry)
}

@Composable
private fun ContinueContent(colors: org.orbitmaps.app.ui.theme.OrbitColors, name: String, onContinue: () -> Unit) {
    Text(
        "$name is not finished",
        color = colors.text,
        fontSize = 18.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    Spacer(Modifier.height(6.dp))
    Text("Its download stopped before every file was in. Continue it: only what is missing is fetched.", color = colors.muted, fontSize = 14.sp)
    Spacer(Modifier.height(16.dp))
    PrimaryButton("Continue $name", Modifier.fillMaxWidth(), onClick = onContinue)
}

@Composable
private fun Detecting(colors: org.orbitmaps.app.ui.theme.OrbitColors) {
    Text("Finding your area", color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    Spacer(Modifier.height(12.dp))
    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = colors.accent, trackColor = colors.line)
    Spacer(Modifier.height(8.dp))
    Text("Working out which region you are in, on your phone.", color = colors.muted, fontSize = 14.sp)
}

@Composable
private fun NeedLocation(colors: org.orbitmaps.app.ui.theme.OrbitColors, onAllow: () -> Unit) {
    Text("Where are you?", color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    Text("Allow location and Orbit offers the region you are in. GPS only, never shared.", color = colors.muted, fontSize = 14.sp)
    Spacer(Modifier.height(16.dp))
    PrimaryButton("Allow location", Modifier.fillMaxWidth(), onClick = onAllow)
}

@Composable
private fun ChooseArea(colors: org.orbitmaps.app.ui.theme.OrbitColors, timedOut: Boolean, onRetry: () -> Unit) {
    Text("Pick your area", color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    Spacer(Modifier.height(6.dp))
    val body = if (timedOut) {
        "Couldn't pinpoint your location. Choose your area from the list, or try again."
    } else {
        "Orbit could not tell which region you are in. Choose one from the list of regions."
    }
    Text(body, color = colors.muted, fontSize = 14.sp)
    if (timedOut) {
        Spacer(Modifier.height(16.dp))
        SecondaryButton("Try again", Modifier.fillMaxWidth(), onClick = onRetry)
    }
}

/** The secondary action under the card: skip into the map, or choose an area by hand. */
@Composable
private fun SkipRow(colors: org.orbitmaps.app.ui.theme.OrbitColors, step: Onboarding.Step, onClick: () -> Unit) {
    val label = when (step) {
        // No region to offer here: the only way on is to pick one from the list.
        Onboarding.Step.NEED_LOCATION, Onboarding.Step.CHOOSE_AREA -> "Choose an area"
        // The download failed or stopped half-way: another region instead, from the list.
        Onboarding.Step.FAILED, Onboarding.Step.CONTINUE -> "Choose another area"
        // A download is running in its own service: step into the map without waiting for it.
        Onboarding.Step.DOWNLOADING -> "Continue to the map"
        // Welcome, detecting or a region offered: the same "skip into the map" everywhere, so the
        // way past the onboarding never moves around.
        else -> "Skip for now"
    }
    SecondaryButton(label, Modifier.fillMaxWidth(), onClick = onClick)
}
