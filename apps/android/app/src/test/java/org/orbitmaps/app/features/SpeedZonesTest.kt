package org.orbitmaps.app.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.SpeedLimit
import org.orbitmaps.app.settings.SpeedWarning

class SpeedZonesTest {
    private fun row(kind: String, at: Double, extra: String, label: String = "") =
        RouteFeature(RoadFeature(kind, LngLat(0.0, 0.0), label, extra), at)

    @Test
    fun parsesTheZoneExtra() {
        assertEquals("9001" to SpeedLimit(80, "km/h"), SpeedZones.parseExtra("zone=9001;maxspeed=80"))
        assertEquals("7" to SpeedLimit(50, "mph"), SpeedZones.parseExtra("zone=7;maxspeed=50;unit=mph"))
        assertEquals("7" to null, SpeedZones.parseExtra("zone=7"))
        // newer packs may add fields; unknown ones are skipped
        assertEquals("7" to SpeedLimit(60, "km/h"), SpeedZones.parseExtra("zone=7;maxspeed=60;lanes=3"))
        assertNull(SpeedZones.parseExtra("maxspeed=60"))
        assertNull(SpeedZones.parseExtra(""))
    }

    @Test
    fun zonesPairStartAndEndInRouteOrder() {
        val ahead = listOf(
            row("avgspeed_start", 1_000.0, "zone=1;maxspeed=80", "Tunnel section"),
            // the other carriageway's zone: its end comes first on this route, so it is not ours
            row("avgspeed_end", 1_020.0, "zone=2;maxspeed=80"),
            row("avgspeed_start", 6_010.0, "zone=2;maxspeed=80"),
            row("avgspeed_end", 6_000.0, "zone=1;maxspeed=80"),
            // a zone whose ends are too close together (mapping slip)
            row("avgspeed_start", 8_000.0, "zone=3"),
            row("avgspeed_end", 8_100.0, "zone=3"),
            // a start without an end on this route
            row("avgspeed_start", 9_000.0, "zone=4"),
        ).sortedBy { it.at }
        val zones = SpeedZones.along(ahead)
        assertEquals(1, zones.size)
        val z = zones[0]
        assertEquals("1", z.id)
        assertEquals(1_000.0, z.start, 1e-9)
        assertEquals(6_000.0, z.end, 1e-9)
        assertEquals(SpeedLimit(80, "km/h"), z.limit)
        assertEquals("Tunnel section", z.name)
        assertEquals(5_000.0, z.length, 1e-9)
    }

    private val zone = SpeedZone("1", 1_000.0, 6_000.0, SpeedLimit(80, "km/h"), "")
    private val route = Any()

    @Test
    fun entryAverageRemainingAndExit() {
        val t = ZoneTracker()
        assertNull(t.update(listOf(zone), 900.0, 0.0, route, SpeedWarning.PLUS_5).shown)
        val enter = t.update(listOf(zone), 1_010.0, 5.0, route, SpeedWarning.PLUS_5)
        assertTrue(enter.events.single() is ZoneTracker.Event.Entered)
        assertNotNull(enter.shown)
        assertNull(enter.shown!!.averageKmh) // too early to say
        assertEquals(4_990.0, enter.shown!!.leftM, 1e-9)
        // 20 m/s (72 km/h) for 100 s
        var u = enter
        for (i in 1..100) u = t.update(listOf(zone), 1_010.0 + 20.0 * i, 5.0 + i, route, SpeedWarning.PLUS_5)
        assertEquals(72.0, u.shown!!.averageKmh!!, 1e-6)
        assertEquals(6_000.0 - 3_010.0, u.shown!!.leftM, 1e-6)
        assertFalse(u.shown!!.over)
        assertTrue(u.events.isEmpty())
        // out at the end
        var out: ZoneTracker.Update? = null
        for (i in 101..300) {
            out = t.update(listOf(zone), 1_010.0 + 20.0 * i, 5.0 + i, route, SpeedWarning.PLUS_5)
            if (out.events.isNotEmpty()) break
        }
        val left = out!!.events.single() as ZoneTracker.Event.Left
        assertEquals(72.0, left.averageKmh!!, 1e-6)
        assertFalse(left.over)
        assertNull(out.shown)
        assertFalse(t.inZone)
        // no re-entry past the end
        assertNull(t.update(listOf(zone), 6_100.0, 300.0, route, SpeedWarning.PLUS_5).shown)
    }

