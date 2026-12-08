package org.orbitmaps.app.guidance

import org.orbitmaps.app.lanes.JunctionLaneCounts
import org.orbitmaps.app.lanes.JunctionLanes
import org.orbitmaps.app.lanes.RouteLanes
import org.orbitmaps.app.nav.Lane
import org.orbitmaps.guidance.lanes.LaneIndication
import org.orbitmaps.guidance.lanes.LaneSource
import org.orbitmaps.guidance.lanes.LaneSplit
import org.orbitmaps.guidance.lanes.LaneState
import org.orbitmaps.guidance.lanes.LaneStrip
import org.orbitmaps.guidance.phrasing.ManeuverKind
import uniffi.ferrostar.Route
import org.orbitmaps.guidance.DrivingSide as GDrivingSide
import org.orbitmaps.guidance.phrasing.Maneuver as GManeuver

/**
 * Estimated lanes where the router has no lane list for a maneuver but the
 * map has lane counts: guidance-core's [LaneSplit] rule over the counts the
 * route's on-device trace found at the junction ([JunctionLanes]).
 *
 * Only at a split: a fork or keep, an exit or slip road, or a slight turn,
 * where exactly one other way leaves the node (with two or more, which one is
 * the other branch is not known, so nothing is shown).
 *
 * Valhalla gives a way without a `lanes` tag one lane, so a count of 1 on a
 * branch can be "one lane" or "not tagged". The strip is shown only when both
 * readings give the same lanes: a 1-lane link off a 3-lane road whose main
 * branch keeps 2 lanes reads the same either way; a 1 where the counts would
 * otherwise put 2 lanes on that branch does not, and gives nothing.
 */
object LaneEstimates {
    /** The maneuvers an estimate is made for. */
    fun eligible(m: GManeuver): Boolean {
        val dir = m.direction ?: return false
        if (dir.side == 0) return false
        return when (m.kind) {
            ManeuverKind.KEEP, ManeuverKind.OFF_RAMP, ManeuverKind.ON_RAMP -> true
            ManeuverKind.TURN -> dir.isSlight
            else -> false
        }
    }

    /** The estimated strip for [m] at junction [j], or null. */
    fun at(j: JunctionLanes?, m: GManeuver, side: GDrivingSide): LaneStrip? {
        if (j == null || !eligible(m)) return null
        val dir = m.direction ?: return null
        val other = j.others.singleOrNull() ?: return null
        val counts = readings(j.taken).flatMap { k -> readings(other).map { o -> LaneSplit.counts(j.approach, k, o) } }.distinct()
        // Every reading of an untagged-or-one count must agree, and give a split.
        if (counts.size != 1 || counts[0] == null) return null
        return LaneSplit.estimate(j.approach, j.taken.takeIf { it >= 2 }, other.takeIf { it >= 2 }, dir, side)
    }

    /** What a Valhalla lane count can mean: 1 is one lane or no `lanes` tag; 0 or less is unknown. */
    private fun readings(count: Int): List<Int?> = when {
        count >= 2 -> listOf(count)
        count == 1 -> listOf(1, null)
        else -> listOf(null)
    }

    /**
     * The estimate for the maneuver ending each step of [route] (null where
     * there is none), from the junction counts of its trace when they cover
     * the route's own line ([JunctionLaneCounts.lastIndex]).
     */
    fun forRoute(route: Route, maneuvers: List<GManeuver>, sides: List<GDrivingSide>, junctions: JunctionLaneCounts?): List<LaneStrip?> {
        val points = route.geometry.size
        if (junctions == null || junctions.lastIndex != points - 1 || points < 2) return List(route.steps.size) { null }
        val ends = RouteLanes.stepEnds(route, points)
        return route.steps.indices.map { i ->
            val m = maneuvers.getOrNull(i) ?: return@map null
            runCatching { at(junctions.at(ends[i]), m, sides.getOrElse(i) { GDrivingSide.RIGHT }) }.getOrNull()
        }
    }

    /** Whether [strip] is an estimate (to be drawn and described as one, and never spoken). */
    fun isEstimate(strip: LaneStrip?): Boolean = strip?.source == LaneSource.INFERRED

    /** [strip] as the turn card's lanes, in the router's spellings ("slight left", "straight"). */
    fun toLanes(strip: LaneStrip): List<Lane> = strip.lanes.map { c ->
        val valid = c.state != LaneState.NOT_VALID
        Lane(c.indications.map(::spelled), valid, if (valid) c.highlight?.let(::spelled) else null)
    }

    private fun spelled(i: LaneIndication): String = when (i) {
        LaneIndication.THROUGH -> "straight"
        LaneIndication.REVERSE -> "uturn"
        else -> i.osm.replace('_', ' ')
    }
}
