package org.orbitmaps.app.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.nav.HudState
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * Which round map buttons the drive screen shows, kept apart from Compose so
 * it is unit-tested. As before the calmer redesign, nothing that was always
 * there is hidden: overview, search along the route and sound always; the
 * compass whenever the map is not in the route overview (following, and also
 * once the map is panned, where it points the map north for the re-center);
 * re-center once the map has been panned, the one time it has something to do.
 * [northUp] no longer changes which buttons show, only the compass's words.
 * Emergency (the red button at the top, ui/DriveEmergency) shows for the whole trip, in every
 * camera state, so help is one tap away whatever the map is doing.
 */
object DriveButtons {
    data class Shown(val locate: Boolean, val compass: Boolean, val search: Boolean, val emergency: Boolean = true)

    @Suppress("UNUSED_PARAMETER")
    fun of(following: Boolean, overview: Boolean, northUp: Boolean): Shown = Shown(
        locate = !following && !overview,
        compass = !overview,
        search = true,
        emergency = true,
    )

    /** While following north-up the compass goes back to heading-up; otherwise it points the map north. */
    fun compassLabel(following: Boolean, northUp: Boolean): String = if (following && northUp) "Follow your heading" else "Reset map to north"
}

/** The route's own colour for the trip bar's progress line (a colour no road class uses), day and night. */
internal object TripProgressInk {
    val DAY = Color(0xFF4A3AFF)
    val NIGHT = Color(0xFF8F86FF)
}

/**
 * The trip bar at the bottom of the drive screen: the minutes left large (green,
 * tabular), then the arrival time and the distance; the simulator's speed
 * while simulating; and End as a quiet text button that asks "End navigation?"
 * first (the caller's [onEnd]). A thin line in the route's colour along its top
 * edge shows how much of the trip is driven ([progress], 0..1, the whole trip
 * across reroutes: nav/TripProgress). One static row, drawn once per fix.
 */
@Composable
fun DriveTripBar(
    hud: HudState?,
    units: Units,
    simulating: Boolean,
    simSpeed: Int,
    progress: Float?,
    onEnd: () -> Unit,
    onSimSpeed: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** Next stop of a trip with stops, "Next stop 2 of 3 - Cafe - 14:05" (stops/StopHud); null without stops. */
    stopLine: String? = null,
) {
    val c = LocalOrbitColors.current
    Frosted(modifier.fillMaxWidth(), RoundedCornerShape(28.dp)) {
        Column {
            if (progress != null) TripProgressLine(progress)
            Row(
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (hud != null) {
                    val d = units.distance(hud.remainingM)
                    val left = units.duration(hud.remainingSShown)
                    val eta = units.clock(System.currentTimeMillis() + (hud.remainingSShown * 1000).toLong())
                    // One TalkBack item; with large text the arrival and distance wrap under the minutes instead of being cut.
                    Column(
                        Modifier.weight(1f).semantics(mergeDescendants = true) {
                            contentDescription = TripPillText.spoken(d.toString(), left, eta, simulating) + (stopLine?.let { ". $it" } ?: "")
                        },
                    ) {
                        FlowRow(itemVerticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(left, color = c.goodInk, style = tabularFigures(), fontSize = cappedSp(26f, FontScaleCap.HUD_NUMBERS), fontWeight = FontWeight.Bold, maxLines = 1)
                            Column {
                                Text(eta, color = c.text, style = tabularFigures(), fontSize = cappedSp(15f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.Bold, maxLines = 1)
                                Text(
                                    d.toString() + if (simulating) " · Simulated" else "", color = c.muted, style = tabularFigures(),
                                    fontSize = cappedSp(14f, FontScaleCap.HUD_WORDS), maxLines = 1,
                                )
                            }
                        }
                        if (stopLine != null) Text(stopLine, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    Text("Getting the route ready…", color = c.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                }
                if (simulating) {
                    val next = when (simSpeed) { 1 -> 2; 2 -> 4; else -> 1 }
                    Box(
                        Modifier
                            .minTouchSize()
                            .clip(RoundedCornerShape(14.dp))
                            .background(c.inset)
                            .clickable(onClickLabel = "Change simulation speed") { onSimSpeed(next) }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .semantics { contentDescription = "Simulation speed $simSpeed times" },
                        contentAlignment = Alignment.Center,
                    ) { Text("${simSpeed}×", color = c.text, fontSize = cappedSp(15f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.Bold, maxLines = 1) }
                    Spacer(Modifier.width(8.dp))
                }
                // End: a quiet neutral button, not a red one (red is kept for speeding and hazards).
                Box(
                    Modifier
                        .minTouchSize()
                        .clip(RoundedCornerShape(22.dp))
                        .background(c.inset)
                        .clickable(role = Role.Button, onClick = onEnd)
                        .semantics { contentDescription = "End navigation" }
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    // The button says "End navigation"; the word itself is not a second item ("End" answers the question).
                    Text("End", color = c.text, fontSize = cappedSp(15f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
                }
            }
        }
    }
}

/** The trip bar's top edge: the driven part of the trip in the route's colour over a faint track. */
@Composable
private fun TripProgressLine(fraction: Float) {
    val c = LocalOrbitColors.current
    val ink = if (c.night) TripProgressInk.NIGHT else TripProgressInk.DAY
    val pct = org.orbitmaps.app.nav.TripProgress.percent(fraction)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(4.dp)
            .semantics { contentDescription = "$pct percent of the trip driven" },
    ) {
        drawRect(c.line)
        val done = size.width * fraction.coerceIn(0f, 1f)
        if (done > 0f) drawRect(ink, Offset.Zero, Size(done, size.height))
    }
}
