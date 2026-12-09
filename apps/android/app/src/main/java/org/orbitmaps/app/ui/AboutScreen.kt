package org.orbitmaps.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.BuildConfig
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.R
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.transit.TransitPacks
import org.orbitmaps.app.ui.about.Credit
import org.orbitmaps.app.ui.about.DataCredits
import org.orbitmaps.app.ui.about.Dependency
import org.orbitmaps.app.ui.about.DependencyList
import org.orbitmaps.app.ui.about.LicenseTexts
import org.orbitmaps.app.ui.about.TransitCredits
import org.orbitmaps.app.ui.about.TransitMeta
import org.orbitmaps.app.ui.about.versionLine
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import java.io.File

private const val REPO = "https://github.com/namanwtf/orbit"
private const val CHARTER = "$REPO/blob/HEAD/docs/privacy-charter.md"
private const val ISSUES = "$REPO/issues"

/**
 * About Orbit: version, mission, privacy summary, where to report problems,
 * and every attribution and licence the app must show — map data, transit
 * feeds of the installed regions, guidance rules, Orbit's own licence and the
 * generated list of open-source components in this build
 * (assets/licenses/dependencies.json, tools/licenses).
 *
 * Opened from Settings. Reads only local files: the bundled assets and the
 * metadata of installed timetable files. Links open in the browser the user
 * picks; the page itself makes no network request.
 */
