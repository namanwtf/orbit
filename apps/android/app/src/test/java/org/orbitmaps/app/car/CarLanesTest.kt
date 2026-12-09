package org.orbitmaps.app.car

import androidx.car.app.model.CarIcon
import androidx.car.app.navigation.model.LaneDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.lanes.LaneRestriction
import org.orbitmaps.app.nav.GuidanceNotice
import org.orbitmaps.app.nav.Lane
import org.orbitmaps.app.nav.Maneuver

class CarLanesTest {
    private val metric = Units(UnitSystem.METRIC, "NL")

    /** The router's lanes for a right turn: left only, straight-or-right (take it), right only (take it). */
    private val router = listOf(
        Lane(listOf("left"), valid = false, validIndication = null),
        Lane(listOf("straight", "right"), valid = true, validIndication = "right"),
        Lane(listOf("right"), valid = true, validIndication = "right"),
    )

    /** An estimate at a split, as LaneEstimates.toLanes spells it: keep left on the left lane. */
    private val estimate = listOf(
        Lane(listOf("slight left"), valid = true, validIndication = "slight left"),
        Lane(listOf("straight"), valid = false, validIndication = null),
        Lane(listOf("straight"), valid = false, validIndication = null),
    )

    private fun guidance(
        lanes: List<Lane>,
        estimated: Boolean = false,
        lht: Boolean = false,
        toNext: Double = 420.0,
        maneuver: Maneuver = Maneuver("turn", "right", lht),
    ) = CarGuidanceMapper.from(
        GuidanceNotice(maneuver, toNext, "Damrak", 12_345.0, 1_100.0, totalM = 20_000.0, lanes = lanes, lanesEstimated = estimated),
        metric,
        1_700_000_000_000L,
        "Centraal",
    )

    @Test
    fun routerLanesBecomeHostLanesWithTheLaneToTakeRecommended() {
        val step = guidance(router).step
        assertEquals(3, step.lanes.size)
        assertEquals(listOf(LaneDirection.SHAPE_NORMAL_LEFT), step.lanes[0].map { it.shape })
        assertEquals(listOf(LaneDirection.SHAPE_STRAIGHT, LaneDirection.SHAPE_NORMAL_RIGHT), step.lanes[1].map { it.shape })
        assertEquals(listOf(listOf(false), listOf(false, true), listOf(true)), step.lanes.map { l -> l.map { it.recommended } })
        val image = step.laneImage!!
        assertFalse(image.estimated)
        assertEquals(listOf("left", "right", "right"), image.cells.map { it.shown })
        assertEquals(listOf(false, true, true), image.cells.map { it.recommended })
    }

    @Test
    fun estimatedLanesAreShownButMarkedAsAnEstimate() {
        val step = guidance(estimate, estimated = true, maneuver = Maneuver("fork", "slight left")).step
        assertEquals(3, step.lanes.size)
        assertEquals(listOf(true, false, false), step.lanes.map { it.single().recommended })
        assertEquals(LaneDirection.SHAPE_SLIGHT_LEFT, step.lanes[0].single().shape)
        // The image (what the driver sees) carries the estimate style.
        assertTrue(step.laneImage!!.estimated)
        // The same lanes from the router are not an estimate, and draw differently.
        assertNotEquals(step.laneImage, guidance(estimate, estimated = false, maneuver = Maneuver("fork", "slight left")).step.laneImage)
    }

    @Test
    fun aSingleLaneOrNoneShowsNothing() {
        for (lanes in listOf(emptyList(), router.take(1))) {
            val step = guidance(lanes).step
            assertTrue(step.lanes.isEmpty())
            assertNull(step.laneImage)
            assertTrue(CarTemplates.step(step, CarIcon.APP_ICON).lanes.isEmpty())
        }
        // Even an estimate of one lane.
        assertNull(CarLanes.signature(estimate.take(1), leftHandTraffic = false, estimated = true))
    }

    @Test
    fun uTurnLanesFollowTheDrivingSide() {
        val lanes = listOf(
            Lane(listOf("uturn"), valid = true, validIndication = "uturn"),
            Lane(listOf("straight"), valid = false, validIndication = null),
        )
        val rht = guidance(lanes, lht = false, maneuver = Maneuver("turn", "uturn", false)).step
        val lht = guidance(lanes, lht = true, maneuver = Maneuver("turn", "uturn", true)).step
        assertEquals(LaneDirection.SHAPE_U_TURN_LEFT, rht.lanes[0].single().shape)
        assertEquals(LaneDirection.SHAPE_U_TURN_RIGHT, lht.lanes[0].single().shape)
        assertFalse(rht.laneImage!!.leftHandTraffic)
        assertTrue(lht.laneImage!!.leftHandTraffic)
        assertNotEquals(rht.laneImage, lht.laneImage)
    }

