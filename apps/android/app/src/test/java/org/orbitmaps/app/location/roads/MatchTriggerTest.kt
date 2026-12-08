package org.orbitmaps.app.location.roads

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.location.fusion.Fix
import org.orbitmaps.app.location.roads.RoadScenes.at

class MatchTriggerTest {
    @Test
    fun onlyWhenWantedOneAtATimeAndSpacedOut() {
        val t = MatchTrigger()
        assertFalse(t.due(0, at(0.0, 0.0), wanted = false))
        assertTrue(t.due(0, at(0.0, 0.0), wanted = true))
        t.asked(0, at(0.0, 0.0))
        // In flight: nothing more, however long.
        assertFalse(t.due(60_000, at(0.0, 2_000.0), wanted = true))
        t.answered(agrees = false)
        // Too soon, or not moved far enough.
        assertFalse(t.due(MatchTrigger.MIN_GAP_MS - 1, at(0.0, 500.0), wanted = true))
        assertFalse(t.due(MatchTrigger.MIN_GAP_MS, at(0.0, MatchTrigger.MIN_MOVE_M - 1), wanted = true))
        assertTrue(t.due(MatchTrigger.MIN_GAP_MS, at(0.0, MatchTrigger.MIN_MOVE_M + 1), wanted = true))
    }

    @Test
    fun anAnswerThatAgreesMakesTheNextWait() {
        val t = MatchTrigger()
        t.asked(0, at(0.0, 0.0))
        t.answered(agrees = true)
        assertFalse(t.due(MatchTrigger.MIN_GAP_MS, at(0.0, 100.0), wanted = true))
        assertFalse(t.due(MatchTrigger.SETTLED_GAP_MS, at(0.0, MatchTrigger.SETTLED_MOVE_M - 1), wanted = true))
        assertTrue(t.due(MatchTrigger.SETTLED_GAP_MS, at(0.0, MatchTrigger.SETTLED_MOVE_M + 1), wanted = true))
        t.reset()
        assertTrue(t.due(1, at(0.0, 0.0), wanted = true))
    }

    private fun verdict(route: Measure?, onRoute: Boolean = true, ambiguous: Boolean = false): RoadJudge.Verdict {
        val path = if (onRoute) RoadScenes.route(RoadScenes.MAIN) else RoadScenes.path("s", RoadScenes.SERVICE)
        return RoadJudge.Verdict(path, route ?: Measure(0.0, 0.0, 0.0, at(0.0, 0.0), 0.0), 3, 0, route, if (onRoute) 0.0 else 20.0, ambiguous)
    }

    private fun m(signed: Double, bearing: Double = 0.0) = Measure(500.0, kotlin.math.abs(signed), signed, at(0.0, 500.0), bearing)

    private fun fix(course: Double = 0.0, speed: Double = 15.0) = Fix(at(0.0, 500.0), 0, 10.0, speed, course, 3.0)

    @Test
    fun theRouteAloneRaisesTheDoubtWhenTheFixesSitBesideIt() {
        val s = Suspicion()
        // Fixes on the route: no doubt.
        repeat(5) { assertFalse(s.update(verdict(m(2.0)), fix())) }
        // One fix 20 m beside it is smoothed, a few are a doubt.
        assertFalse(s.update(verdict(m(-15.0)), fix()))
        var raised = false
        repeat(4) { raised = s.update(verdict(m(-15.0)), fix()) }
        assertTrue(raised)
    }

    @Test
    fun theCourseLeavingTheRouteRaisesTheDoubt() {
        val s = Suspicion()
        assertFalse(s.update(verdict(m(0.0)), fix(course = 12.0)))
        assertTrue(s.update(verdict(m(0.0)), fix(course = 12.0)))
        // Slow: the course says nothing.
        val slow = Suspicion()
        repeat(4) { assertFalse(slow.update(verdict(m(0.0)), fix(course = 30.0, speed = 3.0))) }
    }

    @Test
    fun offTheRouteOrAmbiguousStaysInDoubt() {
        assertTrue(Suspicion().update(verdict(m(-20.0), onRoute = false), fix()))
        assertTrue(Suspicion().update(verdict(m(0.0), ambiguous = true), fix()))
        assertFalse(Suspicion().update(null, fix()))
        // No route (a free drive): only ambiguity.
        val free = RoadJudge.Verdict(RoadScenes.path("s", RoadScenes.SERVICE), m(0.0), 3, 0, null, null, ambiguous = false)
        assertFalse(Suspicion().update(free, fix(course = 40.0)))
        assertTrue(Suspicion().update(free.copy(ambiguous = true), fix()))
    }
}