@Composable
fun AboutScreen(vm: AppViewModel, onBack: () -> Unit) {
    val colors = LocalOrbitColors.current
    val context = LocalContext.current
    val packs by vm.packs.collectAsStateWithLifecycle()
    var reading by rememberSaveable { mutableStateOf<String?>(null) }
    val expanded = rememberSaveable(saver = expandedSaver(), init = { mutableStateListOf<String>() })
    // Hoisted above the licence page so that coming back from a licence text keeps the place in the list.
    val listState = rememberLazyListState()

    BackHandler { if (reading != null) reading = null else onBack() }

    // Null while the asset is read; DependencyList.EMPTY when the build has no list.
    val deps by produceState<DependencyList?>(null) { value = withContext(Dispatchers.IO) { loadDependencies(context) } }
    val transit by produceState<List<TransitCredits>?>(null, packs.installed) {
        value = withContext(Dispatchers.IO) { loadTransitCredits(context, packs.installed) }
    }

    reading?.let { id ->
        LicensePage(id, notices = deps?.underLicense(id).orEmpty(), onBack = { reading = null })
        return
    }

    Column(Modifier.fillMaxSize().pageRoot("About Orbit").background(colors.panelSolid).systemBarsPadding()) {
        TopBar("About Orbit", onBack = onBack)
        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
        ) {
            item {
                Text("Orbit", color = colors.text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text("Version ${versionLine(BuildConfig.VERSION_NAME, deps?.commit.orEmpty())}", color = colors.muted, fontSize = 14.sp)
                Spacer(Modifier.height(12.dp))
                Body(
                    "A private, light, battery-friendly maps and navigation app for the whole world, built only on " +
                        "open data. Once a region is downloaded, the map, search, routing and spoken guidance run on " +
                        "your phone with no network, and every server Orbit can talk to can be replaced by one you " +
                        "host yourself.",
                )
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(OrbitRadii.panel))
                        .background(colors.inset)
                        .border(1.dp, colors.glassEdge, RoundedCornerShape(OrbitRadii.panel))
                        .padding(14.dp),
                ) {
                    Column {
                        Text("No account, no ads, no trackers.", color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "No analytics, no crash reports, no Play Services, and your trips are never " +
                                "uploaded. Outside downloaded regions the world map, search and directions come from " +
                                "open servers, which see the map area or the places you ask for. Private mode in " +
                                "Settings turns every online feature off." +
                                // Builds with the updater: the update check is one more online feature (Settings › Updates).
                                if (BuildConfig.UPDATER) " Orbit also looks for a new version once a day (Settings › Updates)." else "",
                            color = colors.muted,
                            fontSize = 13.sp,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                LinkRow("Source code", REPO, context)
                LinkRow("Privacy charter", CHARTER, context)
                LinkRow("Report a problem", ISSUES, context)
                Hint(
                    "Orbit sends no crash reports, so please mention the version above, the region and what you did. " +
                        "Report security or privacy problems privately through the repository's Security tab, not " +
                        "in a public issue.",
                )
            }

            sectionTitle("Map data")
            item {
                Text(DataCredits.MAP_NOTE, color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Body(DataCredits.ODBL_PACKS)
            }
            items(DataCredits.map, key = { "map:" + it.title }) { CreditCard(it, context) { id -> reading = id } }

            sectionTitle("Public transport")
            item { TransitSection(transit, context) }

            sectionTitle("Guidance rules")
            items(DataCredits.rules, key = { "rule:" + it.title }) { CreditCard(it, context) { id -> reading = id } }

            sectionTitle("Orbit's licence")
            item {
                Body(
                    "Orbit is free and open-source software under the Apache License 2.0: you may use, study, " +
                        "share and change it. The licence applies to the app's code, the shared libraries in " +
                        "packages/ and the pack builder; the map data keeps its own licence (above).",
                )
                Chip("Read the Apache License 2.0") { reading = LicenseTexts.ORBIT }
            }

            sectionTitle("Open-source software")
            item(key = "deps:summary") {
                val list = deps
                when {
                    list == null -> Hint("Reading the component list…")
                    list.dependencies.isEmpty() -> Body("The component list could not be read from this build.")
                    else -> Body(
                        "${list.dependencies.size} components are built into this app, listed from the build itself " +
                            "with the licence each one declares and its copyright notice. Tap a licence to see its " +
                            "components; its page shows the notices with the licence text.",
                    )
                }
            }
            for ((id, group) in deps?.byLicense().orEmpty()) {
                val open = id in expanded
                item(key = "lic:$id") {
                    LicenseGroupHeader(id, group.size, open, onToggle = { if (open) expanded.remove(id) else expanded.add(id) }) {
                        reading = id
                    }
                }
                if (open) items(group, key = { "dep:$id:" + it.coordinates }) { DependencyRow(it, context) }
            }
            item {
                Spacer(Modifier.height(8.dp))
                Hint(
                    "MapLibre Native, Ferrostar and Valhalla ship compiled native code that includes third-party " +
                        "parts under their own permissive licences; each project lists them in its source " +
                        "repository (github.com/maplibre/maplibre-native, github.com/stadiamaps/ferrostar, " +
                        "github.com/valhalla/valhalla, github.com/Rallista/valhalla-mobile).",
                )
            }
        }
    }
}

// The shared SectionLabel's type and accent, kept flush with the page's body text (its own
// internal padding would indent it past the full-bleed prose here).
private fun LazyListScope.sectionTitle(title: String) {
    item(key = "section:$title") {
        val colors = LocalOrbitColors.current
        Spacer(Modifier.height(22.dp))
        Text(
            title.uppercase(),
            color = colors.accentInk,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun Body(text: String) {
    val colors = LocalOrbitColors.current
    Text(text, color = colors.text, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(vertical = 2.dp))
}

@Composable
private fun Hint(text: String) {
    val colors = LocalOrbitColors.current
    Text(text, color = colors.muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(vertical = 4.dp))
}

/** A label and its address as plain text; a tap opens it in the browser the user picks. */
@Composable
private fun LinkRow(label: String, url: String, context: Context) {
    val colors = LocalOrbitColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = "Open in browser") { openLink(context, url) }
            .padding(vertical = 8.dp),
    ) {
        Text(label, color = colors.text, fontSize = 16.sp)
        Text(url.removePrefix("https://"), color = colors.accentInk, fontSize = 13.sp)
    }
}

@Composable
private fun Chip(text: String, onClick: () -> Unit) {
    val colors = LocalOrbitColors.current
    Box(
        Modifier
            .padding(vertical = 6.dp)
            .clip(RoundedCornerShape(OrbitRadii.pill))
            .background(colors.inset)
            .border(1.dp, colors.glassEdge, RoundedCornerShape(OrbitRadii.pill))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) { Text(text, color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
}

@Composable
private fun CreditCard(c: Credit, context: Context, onRead: (String) -> Unit) {
    val colors = LocalOrbitColors.current
    Column(
        Modifier
            .padding(vertical = 5.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(OrbitRadii.control))
            .background(colors.inset)
            .border(1.dp, colors.glassEdge, RoundedCornerShape(OrbitRadii.control))
            .padding(14.dp),
    ) {
        Text(c.title, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(c.notice, color = colors.text, fontSize = 14.sp)
        Text(c.license, color = colors.muted, fontSize = 13.sp)
        Spacer(Modifier.height(4.dp))
        Text(c.usedFor, color = colors.muted, fontSize = 13.sp, lineHeight = 18.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            c.licenseId?.let { id -> LicenseTexts[id]?.let { Chip("Read licence") { onRead(id) } } }
            if (c.licenseId == null || LicenseTexts[c.licenseId] == null) c.licenseUrl?.let { url -> Chip("Licence") { openLink(context, url) } }
            Chip(c.url.removePrefix("https://").removePrefix("www.").substringBefore('/').ifBlank { "Website" }) { openLink(context, c.url) }
        }
    }
}

@Composable
private fun TransitSection(credits: List<TransitCredits>?, context: Context) {
    val colors = LocalOrbitColors.current
    when {
        credits == null -> Hint("Reading installed timetables…")
        credits.isEmpty() -> Body(
            "Timetables come from open GTFS feeds published by transport agencies and communities. No region on " +
                "this phone has timetables installed yet; once you download them for a region, each feed's " +
                "publisher and licence are listed here.",
        )
        else -> Column {
            Body("Timetables on this phone come from these open GTFS feeds:")
            for (r in credits) {
                Spacer(Modifier.height(6.dp))
                Text(r.regionName, color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                if (r.validFrom.isNotBlank()) Hint("Service days ${r.validFrom} to ${r.validUntil}")
                if (r.feeds.isEmpty()) Hint("The timetable file names no feeds.")
                for (f in r.feeds) {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        Text(f.attribution, color = colors.text, fontSize = 14.sp)
                        if (f.publisher.isNotBlank() && f.publisher != f.attribution) Hint("Published by ${f.publisher}")
                        Hint(if (f.license.isNotBlank()) "Licence: ${f.license}" else "Licence: not stated in the feed list")
                        if (f.adapted) Hint(stringResource(R.string.transit_feed_adapted))
                        if (f.url.isNotBlank()) {
                            Text(
                                f.url.removePrefix("https://"),
                                color = colors.accentInk,
                                fontSize = 13.sp,
                                modifier = Modifier.clickable(role = Role.Button) { openLink(context, f.url) }.minTouchHeight().wrapContentHeight(Alignment.CenterVertically),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LicenseGroupHeader(id: String, count: Int, open: Boolean, onToggle: () -> Unit, onRead: () -> Unit) {
    val colors = LocalOrbitColors.current
    val text = LicenseTexts[id]
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .clip(RoundedCornerShape(OrbitRadii.control))
            .background(colors.inset)
            .border(1.dp, colors.glassEdge, RoundedCornerShape(OrbitRadii.control))
            .clickable(role = Role.Button, onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .semantics { contentDescription = "${text?.title ?: id}, $count components, " + if (open) "shown" else "hidden" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                if (id == DependencyList.UNRECOGNISED) "Licence not recognised" else text?.title ?: id,
                color = if (id == DependencyList.UNRECOGNISED) colors.dangerInk else colors.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text("$count component" + if (count == 1) "" else "s", color = colors.muted, fontSize = 13.sp)
        }
        if (text != null) {
            Text(
                "Read",
                color = colors.accentInk,
                fontSize = 14.sp,
                modifier = Modifier.minTouchSize().clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onRead).wrapContentSize(Alignment.Center).padding(8.dp),
            )
        }
        Text(if (open) "Hide" else "Show", color = colors.accentInk, fontSize = 14.sp, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun DependencyRow(d: Dependency, context: Context) {
    val colors = LocalOrbitColors.current
    val url = d.url
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (url != null) Modifier.clickable(onClickLabel = "Open project page") { openLink(context, url) } else Modifier)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(d.displayName + if (d.orbit) " (part of Orbit)" else "", color = colors.text, fontSize = 14.sp)
        Text(d.coordinates, color = colors.muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        for (line in d.copyright) Text(line, color = colors.muted, fontSize = 12.sp)
        if (d.spdx != null && " OR " in d.spdx) {
            Text("${LicenseTexts.label(d.spdx)}; used under ${LicenseTexts.label(d.use.firstOrNull())}", color = colors.muted, fontSize = 12.sp)
        }
    }
}

/**
 * One licence's full text, split into paragraphs so long texts scroll smoothly.
 * For licences whose terms ask for it ([LicenseText.listsNotices]: MIT, BSD,
 * ISC, GPL), the copyright notice of each component used under it comes first,
 * so the notices and the licence terms are shown together.
 */
@Composable
private fun LicensePage(id: String, notices: List<Dependency>, onBack: () -> Unit) {
    val colors = LocalOrbitColors.current
    val context = LocalContext.current
    val license = LicenseTexts[id]
    val paragraphs by produceState<List<String>?>(null, id) {
        value = withContext(Dispatchers.IO) {
            license?.let { l ->
                runCatching { context.assets.open(l.asset).bufferedReader().use { it.readText() } }.getOrNull()
                    ?.split(Regex("\n\\s*\n"))?.map { it.trim() }?.filter { it.isNotEmpty() }
            }.orEmpty()
        }
    }
    Column(Modifier.fillMaxSize().pageRoot(license?.title ?: id).background(colors.panelSolid).systemBarsPadding()) {
        TopBar(license?.title ?: id, onBack = onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp)) {
            val preamble = license?.preamble.orEmpty()
            if (preamble.isNotBlank()) {
                item { Text(preamble, color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 10.dp)) }
            }
            val shown = if (license?.listsNotices == true) notices.filter { it.copyright.isNotEmpty() } else emptyList()
            if (shown.isNotEmpty()) {
                item {
                    Text(
                        "Copyright notices",
                        color = colors.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.semantics { heading() },
                    )
                    Hint("These components are used under the licence below. Each notice is as the component's own files or published metadata state it.")
                }
                items(shown, key = { "notice:" + it.coordinates }) { d ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                        Text(d.displayName, color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        for (line in d.copyright) Text(line, color = colors.text, fontSize = 13.sp, lineHeight = 18.sp)
                        Text(d.coordinates, color = colors.muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    }
                }
                item {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Licence terms",
                        color = colors.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.semantics { heading() },
                    )
                }
            }
            val p = paragraphs
            when {
                p == null -> item { Hint("Loading…") }
                p.isEmpty() -> item { Hint("The licence text is missing from this build.") }
                else -> items(p) { para ->
                    Text(para, color = colors.text, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(vertical = 5.dp))
                }
            }
        }
    }
}

private fun expandedSaver() = androidx.compose.runtime.saveable.listSaver<MutableList<String>, String>(
    save = { it.toList() },
    restore = { mutableStateListOf<String>().apply { addAll(it) } },
)

private fun loadDependencies(context: Context): DependencyList = runCatching {
    context.assets.open(DependencyList.ASSET).bufferedReader().use { DependencyList.parse(it.readText()) }
}.getOrDefault(DependencyList.EMPTY)

/** Feed credits of the installed regions' timetable files (only their metadata section is read). */
private fun loadTransitCredits(context: Context, installed: List<InstalledRegion>): List<TransitCredits> {
    val app = context.applicationContext as OrbitApp
    // Same location AppViewModel gives its TransitPacks.
    val packs = TransitPacks(File(app.filesDir, "transit"), app.http)
    return installed.mapNotNull { region ->
        val file = packs.installed(region.pack.id, region.dir) ?: return@mapNotNull null
        runCatching { TransitMeta.credits(region.pack.name, TransitMeta.read(file)) }.getOrNull()
    }
}

private fun openLink(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        .addCategory(Intent.CATEGORY_BROWSABLE)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No app on this phone opens web links. The address: $url", Toast.LENGTH_LONG).show()
    }
}
