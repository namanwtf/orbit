package org.orbitmaps.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.privacy.HostCount
import org.orbitmaps.app.privacy.OnlineDay
import org.orbitmaps.app.privacy.OnlinePurpose
import org.orbitmaps.app.privacy.PurposeGroup
import org.orbitmaps.app.privacy.WentOnline
import org.orbitmaps.app.privacy.WentOnlineLog
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import java.time.ZoneId

/**
 * Settings › Privacy › Went online: the row, with one line on what went
 * online today ([WentOnline.summary]). Opens [WentOnlineScreen].
 */
@Composable
internal fun WentOnlineRow(onOpen: () -> Unit) {
    val colors = LocalOrbitColors.current
    val entries by WentOnlineLog.store.entries.collectAsStateWithLifecycle()
    val summary = remember(entries) { WentOnline.summary(entries, System.currentTimeMillis(), ZoneId.systemDefault()) }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onOpen)
            .minTouchHeight()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Went online", color = colors.text, fontSize = 16.sp)
            Text(summary, color = colors.muted, fontSize = 13.sp)
        }
        Text("›", color = colors.muted, fontSize = 22.sp)
    }
}

/**
 * What, if anything, went online: by day, then by reason, with each server's
 * name and how many requests went to it. Only host names are kept, never what
 * was sent. Read from the on-phone log ([WentOnlineLog]); "Clear" empties it.
 */
@Composable
fun WentOnlineScreen(vm: AppViewModel, onBack: () -> Unit) {
    val colors = LocalOrbitColors.current
    val entries by WentOnlineLog.store.entries.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val zone = remember { ZoneId.systemDefault() }
    val days = remember(entries) { WentOnline.days(entries, zone) }
    val today = remember(entries) { WentOnline.dayOf(System.currentTimeMillis(), zone) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    BackHandler(onBack = onBack)

    Column(Modifier.fillMaxSize().pageRoot("Went online").background(colors.panelSolid).systemBarsPadding()) {
        TopBar("Went online", onBack = onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text(
                "Every time Orbit goes online, it is listed here: when, which server and why. Downloaded regions work without it.",
                color = colors.muted,
                fontSize = 14.sp,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
            )
            if (settings.privateMode) {
                Spacer(Modifier.height(6.dp))
                PrivateNote()
            }
            if (days.isEmpty()) {
                NothingWentOnline()
            } else {
                Spacer(Modifier.height(6.dp))
                SectionLabel(
                    "Last 30 days",
                    trailing = WentOnline.countLine(days.sumOf { it.count }),
                    action = "Clear",
                    actionDescription = "Clear this list",
                    onAction = { confirmClear = true },
                )
                for (day in days) DaySection(day, WentOnline.dayLabel(day.date, today))
            }
            Spacer(Modifier.height(14.dp))
            Text(
                "Only the server's name is kept, never what was sent: no search text, no place, no route. " +
                    "The list stays on this phone for 30 days (at most 500 lines) and is never sent or backed up.",
                color = colors.muted,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(32.dp))
        }
    }

    if (confirmClear) {
        OrbitDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear this list?") },
            text = { Text("The list of what went online is removed from this phone. It does not change what Orbit does.", color = colors.text, fontSize = 15.sp) },
            confirmButton = {
                TextButton(onClick = {
                    WentOnlineLog.store.clear()
                    confirmClear = false
                }) { Text("Clear", color = colors.dangerInk) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel", color = colors.muted) } },
        )
    }
}

/** Private mode: what goes online now is shown, but not written to the phone. */
@Composable
private fun PrivateNote() {
    val colors = LocalOrbitColors.current
    val shape = RoundedCornerShape(OrbitRadii.control)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(colors.inset).border(1.dp, colors.glassEdge, shape).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LeadingDisc(size = 32.dp) { GlyphIcon(Glyph.LOCK, colors.accentInk, 18.dp) }
        Spacer(Modifier.width(12.dp))
        Text(
            "Private mode is on: what goes online now is listed until Orbit closes, but not saved.",
            color = colors.text,
            fontSize = 14.sp,
        )
    }
}

/** The empty list, said plainly. */
@Composable
private fun NothingWentOnline() {
    val colors = LocalOrbitColors.current
    Column(
        Modifier.fillMaxWidth().padding(top = 48.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LeadingDisc(size = 72.dp, tint = colors.good.copy(alpha = 0.16f)) { GlyphIcon(Glyph.CHECK, colors.goodInk, 36.dp) }
        Text("Nothing went online", color = colors.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(
            "Not in the last 30 days, or since you last cleared this list.",
            color = colors.muted,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
    }
}

@Composable
private fun DaySection(day: OnlineDay, label: String) {
    val colors = LocalOrbitColors.current
    val trailing = WentOnline.countLine(day.count) + if (day.bytes > 0) " · ${formatBytes(day.bytes)}" else ""
    SectionLabel(label, trailing = trailing)
    val shape = RoundedCornerShape(OrbitRadii.panel)
    Column(Modifier.fillMaxWidth().clip(shape).background(colors.inset).border(1.dp, colors.glassEdge, shape).padding(vertical = 4.dp)) {
        day.purposes.forEachIndexed { i, p ->
            if (i > 0) Spacer(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(colors.line))
            PurposeRow(p)
        }
    }
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun PurposeRow(p: PurposeGroup) {
    val colors = LocalOrbitColors.current
    val failed = p.hosts.sumOf { it.failed }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.Top,
    ) {
        LeadingDisc(size = 36.dp) { GlyphIcon(glyphFor(p.purpose), colors.accentInk, 20.dp) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.purpose.label, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(
                    WentOnline.countLine(p.count, failed),
                    color = if (failed > 0) colors.dangerInk else colors.muted,
                    fontSize = 13.sp,
                )
            }
            for (h in p.hosts) HostLine(h)
        }
    }
}

@Composable
private fun HostLine(h: HostCount) {
    val colors = LocalOrbitColors.current
    val facts = buildList {
        add(h.count.toString())
        if (h.bytes > 0) add(formatBytes(h.bytes))
        if (h.failed > 0) add("${h.failed} failed")
    }.joinToString(" · ")
    Row(Modifier.fillMaxWidth().padding(top = 3.dp).semantics { contentDescription = "${h.host}, ${WentOnline.countLine(h.count, h.failed)}" }) {
        Text(h.host, color = colors.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(facts, color = colors.muted, fontSize = 13.sp, maxLines = 1)
    }
}

private fun glyphFor(p: OnlinePurpose): Glyph = when (p) {
    OnlinePurpose.MAP, OnlinePurpose.MAP_LABELS -> Glyph.MAP
    OnlinePurpose.REGION_LIST, OnlinePurpose.REGION_DOWNLOAD, OnlinePurpose.TIMETABLES -> Glyph.PACKS
    OnlinePurpose.SEARCH -> Glyph.SEARCH
    OnlinePurpose.ROUTE -> Glyph.ROUTE
    OnlinePurpose.MAP_REPORT -> Glyph.FLAG
    OnlinePurpose.UPDATE_CHECK, OnlinePurpose.UPDATE_DOWNLOAD -> Glyph.UPDATE
    OnlinePurpose.SHORT_LINK -> Glyph.SHARE
    OnlinePurpose.OTHER -> Glyph.INFO
}
