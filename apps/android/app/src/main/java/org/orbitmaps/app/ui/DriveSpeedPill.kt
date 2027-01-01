package org.orbitmaps.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.orbitmaps.app.features.ZoneTracker
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.nav.Callout
import org.orbitmaps.app.nav.SpeedAlerts
import org.orbitmaps.app.nav.SpeedLimit
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import org.orbitmaps.app.ui.theme.LocalReduceMotion
import org.orbitmaps.app.ui.theme.OrbitMotion
import org.orbitmaps.app.ui.theme.ReduceMotion

/** The size of the current-speed disc in the speed pill (dp, before the font-scale growth) and its digits (sp). */
internal const val SPEED_DISC_DP = 64
internal const val SPEED_SP = 28f

/**
 * What the speed pill shows, kept apart from Compose so it is unit-tested: the
 * colour of the speed, and the small text beside the limit sign.
 */
object SpeedPill {
    /**
     * The small text after the limit sign: inside an average-speed zone the
     * average so far and the distance left ("avg 26" over "1.2 km left"), else
     * the next posted limit change ahead ("50 in" over "500 m"), else the trip's
     * average speed so far ("avg 46" over "this trip"; over the limit the
     * pill's [OverRows] carry it instead). A camera ahead is not shown here: it
     * is a note above the pill ([DriveNotes]).
     */
    data class Secondary(val top: String, val bottom: String, val spoken: String, val over: Boolean = false)

    /** One value over its label in the over-limit rows, with what TalkBack says for it. */
    data class OverRow(val value: String, val label: String, val spoken: String)

    /** The over-limit rows: the trip's average speed and the distance left, as the old speed circle grew them. */
    data class OverRows(val average: OverRow, val remaining: OverRow)

    /**
     * Over the limit ([over], which is [redFill]: posted limit, live fix) and outside an average-speed
     * zone, the pill grows two quiet rows, as the old speed circle did ("Avg Speed" and "Rem. Dist."):
     * the trip's average ("—" before there is one) and the distance left on the route ([remainingM]; "—"
     * without a route, as in free drive). Null otherwise.
     */
    fun overRows(over: Boolean, zone: ZoneTracker.Shown?, drivenM: Double, tripTimeS: Double, remainingM: Double?, units: Units): OverRows? {
        if (!over || zone != null) return null
        val avg = SpeedCluster.averageMps(drivenM, tripTimeS)
        val rem = remainingM?.let { units.distance(it) }
        return OverRows(
            OverRow(
                avg?.let { "${units.speed(it)} ${units.speedUnit}" } ?: "—", "Avg speed",
                avg?.let { SpeedCluster.averageSpoken(it, units) } ?: "Average speed not available yet",
            ),
            OverRow(
                rem?.toString() ?: "—", "Remaining",
                rem?.let { "Distance remaining ${it.spoken()}" } ?: "Distance remaining not available",
            ),
        )
    }

    /**
     * The speed disc turns red (white digits) only for [SpeedAlerts.red]: over a
     * posted limit, or over an average-speed zone's limit. Over an estimated
     * limit it stays plain (the amber screen edge says it), and never without a
     * live fix ([live] false: the disc shows a dash).
     */
    fun redFill(alerts: SpeedAlerts, live: Boolean): Boolean = alerts.red && live

    /**
     * [averageMps]: the trip's average speed so far (SpeedCluster.averageMps), null before there is one;
     * [over]: the speed disc is red ([redFill]), so the [overRows] show the average.
     */
    fun secondary(zone: ZoneTracker.Shown?, callout: Callout?, units: Units, averageMps: Double? = null, over: Boolean = false): Secondary? {
        if (zone != null) {
            return Secondary(
                top = "avg ${SpeedText.average(zone.averageKmh, units)}",
                bottom = "${units.distance(zone.leftM)} left",
                spoken = SpeedText.zoneLine(zone, units),
                over = zone.over,
            )
        }
        val change = callout?.takeIf { it.kind == Callout.Kind.LIMIT && it.limit != null }
        if (change == null) {
            val avg = averageMps?.takeIf { !over } ?: return null
            return Secondary(top = "avg ${units.speed(avg)}", bottom = "this trip", spoken = SpeedCluster.averageSpoken(avg, units))
        }
        return Secondary(
            top = "${SpeedText.calloutNumber(change, units)} in",
            bottom = units.distance(change.distanceM).toString(),
            spoken = SpeedText.callout(change, units),
        )
    }

