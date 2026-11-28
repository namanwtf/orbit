package org.orbitmaps.transit

import org.orbitmaps.transit.internal.INF
import org.orbitmaps.transit.internal.Journey
import org.orbitmaps.transit.internal.NO_DROPOFF
import org.orbitmaps.transit.internal.NO_PICKUP
import org.orbitmaps.transit.internal.Raptor
import org.orbitmaps.transit.internal.ServiceDays
import java.time.LocalDate
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Cross-checks RAPTOR against a straightforward Connection Scan (CSA) over the
 * same model (access/egress walks, slack, minimum change times, footpaths
 * relaxed once after each ride, pick-up/drop-off flags): earliest arrivals
 * must agree for every stop pair and many departure times, and every journey
 * RAPTOR returns must be feasible when replayed.
 */
class RaptorReferenceTest {
    @Test
    fun `raptor matches connection scan on every stop pair`() {
        val c = ReferenceCheck(Fixture.pack)
        val dates = listOf(LocalDate.of(2026, 3, 2), LocalDate.of(2026, 3, 7), LocalDate.of(2026, 5, 1), LocalDate.of(2026, 7, 4))
        val n = Fixture.pack.stopCount
        val pairs = (0 until n).flatMap { o -> (0 until n).filter { it != o }.map { o to it } }
        c.run(dates, (4 * 3600 until 26 * 3600 step 7 * 60 + 13).toList(), pairs)
        assertTrue(c.compared > 10_000 && c.reachable > c.compared / 4, "compared=${c.compared} reachable=${c.reachable}")
    }

    /** Opt-in check on a real pack: ./gradlew test -PcheckPack=/path/to/pack.bin */
    @Test
    fun `raptor matches connection scan on an external pack`() {
        val path = System.getProperty("orbit.transit.checkPack") ?: return
        val pack = TransitPack.open(java.io.File(path))
        val c = ReferenceCheck(pack)
        val rnd = Random(42)
        val first = pack.firstServiceDay
        val dates = List(3) { first.plusDays(rnd.nextLong(0, minOf(pack.lastServiceDay.toEpochDay() - first.toEpochDay() + 1, 28))) }
        val pairs = List(300) { rnd.nextInt(pack.stopCount) to rnd.nextInt(pack.stopCount) }.filter { it.first != it.second }
        val times = List(4) { rnd.nextInt(5 * 3600, 23 * 3600) }
        c.run(dates, times, pairs)
        println("checked ${c.compared} queries on $path, ${c.reachable} reachable, all equal")
    }
}

internal class ReferenceCheck(private val pack: TransitPack) {
    private val options = RouterOptions(maxTransfers = 15, maxAccessWalkMeters = 400.0, maxEgressWalkMeters = 400.0)
    var compared = 0
    var reachable = 0

    private class Conn(val dep: Int, val arr: Int, val inst: Int, val from: Int, val to: Int, val pickup: Boolean, val dropoff: Boolean)

    private fun connections(days: ServiceDays): List<Conn> {
        val out = ArrayList<Conn>()
        for (t in 0 until pack.tripCount) {
            val p = pack.tripPattern[t]
            val base = pack.patternStopStart[p]
            val k = pack.patternStopStart[p + 1] - base
            for (o in 0..2) {
                if (!pack.active(pack.tripService[t], days.dayIndex[o])) continue
                for (i in 0 until k - 1) {
                    out.add(
                        Conn(
                            pack.departure(t, i) + days.shift[o], pack.arrival(t, i + 1) + days.shift[o], t * 3 + o,
                            pack.patternStops[base + i], pack.patternStops[base + i + 1],
                            pack.patternFlags[base + i].toInt() and NO_PICKUP == 0,
                            pack.patternFlags[base + i + 1].toInt() and NO_DROPOFF == 0,
                        ),
                    )
                }
            }
        }
        out.sortWith(compareBy({ it.dep }, { it.arr }))
        return out
    }

