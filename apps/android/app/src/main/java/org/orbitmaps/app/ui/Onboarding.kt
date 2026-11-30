package org.orbitmaps.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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

        /** The offered region finished downloading: the onboarding is done. */
        DONE,
    }

    /**
     * Which step shows, first match wins:
     * - [DONE] once the region the user chose to download is on the phone,
     * - [DOWNLOADING] while that region is being fetched (or queued/checked),
     * - [OFFER] when a region was detected for the position and nothing is
     *   downloading yet,
     * - [DETECTING] while location is allowed and a fix is still awaited,
     * - [NEED_LOCATION] when location is not allowed (so no fix can arrive),
     * - [CHOOSE_AREA] when a fix arrived but no region covers it.
     *
     * [installedHere] and [downloading] are about the region the user tapped
     * Download on (the onboarding remembers its id); [offer] is whether the
     * current position resolves to a downloadable region at all.
     */
    fun step(
        hasPermission: Boolean,
        haveFix: Boolean,
        offer: Boolean,
        downloading: Boolean,
        installedHere: Boolean,
    ): Step = when {
        installedHere -> Step.DONE
        downloading -> Step.DOWNLOADING
        offer -> Step.OFFER
        hasPermission && !haveFix -> Step.DETECTING
        !hasPermission -> Step.NEED_LOCATION
        else -> Step.CHOOSE_AREA
    }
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
    val busy = remember(jobs, checking, packs.incomplete) {
        RegionBanner.busy(jobs.values, checking, packs.incomplete.map { it.pack.id })
    }
    val locator = remember(regions, borders) { regions?.let { RegionLocator(it, borders) } ?: RegionLocator.EMPTY }

    // Resolve the position to a region off the main thread, only when the inputs change.
    val offer by produceState<BannerOffer?>(null, fix, locator, installed, busy) {
        val here = fix
        value = if (here == null) null else withContext(Dispatchers.Default) {
            RegionBanner.offerAt(here, locator, installed, busy, emptySet())
        }
    }

    val installedHere = targetId != null && targetId in installedIds
    val downloading = targetId != null && targetId in busy
    val step = Onboarding.step(
        hasPermission = hasPermission,
        haveFix = fix != null,
        offer = offer != null,
        downloading = downloading,
        installedHere = installedHere,
    )

    // The region finished downloading: into the map (its tiles, search and directions are now local).
    LaunchedEffect(step) { if (step == Onboarding.Step.DONE) finish() }

    // The screen's content swaps without a tap once a fix arrives or a download lands; UiAutomation
    // clients get no Compose event for that, so tell them (ReportContentChange).
    ReportContentChange(listOf(step, offer?.region?.id, targetId))

    val progress = targetId?.let { id -> jobs.values.firstOrNull { it.region.id == id } }

    Column(
        Modifier
            .fillMaxSize()
            .pageRoot("Welcome to Orbit")
            .background(colors.panelSolid)
            .systemBarsPadding()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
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
                            Onboarding.Step.NEED_LOCATION -> NeedLocation(colors, onAllow = onRequestLocation)
                            Onboarding.Step.CHOOSE_AREA -> ChooseArea(colors)
                            Onboarding.Step.DONE -> Detecting(colors)
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                // Skip is always there: no one is held on this screen, and a download already started
                // goes on in the background (its own service) once the map is open.
                SkipRow(colors, step) {
                    if (step == Onboarding.Step.NEED_LOCATION || step == Onboarding.Step.CHOOSE_AREA) {
                        finish()
                        vm.show(Screen.PACKS)
                    } else {
                        finish()
                    }
                }
            }
        }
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
            Text("${formatBytes(offer.downloadBytes)} · map, search and directions offline", color = colors.muted, fontSize = 13.sp)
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
private fun ChooseArea(colors: org.orbitmaps.app.ui.theme.OrbitColors) {
    Text("Pick your area", color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    Text("Orbit could not tell which region you are in. Choose one from the list of regions.", color = colors.muted, fontSize = 14.sp)
}

/** The secondary action under the card: skip into the map, or choose an area by hand. */
@Composable
private fun SkipRow(colors: org.orbitmaps.app.ui.theme.OrbitColors, step: Onboarding.Step, onClick: () -> Unit) {
    val label = when (step) {
        // No region to offer here: the only way on is to pick one from the list.
        Onboarding.Step.NEED_LOCATION, Onboarding.Step.CHOOSE_AREA -> "Choose an area"
        // A download is running in its own service: step into the map without waiting for it.
        Onboarding.Step.DOWNLOADING -> "Continue to the map"
        // Welcome, detecting or a region offered: the same "skip into the map" everywhere, so the
        // way past the onboarding never moves around.
        else -> "Skip for now"
    }
    SecondaryButton(label, Modifier.fillMaxWidth(), onClick = onClick)
}