    /** The gap (dp) between the stacked parts of the upright pill: speed, limit sign, small text, over-limit rows. */
    const val STACK_GAP_DP = 6f

    /** The rim's width (dp): as thick as the old speed ring's green arc. */
    const val ARC_STROKE_DP = 5f

    /** How full the arc round the speed disc is (the old speed ring's arc): 0 without a live fix. */
    fun arc(speed: Int?, limit: SpeedLimit?, units: Units): Float {
        if (speed == null) return 0f
        val shown = limit?.takeIf { SpeedSign.shouldShow(it) }
        return SpeedCluster.arcFraction(speed, SpeedCluster.speedCap(shown?.let { SpeedSign.inUnit(it, units.speedUnit) }, units.speedUnit == "mph"))
    }

    /** What TalkBack says for the speed disc; [speed] null without a live fix. */
    fun speedSpoken(speed: Int?, unit: String, over: Boolean): String =
        if (speed == null) "Speed not available, GPS signal lost" else "Speed $speed $unit" + if (over) ", over the limit" else ""
}

/**
 * The one speed pill, top-left under the turn card and its panels, upright (stacked top to
 * bottom so the corner stays narrow): the current speed in a disc (red with white digits over a signposted limit) whose rim fills with
 * speed up to the limit as the old speed ring's arc did, the limit sign (dashed
 * for an estimate; shown a little larger for a few seconds after it changes)
 * and, when there is one, [secondary]. Each part is its own TalkBack item, as
 * the speed circle, the limit sign and the callout were.
 *
 * Battery: static, drawn once per fix; the only motion is the limit sign's
 * existing one-shot growth on a new limit.
 */
