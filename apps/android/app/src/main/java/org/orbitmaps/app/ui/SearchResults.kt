package org.orbitmaps.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.OnlineSearchState
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.places.PlaceRole
import org.orbitmaps.app.places.PlacesData
import org.orbitmaps.app.places.SearchBoxInput
import org.orbitmaps.app.search.OnlineNearness
import org.orbitmaps.app.search.Photon
import org.orbitmaps.app.search.PlaceHit
import org.orbitmaps.app.search.PlaceIndex
import org.orbitmaps.app.search.categories.PlaceKindIcon
import org.orbitmaps.app.search.searchResultSubtitle
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The search results list: Amap-style rows under the search box. Each row
 * carries a leading category mark (the OSM kind drawn with the app's own
 * category glyphs, or a plain pin), the place name, a muted line of kind ·
 * context · distance, and — when the place is already Home, Work or starred —
 * the saved-role glyph on the right. A tap opens the place card flow, unchanged.
 *
 * Everything is drawn from data Orbit already holds (name, kind, straight-line
 * distance, saved state); offline, one static list, nothing animating. Online
 * hits (from the search server, only outside Private mode) are marked "Online"
 * in their line — the gate itself lives elsewhere and is untouched here.
 */
@Composable
fun SearchResults(
    results: List<PlaceHit>,
    saved: PlacesData,
    units: Units,
    onlineState: OnlineSearchState,
    query: String,
    onSearchOnline: () -> Unit,
    /** The online search server's host, named on the "Search online" row. */
    onlineHost: String? = null,
    onPick: (PlaceHit) -> Unit,
) {
    val colors = LocalOrbitColors.current
    val focus = LocalFocusManager.current
    Panel {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
            // Online matches far from the map centre (OnlineNearness) are not listed until asked for:
            // "Show results farther away (n)", then they come last, under their own heading.
            var showFar by remember(results) { mutableStateOf(false) }
            val visible = OnlineNearness.visible(results, showFar)
            if (visible.noneNear) FarHeading(OnlineNearness.NONE_NEAR, rule = false)
            visible.shown.forEachIndexed { i, hit ->
                if (i == visible.farFrom && i > 0) {
                    FarHeading(OnlineNearness.FAR)
                } else if (i > 0) {
                    RowDivider()
                }
                val distance = if (hit.distanceM.isFinite()) units.distance(hit.distanceM).toString() else null
                val kind = PlaceIndex.KIND_LABEL[hit.kind] ?: if (hit.online) Photon.label(hit.kind) else hit.kind
                val subtitle = searchResultSubtitle(hit.online, kind, hit.matchedName, hit.detail ?: hit.details?.address, distance)
                val savedRole = saved.savedAt(LngLat(hit.lon, hit.lat), hit.name)?.role
                SearchResultRow(
                    name = hit.name,
                    subtitle = subtitle,
                    kindForIcon = hit.kind,
                    savedRole = savedRole,
                    onClick = {
                        focus.clearFocus()
                        onPick(hit)
                    },
                )
            }
            if (visible.hiddenFar > 0) ShowFarRow(visible.hiddenFar, rule = visible.shown.isNotEmpty()) { showFar = true }
            // Offline hits are in; the online ones follow (or could not be fetched).
            val status = when (onlineState) {
                OnlineSearchState.SEARCHING -> "Searching online…"
                OnlineSearchState.FAILED -> "Online search could not be reached"
                else -> null
            }
            if (status != null) Text(status, color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
            SearchOnlineRow(onlineState, query, onlineHost, onSearchOnline)
        }
    }
}

