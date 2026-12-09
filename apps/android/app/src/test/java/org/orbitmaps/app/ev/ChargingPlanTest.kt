package org.orbitmaps.app.ev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.geo.LngLat

class ChargingPlanTest {
    private val car = EvCar(enabled = true, fullRangeM = 400_000.0, chargePct = 50) // 200 km now, 160 km usable

    private fun charger(label: String, at: Double, extra: String = "", offset: Double = 20.0, kind: String = "charging") =
        RouteFeature(RoadFeature(kind, LngLat(77.0 + at / 1e6, 28.0), label, extra), at, offset)

    @Test
    fun noPlanUntilTheCarIsSetUp() {
        assertNull(ChargingPlan.of(EvCar(), 100_000.0, emptyList()))
        assertNull(ChargingPlan.of(car.copy(enabled = false), 100_000.0, emptyList()))
        assertNull(ChargingPlan.of(car.copy(chargePct = null), 100_000.0, emptyList()))
    }

    @Test
    fun routeShorterThanTheRangeNeedsNoCharge() {
        val p = ChargingPlan.of(car, 100_000.0, listOf(charger("A", 50_000.0)))!!
        assertFalse(p.needsCharge)
        assertFalse(p.runsOut)
        // 50 % less 100/400 of a charge: 25 %.
        assertEquals(25, p.arrivalPct)
        assertEquals(200_000.0, p.rangeNowM, 1e-6)
        // Nothing is listed when no charge is needed.
        assertTrue(p.reachable.isEmpty())
    }

    @Test
    fun arrivingExactlyAtTheMarginIsEnough() {
        val p = ChargingPlan.of(car, 160_000.0, emptyList())!!
        assertFalse(p.needsCharge)
        assertEquals(10, p.arrivalPct)
    }

    @Test
    fun aMetrePastTheMarginNeedsACharge() {
        val p = ChargingPlan.of(car, 160_002.0, emptyList())!!
        assertTrue(p.needsCharge)
        assertFalse(p.runsOut)
        assertEquals(9, p.arrivalPct)
    }

    @Test
    fun longerThanTheRangeRunsOut() {
        val p = ChargingPlan.of(car, 350_000.0, emptyList())!!
        assertTrue(p.needsCharge)
        assertTrue(p.runsOut)
        assertEquals(0, p.arrivalPct)
    }

    @Test
    fun reachableStationsInRouteOrderWithTheChargeLeft() {
        val chargers = listOf(
            charger("Far", 190_000.0), // past the usable 160 km
            charger("Mid", 120_000.0, "c=4;op=Tata Power;s=type2_combo"),
            charger("Edge", 160_000.0), // exactly at the margin: reachable
            charger("Near", 20_000.0),
            charger("Fuel", 30_000.0, kind = "fuel"), // not a charger
        )
        val p = ChargingPlan.of(car, 300_000.0, chargers)!!
        assertTrue(p.needsCharge)
        assertEquals(listOf("Near", "Mid", "Edge"), p.reachable.map { it.feature.label })
        assertEquals(listOf(45, 20, 10), p.reachable.map { it.chargeTherePct })
        assertEquals(ChargerInfo("Mid", "Tata Power", listOf("CCS2"), 4), p.reachable[1].info)
        assertEquals(0, p.moreEarlier)
        assertTrue(p.chargersKnown)
    }

    @Test
    fun noStationsMappedOrNoDataToTell() {
        val none = ChargingPlan.of(car, 300_000.0, emptyList())!!
        assertTrue(none.reachable.isEmpty())
        assertTrue(none.chargersKnown)
        val unknown = ChargingPlan.of(car, 300_000.0, null)!!
        assertTrue(unknown.needsCharge)
        assertTrue(unknown.reachable.isEmpty())
        assertFalse(unknown.chargersKnown)
    }

    @Test
    fun aLongListKeepsTheFarthestStations() {
        val many = (1..12).map { charger("S$it", it * 10_000.0) }
        val p = ChargingPlan.of(car, 300_000.0, many)!!
        assertEquals(ChargingPlan.MAX_LISTED, p.reachable.size)
        assertEquals(4, p.moreEarlier)
        assertEquals("S5", p.reachable.first().feature.label)
        assertEquals("S12", p.reachable.last().feature.label)
    }

    @Test
    fun underTheMarginAlreadyNothingIsReachable() {
        val low = car.copy(chargePct = 8)
        val p = ChargingPlan.of(low, 10_000.0, listOf(charger("A", 1_000.0)))!!
        assertTrue(p.needsCharge)
        assertTrue(p.reachable.isEmpty())
    }

    @Test
    fun aChargingStopEndsTheEstimate() {
        val p = ChargingPlan.of(car, 300_000.0, listOf(charger("A", 50_000.0)), "Hub" to 120_000.0)!!
        assertFalse(p.needsCharge)
        assertEquals("Hub", p.chargingStop)
        assertEquals(120_000.0, p.coveredM, 1e-6)
        assertEquals(20, p.arrivalPct)
        // A stop out of reach: the stations before it are listed.
        val far = ChargingPlan.of(car, 300_000.0, listOf(charger("A", 50_000.0), charger("B", 200_000.0)), "Hub" to 250_000.0)!!
        assertTrue(far.needsCharge)
        assertEquals(listOf("A"), far.reachable.map { it.feature.label })
        // A stop at or past the end is no stop on the way.
        assertNull(ChargingPlan.of(car, 100_000.0, emptyList(), "Hub" to 100_000.0)!!.chargingStop)
    }

