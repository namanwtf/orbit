package org.orbitmaps.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.Place
import org.orbitmaps.app.RoutingUi
import org.orbitmaps.app.Screen
import org.orbitmaps.app.ev.ChargingPlan
import org.orbitmaps.app.ev.ChargingStopAhead
import org.orbitmaps.app.ev.EvRange
import org.orbitmaps.app.ev.EvText
import org.orbitmaps.app.ev.ReachableCharger
import org.orbitmaps.app.features.Amenity
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.projectOnLine
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The route preview's electric-car estimate (Settings, Vehicle and trips, Electric car on, car
 * routes only): the charge on arrival for the selected route, with − and + for the charge now;
 * when that is under the margin, the charging stations reachable along the route, each a tap
 * from becoming a stop (where it lies among the stops). Nothing about power, prices or
 * opening state: the pack has none of it.
 */
@Composable
fun EvRoutePanel(vm: AppViewModel, routing: RoutingUi, units: Units) {
    val c = LocalOrbitColors.current
    val ev by vm.evCar.collectAsStateWithLifecycle()
    // Drive mode shows the estimate only when the electric-car setting is on; the EV travel mode always does.
    val mode = routing.choice.mode
    if (mode != TravelMode.DRIVE && mode != TravelMode.EV) return
    if (mode == TravelMode.DRIVE && !ev.enabled) return
    val info = routing.routes.getOrNull(routing.selected) ?: return
    val box = Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.inset)
    if (!ev.ready) {
        Text(
            EvText.MISSING,
            color = c.accentInk,
            fontSize = 13.sp,
            modifier = box.clickable(role = Role.Button) { vm.show(Screen.SETTINGS) }.minTouchHeight().padding(12.dp),
        )
        return
    }
    // Counted once the road features were matched (the stats); until then no "none mapped" line.
    val counted = routing.stats.size > routing.selected
    val chargers = routing.stats.getOrNull(routing.selected)?.chargers
    val stop = remember(info, routing.stops) {
        routing.stops.firstOrNull { it.kind == EvText.STOP_KIND }?.let { s -> s.name to projectOnLine(info.line, info.cum, s.position).second }
    }
    val plan = remember(ev, info, chargers, stop) { ChargingPlan.of(ev, info.lineLength, chargers, stop) } ?: return
    Column(box.padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AmenityIcon(Amenity.CHARGING, if (plan.needsCharge) c.warningInk else c.text, 18.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                EvText.headline(plan, units),
                color = c.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            ChargeStepper(ev.chargePct ?: 0) { vm.setEvCar(ev.copy(chargePct = it)) }
        }
        Text(EvText.detail(plan, units), color = c.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
        if (plan.needsCharge) {
            Spacer(Modifier.height(8.dp))
            Text(EvText.inRange(plan), color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            if (plan.reachable.isEmpty() && counted) {
                Text(EvText.none(plan), color = c.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
            }
            if (plan.moreEarlier > 0) {
                Text(EvText.earlier(plan.moreEarlier), color = c.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
            }
            Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (s in plan.reachable) {
                    ChargerRow(s, units) {
                        vm.addAlongRouteStop(Place(EvText.name(s.info), EvText.STOP_KIND, s.feature.position), s.at)
                    }
                }
            }
            if (plan.moreLater > 0) {
                Text(EvText.later(plan.moreLater), color = c.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
            }
        }
        Text(EvText.HOW, color = c.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

/** The charge now, stepped by 5 % right here, so it need not be set in Settings before every trip. */
@Composable
private fun ChargeStepper(pct: Int, onSet: (Int) -> Unit) {
    val c = LocalOrbitColors.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        RoundButton(onClick = { onSet(EvRange.step(pct, -STEP)) }, background = c.line, description = "Charge now $pct%, lower", size = 36.dp) {
            GlyphIcon(Glyph.MINUS, c.text, 18.dp)
        }
        Text("$pct%", color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 2.dp).clearAndSetSemantics {})
        RoundButton(onClick = { onSet(EvRange.step(pct, STEP)) }, background = c.line, description = "Charge now $pct%, higher", size = 36.dp) {
            GlyphIcon(Glyph.PLUS, c.text, 18.dp)
        }
    }
}

private const val STEP = 5

/** One reachable station: name, what OSM says of it, how far along and the charge left there. Tap: add as a stop. */
@Composable
private fun ChargerRow(s: ReachableCharger, units: Units, onAdd: () -> Unit) {
    val c = LocalOrbitColors.current
    val said = EvText.said(s, units)
    Row(
        Modifier
            .fillMaxWidth()
            .minTouchHeight()
            .clip(RoundedCornerShape(12.dp))
            .background(c.line)
            .clickable(onClick = onAdd)
            .clearAndSetSemantics {
                contentDescription = said
                role = Role.Button
                onClick("Add as a stop") { onAdd(); true }
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(EvText.name(s.info), color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            s.info.detail(includeOperator = s.info.name != null)?.let {
                Text(it, color = c.muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(EvText.along(s, units), color = c.muted, fontSize = 12.sp, maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        GlyphIcon(Glyph.PLUS, c.accentInk, 20.dp)
    }
}

/**
 * The EV travel mode's charging stops ahead, from the "EV charging" category along
 * the selected preview route (ev/EvChargingAhead over the pack's places; nothing is
 * fetched online). Shown only in EV mode and only until a range is set up — once it
 * is, [EvRoutePanel]'s range estimate lists the reachable stations instead. Each row
 * is a tap from becoming a stop, as in the along-route category search.
 */
@Composable
fun EvChargingAheadPanel(vm: AppViewModel, routing: RoutingUi, units: Units) {
    val c = LocalOrbitColors.current
    if (routing.choice.mode != TravelMode.EV) return
    val ev by vm.evCar.collectAsStateWithLifecycle()
    if (ev.ready) return
    val info = routing.routes.getOrNull(routing.selected) ?: return
    val stops by produceState(initialValue = emptyList<ChargingStopAhead>(), info) { value = vm.chargingAhead(info) }
    if (stops.isEmpty()) return
    val box = Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.inset)
    Column(box.padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AmenityIcon(Amenity.CHARGING, c.text, 18.dp)
            Spacer(Modifier.width(8.dp))
            Text(EvText.CHARGING_AHEAD, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
        }
        Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (s in stops) {
                ChargingStopRow(s, units) {
                    vm.addAlongRouteStop(Place(s.place.name, EvText.STOP_KIND, s.place.position), s.aheadM)
                }
            }
        }
    }
}

/** One charging stop ahead (EV mode): name, what the pack says of it, how far ahead. Tap: add as a stop. */
@Composable
private fun ChargingStopRow(s: ChargingStopAhead, units: Units, onAdd: () -> Unit) {
    val c = LocalOrbitColors.current
    val said = "${s.place.name}${s.place.detail?.let { ", $it" } ?: ""}, ${EvText.ahead(s, units)}"
    Row(
        Modifier
            .fillMaxWidth()
            .minTouchHeight()
            .clip(RoundedCornerShape(12.dp))
            .background(c.line)
            .clickable(onClick = onAdd)
            .clearAndSetSemantics {
                contentDescription = said
                role = Role.Button
                onClick("Add as a stop") { onAdd(); true }
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(s.place.name, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            s.place.detail?.let {
                Text(it, color = c.muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(EvText.ahead(s, units), color = c.muted, fontSize = 12.sp, maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        GlyphIcon(Glyph.PLUS, c.accentInk, 20.dp)
    }
}
