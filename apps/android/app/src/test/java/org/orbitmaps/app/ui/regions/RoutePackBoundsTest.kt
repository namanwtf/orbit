package org.orbitmaps.app.ui.regions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.crossesBbox
import org.orbitmaps.app.packs.PackFile
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.RegionPack

class RoutePackBoundsTest {
    private val sha = "c".repeat(64)

    private fun region(id: String, bbox: List<Double>) = RegionPack(
        id = id, name = id, bbox = bbox,
        center = listOf((bbox[0] + bbox[2]) / 2, (bbox[1] + bbox[3]) / 2),
        version = "1",
        files = mapOf(PackKind.MAP to PackFile("$id.pmtiles", 1_000_000L, sha)),
    )

    // Three packs in a row along the equator, none overlapping, plus one far to the north.
    private val west = region("west", listOf(0.0, 0.0, 2.0, 2.0))
    private val mid = region("mid", listOf(5.0, 0.0, 7.0, 2.0))
    private val east = region("east", listOf(10.0, 0.0, 12.0, 2.0))
    private val north = region("north", listOf(0.0, 40.0, 2.0, 42.0))
    private val all = listOf(west, mid, east, north)

    @Test
    fun aRouteThroughNoPackBoundsCrossesNothing() {
        val line = listOf(LngLat(20.0, 20.0), LngLat(25.0, 25.0))
        assertTrue(RoutePackBounds.crossed(line, all).isEmpty())
    }

    @Test
    fun aRouteThroughOnePackBound() {
        val line = listOf(LngLat(-1.0, 1.0), LngLat(1.0, 1.0)) // ends in "west"
        assertEquals(listOf("west"), RoutePackBounds.crossed(line, all).map { it.id })
    }

    @Test
    fun aRouteThroughSeveralPackBoundsInCatalogueOrder() {
        // One long west-to-east segment: no vertex sits inside mid, but the segment passes through it.
        val line = listOf(LngLat(-1.0, 1.0), LngLat(13.0, 1.0))
        assertEquals(listOf("west", "mid", "east"), RoutePackBounds.crossed(line, all).map { it.id })
    }

    @Test
    fun aSegmentCrossingAPackWithNoVertexInsideStillCounts() {
        // Straight through "mid" (5..7): both vertices are outside, the middle is not sampled at all.
        assertTrue(crossesBbox(mid.bbox, listOf(LngLat(4.0, 1.0), LngLat(8.0, 1.0))))
        // A line that stays clear of the box is not crossed.
        assertFalse(crossesBbox(mid.bbox, listOf(LngLat(4.0, 3.0), LngLat(8.0, 3.0))))
        // A single point: inside counts, outside does not.
        assertTrue(crossesBbox(mid.bbox, listOf(LngLat(6.0, 1.0))))
        assertFalse(crossesBbox(mid.bbox, listOf(LngLat(6.0, 9.0))))
        // Degenerate inputs.
        assertFalse(crossesBbox(mid.bbox, emptyList()))
        assertFalse(crossesBbox(listOf(1.0, 2.0), listOf(LngLat(1.0, 1.0))))
    }

    @Test
    fun packsAlreadyOnThePhoneAreExcluded() {
        val line = listOf(LngLat(-1.0, 1.0), LngLat(13.0, 1.0))
        assertEquals(listOf("west", "east"), RoutePackBounds.crossed(line, all, installed = setOf("mid")).map { it.id })
        assertTrue(RoutePackBounds.crossed(line, all, installed = setOf("west", "mid", "east")).isEmpty())
    }

    @Test
    fun aSupersededPackIsNeverCrossed() {
        val split = mid.copy(supersededBy = listOf("some-part"))
        val line = listOf(LngLat(-1.0, 1.0), LngLat(13.0, 1.0))
        assertEquals(listOf("west", "east"), RoutePackBounds.crossed(line, listOf(west, split, east)).map { it.id })
    }

    @Test
    fun anEmptyLineCrossesNothing() {
        assertTrue(RoutePackBounds.crossed(emptyList(), all).isEmpty())
    }

    @Test
    fun firstCrossingGivesRouteOrder() {
        val line = listOf(LngLat(-1.0, 1.0), LngLat(13.0, 1.0))
        assertEquals(RoutePackBounds.firstCrossing(line, west.bbox), RoutePackBounds.firstCrossing(line, mid.bbox))
        // A box never crossed reports past the end.
        assertEquals(line.size, RoutePackBounds.firstCrossing(line, north.bbox))
    }

    @Test
    fun boundingBoxEnclosesTheLine() {
        assertEquals(listOf(-1.0, 0.0, 13.0, 4.0), RoutePackBounds.boundingBox(listOf(LngLat(-1.0, 1.0), LngLat(13.0, 4.0), LngLat(5.0, 0.0))))
        assertEquals(null, RoutePackBounds.boundingBox(emptyList()))
    }

    @Test
    fun boxesOverlapIsAPlainBoundsTest() {
        assertTrue(RoutePackBounds.boxesOverlap(listOf(0.0, 0.0, 2.0, 2.0), listOf(1.0, 1.0, 3.0, 3.0)))
        assertTrue(RoutePackBounds.boxesOverlap(listOf(-1.0, -1.0, 5.0, 5.0), listOf(1.0, 1.0, 2.0, 2.0))) // nested
        assertFalse(RoutePackBounds.boxesOverlap(listOf(0.0, 0.0, 2.0, 2.0), listOf(3.0, 3.0, 4.0, 4.0)))
    }
}