    @Test
    fun oneStationMappedTwiceIsListedOnce() {
        val rows = listOf(
            charger("Ionity", 50_000.0, offset = 90.0),
            charger("Ionity", 50_400.0, offset = 15.0), // the other carriageway's, same name: nearer stays
            charger("", 80_000.0, offset = 40.0),
            charger("", 80_050.0, offset = 10.0), // node and outline 50 m apart
            charger("Other", 80_500.0),
        )
        val d = ChargingPlan.distinct(rows)
        assertEquals(listOf(50_400.0, 80_050.0, 80_500.0), d.map { it.at })
    }

    @Test
    fun differentStationsCloseByStay() {
        val rows = listOf(charger("A", 10_000.0), charger("B", 10_300.0))
        assertEquals(2, ChargingPlan.distinct(rows).size)
    }

    // While driving: "Last charger in range".

    @Test
    fun lastInRangeWhenTheOneAfterIsTooFar() {
        val rows = listOf(charger("A", 50_000.0), charger("B", 170_000.0))
        // 50 % now: 160 km usable. A at 50 km is reachable, B at 170 km is not.
        val last = ChargingPlan.lastInRange(400_000.0, 50.0, 0.0, rows, 300_000.0)
        assertNotNull(last)
        assertEquals("A", last!!.feature.label)
        assertEquals(50_000.0, last.at, 1e-6)
    }

    @Test
    fun noHintWhileALaterStationIsInRange() {
        val rows = listOf(charger("A", 50_000.0), charger("B", 150_000.0))
        assertNull(ChargingPlan.lastInRange(400_000.0, 50.0, 0.0, rows, 300_000.0))
    }

    @Test
    fun theOneAfterExactlyAtTheMarginStillCounts() {
        val rows = listOf(charger("A", 50_000.0), charger("B", 160_000.0))
        assertNull(ChargingPlan.lastInRange(400_000.0, 50.0, 0.0, rows, 300_000.0))
    }

    @Test
    fun lastStationBeforeAnUnreachableDestination() {
        val rows = listOf(charger("A", 50_000.0))
        assertEquals("A", ChargingPlan.lastInRange(400_000.0, 50.0, 0.0, rows, 300_000.0)!!.feature.label)
        // The destination within range: nothing to say.
        assertNull(ChargingPlan.lastInRange(400_000.0, 50.0, 0.0, rows, 150_000.0))
    }

    @Test
    fun noHintWhenTheNextIsOutOfRangeOrThereIsNone() {
        assertNull(ChargingPlan.lastInRange(400_000.0, 50.0, 0.0, listOf(charger("A", 170_000.0)), 300_000.0))
        assertNull(ChargingPlan.lastInRange(400_000.0, 50.0, 0.0, emptyList(), 300_000.0))
        assertNull(ChargingPlan.lastInRange(0.0, 50.0, 0.0, listOf(charger("A", 1_000.0)), 300_000.0))
    }

    @Test
    fun passedStationsAndTwinsAreLeftOut() {
        val rows = listOf(
            charger("Passed", 10_000.0),
            charger("A", 60_000.0),
            charger("A", 60_300.0), // its twin is not "the one after"
            charger("B", 200_000.0),
        )
        val last = ChargingPlan.lastInRange(400_000.0, 50.0, 20_000.0, rows, 300_000.0)
        assertEquals("A", last!!.feature.label)
    }

    @Test
    fun whileDrivingUsesTheChargeLessWhatWasDriven() {
        val rows = listOf(charger("A", 50_000.0), charger("B", 150_000.0))
        // At the start B is in range: no hint.
        assertNull(ChargingPlan.whileDriving(car, drivenM = 0.0, travelled = 0.0, features = rows, routeEndM = 300_000.0))
        // 20 km driven (earlier routes of this trip included): 45 % now, 140 km usable; B at 150 km from 0 is 150 km on.
        val last = ChargingPlan.whileDriving(car, drivenM = 20_000.0, travelled = 0.0, features = rows, routeEndM = 300_000.0)
        assertEquals("A", last!!.feature.label)
    }

    @Test
    fun whileDrivingSaysNothingAfterAStopOrWhenOff() {
        val rows = listOf(charger("A", 50_000.0))
        assertNull(ChargingPlan.whileDriving(car, 0.0, 0.0, rows, 300_000.0, stopsReached = 1))
        assertNull(ChargingPlan.whileDriving(car.copy(enabled = false), 0.0, 0.0, rows, 300_000.0))
        assertNotNull(ChargingPlan.whileDriving(car, 0.0, 0.0, rows, 300_000.0))
    }

    @Test
    fun whileDrivingLooksAheadOnlyToTheChargingStop() {
        val rows = listOf(charger("A", 50_000.0), charger("B", 250_000.0))
        // The planned charging stop at 120 km is in range: nothing to say.
        assertNull(ChargingPlan.whileDriving(car, 0.0, 0.0, rows, 300_000.0, chargingStopAt = 120_000.0))
        // Out of range: A is the last before it.
        assertEquals("A", ChargingPlan.whileDriving(car, 0.0, 0.0, rows, 300_000.0, chargingStopAt = 180_000.0)!!.feature.label)
    }
}
