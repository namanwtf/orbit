package org.orbitmaps.app.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.orbitmaps.app.features.SpeedZone
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.nav.Callout
import org.orbitmaps.app.nav.SpeedBreakerWatch
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * The hazard notes of the drive screen (a speed camera, the start of an
 * average-speed check, a railway crossing, speed breakers), kept apart from
 * Compose so the choice is unit-tested. Only one shows at a time, directly
 * above the speed pill: the nearest. Each comes from state the HUD already
 * has, per fix; nothing here runs a timer.
 */
object DriveNotes {
    /** In this order when two are equally near. */
    enum class Kind { CAMERA, ZONE, RAIL, BREAKER }

    /** [speeding]: toward a camera faster than its limit (the note turns red). */
    data class Note(val kind: Kind, val distanceM: Double, val text: String, val speeding: Boolean = false)

    /** An average-speed check is noted from this far before it starts, as a speed camera is (RoadAhead.CAMERA_RANGE_M). */
    const val ZONE_NOTE_M = RoadAhead.CAMERA_RANGE_M

    /** The nearest of [notes] (nulls are the ones not ahead), or null when there is none. */
    fun pick(vararg notes: Note?): Note? =
        notes.filterNotNull().minWithOrNull(compareBy<Note>({ it.distanceM }, { it.kind.ordinal }))

    /** The camera within [RoadAhead.CAMERA_RANGE_M]: "Speed camera in 300 m · 50 km/h". */
    fun camera(alert: CameraAlert, units: Units): Note {
        val limit = alert.limit?.let { RoadAhead.cameraLimitText(it, units.speedUnit) }
        return Note(Kind.CAMERA, alert.distance, "Speed camera in ${units.distance(alert.distance)}" + (limit?.let { " · $it" } ?: ""), alert.speeding)
    }

    /** A camera further ahead (the callout's, up to 1.5 km, until [camera] takes over); null for a limit change. */
    fun farCamera(callout: Callout?, units: Units): Note? {
        val c = callout?.takeIf { it.kind == Callout.Kind.CAMERA } ?: return null
        return Note(Kind.CAMERA, c.distanceM, "Speed camera in ${units.distance(c.distanceM)}" + (c.limit?.let { " · ${SpeedText.limit(it, units)}" } ?: ""))
    }

    fun rail(distanceM: Double, units: Units): Note =
        Note(Kind.RAIL, distanceM, RailCrossingText.line(distanceM, units.distance(distanceM).toString()))

    fun breaker(sign: SpeedBreakerWatch.Sign, units: Units): Note =
        Note(Kind.BREAKER, sign.distanceM, SpeedBreakerText.line(sign, units.distance(sign.distanceM).toString()))

    /** The next average-speed check that starts within [rangeM] ahead of [travelled] (route metres), or null. */
    fun nextZoneStart(zones: List<SpeedZone>, travelled: Double, rangeM: Double = ZONE_NOTE_M): SpeedZone? =
        zones.firstOrNull { val d = it.start - travelled; d > 0 && d <= rangeM }

    /** "Average speed check in 600 m · 80 km/h". */
    fun zoneStart(zone: SpeedZone, travelled: Double, units: Units): Note {
        val d = zone.start - travelled
        return Note(Kind.ZONE, d, "Average speed check in ${units.distance(d)}" + (zone.limit?.let { " · ${SpeedText.limit(it, units)}" } ?: ""))
    }
}

/**
 * The one small frosted note above the speed pill. Red with white text only
 * when speeding toward a camera. Railway crossings, speed breakers and
 * average-speed checks are read once by TalkBack as they come up (a polite
 * live region); cameras are already said by the HUD's announcer.
 */
@Composable
fun DriveNoteView(note: DriveNotes.Note, modifier: Modifier = Modifier) {
    val c = LocalOrbitColors.current
    val ink = if (note.speeding) Color.White else c.text
    Frosted(modifier.widthIn(max = 300.dp), RoundedCornerShape(14.dp), tint = if (note.speeding) c.dangerFill else null) {
        Row(
            Modifier
                .padding(horizontal = 10.dp, vertical = 7.dp)
                .clearAndSetSemantics {
                    contentDescription = note.text
                    if (note.kind != DriveNotes.Kind.CAMERA) liveRegion = LiveRegionMode.Polite
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (note.kind) {
                DriveNotes.Kind.CAMERA, DriveNotes.Kind.ZONE -> GlyphIcon(Glyph.CAMERA, if (note.speeding) Color.White else c.dangerInk, 18.dp)
                DriveNotes.Kind.RAIL -> RailCrossingGlyph(20.dp)
                DriveNotes.Kind.BREAKER -> SpeedBreakerGlyph(20.dp)
            }
            Spacer(Modifier.width(8.dp))
            Text(note.text, color = ink, style = tabularFigures(), fontSize = cappedSp(14f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold, maxLines = 2)
        }
    }
}
