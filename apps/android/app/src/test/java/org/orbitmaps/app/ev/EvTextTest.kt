package org.orbitmaps.app.ev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat

class EvTextTest {
    private val km = Units(UnitSystem.METRIC)
    private val mi = Units(UnitSystem.IMPERIAL, "US")
    private val car = EvCar(enabled = true, fullRangeM = 400_000.0, chargePct = 50)

    private fun charger(label: String, at: Double, extra: String = "") =
        RouteFeature(RoadFeature("charging", LngLat(77.0, 28.0), label, extra), at, 20.0)

    @Test
    fun arrivalWhenTheRouteIsInRange() {
        val p = ChargingPlan.of(car, 100_000.0, emptyList())!!
        assertEquals("Charge on arrival: about 25%", EvText.headline(p, km))
        assertEquals("Range now about 200 km.", EvText.detail(p, km))
        assertEquals("Range now about 124 mi.", EvText.detail(p, mi))
    }

    @Test
    fun saysPlainlyWhenAChargeIsNeeded() {
        val short = ChargingPlan.of(car, 180_000.0, emptyList())!!
        assertEquals("Needs a charge on the way", EvText.headline(short, km))
        assertEquals("Route 180 km, range now about 200 km. You would arrive with about 5%, under the 10% kept spare.", EvText.detail(short, km))
        val out = ChargingPlan.of(car, 410_000.0, emptyList())!!
        assertEquals("Route 410 km, range now about 200 km.", EvText.detail(out, km))
    }

    @Test
    fun chargingStopTexts() {
        val p = ChargingPlan.of(car, 300_000.0, emptyList(), "Ionity Hub" to 120_000.0)!!
        assertEquals("Charge at Ionity Hub: about 20%", EvText.headline(p, km))
        assertEquals("Charge there for the rest of the route (180 km).", EvText.detail(p, km))
    }

    @Test
    fun underTheMarginTheWarningNamesTheNearestStation() {
        val low = car.copy(chargePct = 8)
        val p = ChargingPlan.of(low, 50_000.0, listOf(charger("A", 1_000.0), charger("B", 40_000.0)))!!
        assertEquals("Charge is below your safety margin; nearest charger 1.0 km", EvText.headline(p, km))
        assertEquals("Charging stations within your remaining charge", EvText.inRange(p))
        val none = ChargingPlan.of(low, 50_000.0, emptyList())!!
        assertEquals("Charge is below your safety margin", EvText.headline(none, km))
        assertEquals("No charging stations are mapped within range on this route.", EvText.none(none))
    }

    @Test
    fun theListHeadingSaysWhenTheMarginIsKept() {
        val p = ChargingPlan.of(car, 300_000.0, listOf(charger("A", 100_000.0)))!!
        assertEquals("Charging stations in range", EvText.inRange(p))
        assertEquals("And 1 more further on the route.", EvText.later(1))
        assertEquals("And 2 more further on the route.", EvText.later(2))
    }

    @Test
    fun highwayCardLineWithTheMarginGone() {
        val near = ChargingPlan.lastInRange(400_000.0, 8.0, 0.0, listOf(charger("Ionity Hub", 3_000.0)), 300_000.0)!!
        assertEquals("Charge is below your safety margin; nearest charger: Ionity Hub, 3.0 km", EvText.lastInRange(near, 3_000.0, km))
        val spare = ChargingPlan.lastInRange(400_000.0, 50.0, 0.0, listOf(charger("Ionity Hub", 170_000.0)), 300_000.0)!!
        assertEquals("Next charger: Ionity Hub, 170 km, below your safety margin on arrival", EvText.lastInRange(spare, 170_000.0, km))
    }

    @Test
    fun theMarginIsStated() {
        assertTrue(EvText.HOW.contains("10% spare"))
        assertTrue(EvText.HOW.startsWith("Estimate"))
    }

    @Test
    fun emptyStates() {
        val known = ChargingPlan.of(car, 300_000.0, emptyList())!!
        assertEquals("No charging stations are mapped within range on this route.", EvText.none(known))
        val unknown = ChargingPlan.of(car, 300_000.0, null)!!
        assertEquals("Charging stations show for routes in your downloaded regions.", EvText.none(unknown))
        assertEquals("And 1 more earlier on the route.", EvText.earlier(1))
        assertEquals("And 3 more earlier on the route.", EvText.earlier(3))
    }

    @Test
    fun stationRow() {
        val p = ChargingPlan.of(car, 300_000.0, listOf(charger("Ionity Hub", 120_000.0, "c=4;s=type2_combo")))!!
        val s = p.reachable.single()
        assertEquals("Ionity Hub", EvText.name(s.info))
        assertEquals("at 120 km · about 20% left", EvText.along(s, km))
        assertEquals("Ionity Hub, CCS2, 4 charging points, at 120 kilometres, about 20% left", EvText.said(s, km))
        // Unnamed: its operator, else the plain word.
        assertEquals("Tata Power", EvText.name(ChargerInfo.parse("", "op=Tata Power")))
        assertEquals("Charging station", EvText.name(ChargerInfo.parse("", "")))
    }

    @Test
    fun highwayCardLine() {
        val last = ChargingPlan.lastInRange(400_000.0, 50.0, 0.0, listOf(charger("Ionity Hub", 34_000.0)), 300_000.0)!!
        assertEquals("Last charger in range: Ionity Hub, 34.0 km", EvText.lastInRange(last, 34_000.0, km))
    }

    @Test
    fun chargingStopsAreKnownByTheirKind() {
        assertEquals("Charging station", EvText.STOP_KIND)
        assertFalse(EvText.MISSING.contains("http"))
    }
}