    @Test
    fun aClosedLaneIsNeverRecommended() {
        val lanes = listOf(
            Lane(listOf("straight"), valid = true, validIndication = "straight", restriction = LaneRestriction.BUS),
            Lane(listOf("straight"), valid = true, validIndication = "straight"),
        )
        val step = guidance(lanes).step
        assertEquals(listOf(false, true), step.lanes.map { it.single().recommended })
        assertEquals(listOf(true, false), step.laneImage!!.cells.map { it.closed })
        assertEquals(listOf(false, true), step.laneImage!!.cells.map { it.recommended })
    }

    @Test
    fun aUsableLaneWithoutTheRoutesMarkingRecommendsItsArrow() {
        // The router marks the lane usable but names no marking (or one it does not carry).
        val none = CarManeuvers.laneShapes(Lane(listOf("straight", "right"), valid = true, validIndication = null), false)
        assertEquals(listOf(true, false), none.map { it.recommended })
        val other = CarManeuvers.laneShapes(Lane(listOf("slight_right"), valid = true, validIndication = "slight right"), false)
        assertTrue(other.single().recommended)
    }

    @Test
    fun theStepCarriesLanesOnlyWithAnImage() {
        val g = guidance(router)
        val withImage = CarTemplates.step(g.step, CarIcon.APP_ICON)
        assertEquals(3, withImage.lanes.size)
        assertEquals(listOf(false, true), withImage.lanes[1].directions.map { it.isRecommended })
        assertEquals(LaneDirection.SHAPE_NORMAL_RIGHT, withImage.lanes[2].directions.single().shape)
        assertSame(CarIcon.APP_ICON, withImage.lanesImage)
        val info = CarTemplates.routingInfo(g, CarIcon.APP_ICON)
        assertEquals(3, info.currentStep!!.lanes.size)
    }

    @Test
    fun theCacheKeyIgnoresDistanceAndRoadButNotTheLanes() {
        val near = guidance(router, toNext = 120.0).step.laneImage
        val far = guidance(router, toNext = 900.0).step.laneImage
        assertEquals(near, far)
        assertEquals(near.hashCode(), far.hashCode())
        val otherLane = router.toMutableList().also { it[0] = Lane(listOf("left"), valid = true, validIndication = "left") }
        assertNotEquals(near, guidance(otherLane).step.laneImage)
        // "slight_left" and "slight left" draw the same arrow, so they share an image.
        val underscored = listOf(Lane(listOf("slight_left"), true, "slight_left"), Lane(listOf("straight"), false, null))
        val spaced = listOf(Lane(listOf("slight left"), true, "slight left"), Lane(listOf("straight"), false, null))
        assertEquals(CarLanes.signature(underscored, false, false), CarLanes.signature(spaced, false, false))
    }

    @Test
    fun theCacheDrawsEachJunctionOnce() {
        var drawn = 0
        val cache = CarLaneImageCache(maxEntries = 2) { sig -> drawn++; "image-${sig.cells.size}-${sig.estimated}" }
        val a = guidance(router).step.laneImage!!
        val b = guidance(estimate, estimated = true).step.laneImage!!
        // A second update at the same junction (another distance) draws nothing.
        assertEquals(cache.get(a), cache.get(guidance(router, toNext = 50.0).step.laneImage!!))
        assertEquals(1, drawn)
        cache.get(b)
        assertEquals(2, drawn)
        cache.get(a)
        assertEquals(2, drawn)
        // A third junction drops the least recently used (b), never growing past the limit.
        cache.get(CarLanes.signature(estimate, leftHandTraffic = true, estimated = false)!!)
        assertEquals(3, drawn)
        assertEquals(2, cache.size)
        cache.get(a)
        assertEquals(3, drawn)
        cache.get(b)
        assertEquals(4, drawn)
    }

    @Test
    fun theImageFitsTheHostsBox() {
        assertEquals(44, CarLaneImageLayout.heightPx(1f))
        assertEquals(132, CarLaneImageLayout.heightPx(3f))
        // Up to six lanes, with the estimate's mark, fit 294 × 44 dp without the host shrinking them.
        val h = 44
        assertTrue(CarLaneImageLayout.widthPx(6, estimated = true, heightPx = h) <= CarLaneImageLayout.MAX_WIDTH_DP)
        // The estimate's mark takes room of its own after the last cell.
        assertTrue(CarLaneImageLayout.widthPx(3, true, h) > CarLaneImageLayout.widthPx(3, false, h))
        assertTrue(CarLaneImageLayout.cellLeft(1, h) > CarLaneImageLayout.cellLeft(0, h) + CarLaneImageLayout.CELL_WIDTH * h)
    }
}
