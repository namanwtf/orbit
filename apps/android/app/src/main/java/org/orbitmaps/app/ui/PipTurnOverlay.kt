package org.orbitmaps.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.nav.HudState
import org.orbitmaps.app.nav.Maneuver
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The only thing drawn over the map while Orbit is shrunk into the floating
 * mini-map window (Picture-in-Picture): a small next-turn arrow with the
 * distance to it, in the turn card's colours. The map underneath keeps
 * following the car with the route drawn, so the window reads as live
 * guidance at a glance. The full HUD, search, buttons and sheets are all left
 * out at this size ([PipPolicy.compact]); a tap on the window returns to Orbit.
 *
 * While rerouting, [reroute] ("Rerouting…", nav/RerouteShown.line) beside a still route glyph
 * instead: the old route's turn and distance are for a turn already left behind.
 */
@Composable
fun PipTurnOverlay(hud: HudState?, units: Units, modifier: Modifier = Modifier, reroute: String? = null) {
    val c = LocalOrbitColors.current
    Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.TopStart) {
        Frosted(modifier, RoundedCornerShape(16.dp), tint = c.turn) {
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (hud == null) {
                    ManeuverIcon(Maneuver("arrive"), c.turnText, 30.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Starting…", color = c.turnText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                } else if (reroute != null) {
                    GlyphIcon(Glyph.UPDATE, c.turnText.copy(alpha = 0.9f), 30.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(reroute, color = c.turnText, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                } else {
                    val d = units.distance(hud.distanceToNext)
                    ManeuverIcon(
                        hud.maneuver, c.turnText, 36.dp,
                        modifier = Modifier.semantics { contentDescription = "In $d, ${hud.verb} ${hud.target}" },
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            "${d.value} ${d.unit}", color = c.turnText, fontSize = 20.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1,
                        )
                        if (hud.verb.isNotBlank()) {
                            Text(
                                hud.verb, color = c.turnText.copy(alpha = 0.9f), fontSize = 12.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
