package org.orbitmaps.app.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.nav.TravelMode

/** The ferry, unpaved, easy-route and lit-street preferences and the Valhalla costing options they set. */
class RoutePreferencesTest {
    private fun costing(mode: TravelMode, vararg on: RouteOption) =
        TravelCosting.options(TravelChoice(mode, on.toSet())).optJSONObject(mode.costing)

    @Test
    fun avoidFerriesTurnsFerriesOffInEveryMode() {
        val pairs = mapOf(
            TravelMode.DRIVE to RouteOption.DRIVE_AVOID_FERRIES,
            TravelMode.TWO_WHEELER to RouteOption.TWO_WHEELER_AVOID_FERRIES,
            TravelMode.BIKE to RouteOption.BIKE_AVOID_FERRIES,
            TravelMode.WALK to RouteOption.WALK_AVOID_FERRIES,
        )
        for ((mode, option) in pairs) assertEquals(mode.name, 0.0, costing(mode, option)!!.getDouble("use_ferry"), 0.0)
    }

    @Test
    fun avoidUnpavedExcludesUnpavedRoadsForMotorVehiclesAndShunsBadSurfacesOnABike() {
        for ((mode, option) in listOf(TravelMode.DRIVE to RouteOption.DRIVE_AVOID_UNPAVED, TravelMode.TWO_WHEELER to RouteOption.TWO_WHEELER_AVOID_UNPAVED)) {
            val c = costing(mode, option)!!
            assertTrue(c.getBoolean("exclude_unpaved"))
            assertEquals(0.0, c.getDouble("use_tracks"), 0.0)
        }
        val bike = costing(TravelMode.BIKE, RouteOption.BIKE_AVOID_UNPAVED)!!
        assertEquals(1.0, bike.getDouble("avoid_bad_surfaces"), 0.0)
        assertFalse(bike.has("exclude_unpaved"))
    }

    @Test
    fun easyRouteMakesTurnsExpensiveAndLeansOnMainRoads() {
        val car = costing(TravelMode.DRIVE, RouteOption.DRIVE_EASY)!!
        assertEquals(TravelCosting.EASY_MANEUVER_PENALTY_S.toDouble(), car.getDouble("maneuver_penalty"), 0.0)
        assertTrue(car.getDouble("use_highways") > 0.5)
        assertEquals(0.0, car.getDouble("use_living_streets"), 0.0)

        val scooter = costing(TravelMode.TWO_WHEELER, RouteOption.TWO_WHEELER_EASY)!!
        assertTrue(scooter.getDouble("use_primary") > 0.5)
        assertFalse(scooter.has("use_highways"))

        val bike = costing(TravelMode.BIKE, RouteOption.BIKE_EASY)!!
        assertEquals(TravelCosting.EASY_MANEUVER_PENALTY_S.toDouble(), bike.getDouble("maneuver_penalty"), 0.0)
    }

    @Test
    fun avoidingHighwaysBeatsTheEasyRoutesLeanTowardsThem() {
        val car = costing(TravelMode.DRIVE, RouteOption.DRIVE_EASY, RouteOption.DRIVE_AVOID_HIGHWAYS)!!
        assertEquals(0.1, car.getDouble("use_highways"), 0.0)
        assertEquals(TravelCosting.EASY_MANEUVER_PENALTY_S.toDouble(), car.getDouble("maneuver_penalty"), 0.0)
        val scooter = costing(TravelMode.TWO_WHEELER, RouteOption.TWO_WHEELER_EASY, RouteOption.TWO_WHEELER_AVOID_HIGHWAYS)!!
        assertEquals(0.1, scooter.getDouble("use_primary"), 0.0)
    }

    @Test
    fun wellLitStreetsSetUseLitOnFootAndByBike() {
        assertEquals(1.0, costing(TravelMode.WALK, RouteOption.WALK_LIT)!!.getDouble("use_lit"), 0.0)
        assertEquals(1.0, costing(TravelMode.BIKE, RouteOption.BIKE_LIT)!!.getDouble("use_lit"), 0.0)
    }

    @Test
    fun shortestWalkingIsDroppedWhenAnotherWalkingOptionIsOn() {
        // `shortest` is pure distance in Valhalla and would make the other preferences a no-op.
        val lit = costing(TravelMode.WALK, RouteOption.WALK_LIT)!!
        assertFalse(lit.has("shortest"))
        assertTrue(costing(TravelMode.WALK)!!.getBoolean("shortest"))
    }

    @Test
    fun noOptionMeansDefaultCostingForCarAndBike() {
        assertEquals(0, TravelCosting.options(TravelChoice(TravelMode.DRIVE)).length())
        assertEquals(0, TravelCosting.options(TravelChoice(TravelMode.BIKE)).length())
    }

    @Test
    fun everyOptionBelongsToItsModeAndNamesAreUnique() {
        for (m in TravelMode.entries) assertTrue(RouteOption.forMode(m).all { it.mode == m })
        assertEquals(RouteOption.entries.size, RouteOption.entries.map { it.name }.toSet().size)
        // A mode's chips never repeat a label.
        for (m in TravelMode.entries) {
            val labels = RouteOption.forMode(m).map { it.label }
            assertEquals(labels.size, labels.toSet().size)
        }
    }
}
