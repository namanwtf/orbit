package org.orbitmaps.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.Place
import org.orbitmaps.app.RoutingUi
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.stops.StopArrival
import org.orbitmaps.app.stops.StopEta
import org.orbitmaps.app.stops.StopOrder
import org.orbitmaps.app.stops.StopPlan
import org.orbitmaps.app.stops.StopText
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The stops of a route in the route sheet: one row per stop (number, name,
 * arrival time and time from the start once routes are showing) with up, down
 * and remove, and the "pick a stop" hint with Cancel while "Add stop" waits
 * (the next place picked from search, Saved places or the map becomes a
 * stop). Nothing for a plain trip; the buttons are [StopActions].
 */
@Composable
fun StopsList(vm: AppViewModel, routing: RoutingUi, units: Units, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    val picking by vm.stopPick.collectAsStateWithLifecycle()
    val stops = routing.stops
    if (stops.isEmpty() && !picking) return
    val legs = routing.routes.getOrNull(routing.selected)?.legs
    val now = System.currentTimeMillis()
    val rows = StopEta.preview(stops, legs, routing.destination?.name)
    fun clock(seconds: Double) = units.clock(now + (seconds * 1000).toLong())
    Column(modifier.fillMaxWidth().padding(top = 8.dp)) {
        stops.forEachIndexed { i, stop ->
            StopRow(
                number = i + 1,
                stop = stop,
                detail = rows.getOrNull(i)?.let { "${clock(it.seconds)} · ${units.duration(it.seconds)} from the start" },
                canUp = i > 0,
                canDown = i < stops.lastIndex,
                onUp = { vm.moveStop(i, -1) },
                onDown = { vm.moveStop(i, 1) },
                onRemove = { vm.removeStop(i) },
            )
        }
        rows.lastOrNull()?.takeIf { it.destination }?.let { last ->
            Text(
                "Arrive at ${clock(last.seconds)}",
                color = c.muted,
                fontSize = 13.sp,
                maxLines = 1,
                modifier = Modifier.padding(start = 40.dp, bottom = 4.dp),
            )
        }
        if (picking) {
            Text(
                StopText.pickHint(),
                color = c.text,
                fontSize = 14.sp,
                modifier = Modifier.padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
            SecondaryButton("Cancel", Modifier.fillMaxWidth()) { vm.cancelAddStop() }
        }
    }
}

/** "Add stop" (or "Add another stop") and, from three stops, "Optimise order"; nothing while a stop is being picked. */
@Composable
fun StopActions(vm: AppViewModel, routing: RoutingUi) {
    val picking by vm.stopPick.collectAsStateWithLifecycle()
    if (picking) return
    val stops = routing.stops
    if (StopPlan.canAdd(stops.size)) SecondaryButton(if (stops.isEmpty()) "Add stop" else "Add another stop", singleLine = true) { vm.beginAddStop() }
    if (stops.size >= StopOrder.MIN_STOPS) SecondaryButton("Optimise order", singleLine = true) { vm.optimiseStops() }
}

@Composable
private fun StopRow(
    number: Int,
    stop: Place,
    detail: String?,
    canUp: Boolean,
    canDown: Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onRemove: () -> Unit,
) {
    val c = LocalOrbitColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(c.accentFill), contentAlignment = Alignment.Center) {
            Text("$number", color = androidx.compose.ui.graphics.Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clearAndSetSemantics {})
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = "Stop $number, ${stop.name}" + (detail?.takeIf { it.isNotBlank() }?.let { ", $it" } ?: "") }) {
            Text(stop.name, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!detail.isNullOrBlank()) Text(detail, color = c.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        StopAction("▲", "Move ${stop.name} earlier", canUp, onUp)
        StopAction("▼", "Move ${stop.name} later", canDown, onDown)
        StopAction("✕", "Remove stop ${stop.name}", true, onRemove)
    }
}

@Composable
private fun StopAction(symbol: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    val c = LocalOrbitColors.current
    Box(
        Modifier
            .minTouchSize()
            .alpha(if (enabled) 1f else 0.3f)
            .clip(CircleShape)
            // Disabled (first stop up, last stop down): TalkBack says "disabled" instead of a button that does nothing.
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(symbol, color = c.text, fontSize = 16.sp, modifier = Modifier.clearAndSetSemantics {})
    }
}

/**
 * "Arrived at stop 1 of 3 - Name" with Continue: shown at an intermediate stop of a trip. It
 * goes by itself a few seconds after the car drives off ([StopArrival.update]); the final
 * arrival uses the arrival sheet.
 */
@Composable
fun StopArrivalCard(arrival: StopArrival, onContinue: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    Frosted(
        modifier.fillMaxWidth().semantics { paneTitle = arrival.title; liveRegion = LiveRegionMode.Polite },
        RoundedCornerShape(OrbitRadii.card),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(arrival.title, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            Text(arrival.name, color = c.muted, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(10.dp))
            PrimaryButton("Continue", Modifier.fillMaxWidth(), onClick = onContinue)
        }
    }
}
