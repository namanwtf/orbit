package org.orbitmaps.app.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.nav.GuidanceNotice
import org.orbitmaps.app.nav.Lane
import org.orbitmaps.app.nav.Maneuver

class CarTemplatesTest {
    private val metric = Units(UnitSystem.METRIC, "NL")

    private val lanes = listOf(
        Lane(listOf("left"), valid = false, validIndication = null),
        Lane(listOf("straight", "right"), valid = true, validIndication = "right"),
    )

    private fun guidance(lanes: List<Lane>) = CarGuidanceMapper.from(
        GuidanceNotice(Maneuver("turn", "right"), 420.0, "Damrak", 12_345.0, 1_100.0, totalM = 20_000.0, lanes = lanes),
        metric,
        1_700_000_000_000L,
        "Centraal",
    )

    @Test
    fun aJunctionWithLanesStillMakesATurnCard() {
        // The host refuses a current step with lanes and no lanes image: the card must still build.
        val g = guidance(lanes)
        assertEquals(2, g.step.lanes.size)
        val info = CarTemplates.routingInfo(g)
        val step = info.currentStep!!
        assertTrue(step.lanes.isEmpty())
        assertEquals("Damrak", step.road.toString())
    }

    @Test
    fun aStepWithoutLanesIsUnchanged() {
        val step = CarTemplates.step(guidance(emptyList()).step)
        assertTrue(step.lanes.isEmpty())
        assertEquals("Damrak", step.road.toString())
    }
}
