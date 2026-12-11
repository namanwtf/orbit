package org.orbitmaps.app.nav

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.location.fusion.Fix
import org.orbitmaps.app.location.roads.MatchTrigger
import org.orbitmaps.app.location.roads.MatchedRoads
import org.orbitmaps.app.location.roads.RoadJudge
import org.orbitmaps.app.location.roads.RoadPath
import org.orbitmaps.app.location.roads.Suspicion

/**
 * Main road or service road, flyover or the road under it, while navigating:
 * which one the car is on, where to draw it, and when that calls for a new
 * route at once.
 *
 *  1. every measured fix goes to the [RoadJudge] with the route as a candidate;
 *  2. only while the road is in doubt ([Suspicion]: the fixes beside the
 *     route, the course leaving it, another road close by) and no more often
 *     than [MatchTrigger] allows, the last fixes are matched onto the pack's
 *     road graph on the phone ([match], off the main thread, one at a time),
 *     and the matched path joins the judge's candidates;
 *  3. a car judged on another road is drawn on that road ([Step.shown]) and,
 *     once that is settled, shows that road's speed limit ([Step.other]) and
 *     asks for a new route from there ([ParallelReroute]).
 *
 * Nothing runs while the car is on its route with nothing in doubt except
 * the judge's few projections per fix; no timer, no polling, no network.
 * Dead-reckoned fixes (a tunnel) are not judged: they follow the route by
 * construction.
 *
 * Call [onFix] from one thread (the view model's); [match]'s answer comes back
 * on [scope], which must be that same thread.
 */
class ParallelRoads(
    private val scope: CoroutineScope,
    /** The on-device match of a trail of fixes (oldest first), null when there is none; runs off the main thread itself. */
    private val match: suspend (List<Fix>) -> RoadPath?,
) {
    /**
     * After one fix: the judge's [verdict]; [shown] and [bearing] where to draw a car judged on
     * another road (null on the route, where the route snapping draws it, and past the end of the
     * matched road, where the fix is drawn as it is); [reroute] a new route to ask for now; [other] the road
     * beside the route the car is settled on, whose speed limit the sign shows ([OtherRoadSettle]).
     */
    data class Step(
        val verdict: RoadJudge.Verdict?,
        val shown: LngLat?,
        val bearing: Double?,
        val reroute: ParallelReroute.Ask?,
        val other: OtherRoad? = null,
    )

    private val judge = RoadJudge()
    private val trigger = MatchTrigger()
    private val suspicion = Suspicion()
    private val reroutes = ParallelReroute()
    private val settle = OtherRoadSettle()
    private var job: Job? = null

    /** A match is being worked out. */
    val matching: Boolean get() = job?.isActive == true

    /** A new trip: nothing carries over (the reroute cooldown included). */
    fun reset() {
        job?.cancel()
        job = null
        judge.reset()
        trigger.reset()
        suspicion.reset()
        reroutes.reset()
        settle.reset()
    }

    /**
     * One measured fix while navigating [route]; [near] is Ferrostar's progress along the route line
     * (where to look first), [busy] a new route is already being fetched.
     */
    fun onFix(fix: Fix, route: RoadPath, near: Double?, busy: Boolean): Step {
        if (judge.route !== route) {
            // A new route (this one's reroute, Ferrostar's, a new trip): what the fixes said against the
            // old one says nothing about it. The cooldown stays, so two reroutes never follow at once.
            job?.cancel()
            job = null
            trigger.reset()
            suspicion.reset()
            settle.reset()
            judge.setRoute(route)
        }
        if (fix.estimated) return Step(null, null, null, null, settle.update(null, fix.timeMs))
        val v = judge.onFix(fix, near)
        if (trigger.due(fix.timeMs, fix.position, suspicion.update(v, fix))) {
            MatchedRoads.trail(judge.window)?.let { ask(it, fix, route) }
        }
        val ask = reroutes.decide(v, fix.timeMs, fix.speedMps ?: 0.0, busy, fix.courseDeg)
        val other = v?.takeIf { !it.onRoute && ParallelReroute.onPath(it, fix.courseDeg, ParallelReroute.SHOWN_BEYOND_M) }?.measure
        return Step(v, other?.point, other?.bearing, ask, settle.update(v, fix.timeMs))
    }

    private fun ask(trail: List<Fix>, fix: Fix, route: RoadPath) {
        trigger.asked(fix.timeMs, fix.position)
        job = scope.launch {
            val path = try {
                match(trail)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            // Answered for a route since replaced: the judge started afresh, this says nothing to it.
            if (judge.route !== route) return@launch
            val offer = path?.let { judge.offer(it) }
            // The route confirmed, or no road found (outside the downloaded regions): settled, no asking again
            // soon. A car on another road keeps being matched until its new route comes: the road ahead of
            // it is where the new route starts.
            trigger.answered(agrees = offer?.let { it.agrees && it.id == RoadPath.ROUTE_ID } ?: true)
        }
    }
}
