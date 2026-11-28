package org.orbitmaps.app.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * Arrival screen: destination, trip stats (distance driven, time, average
 * speed) and car parks nearby, with Done to go back to the map.
 */
@Composable
fun ArrivalSheet(
    destination: String?,
    summary: TripSummary,
    simulated: Boolean,
    parking: List<Ahead>,
    units: Units,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalOrbitColors.current
    // A pane: TalkBack says "You have arrived" when it appears, once.
    Frosted(modifier.fillMaxWidth().widthIn(max = 520.dp).semantics { paneTitle = "You have arrived" }, RoundedCornerShape(24.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) {}) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(c.goodFill), contentAlignment = Alignment.Center) {
                    GlyphIcon(Glyph.CHECK, Color.White, 26.dp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("You have arrived", color = c.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                    if (!destination.isNullOrBlank()) {
                        Text(destination, color = c.muted, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.inset).padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                Stat(units.distance(summary.drivenM).toString(), "Distance")
                Stat(units.duration(summary.elapsedS), if (simulated) "Time (simulated)" else "Time")
                Stat(summary.averageMps?.let { "${units.speed(it)} ${units.speedUnit}" } ?: "–", "Average speed")
            }
            if (parking.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                ParkingList(parking, units, framed = false)
            }
            Spacer(Modifier.height(12.dp))
            PrimaryButton("Done", Modifier.fillMaxWidth().semantics { contentDescription = "Done" }, onClick = onDone)
        }
    }
}
