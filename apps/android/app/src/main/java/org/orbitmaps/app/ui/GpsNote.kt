package org.orbitmaps.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.orbitmaps.app.location.SatCount
import org.orbitmaps.app.nav.GpsSignal
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The GPS line at the bottom of the turn card, kept apart from Compose so it is unit-tested.
 *
 * The line says GPS trouble in words when it matters: the position is lost, estimated, location is
 * off, or the fix is poor. A good fix shows no line (the satellite chip still shows the count). Poor is an accuracy worse than
 * [WEAK_ABOVE_M], or a fix from fewer than [MIN_SATELLITES] satellites (location/SatelliteFeed's
 * count); once shown it stays until the accuracy is better than [CLEAR_BELOW_M], so a fix that
 * wavers around the limit does not make the line come and go. Never on a simulated drive.
 */
object GpsNote {
    enum class Kind { LOCATION_OFF, ESTIMATING, LOST, WEAK }

    data class Note(val kind: Kind, val text: String)

    const val WEAK_ABOVE_M = 30.0
    const val CLEAR_BELOW_M = 20.0

    /** A fix from fewer satellites than this is not a full one. */
    const val MIN_SATELLITES = 4

    const val ESTIMATING_TEXT = "GPS lost, position estimated"
    const val WEAK_TEXT = "Weak GPS signal"

    /**
     * Whether the fix is poor: its accuracy ([accuracyM], metres) worse than [WEAK_ABOVE_M] (than
     * [CLEAR_BELOW_M] while [wasWeak]), or [satellites] in it below [MIN_SATELLITES]. Nothing known is not poor.
     */
    fun weak(accuracyM: Double?, satellites: SatCount?, wasWeak: Boolean): Boolean {
        val fewSatellites = satellites != null && satellites.used in 1 until MIN_SATELLITES
        val limit = if (wasWeak) CLEAR_BELOW_M else WEAK_ABOVE_M
        return fewSatellites || (accuracyM != null && accuracyM > limit)
    }

    /**
     * The line to show, or null. [line] is the drive's GPS state ([GpsSignal.line]); [weak] the
     * poor-fix rule above; [accuracy] formats the accuracy ("40 m") for the weak line.
     */
    fun of(line: GpsSignal.Line, simulating: Boolean, weak: Boolean, accuracyM: Double?, accuracy: (Double) -> String): Note? = when {
        simulating -> null
        line == GpsSignal.Line.LOCATION_OFF -> Note(Kind.LOCATION_OFF, GpsSignal.LOCATION_OFF_TEXT)
        line == GpsSignal.Line.ESTIMATING -> Note(Kind.ESTIMATING, ESTIMATING_TEXT)
        line == GpsSignal.Line.LOST -> Note(Kind.LOST, GpsSignal.LOST_TEXT)
        weak -> Note(Kind.WEAK, if (accuracyM != null) "$WEAK_TEXT, ±${accuracy(roundUp(accuracyM))}" else WEAK_TEXT)
        else -> null
    }

    /**
     * Whether the line shows while the satellite panel is [panelOpen]: the panel already says how
     * the fix is, so only "Location is off" (what to do about it) stays.
     */
    fun shownWith(note: Note?, panelOpen: Boolean): Boolean = note != null && (!panelOpen || note.kind == Kind.LOCATION_OFF)

    /**
     * What TalkBack says: the line, then what a tap does when it opens the satellite panel. A weak
     * fix is said without its accuracy, so the polite live region speaks once, not at every new figure.
     */
    fun description(note: Note, opensPanel: Boolean): String {
        val words = if (note.kind == Kind.WEAK) WEAK_TEXT else note.text
        return if (opensPanel) "$words. $SHOW_PANEL" else words
    }

    /** The words that open the satellite panel, on the card's GPS line and in the route overview. */
    const val SHOW_PANEL = "Show satellite positioning"

    /** Accuracy to the next 10 m (never shown better than it is), so the line does not change with every fix. */
    private fun roundUp(m: Double): Double = kotlin.math.ceil(m / 10.0) * 10.0
}

/**
 * "Satellites" in the route overview: opens the satellite panel, as the turn card's satellite chip
 * does. TalkBack says what it does ([GpsNote.SHOW_PANEL]).
 */
@Composable
fun SatellitesButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    Row(
        modifier
            .fillMaxWidth()
            .minTouchHeight()
            .clip(RoundedCornerShape(OrbitRadii.control))
            .background(c.inset)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = GpsNote.SHOW_PANEL }
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        GlyphIcon(Glyph.SATELLITE, c.text, 18.dp)
        Spacer(Modifier.width(8.dp))
        Text("Satellites", color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
