package org.orbitmaps.app.ui.transit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.transit.LegItem
import org.orbitmaps.app.transit.LiveKind
import org.orbitmaps.app.transit.LiveStatus
import org.orbitmaps.app.transit.TransitPlanner
import org.orbitmaps.app.transit.WalkTarget
import org.orbitmaps.app.ui.Glyph
import org.orbitmaps.app.ui.GlyphIcon
import org.orbitmaps.app.ui.OrbitRadii
import org.orbitmaps.app.ui.minTouchHeight
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The selected journey's legs as a compact timeline inside its option card:
 * a time column, an icon on a rail (solid in the line's colour for a ride,
 * dotted for a walk, as on the map) and the leg's words from
 * [org.orbitmaps.app.transit.JourneyLegs]. A walk with somewhere to go has a
 * "Walk" button that starts walking directions there.
 */
@Composable
fun TransitLegList(items: List<LegItem>, clock: (Long) -> String, onWalk: (WalkTarget) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items.forEachIndexed { i, item ->
            val last = i == items.lastIndex
            when (item) {
                is LegItem.Ride -> RideRow(item, clock(item.leg.startEpochSec), last)
                is LegItem.Walk -> WalkRow(item, clock(item.leg.startEpochSec), last, onWalk)
                is LegItem.Change -> ChangeRow(item)
            }
        }
    }
}

@Composable
private fun Rail(time: String, icon: @Composable () -> Unit, rail: @Composable () -> Unit, content: @Composable () -> Unit) {
    val colors = LocalOrbitColors.current
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Text(time, color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.width(58.dp).padding(top = 4.dp))
        Column(Modifier.width(28.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            icon()
            Box(Modifier.weight(1f).padding(vertical = 2.dp)) { rail() }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).padding(bottom = 8.dp)) { content() }
    }
}

@Composable
private fun RideRow(item: LegItem.Ride, time: String, last: Boolean) {
    val colors = LocalOrbitColors.current
    val leg = item.leg
    val line = Color(0xFF000000 or leg.color.toLong())
    val ink = Color(0xFF000000 or leg.textColor.toLong())
    Rail(
        time,
        icon = {
            Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(line), contentAlignment = Alignment.Center) {
                TransitGlyph(ink, 18.dp)
            }
        },
        rail = { if (!last) Box(Modifier.width(4.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(line)) },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.clip(RoundedCornerShape(6.dp)).background(line).padding(horizontal = 7.dp, vertical = 2.dp)
                    .semantics { contentDescription = "${TransitPlanner.modeLabel(leg.mode)} ${leg.lineName}" },
            ) {
                Text(leg.lineName.ifBlank { TransitPlanner.modeLabel(leg.mode) }, color = ink, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Spacer(Modifier.width(8.dp))
            Text(item.times, color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            item.live?.takeIf { it.known }?.let {
                Spacer(Modifier.width(6.dp))
                LiveChip(it)
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(item.title, color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(item.between, color = colors.muted, fontSize = 12.sp)
        Text(item.stops, color = colors.muted, fontSize = 12.sp)
        item.access?.let { Text(it, color = colors.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun WalkRow(item: LegItem.Walk, time: String, last: Boolean, onWalk: (WalkTarget) -> Unit) {
    val colors = LocalOrbitColors.current
    Rail(
        time,
        icon = {
            Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(colors.inset), contentAlignment = Alignment.Center) {
                WalkGlyph(colors.text, 18.dp)
            }
        },
        rail = { if (!last) DottedRail(colors.muted) },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.title, color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(item.detail, color = colors.muted, fontSize = 12.sp)
            }
            item.target?.let { target ->
                Spacer(Modifier.width(8.dp))
                WalkButton(target, onWalk)
            }
        }
        for (note in item.notes) Text(note, color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        item.warning?.let { Text(it, color = colors.warningInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
    }
}

/** A small live-status badge on a ride: green on time / early, amber late, red cancelled. */
@Composable
private fun LiveChip(status: LiveStatus) {
    val colors = LocalOrbitColors.current
    val tint = when (status.kind) {
        LiveKind.ON_TIME, LiveKind.EARLY -> colors.goodInk
        LiveKind.LATE -> colors.warningInk
        LiveKind.CANCELLED -> colors.dangerInk
        LiveKind.UNKNOWN -> colors.muted
    }
    Box(
        Modifier.clip(RoundedCornerShape(6.dp)).background(tint.copy(alpha = 0.16f)).padding(horizontal = 7.dp, vertical = 2.dp)
            .semantics { contentDescription = "Live: ${status.label}" },
    ) {
        Text(status.label, color = tint, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun ChangeRow(item: LegItem.Change) {
    val colors = LocalOrbitColors.current
    Row(Modifier.fillMaxWidth().padding(start = 58.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) { GlyphIcon(Glyph.INFO, colors.muted, 16.dp) }
        Spacer(Modifier.width(10.dp))
        Text(item.text, color = colors.muted, fontSize = 12.sp)
    }
}

/** "Walk": walking directions to the leg's end, a small pill touched as 48 dp. */
@Composable
private fun WalkButton(target: WalkTarget, onWalk: (WalkTarget) -> Unit) {
    val colors = LocalOrbitColors.current
    Box(
        Modifier.minTouchHeight().clickable(role = Role.Button) { onWalk(target) }
            .semantics { contentDescription = "Walking directions to ${target.name}" },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.clip(RoundedCornerShape(OrbitRadii.pill)).background(colors.accent.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WalkGlyph(colors.accentInk, 14.dp)
            Spacer(Modifier.width(4.dp))
            Text("Walk", color = colors.accentInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** The walk's rail: dots, like the dotted walking line on the map. */
@Composable
private fun DottedRail(tint: Color) {
    Canvas(Modifier.width(4.dp).fillMaxHeight()) {
        val r = size.width / 2f
        val step = 4f * r
        var y = r
        while (y < size.height - r) {
            drawCircle(tint, r * 0.8f, Offset(r, y))
            y += step
        }
    }
}

/** A person walking: the walk legs' icon and the "Walk" button. */
@Composable
fun WalkGlyph(tint: Color, size: Dp = 24.dp) {
    Canvas(Modifier.size(size)) {
        val u = this.size.width / 24f
        val w = 2f * u
        drawCircle(tint, 2.2f * u, Offset(13.5f * u, 4.5f * u))
        drawLine(tint, Offset(12.5f * u, 8.5f * u), Offset(11f * u, 14.5f * u), strokeWidth = w, cap = StrokeCap.Round)
        drawLine(tint, Offset(12.3f * u, 9.5f * u), Offset(8.5f * u, 12.5f * u), strokeWidth = w, cap = StrokeCap.Round)
        drawLine(tint, Offset(12.3f * u, 9.5f * u), Offset(15.5f * u, 12f * u), strokeWidth = w, cap = StrokeCap.Round)
        drawLine(tint, Offset(11f * u, 14.5f * u), Offset(8.5f * u, 20.5f * u), strokeWidth = w, cap = StrokeCap.Round)
        drawLine(tint, Offset(11f * u, 14.5f * u), Offset(14f * u, 17f * u), strokeWidth = w, cap = StrokeCap.Round)
        drawLine(tint, Offset(14f * u, 17f * u), Offset(15f * u, 21f * u), strokeWidth = w, cap = StrokeCap.Round)
    }
}