    private fun csa(conns: List<Conn>, t0: Int, access: List<Pair<Int, Int>>, egress: List<Pair<Int, Int>>): Int {
        val ready = IntArray(pack.stopCount) { INF }
        for ((s, w) in access) ready[s] = minOf(ready[s], t0 + w)
        val egr = IntArray(pack.stopCount) { -1 }
        for ((s, w) in egress) if (egr[s] < 0 || w < egr[s]) egr[s] = w
        val reached = BooleanArray(pack.tripCount * 3)
        var best = INF
        val bound = t0 + options.maxTripDurationSec
        for (c in conns) {
            if (c.dep < t0) continue
            if (c.dep >= best) break
            if (!reached[c.inst]) {
                if (!(c.pickup && ready[c.from] <= c.dep)) continue
                reached[c.inst] = true
            }
            if (!c.dropoff || c.arr >= bound) continue
            val a = c.arr
            if (egr[c.to] >= 0) best = minOf(best, a + egr[c.to])
            val same = a + maxOf(pack.stopMinChange[c.to], options.transferSlackSec)
            if (same < ready[c.to]) ready[c.to] = same
            for (x in pack.xferStart[c.to] until pack.xferStart[c.to + 1]) {
                val w = maxOf(pack.xferMinSec[x], options.walkSec(pack.xferMeters[x].toDouble()))
                val tgt = pack.xferTarget[x]
                if (a + w + options.transferSlackSec < ready[tgt]) ready[tgt] = a + w + options.transferSlackSec
            }
        }
        return best
    }

    private fun walkList(stop: Int, radius: Double): List<Pair<Int, Int>> {
        val s = pack.stop(stop)
        return pack.nearbyStops(s.lat, s.lon, radius).map { it.first to options.walkSec(it.second) }
    }

    /** Replays a journey against the timetable; fails if any step is impossible. */
    private fun replay(j: Journey, days: ServiceDays, t0: Int): Int {
        var ready = t0 + j.accessSec
        for ((i, r) in j.rides.withIndex()) {
            val p = pack.tripPattern[r.trip]
            val base = pack.patternStopStart[p]
            assertTrue(pack.active(pack.tripService[r.trip], days.dayIndex[r.day]), "service not running")
            assertTrue(pack.patternFlags[base + r.boardPos].toInt() and NO_PICKUP == 0, "boarding where pick-up is forbidden")
            assertTrue(pack.patternFlags[base + r.alightPos].toInt() and NO_DROPOFF == 0, "alighting where drop-off is forbidden")
            assertTrue(r.boardPos < r.alightPos)
            val dep = pack.departure(r.trip, r.boardPos) + days.shift[r.day]
            assertTrue(ready <= dep, "missed the vehicle by ${ready - dep}s")
            ready = pack.arrival(r.trip, r.alightPos) + days.shift[r.day] + (if (i < j.changeWalkSec.size) j.changeWalkSec[i] else 0)
        }
        val last = j.rides.last()
        return pack.arrival(last.trip, last.alightPos) + days.shift[last.day] + j.egressSec
    }

    fun run(dates: List<LocalDate>, times: List<Int>, pairs: List<Pair<Int, Int>>) {
        val raptor = Raptor(pack)
        for (date in dates) {
            val days = ServiceDays(pack, date)
            val conns = connections(days)
            for (t0 in times) {
                for ((o, d) in pairs) {
                    val access = walkList(o, options.maxAccessWalkMeters)
                    val egress = walkList(d, options.maxEgressWalkMeters)
                    val want = csa(conns, t0, access, egress)
                    val journeys = raptor.search(days, t0, access, egress, options)
                    val got = journeys.minOfOrNull { it.arrival } ?: INF
                    if (want != got) fail("$date t0=$t0 ${pack.stop(o).gtfsId} -> ${pack.stop(d).gtfsId}: csa=$want raptor=$got")
                    for (j in journeys) {
                        assertEquals(j.arrival, replay(j, days, t0))
                        raptor.departLater(j)
                        assertEquals(j.arrival, replay(j, days, t0), "departLater broke the journey")
                    }
                    // Pareto: more rides only when strictly earlier
                    for ((a, b) in journeys.zipWithNext()) {
                        assertTrue(b.rides.size > a.rides.size && b.arrival < a.arrival)
                    }
                    compared++
                    if (want != INF) reachable++
                }
            }
        }
    }
}
