package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.orbitmaps.app.location.roads.Measure
import org.orbitmaps.app.location.roads.RoadJudge
import org.orbitmaps.app.location.roads.RoadPart
import org.orbitmaps.app.location.roads.RoadPath
import org.orbitmaps.app.location.roads.RoadScenes
import org.orbitmaps.app.location.roads.RoadScenes.at

class ParallelRerouteTest {
    private val route = RoadScenes.route(RoadScenes.MAIN) { l -> listOf(RoadPart(0.0, l.length, name = "NH 24", roadClass = "trunk")) }
    private val service = RoadScenes.path("s", RoadScenes.SERVICE) { l -> listOf(RoadPart(0.0, l.length, name = "Service Road", roadClass = "service_other")) }

    private fun verdict(
        path: RoadPath = service,
        fixes: Int = 3,
        sinceMs: Long = 0,
        apart: Double? = 20.0,
        routePath: RoadPath? = route,
        along: Double = 1_000.0,
    ) = RoadJudge.Verdict(
        path,
        Measure(along, 2.0, -2.0, at(RoadScenes.SERVICE_W, along - 500), 0.0),
        fixes,
        sinceMs,
        Measure(along, 20.0, -20.0, at(0.0, along - 500), 0.0),
        apart,
        ambiguous = true,
        routePath = routePath,
    )

    @Test
    fun settledOnTheOtherRoadAskedForOnceThenCoolsDown() {
        val r = ParallelReroute()
        val ask = r.decide(verdict(), 2_000, 15.0, busy = false)
        assertNotNull(ask)
        assertEquals(at(RoadScenes.SERVICE_W, 500.0), ask!!.from)
        assertEquals(0.0, ask.bearing, 1e-9)
        assertEquals("On Service Road. Rerouting.", ask.notice)
        assertNull(r.decide(verdict(), 2_000 + ParallelReroute.COOLDOWN_MS - 1, 15.0, busy = false))
        assertNotNull(r.decide(verdict(), 2_000 + ParallelReroute.COOLDOWN_MS, 15.0, busy = false))
        r.reset()
        assertNotNull(r.decide(verdict(), 2_001, 15.0, busy = false))
    }

    @Test
    fun notYetNotOnTheRouteNotStandingNotBusy() {
        val r = ParallelReroute()
        assertNull(r.decide(null, 10_000, 15.0, busy = false))
        assertNull(r.decide(verdict(path = route, apart = 0.0), 10_000, 15.0, busy = false))
        assertNull(r.decide(verdict(fixes = 2), 10_000, 15.0, busy = false))
        assertNull(r.decide(verdict(sinceMs = 9_000), 10_000, 15.0, busy = false))
        // Two lanes of one road are not two roads.
        assertNull(r.decide(verdict(apart = 6.0), 10_000, 15.0, busy = false))
        assertNull(r.decide(verdict(apart = null), 10_000, 15.0, busy = false))
        assertNull(r.decide(verdict(), 10_000, 1.0, busy = false))
        assertNull(r.decide(verdict(), 10_000, 15.0, busy = true))
        assertNotNull(r.decide(verdict(), 10_000, 15.0, busy = false))
    }

    @Test
    fun theNoticeSaysWhichRoad() {
        fun said(mine: RoadPart, theirs: RoadPart?): String {
            val p = RoadScenes.path("p", RoadScenes.SERVICE) { l -> listOf(mine.copy(startM = 0.0, endM = l.length)) }
            val rp = RoadScenes.route(RoadScenes.MAIN) { l -> listOfNotNull(theirs?.copy(startM = 0.0, endM = l.length)) }
            return ParallelReroute.notice(verdict(path = p, routePath = rp))
        }
        val trunk = RoadPart(0.0, 0.0, name = "NH 24", roadClass = "trunk")
        assertEquals("On the flyover. Rerouting.", said(trunk.copy(bridge = true), trunk))
        assertEquals("On the road below the flyover. Rerouting.", said(trunk, trunk.copy(bridge = true)))
        assertEquals("On Service Road. Rerouting.", said(RoadPart(0.0, 0.0, name = "Service Road"), trunk))
        assertEquals("On the service road. Rerouting.", said(RoadPart(0.0, 0.0, roadClass = "service_other"), trunk))
        assertEquals("On the road beside the route. Rerouting.", said(RoadPart(0.0, 0.0, name = "NH 24", roadClass = "trunk"), trunk))
        assertEquals("On the road beside the route. Rerouting.", said(RoadPart(0.0, 0.0), null))
    }

    @Test
    fun onASlipRoadTheNoticeNamesTheRoadItLeadsOnto() {
        val p = RoadScenes.path("p", RoadScenes.SERVICE) { l ->
            listOf(RoadPart(0.0, 1_200.0, roadClass = "trunk", use = "ramp"), RoadPart(1_200.0, l.length, name = "Service Road", roadClass = "service_other"))
        }
        assertEquals("On Service Road. Rerouting.", ParallelReroute.notice(verdict(path = p, along = 1_000.0)))
    }
}