@Composable
fun DriveSpeedPill(
    speedMps: Double,
    units: Units,
    limit: SpeedLimit?,
    sign: SpeedSignStyle,
    /** [SpeedPill.redFill]. */
    over: Boolean,
    /** False without a live fix: the disc shows a dash, never a stale speed. */
    live: Boolean,
    /** Dead-reckoned through an outage: show the coasting estimate dimmed instead of a dash. */
    estimated: Boolean = false,
    secondary: SpeedPill.Secondary?,
    modifier: Modifier = Modifier,
    /** The limit just changed: the sign shows it large for a few seconds (a ring instead with reduced motion). */
    limitCue: Boolean = false,
    /** Over the limit: the average-speed and distance-left rows ([SpeedPill.overRows]), grown in one eased move. */
    overRows: SpeedPill.OverRows? = null,
) {
    val c = LocalOrbitColors.current
    val k = FontScaleCap.signScale(LocalDensity.current.fontScale)
    val still = LocalReduceMotion.current
    val cueScale by animateFloatAsState(if (limitCue && !still) 1.08f else 1f, tween(ReduceMotion.tweenMs(260, still)), label = "limit-cue")
    val shownLimit = limit?.takeIf { SpeedSign.shouldShow(it) }
    val speed = if (live || estimated) units.speed(speedMps) else null
    // An upright capsule: the speed on top, the limit sign under it, then the small text, so the
    // corner is narrow and leaves the map beside it free. Over the limit the rows grow at the bottom.
    Frosted(modifier, RoundedCornerShape(percent = 50)) {
      Column(
        Modifier.padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = if (secondary != null || overRows != null) 14.dp else 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(SpeedPill.STACK_GAP_DP.dp),
      ) {
            Box(
                Modifier
                    .size(SPEED_DISC_DP.dp * k)
                    .clip(CircleShape)
                    .background(if (over) c.dangerFill else c.inset)
                    .drawBehind { speedArc(SpeedPill.arc(speed, limit, units), over, c.good, c.muted) }
                    .clearAndSetSemantics { contentDescription = SpeedPill.speedSpoken(speed, units.speedUnit, over) },
                contentAlignment = Alignment.Center,
            ) {
                // The driver's most-read number: large, tabular so 99 to 100 does not jump about.
                Text(
                    speed?.toString() ?: "—",
                    // Dimmed while estimated (a coasting guess), full strength for a live measured speed.
                    color = if (over) Color.White else if (speed == null || estimated) c.muted else c.text,
                    style = tabularFigures(),
                    fontSize = cappedSp(SPEED_SP, FontScaleCap.SIGNS),
                    lineHeight = cappedSp(SPEED_SP, FontScaleCap.SIGNS),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
            if (shownLimit != null) LimitSignBox(shownLimit, sign, k, cueScale, limitCue && still, ROAD_LIMIT_SIGN_SCALE)
            if (secondary != null) {
                Column(
                    Modifier
                        .padding(horizontal = 6.dp)
                        .clearAndSetSemantics { contentDescription = secondary.spoken },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        secondary.top, color = if (secondary.over) c.dangerInk else c.text, style = tabularFigures(),
                        fontSize = cappedSp(15f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.Bold, maxLines = 1,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        secondary.bottom, color = c.muted, style = tabularFigures(),
                        fontSize = cappedSp(13f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold, maxLines = 1,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        // Over the limit: the rows grow under the speed (one eased move, a snap with reduced motion; no loop).
        AnimatedVisibility(
            visible = overRows != null,
            enter = expandVertically(OrbitMotion.spec(still)) + fadeIn(OrbitMotion.spec(still)),
            exit = shrinkVertically(OrbitMotion.spec(still)) + fadeOut(OrbitMotion.spec(still)),
        ) {
            // Kept while it eases away, so the rows do not empty before they have gone.
            val rows = remember { arrayOfNulls<SpeedPill.OverRows>(1) }
            if (overRows != null) rows[0] = overRows
            rows[0]?.let { r ->
                Column(
                    Modifier.padding(horizontal = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(SpeedPill.STACK_GAP_DP.dp),
                ) {
                    OverRowItem(r.average)
                    OverRowItem(r.remaining)
                }
            }
        }
      }
    }
}

/** One value over its small label in the over-limit rows; its own TalkBack item. */
@Composable
private fun OverRowItem(row: SpeedPill.OverRow) {
    val c = LocalOrbitColors.current
    Column(Modifier.clearAndSetSemantics { contentDescription = row.spoken }, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(row.value, color = c.text, style = tabularFigures(), fontSize = cappedSp(15f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.Center)
        Text(row.label, color = c.muted, fontSize = cappedSp(13f, FontScaleCap.HUD_WORDS), fontWeight = FontWeight.SemiBold, maxLines = 1, textAlign = TextAlign.Center)
    }
}

/**
 * The rim of the speed disc: a faint track and an arc from the top, clockwise,
 * [fraction] of the way round, in green ([good]) as the old speed ring was
 * (white on the red disc over the limit). One static drawing per fix, nothing animates.
 */
private fun DrawScope.speedArc(fraction: Float, over: Boolean, good: Color, muted: Color) {
    val stroke = SpeedPill.ARC_STROKE_DP.dp.toPx()
    val inset = stroke / 2 + 1.dp.toPx()
    val topLeft = Offset(inset, inset)
    val arcSize = Size(size.width - 2 * inset, size.height - 2 * inset)
    drawArc(if (over) Color.White.copy(alpha = 0.3f) else muted.copy(alpha = 0.25f), -90f, 360f, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
    val sweep = 360f * fraction.coerceIn(0f, 1f)
    if (sweep > 0f) drawArc(if (over) Color.White else good, -90f, sweep, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
}