    @Test
    fun averageOverTheLimitTurnsRed() {
        val t = ZoneTracker()
        t.update(listOf(zone), 1_000.0, 0.0, route, SpeedWarning.PLUS_5)
        // 25 m/s = 90 km/h against 80 (+5 % = 84)
        var u: ZoneTracker.Update? = null
        for (i in 1..20) u = t.update(listOf(zone), 1_000.0 + 25.0 * i, i.toDouble(), route, SpeedWarning.PLUS_5)
        assertEquals(90.0, u!!.shown!!.averageKmh!!, 1e-6)
        assertTrue(u.shown!!.over)
        // with +10 % (88) still over; a zone without a limit is never red
        assertTrue(ZoneTracker.isOver(90.0, SpeedLimit(80, "km/h"), SpeedWarning.PLUS_10))
        assertFalse(ZoneTracker.isOver(86.0, SpeedLimit(80, "km/h"), SpeedWarning.PLUS_10))
        assertFalse(ZoneTracker.isOver(150.0, null, SpeedWarning.AT_LIMIT))
        // mph zone: 50 mph = 80.5 km/h
        assertTrue(ZoneTracker.isOver(84.0, SpeedLimit(50, "mph"), SpeedWarning.AT_LIMIT))
        assertFalse(ZoneTracker.isOver(80.0, SpeedLimit(50, "mph"), SpeedWarning.AT_LIMIT))
    }

    @Test
    fun aRerouteInsideTheZoneKeepsTheAverage() {
        val t = ZoneTracker()
        t.update(listOf(zone), 1_000.0, 0.0, route, SpeedWarning.PLUS_5)
        for (i in 1..10) t.update(listOf(zone), 1_000.0 + 20.0 * i, i.toDouble(), route, SpeedWarning.PLUS_5)
        // New route from the car: the same zone, other metres; the jump is not counted as driving.
        val rerouted = Any()
        val moved = zone.copy(start = -1_200.0, end = 3_800.0)
        val u = t.update(listOf(moved), 0.0, 11.0, rerouted, SpeedWarning.PLUS_5)
        assertTrue(u.events.isEmpty())
        assertEquals(3_800.0, u.shown!!.leftM, 1e-9)
        val v = t.update(listOf(moved), 20.0, 12.0, rerouted, SpeedWarning.PLUS_5)
        // 220 m in 12 s (the fix across the reroute adds no distance)
        assertEquals(220.0 / 12.0 * 3.6, v.shown!!.averageKmh!!, 1e-6)
    }

    @Test
    fun aRouteThatNoLongerGoesThroughLeavesTheZone() {
        val t = ZoneTracker()
        t.update(listOf(zone), 1_500.0, 0.0, route, SpeedWarning.PLUS_5)
        val u = t.update(emptyList(), 0.0, 1.0, Any(), SpeedWarning.PLUS_5)
        assertTrue(u.events.single() is ZoneTracker.Event.Left)
        assertNull(u.shown)
    }

    @Test
    fun noZonesNothingChanges() {
        val t = ZoneTracker()
        repeat(5) { assertEquals(ZoneTracker.Update(null, emptyList()), t.update(emptyList(), it * 100.0, it.toDouble(), route, SpeedWarning.PLUS_5)) }
        // nor right before a zone's end
        assertNull(t.update(listOf(zone), 5_950.0, 10.0, route, SpeedWarning.PLUS_5).shown)
    }

    @Test
    fun backToBackZonesExitThenEnter() {
        val next = SpeedZone("2", 6_000.0, 9_000.0, SpeedLimit(100, "km/h"), "")
        val t = ZoneTracker()
        t.update(listOf(zone, next), 5_800.0, 0.0, route, SpeedWarning.PLUS_5)
        val u = t.update(listOf(zone, next), 6_010.0, 5.0, route, SpeedWarning.PLUS_5)
        assertEquals(2, u.events.size)
        assertTrue(u.events[0] is ZoneTracker.Event.Left)
        assertTrue(u.events[1] is ZoneTracker.Event.Entered)
        assertEquals("2", u.shown!!.zone.id)
    }
}
