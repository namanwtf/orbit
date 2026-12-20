package org.orbitmaps.guidance

import org.orbitmaps.guidance.junction.JunctionEdge
import org.orbitmaps.guidance.junction.JunctionInput
import org.orbitmaps.guidance.junction.JunctionSchematic
import org.orbitmaps.guidance.junction.JunctionSchematics
import org.orbitmaps.guidance.junction.PathRole
import org.orbitmaps.guidance.junction.SchematicOptions
import org.orbitmaps.guidance.junction.toSvg
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JunctionSchematicTest {
    // Amsterdam and Delhi: the view must not care where on Earth it is.
    private val amsterdam = LngLat(4.9000, 52.3700)
    private val delhi = LngLat(77.2090, 28.6139)

    private fun at(c: LngLat, x: Double, y: Double) = LocalProjection(c).toLngLat(Point(x, y))

    /** Angle of a box-space vector from "up", degrees, positive to the right. */
    private fun screenAngle(from: Point, to: Point): Double = Math.toDegrees(atan2(to.x - from.x, -(to.y - from.y)))

    private fun departure(s: JunctionSchematic, pts: List<Point>): Double = screenAngle(s.center, pts[1])

    private fun save(name: String, s: JunctionSchematic) {
        val dir = System.getProperty("orbit.guidance.schematicOut") ?: return
        File(dir).mkdirs()
        File(dir, "$name.svg").writeText(s.toSvg())
    }

    private fun assertInBox(s: JunctionSchematic) {
        for (p in s.paths) for (pt in p.points) {
            assertTrue(pt.x in 0.0..1.0 && pt.y in 0.0..1.0, "${p.role} point $pt outside the box")
        }
    }

    @Test
    fun crossroadsTurnRightIsHeadingUp() {
        val c = amsterdam
        // Driving east, turning right (south); the other roads go on east and north.
        val s = JunctionSchematics.build(
            JunctionInput(
                center = c,
                routeIn = listOf(at(c, -400.0, 0.0), at(c, -150.0, 1.0), at(c, 0.0, 0.0)),
                routeOut = listOf(at(c, 0.0, 0.0), at(c, 0.0, -80.0), at(c, 2.0, -300.0)),
                others = listOf(
                    JunctionEdge(listOf(at(c, 0.0, 0.0), at(c, 300.0, 0.0)), lanes = 2),
                    // Given towards the junction: must be flipped.
                    JunctionEdge(listOf(at(c, 0.0, 200.0), at(c, 0.0, 0.0))),
                ),
            ),
        )
        assertNotNull(s)
        save("crossroads-right", s)
        assertEquals(90.0, s.headingDeg, 1.0)
        assertInBox(s)
        assertEquals(TurnDirection.RIGHT, s.exitTurn)
        // Approach enters from the bottom edge and ends at the junction.
        val a = s.approach.points
        assertTrue(a.first().y > 0.9, "approach starts at ${a.first()}")
        assertEquals(s.center.x, a.last().x, 1e-6)
        assertEquals(s.center.y, a.last().y, 1e-6)
        // Exit goes right; the straight branch goes up, the other left.
        assertTrue(s.exit.points.last().x > 0.9)
        val turns = s.branches.map { it.turn }.toSet()
        assertEquals(setOf(TurnDirection.STRAIGHT, TurnDirection.LEFT), turns)
        val straight = s.branches.first { it.turn == TurnDirection.STRAIGHT }
        assertTrue(straight.points.last().y < 0.15)
        assertTrue(straight.width > s.branches.first { it.turn == TurnDirection.LEFT }.width - 1e-9)
        // The route draws last (on top).
        assertEquals(PathRole.ROUTE_EXIT, s.paths.last().role)
        assertEquals(s.approach.points.size + s.exit.points.size - 1, s.routePath.size)
        // Straight lines simplify to their end points.
        assertEquals(2, straight.points.size)
    }

    @Test
    fun motorwayExitIsSpreadForLegibility() {
        val c = delhi
        // Heading north on a motorway; the exit diverges at about 8° to the left
        // (left-hand traffic exits on the left).
        val input = JunctionInput(
            center = c,
            routeIn = listOf(at(c, 0.0, -500.0), at(c, 0.0, 0.0)),
            routeOut = listOf(at(c, 0.0, 0.0), at(c, -15.0, 100.0), at(c, -60.0, 220.0)),
            others = listOf(JunctionEdge(listOf(at(c, 0.0, 0.0), at(c, 0.0, 400.0)), lanes = 3)),
            routeInLanes = 4, routeOutLanes = 1, routeOutIsLink = true, routeOutName = "Exit 9",
        )
        val s = JunctionSchematics.build(input)!!
        save("motorway-exit-lht", s)
        assertEquals(0.0, s.headingDeg, 1.0)
        assertInBox(s)
        val exitAngle = departure(s, s.exit.points)
        val through = departure(s, s.branches.single().points)
        assertTrue(exitAngle < through, "exit should stay on the left")
        assertTrue(through - exitAngle >= 27.0, "spread only ${through - exitAngle}°")
        // The main road stays straight; the exit bends away from it.
        assertEquals(0.0, through, 1.0)
        assertTrue(s.exit.isLink)
        assertEquals("Exit 9", s.exit.name)
        assertTrue(s.exit.width < s.branches.single().width)

        // With spreading off the true angle is kept.
        val raw = JunctionSchematics.build(input, SchematicOptions(minSeparationDeg = 0.0))!!
        val rawGap = departure(raw, raw.branches.single().points) - departure(raw, raw.exit.points)
        assertTrue(abs(rawGap) < 15.0, "raw gap $rawGap")
    }

    @Test
    fun duplicateAndDetachedEdgesAreDropped() {
        val c = amsterdam
        val s = JunctionSchematics.build(
            JunctionInput(
                center = c,
                routeIn = listOf(at(c, 0.0, -200.0), at(c, 0.0, -3.0)), // stops just short of the node
                routeOut = listOf(at(c, 0.0, 0.0), at(c, 200.0, 0.0)),
                others = listOf(
                    JunctionEdge(listOf(at(c, 0.0, 0.0), at(c, 0.0, -150.0))), // the approach road itself
                    JunctionEdge(listOf(at(c, 0.0, 0.0), at(c, 180.0, 2.0))), // duplicates the exit
                    JunctionEdge(listOf(at(c, 500.0, 500.0), at(c, 600.0, 500.0))), // nowhere near
                    JunctionEdge(listOf(at(c, 0.0, 0.0), at(c, -200.0, 0.0))), // a real branch
                ),
            ),
        )!!
        assertEquals(1, s.branches.size)
        assertEquals(TurnDirection.LEFT, s.branches.single().turn)
        assertEquals(TurnDirection.RIGHT, s.exitTurn)
    }

    @Test
    fun rejectsDegenerateInput() {
        val c = amsterdam
        assertNull(JunctionSchematics.build(JunctionInput(c, listOf(c), listOf(c, at(c, 10.0, 10.0)))))
        assertNull(JunctionSchematics.build(JunctionInput(c, listOf(at(c, 0.0, -100.0), c), listOf(c))))
    }

    @Test
    fun spreadAnglesKeepsOrderAndBounds() {
        val out = JunctionSchematics.spreadAngles(listOf(5.0, 0.0, 170.0), 30.0)
        assertEquals(0.0, out[1], 1e-9) // straight ahead is the anchor
        assertEquals(30.0, out[0], 1e-6)
        assertTrue(out[2] <= 150.0 + 1e-9)
        // Without a straight-ahead path both sides give way.
        val fork = JunctionSchematics.spreadAngles(listOf(-30.0, -25.0), 30.0)
        assertEquals(-42.5, fork[0], 1e-6)
        assertEquals(-12.5, fork[1], 1e-6)
    }

    @Test
    fun svgDrawsEveryPath() {
        val c = amsterdam
        val s = JunctionSchematics.build(
            JunctionInput(
                c,
                listOf(at(c, 0.0, -200.0), c),
                listOf(c, at(c, 150.0, 60.0)),
                listOf(JunctionEdge(listOf(c, at(c, 0.0, 200.0)))),
            ),
        )!!
        val svg = s.toSvg(256)
        assertTrue(svg.startsWith("<svg"))
        assertEquals(2 * s.paths.size, Regex("<path ").findAll(svg).count()) // casing + fill
        assertTrue("<polygon" in svg)
        assertEquals(TurnDirection.RIGHT, s.exitTurn)
    }
}