@Composable
private fun SearchResultRow(
    name: String,
    subtitle: String,
    kindForIcon: String,
    savedRole: PlaceRole?,
    onClick: () -> Unit,
) {
    val c = LocalOrbitColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .minTouchHeight()
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LeadingDisc {
            val category = PlaceKindIcon.categoryOf(kindForIcon)
            if (category != null) {
                CategoryIcon(category, c.accentInk, 20.dp)
            } else {
                PlaceGlyphIcon(PlaceGlyph.PIN, c.accentInk, 18.dp)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            // Primary text is the place name, nothing else: the e2e taps results by this exact text.
            Text(name, color = c.text, fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) {
                Text(subtitle, color = c.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (savedRole != null) {
            Spacer(Modifier.width(10.dp))
            SavedRoleMark(savedRole)
        }
    }
}

/** The small saved-role glyph on the right of a result that is already Home, Work or starred. */
@Composable
private fun SavedRoleMark(role: PlaceRole) {
    val c = LocalOrbitColors.current
    val label = when (role) {
        PlaceRole.HOME -> "Saved as Home"
        PlaceRole.WORK -> "Saved as Work"
        PlaceRole.STARRED -> "Saved"
    }
    Box(
        Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(c.accent.copy(alpha = 0.16f))
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        PlaceGlyphIcon(role.glyph, c.accentInk, 16.dp)
    }
}

/**
 * "Show results farther away (3)": lists the online matches more than 150 km from the map, which
 * stay hidden until asked for, so a far match is never taken for one nearby.
 */
@Composable
private fun ShowFarRow(count: Int, rule: Boolean, onClick: () -> Unit) {
    val c = LocalOrbitColors.current
    val description = OnlineNearness.revealDescription(count)
    Column(Modifier.fillMaxWidth()) {
        if (rule) Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = "Show them", role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description }
                .minTouchHeight()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(OnlineNearness.revealLabel(count), color = c.accentInk, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** "Far away" over the online matches far from the map centre, or "No matches nearby online" when only those were found. */
@Composable
private fun FarHeading(text: String, rule: Boolean = true) {
    val c = LocalOrbitColors.current
    Column(Modifier.fillMaxWidth()) {
        if (rule) Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        Text(
            text,
            color = c.muted,
            fontSize = 13.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 2.dp).semantics { heading() },
        )
    }
}

/** A faint inset divider between result rows (kept clear of the leading tinted disc). */
@Composable
private fun RowDivider() {
    val c = LocalOrbitColors.current
    Box(Modifier.fillMaxWidth().padding(start = 64.dp).height(1.dp).background(c.line))
}

/**
 * Inside a downloaded region search stays on the phone; this row sends the
 * query to the online search server once, when tapped (also "try again" after
 * a failure). Nothing in Private mode or with no search server — the single
 * online-search gate lives in the view model and is untouched here.
 */
@Composable
fun SearchOnlineRow(state: OnlineSearchState, query: String, host: String?, onClick: () -> Unit) {
    if (state != OnlineSearchState.OFFERED && state != OnlineSearchState.FAILED) return
    val colors = LocalOrbitColors.current
    val label = if (state == OnlineSearchState.FAILED) "Try online search again" else "Search online for “${query.trim()}”"
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Send this search to the online search server", role = Role.Button, onClick = onClick)
            .minTouchHeight()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = colors.accentInk, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            // Said on the row itself, not only to TalkBack: the words leave the phone.
            Text(SearchOnlineText.disclosure(host), color = colors.muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The privacy line under "Search online"; pure, so it is unit-tested (SearchOnlineTextTest). */
object SearchOnlineText {
    /** The host of the search server [url] (null when it has none). */
    fun host(url: String?): String? =
        url?.let { runCatching { java.net.URI(it.trim()).host }.getOrNull() }?.removePrefix("www.")?.takeIf { it.isNotBlank() }

    fun disclosure(host: String?): String =
        "Sends what you typed and the map's rough area (to about 1 km) to " + (host ?: "the online search server")
}

/**
 * Whether an empty result list says "No matches" for [query]: only once the phone has answered it
 * (not while [searching], when the first search in a big region still waits for its index), and
 * only where something was searched (a downloaded region, or the online search was involved).
 */
internal fun noMatchesShown(query: String, searching: Boolean, hasRegion: Boolean, onlineState: OnlineSearchState): Boolean =
    !searching && query.length >= 2 && (hasRegion || onlineState != OnlineSearchState.OFF)

/** The line under "No matches": why a typed link cannot be read, else where else to look. */
internal fun noResultsHint(query: String, hasRegion: Boolean): String? =
    SearchBoxInput.note(query) ?: if (hasRegion) NO_RESULTS_HINT else null

/** Under "No matches offline": the category chips are hidden while a query is typed, so they are named as such. */
internal const val NO_RESULTS_HINT = "Try another spelling or a nearby street or landmark, or clear the search to browse categories."

/**
 * The honest empty state when a query matched nothing in the downloaded
 * region: it says so plainly (offline-first), suggests another spelling or a
 * nearby street or landmark, says why a typed link cannot be read, and keeps the one-tap "search online" offer when the gate
 * allows it (unchanged).
 */
@Composable
fun NoSearchResults(onlineState: OnlineSearchState, hasRegion: Boolean, query: String, onSearchOnline: () -> Unit, onlineHost: String? = null) {
    val colors = LocalOrbitColors.current
    val headline = when (onlineState) {
        OnlineSearchState.SEARCHING -> if (hasRegion) "No matches offline — searching online…" else "Searching online…"
        OnlineSearchState.FAILED -> if (hasRegion) "No matches offline. Online search could not be reached." else "Online search could not be reached."
        OnlineSearchState.DONE -> "No matches"
        OnlineSearchState.OFF, OnlineSearchState.OFFERED -> if (hasRegion) "No matches offline" else "No matches"
    }
    Panel {
        Column(Modifier.padding(vertical = 4.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LeadingDisc {
                    GlyphIcon(Glyph.SEARCH, colors.accentInk, 20.dp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(headline, color = colors.text, fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                    // A typed link Orbit cannot read says why; otherwise a hint that fits what is on screen
                    // (the category chips only show with the search box empty).
                    val hint = remember(query, hasRegion) { noResultsHint(query, hasRegion) }
                    if (hint != null) {
                        Text(hint, color = colors.muted, fontSize = 13.sp)
                    }
                }
            }
            SearchOnlineRow(onlineState, query, onlineHost, onSearchOnline)
        }
    }
}
