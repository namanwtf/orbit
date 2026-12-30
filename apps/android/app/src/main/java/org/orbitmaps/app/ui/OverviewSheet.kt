package org.orbitmaps.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.features.AheadCounts
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.nav.HudState
import org.orbitmaps.app.nav.Overview
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import org.orbitmaps.app.ui.theme.LocalReduceMotion

/** The overview sheet's words (and what TalkBack says when it opens). */
object OverviewText {
    fun lights(n: Int): String = if (n == 1) "1 traffic light" else "$n traffic lights"

    fun tolls(n: Int): String = when (n) {
        0 -> "No toll gates"
        1 -> "1 toll gate"
        else -> "$n toll gates"
    }

    /** "25 min and 12 km to go, arriving at 14:32. 14 traffic lights and 2 toll gates ahead." */
    fun summary(timeLeft: String, distance: String, eta: String, counts: AheadCounts): String {
        val lights = counts.lights
        val ahead = when {
            lights == null -> "${tolls(counts.tolls)} ahead."
            counts.tolls == 0 -> "${lights(lights)} ahead, no toll gates."
            else -> "${lights(lights)} and ${tolls(counts.tolls)} ahead."
        }
        return "$timeLeft and $distance to go, arriving at $eta. $ahead"
    }

    /** The back button for TalkBack: the same words every second, so the count is not read out. */
    fun backDescription(secondsLeft: Int?): String =
        if (secondsLeft == null) "Back to driving" else "Back to driving. Returns by itself after ${Overview.SECONDS} seconds"
}

/**
 * The route overview's sheet, in the trip pill's place: time and distance
 * left, arrival time, traffic lights and toll gates still ahead (no toll
 * prices: there is no open data for them), "Stay in overview" and "Back to
 * driving (15)", which counts down and goes back to the follow camera by
 * itself unless the overview is pinned. With reduced motion the count is
 * the number only (no shrinking bar).
 *
 * TalkBack: a pane titled "Route overview"; its summary is said once when it
 * opens (not again as the numbers change).
 */
@Composable
fun OverviewSheet(
    hud: HudState?,
    units: Units,
    counts: AheadCounts,
    secondsLeft: Int?,
    onStay: (Boolean) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** A line per stop still ahead and one for the destination, with their arrival times (stops/StopHud); empty without stops. */
    stopLines: List<String> = emptyList(),
    /** "Share ETA": one text through the share sheet (trip/ShareTexts); no button when null. */
    onShareEta: (() -> Unit)? = null,
    /** "Skip next stop" under the stop lines: the next stop leaves the trip; no button when null (no stop ahead). */
    onSkipStop: (() -> Unit)? = null,
    /** "Satellites": opens the satellite panel (as the turn card's satellite chip does); no button when null. */
    onSatellites: (() -> Unit)? = null,
) {
    val c = LocalOrbitColors.current
    val pinned = secondsLeft == null
    val time = hud?.let { units.duration(it.remainingSShown) }
    val dist = hud?.let { units.distance(it.remainingM) }
    val eta = hud?.let { units.clock(System.currentTimeMillis() + (it.remainingSShown * 1000).toLong()) }
    val summary = if (time != null && dist != null && eta != null) OverviewText.summary(time, dist.toString(), eta, counts) else null
    // Said once when the sheet opens.
    var opening by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { opening = summary }
    Frosted(modifier.fillMaxWidth().semantics { paneTitle = "Route overview" }, RoundedCornerShape(OrbitRadii.card)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) { summary?.let { contentDescription = it } },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    FlowRow(itemVerticalAlignment = Alignment.Bottom) {
                        Text(time ?: "–", color = c.text, fontSize = cappedSp(24f, FontScaleCap.HUD_NUMBERS), fontWeight = FontWeight.Bold, maxLines = 1)
                        Spacer(Modifier.width(10.dp))
                        if (dist != null) {
                            Text(dist.toString(), color = c.muted, fontSize = cappedSp(18f, FontScaleCap.HUD_NUMBERS), fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(bottom = 2.dp))
                        }
                    }
                    if (eta != null) Text("Arrive $eta", color = c.muted, fontSize = 14.sp)
                }
            }
            if (stopLines.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = stopLines.joinToString(". ") }) {
                    for (line in stopLines) Text(line, color = c.text, fontSize = 14.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                if (onSkipStop != null) {
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(org.orbitmaps.app.stops.StopText.SKIP_NEXT, Modifier.fillMaxWidth(), onClick = onSkipStop)
                }
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.clearAndSetSemantics {}) {
                counts.lights?.let { Fact(Glyph.LIGHTS, OverviewText.lights(it)) }
                Fact(Glyph.TOLL, OverviewText.tolls(counts.tolls))
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                StayToggle(pinned, onStay, Modifier.weight(1f))
                BackToDriving(secondsLeft, onBack, Modifier.weight(1f))
            }
            if (onShareEta != null || onSatellites != null) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (onShareEta != null) ShareEtaButton(onShareEta, Modifier.weight(1f))
                    if (onSatellites != null) SatellitesButton(onSatellites, Modifier.weight(1f))
                }
            }
        }
        opening?.let { Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = it }) }
    }
}

@Composable
private fun Fact(glyph: Glyph, text: String) {
    val c = LocalOrbitColors.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        GlyphIcon(glyph, c.muted, 18.dp)
        Spacer(Modifier.width(5.dp))
        Text(text, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** "Stay in overview": a toggle (checked while pinned), at least 48 dp tall, the label wrapping with large text. */
@Composable
private fun StayToggle(pinned: Boolean, onStay: (Boolean) -> Unit, modifier: Modifier) {
    val c = LocalOrbitColors.current
    Row(
        modifier
            .minTouchHeight()
            .clip(RoundedCornerShape(OrbitRadii.control))
            .background(if (pinned) c.accentFill else c.inset)
            .toggleable(value = pinned, role = Role.Switch, onValueChange = onStay)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (pinned) {
            GlyphIcon(Glyph.CHECK, Color.White, 18.dp)
            Spacer(Modifier.width(6.dp))
        }
        Text("Stay in overview", color = if (pinned) Color.White else c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

/**
 * "Back to driving (15)": the number is the count; with motion allowed a thin
 * bar along the button's lower edge shrinks with it, one step per second (no
 * per-frame animation). With reduced motion, the number only.
 */
@Composable
private fun BackToDriving(secondsLeft: Int?, onBack: () -> Unit, modifier: Modifier) {
    val c = LocalOrbitColors.current
    val ring = secondsLeft != null && !LocalReduceMotion.current
    val fraction = (secondsLeft ?: 0).toFloat() / Overview.SECONDS
    val description = OverviewText.backDescription(secondsLeft)
    Box(
        modifier
            .minTouchHeight()
            .clip(RoundedCornerShape(OrbitRadii.control))
            .background(Brush.verticalGradient(listOf(c.accentFill, c.accentFillDeep)))
            .then(
                if (ring) {
                    Modifier.drawBehind {
                        val w = 3.dp.toPx()
                        drawLine(Color.White.copy(alpha = 0.85f), Offset(0f, size.height - w / 2), Offset(size.width * fraction, size.height - w / 2), w)
                    }
                } else {
                    Modifier
                },
            )
            .clickable(role = Role.Button, onClick = onBack)
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                onClick { onBack(); true }
            }
            .padding(horizontal = 12.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(Overview.backLabel(secondsLeft), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}
