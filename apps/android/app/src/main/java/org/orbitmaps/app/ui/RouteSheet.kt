package org.orbitmaps.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.RoutingUi
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.search.PlaceIndex
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * Route preview, Amap style: the destination, 1–3 options as cards tagged
 * Recommended / Fastest / Shortest / Fewest lights / No tolls where the data
 * allows, with time, distance, tolls and cameras; the selected one is
 * highlighted on the map. Start and Simulate below.
 */
@Composable
fun RouteSheet(vm: AppViewModel, routing: RoutingUi, units: Units, onStart: (Boolean) -> Unit, simulateDefault: Boolean) {
    val colors = LocalOrbitColors.current
    val dest = routing.destination ?: return
    Panel(shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(dest.name, color = colors.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val kind = dest.kind?.let { PlaceIndex.KIND_LABEL[it] ?: it.replaceFirstChar(Char::uppercase) }
                    val dist = vm.distanceTo(dest.position)?.let { units.distance(it).toString() }
                    Text(listOfNotNull(kind, dist).joinToString(" · "), color = colors.muted, fontSize = 14.sp)
                }
                RoundButton(onClick = vm::clearDestination, background = colors.inset, description = "Close", size = 40.dp) {
                    GlyphIcon(Glyph.CLOSE, colors.text, 20.dp)
                }
            }
            Spacer(Modifier.height(10.dp))
            when {
                routing.loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = colors.accent)
                    Spacer(Modifier.width(10.dp))
                    Text("Finding routes…", color = colors.muted)
                }
                routing.routes.isNotEmpty() -> {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        routing.routes.forEachIndexed { i, r ->
                            val stats = routing.stats.getOrNull(i) ?: RouteStats(r.duration, r.length)
                            RouteCard(
                                stats = stats,
                                tags = routing.tags.getOrNull(i).orEmpty(),
                                via = r.via,
                                selected = i == routing.selected,
                                compact = routing.routes.size >= 3,
                                units = units,
                                onClick = { vm.selectRoute(i) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PrimaryButton(if (simulateDefault) "Start (simulated)" else "Start", Modifier.weight(1f)) { onStart(simulateDefault) }
                        if (!simulateDefault) SecondaryButton("Simulate") { onStart(true) }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("Route colours show expected speed (limits and road type), not live traffic.", color = colors.muted, fontSize = 12.sp)
                }
                else -> {
                    if (vm.location.value == null) {
                        Text("No GPS fix yet: routes start from the map centre.", color = colors.muted, fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                    }
                    routing.error?.let {
                        Text(it, color = colors.danger, fontSize = 14.sp)
                        Spacer(Modifier.height(8.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PrimaryButton("Directions", Modifier.weight(1f)) { vm.requestRoutes() }
                        SecondaryButton("Transit") { vm.openTransit() }
                    }
                }
            }
        }
    }
}

@Composable
private fun RouteCard(
    stats: RouteStats,
    tags: List<String>,
    via: String,
    selected: Boolean,
    compact: Boolean,
    units: Units,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalOrbitColors.current
    val shape = RoundedCornerShape(16.dp)
    val time = units.duration(stats.durationS)
    val dist = units.distance(stats.lengthM).toString()
    val facts = buildList {
        stats.lights?.let { add("$it traffic lights") }
        stats.tolls?.let { add(if (it == 0) "no tolls" else "$it tolls") }
        stats.cameras?.takeIf { it > 0 }?.let { add("$it speed cameras") }
    }
    Column(
        modifier
            .clip(shape)
            .background(
                if (selected) Brush.verticalGradient(listOf(c.accent.copy(alpha = 0.32f), c.accent.copy(alpha = 0.12f)))
                else Brush.verticalGradient(listOf(c.inset, c.inset)),
            )
            .border(if (selected) 1.5.dp else 1.dp, if (selected) c.accent.copy(alpha = 0.75f) else c.glassEdge, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp)
            .semantics {
                this.selected = selected
                contentDescription = (tags + listOf(time, dist) + facts).joinToString(", ")
            },
    ) {
        val tag = tags.firstOrNull()
        Box(Modifier.height(20.dp), contentAlignment = Alignment.CenterStart) {
            if (tag != null) TagPill(tag, strong = tag == RouteOptions.RECOMMENDED || selected)
        }
        Spacer(Modifier.height(4.dp))
        Text(time, color = c.text, fontSize = if (compact || time.length > 6) 17.sp else 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(dist, color = c.muted, fontSize = 13.sp, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            stats.lights?.let { Fact(Glyph.LIGHTS, "$it", c.muted) }
            stats.tolls?.let { n -> Fact(Glyph.TOLL, if (n == 0) "0" else "$n", if (n > 0) c.warning else c.good) }
            stats.cameras?.takeIf { it > 0 }?.let { Fact(Glyph.CAMERA, "$it", c.muted) }
        }
        if (!compact && via.isNotBlank()) Text("via $via", color = c.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (tags.size > 1) Text(tags.drop(1).joinToString(" · "), color = c.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TagPill(text: String, strong: Boolean) {
    val c = LocalOrbitColors.current
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (strong) c.accent else c.accent.copy(alpha = 0.18f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(text, color = if (strong) Color.White else c.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Fact(glyph: Glyph, value: String, tint: Color) {
    val c = LocalOrbitColors.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        GlyphIcon(glyph, tint, 14.dp)
        Spacer(Modifier.width(2.dp))
        Text(value, color = c.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}
