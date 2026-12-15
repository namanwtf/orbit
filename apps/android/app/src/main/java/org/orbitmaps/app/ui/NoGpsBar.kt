package org.orbitmaps.app.ui

import android.os.SystemClock
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.location.GpsRequests
import org.orbitmaps.app.location.GpsStatusLine
import org.orbitmaps.app.location.NetworkFix
import org.orbitmaps.app.location.NoGpsBar
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import org.orbitmaps.app.ui.theme.OrbitSprings

/**
 * The words of the "No GPS yet" bar and its setting (pure, unit-tested): what the bar says while the GPS
 * has no fix ([NoGpsBar]), the age of the position shown, and the note behind its (i).
 */
object NoGpsText {
    const val TITLE = "No GPS yet"
    const val ONCE = "Once"
    const val ALWAYS = "Always"
    const val ASKING = "Asking the network…"
    const val AUTO = "network on"
    const val ROUGH_SUB = "GPS still searching"

    /** The (i) toggle and ×, for TalkBack and the tests. */
    const val SHOW_NOTE = "Show what Once and Always do"
    const val HIDE_NOTE = "Hide the note"
    const val CLOSE = "Hide the No GPS bar"

    /** A tap on the rough-position label shows or hides the GPS status line (location/GpsStatusLine). */
    const val SHOW_STATUS = "Show what the GPS is doing"
    const val HIDE_STATUS = "Hide what the GPS is doing"

    /** What the waiting-for-GPS message said, now behind the (i). */
    const val WAITING = "Waiting for GPS: indoors or on a train it may take a while; near a window or outside it is quicker."

    /** What Always does, behind the (i) with [NetworkFix.NOTE]. */
    const val ALWAYS_NOTE = "Always asks it by itself while GPS has no fix, at most once a minute and only with Orbit open on the map. Turn it off in Settings › Privacy."

    /** The note behind the (i): why there is no position, what Once and Always do, and who goes online. */
    const val NOTE = "$WAITING ${NetworkFix.NOTE} $ALWAYS_NOTE"

    /** The setting (Settings › Privacy) and its lines. */
    const val SETTING = "${NetworkFix.ACTION} when there is no GPS"
    const val SETTING_HINT = "Only while GPS has no fix on the map, at most once a minute."
    const val SETTING_MORE = "Orbit sends nothing itself; the phone's location service may look up nearby Wi-Fi and cell towers online. " +
        "Used only while Orbit is open on the map and GPS has no fix, never while navigating; GPS takes over as soon as it has one. " +
        "Always on the No GPS yet bar turns this on."
    const val SETTING_PRIVATE = "Off in Private mode."

    /** "1 min old", "2 h old", "3 days old"; null under a minute. */
    fun age(ageMs: Long): String? {
        val min = ageMs.coerceAtLeast(0L) / 60_000L
        return when {
            min < 1 -> null
            min < 60 -> "$min min old"
            min < 24 * 60 -> "${min / 60} h old"
            min < 2 * 24 * 60 -> "1 day old"
            else -> "${min / (24 * 60)} days old"
        }
    }

    /** How long from an age of [ageMs] until [age] reads differently: the next whole minute (the check to schedule while shown). */
    fun msUntilNextMinute(ageMs: Long): Long = 60_000L - Math.floorMod(ageMs, 60_000L)

    /** The line under the title: the position's age, and "network on" with Always on; null for none. */
    fun subline(bar: NoGpsBar, ageMs: Long?): String? {
        val age = ageMs?.let(::age)
        return when (bar) {
            is NoGpsBar.Asking -> ASKING
            is NoGpsBar.Auto -> listOfNotNull(age, AUTO).joinToString(" · ")
            is NoGpsBar.Offer -> age
            else -> null
        }
    }

    /** "Rough position ±150 m · network"; [accuracy] as shown ("150 m", "500 ft"), null when the fix has none. */
    fun rough(accuracy: String?): String = if (accuracy != null) "Rough position ±$accuracy · network" else "Rough position · network"
}

/**
 * The slim bar at the bottom left of the browse map, beside "Show my position", while the GPS has no fix
 * (location/NetworkAuto): "No GPS yet" with the position's age, **Once** (one network position, as the
 * old "Use Wi-Fi & mobile network") and **Always** (the setting on), an (i) that opens the note above
 * the row, and × (hidden until the next old position). While a network position is shown it is a
 * quiet label: "Rough position ±150 m · network", "GPS still searching". A solid panel like the trip bar,
 * day and night; a polite live region, so TalkBack reads each change once.
 */
