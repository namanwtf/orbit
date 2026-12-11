package org.orbitmaps.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The name of the road being driven, as the limit and road pill showed it
 * before the calmer redesign, kept apart from Compose for unit tests: the same
 * source (the navigation HUD's road, or free drive's road here) and the same
 * rule for when it hides (a blank name shows nothing).
 */
object RoadName {
    /** The name to show, or null when there is none (the pill is not drawn). */
    fun shown(road: String?): String? = road?.trim()?.takeIf { it.isNotEmpty() }

    /** What TalkBack says for it. */
    fun spoken(name: String): String = "Current road: $name"

    /** The pill is never wider than this, so it stays a small label near the car. */
    const val MAX_WIDTH_DP = 280
}

/**
 * The current road in a small frosted pill, centred at the bottom of the
 * drive screen just above the trip bar (navigation) or the Stop button (free
 * drive), where the eye looks for the street the car is on. Draws nothing
 * without a name. Static text, drawn once per fix.
 */
@Composable
fun RoadNamePill(road: String?, modifier: Modifier = Modifier) {
    val name = RoadName.shown(road) ?: return
    val c = LocalOrbitColors.current
    Frosted(modifier.widthIn(max = RoadName.MAX_WIDTH_DP.dp), RoundedCornerShape(percent = 50)) {
        Text(
            name,
            color = c.text,
            fontSize = cappedSp(14f, FontScaleCap.HUD_WORDS),
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            // Two lines for a long name rather than a cut one; past that, an ellipsis.
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 5.dp)
                .semantics { contentDescription = RoadName.spoken(name) },
        )
    }
}
