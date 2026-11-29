package org.orbitmaps.app.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.projectOnLine

class AheadCountsTest {
    // 2 km due north along lon 77.2, then 1 km east.
    private val line = listOf(LngLat(77.2, 28.6), LngLat(77.2, 28.618), LngLat(77.21, 28.618))

    private fun index(kinds: String?, rows: String) =
        RoadFeatures.parse("""{"v":1${if (kinds != null) ",\"kinds\":$kinds" else ""},"items":[$rows]}""")

    private val rows = """
        ["signals",77.2,28.602,"",""],
        ["signals",77.2,28.6023,"",""],
        ["signals",77.20025,28.608,"",""],
        ["signals",77.2002,28.612,"",""],
        ["signals",77.205,28.618,"",""],
        ["toll",77.2001,28.615,"",""],
        ["toll",77.2081,28.618,"",""],
        ["avgspeed_start",77.2,28.603,"","zone=1;maxspeed=60"],
        ["avgspeed_start",77.2,28.6032,"","zone=2;maxspeed=60"],
        ["avgspeed_end",77.2,28.616,"","zone=1;maxspeed=60"]
    """

    @Test
    fun signalsOnTheRoadOnlyAndOnePerJunction() {
        val m = index("""["signals","toll"]""", rows).matchRoute(line)
        val signals = m.ahead.filter { it.feature.kind == "signals" }
        // 222 m and 255 m: one junction (two nodes within 60 m); 24 m off the line at 28.608: another road;
        // 19 m off at 28.612: not this road either; on the east leg: kept.
        assertEquals(2, signals.size)
        assertEquals(222.0, signals[0].at, 5.0)
    }

    @Test
    fun theTwoEndsOfDifferentZonesAreBothKept() {
        val m = index(null, rows).matchRoute(line)
        assertEquals(listOf("zone=1;maxspeed=60", "zone=2;maxspeed=60"), m.ahead.filter { it.feature.kind == "avgspeed_start" }.map { it.feature.extra })
        assertEquals(1, m.ahead.count { it.feature.kind == "avgspeed_end" })
    }

    @Test
    fun countsAheadOfTheCar() {
        val ahead = index("""["signals"]""", rows).matchRoute(line).ahead
        assertEquals(AheadCounts(2, 2), AheadCounts.of(ahead, 0.0, signalsKnown = true))
        assertEquals(AheadCounts(1, 2), AheadCounts.of(ahead, 300.0, signalsKnown = true))
        assertEquals(AheadCounts(1, 1), AheadCounts.of(ahead, 2_000.0, signalsKnown = true))
        assertEquals(AheadCounts(0, 0), AheadCounts.of(ahead, 2_950.0, signalsKnown = true))
        // A pack built before signals: no count, not 0
        assertNull(AheadCounts.of(ahead, 0.0, signalsKnown = false).lights)
        assertEquals(2, AheadCounts.of(ahead, 0.0, signalsKnown = false).tolls)
        assertEquals(AheadCounts.bucket(49.0), AheadCounts.bucket(0.0))
        assertEquals(AheadCounts.bucket(50.0), AheadCounts.bucket(99.0))
    }

    @Test
    fun knowsKindsFromTheListOrTheRows() {
        val listed = index("""["camera","signals","avgspeed_start"]""", """["camera",77.2,28.603,"",""]""")
        assertTrue(listed.knows("signals")) // listed, none mapped: a real 0
        assertTrue(listed.knows("camera"))
        assertFalse(listed.knows("fuel"))
        val old = index(null, """["camera",77.2,28.603,"",""]""")
        assertTrue(old.kinds.isEmpty())
        assertFalse(old.knows("signals")) // built before signals
        assertTrue(old.knows("camera"))
        assertTrue(index(null, rows).knows("signals"))
    }

    @Test
    fun gridMatchingEqualsTheFullProjection() {
        // A long wiggly route and features scattered near it: same offsets and distances as projecting onto the whole line.
        val wiggle = (0..400).map { i -> LngLat(113.9 + i * 0.0005, 22.5 + 0.002 * kotlin.math.sin(i / 7.0)) }
        val cum = cumulative(wiggle)
        val pts = (0 until 300).map { i -> LngLat(113.9 + i * 0.00066, 22.5 + 0.0021 * kotlin.math.sin(i / 5.0) + (i % 7 - 3) * 0.0003) }
        val json = pts.joinToString(",") { """["services",${it.lon},${it.lat},"s$it",""]""" }
        val matched = index(null, json).matchRoute(wiggle).ahead.associateBy { it.feature.label }
        var compared = 0
        for (p in pts) {
            val (off, at) = projectOnLine(wiggle, cum, p)
            val m = matched["s$p"]
            if (off <= 150.0 && at > 5 && at < cum.last() - 5) {
                if (m == null) continue // dropped as a same-name twin or a duplicate within 60 m
                assertEquals(off, m.offset, 1e-6)
                assertEquals(at, m.at, 1e-6)
                compared++
            } else {
                assertNull(m)
            }
        }
        assertTrue(compared > 50)
    }
}