@Composable
fun NoGpsBarHost(vm: AppViewModel, modifier: Modifier = Modifier) {
    val bar by vm.networkAuto.bar.collectAsStateWithLifecycle()
    val units by vm.units.collectAsStateWithLifecycle()
    // The last bar shown, so it keeps drawing while it fades away.
    val last = remember { mutableStateOf<NoGpsBar?>(null) }
    if (bar != NoGpsBar.Hidden) last.value = bar
    MotionVisibility(
        visible = bar != NoGpsBar.Hidden,
        enter = fadeIn(OrbitSprings.effects()) + expandVertically(OrbitSprings.spatial(), expandFrom = Alignment.Bottom),
        exit = fadeOut(OrbitSprings.fastEffects()) + shrinkVertically(OrbitSprings.spatial(), shrinkTowards = Alignment.Bottom),
        modifier = modifier,
    ) {
        last.value?.let { shown ->
            NoGpsBarContent(
                shown,
                accuracyText = { units.distance(it.toDouble()).toString() },
                onOnce = vm::useNetworkFix,
                onAlways = vm::useNetworkAlways,
                onClose = vm.networkAuto::dismiss,
                status = { GpsStatusText(vm) },
            )
        }
    }
}

@Composable
private fun NoGpsBarContent(
    bar: NoGpsBar,
    accuracyText: (Float) -> String,
    onOnce: () -> Unit,
    onAlways: () -> Unit,
    onClose: () -> Unit,
    status: @Composable () -> Unit,
) {
    val c = LocalOrbitColors.current
    val shape = RoundedCornerShape(26.dp)
    var noteOpen by rememberSaveable { mutableStateOf(false) }
    // An almost opaque fill, not glass over the map: at night busy labels under a see-through bar made its text hard to read.
    Frosted(Modifier.fillMaxWidth(), shape, tint = c.glassSolid.copy(alpha = maxOf(c.glassSolid.alpha, 0.97f))) {
        Column(Modifier.fillMaxWidth()) {
            if (bar is NoGpsBar.Rough) {
                // A tap shows what the GPS is doing under the label (the same line as in the note).
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button, onClickLabel = if (noteOpen) NoGpsText.HIDE_STATUS else NoGpsText.SHOW_STATUS) { noteOpen = !noteOpen }
                        .heightIn(min = 52.dp)
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                        Text(NoGpsText.rough(bar.accuracyM?.let(accuracyText)), color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(NoGpsText.ROUGH_SUB, color = c.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (noteOpen) Box(Modifier.padding(top = 4.dp)) { status() }
                }
            } else {
                NoGpsRow(bar, noteOpen, onNote = { noteOpen = !noteOpen }, onOnce, onAlways, onClose, status)
            }
        }
    }
}

/** The bar while there is no network position: the grey dot, "No GPS yet" and its age with the (i), Once and Always, ×; the note above when open. */
@Composable
private fun NoGpsRow(
    bar: NoGpsBar,
    noteOpen: Boolean,
    onNote: () -> Unit,
    onOnce: () -> Unit,
    onAlways: () -> Unit,
    onClose: () -> Unit,
    status: @Composable () -> Unit,
) {
    val c = LocalOrbitColors.current
    Column(Modifier.fillMaxWidth()) {
        if (noteOpen) {
            // What the GPS is doing first (location/GpsStatusLine), then why there is no position and what Once and Always do.
            Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) { status() }
            Text(NoGpsText.NOTE, color = c.muted, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp))
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 12.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            // The old-position dot's grey: no GPS.
            Box(Modifier.size(8.dp).clip(CircleShape).background(c.muted))
            Spacer(Modifier.width(6.dp))
            val since = when (bar) {
                is NoGpsBar.Offer -> bar.sinceMs
                is NoGpsBar.Asking -> bar.sinceMs
                is NoGpsBar.Auto -> bar.sinceMs
                else -> null
            }
            val sub = NoGpsText.subline(bar, since?.let { ageNow(it) })
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClickLabel = if (noteOpen) NoGpsText.HIDE_NOTE else NoGpsText.SHOW_NOTE, onClick = onNote)
                    .minTouchHeight()
                    .padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                // Read once by TalkBack when the bar comes (not at each minute of the age under it).
                Row(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
                    Text(NoGpsText.TITLE, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(3.dp))
                    GlyphIcon(Glyph.INFO, if (noteOpen) c.accentInk else c.muted, 14.dp)
                }
                if (sub != null) Text(sub, color = c.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (bar is NoGpsBar.Offer) {
                Spacer(Modifier.width(6.dp))
                BarButton(NoGpsText.ONCE, filled = false, onClick = onOnce)
                Spacer(Modifier.width(4.dp))
                BarButton(NoGpsText.ALWAYS, filled = true, onClick = onAlways)
            }
            Box(
                Modifier
                    .width(30.dp)
                    .minTouchHeight()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onClose)
                    .semantics { contentDescription = NoGpsText.CLOSE },
                contentAlignment = Alignment.Center,
            ) { GlyphIcon(Glyph.CLOSE, c.muted, 16.dp) }
        }
    }
}

/**
 * The GPS status line (location/GpsStatusLine): "GPS: searching 3 min · no GPS fix since Orbit opened ·
 * 9 satellites seen, 0 used · strongest 22 dB-Hz". The satellite status (location/SatelliteFeed) is
 * listened to only while this is on screen and Orbit is started; it adds no GPS request. The words are
 * read again with each satellite status and at the next whole minute, no timer that ticks.
 */
@Composable
private fun GpsStatusText(vm: AppViewModel) {
    val c = LocalOrbitColors.current
    val feed = vm.satellites
    val snapshot by remember(feed) { feed.details() }.collectAsStateWithLifecycle(initialValue = remember(feed) { feed.latest() })
    val on by vm.gpsEnabled.collectAsStateWithLifecycle()
    val now by remember(vm) {
        flow {
            while (true) {
                vm.refreshGpsEnabled()
                val t = SystemClock.elapsedRealtime()
                emit(t)
                val counts = GpsRequests.counts()
                delay(GpsStatusLine.msUntilNextChange(counts.activeSinceMs, counts.lastFixAtMs, t) ?: 60_000L)
            }
        }
    }.collectAsStateWithLifecycle(initialValue = SystemClock.elapsedRealtime())
    // Read with each satellite status and each minute: the request's start and the last fix live outside Compose.
    val counts = remember(now, snapshot, on) { GpsRequests.counts() }
    val line = GpsStatusLine.text(on, counts.activeSinceMs, counts.lastFixAtMs, snapshot?.let(GpsStatusLine::sky), SystemClock.elapsedRealtime())
    Text(line, color = c.text, fontSize = 12.sp, lineHeight = 16.sp)
}

/** How old a position taken at [sinceMs] (UTC) is, read again at each whole minute while shown: no ticking timer. */
@Composable
private fun ageNow(sinceMs: Long): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(sinceMs) {
        while (true) {
            now = System.currentTimeMillis()
            delay(NoGpsText.msUntilNextMinute(now - sinceMs))
        }
    }
    return now - sinceMs
}

/** Once (tonal) and Always (the primary blue): a pill drawn 34 dp high inside a 48 dp touch target. */
@Composable
private fun BarButton(text: String, filled: Boolean, onClick: () -> Unit) {
    val c = LocalOrbitColors.current
    val pill = RoundedCornerShape(999.dp)
    // The pill under the words: the blue fill for Always, a light tint of the accent for Once (its words in accentInk).
    val face = if (filled) Modifier.background(Brush.verticalGradient(listOf(c.accentFill, c.accentFillDeep)))
    else Modifier.background(c.accent.copy(alpha = 0.16f))
    Box(
        Modifier.minTouchHeight().clip(pill).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (filled) Color.White else c.accentInk,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier
                .clip(pill)
                .then(face)
                .padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}

/**
 * Settings › Privacy: "Use Wi-Fi & mobile network when there is no GPS" (the bar's Always), off by
 * default; greyed out and off in Private mode, which stops it.
 */
internal fun networkWhenNoGpsEntry(s: OrbitSettings, vm: AppViewModel): SettingsEntry =
    SettingsEntry(listOf(NoGpsText.SETTING, "no gps", "network location", "wi-fi", "wifi", "cell towers", "mobile network", "indoors", "train", "rough position", "always", "location")) {
        val c = LocalOrbitColors.current
        val enabled = !s.privateMode
        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(value = s.networkWhenNoGps && enabled, enabled = enabled, role = Role.Switch) { v -> vm.updateSettings { it.copy(networkWhenNoGps = v) } }
                .minTouchHeight()
                .padding(vertical = 8.dp)
                .alpha(if (enabled) 1f else 0.5f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(NoGpsText.SETTING, color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Switch(checked = s.networkWhenNoGps && enabled, onCheckedChange = null, enabled = enabled, colors = orbitSwitchColors())
        }
        if (enabled) Hint(NoGpsText.SETTING_HINT, more = NoGpsText.SETTING_MORE) else Hint(NoGpsText.SETTING_PRIVATE, more = NoGpsText.SETTING_MORE)
    }
